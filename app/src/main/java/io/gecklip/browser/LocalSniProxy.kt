package io.gecklip.browser

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection

internal enum class HttpsBypassMode(
    val key: String,
    val labelRes: Int,
    val shortLabelRes: Int
) {
    OFF("off", R.string.bypass_off_label, R.string.bypass_off_short),
    DOH("doh", R.string.bypass_doh_label, R.string.bypass_doh_short),
    SNI("sni", R.string.bypass_sni_label, R.string.bypass_sni_short);

    companion object {
        fun fromKey(raw: String?): HttpsBypassMode =
            values().firstOrNull { it.key == raw } ?: OFF
    }
}

internal enum class DohProvider(
    val key: String,
    val label: String,
    val shortLabel: String,
    val geckoTrrUri: String,
    val directIpDohUrl: String
) {
    CLOUDFLARE(
        key = "cloudflare",
        label = "Cloudflare (1.1.1.1)",
        shortLabel = "Cloudflare",
        geckoTrrUri = "https://mozilla.cloudflare-dns.com/dns-query",
        directIpDohUrl = "https://1.1.1.1/dns-query"
    ),
    GOOGLE(
        key = "google",
        label = "Google (8.8.8.8)",
        shortLabel = "Google",
        geckoTrrUri = "https://dns.google/dns-query",
        directIpDohUrl = "https://8.8.8.8/dns-query"
    ),
    QUAD9(
        key = "quad9",
        label = "Quad9 (9.9.9.9)",
        shortLabel = "Quad9",
        geckoTrrUri = "https://dns.quad9.net/dns-query",
        directIpDohUrl = "https://9.9.9.9/dns-query"
    );

    companion object {
        fun fromKey(raw: String?): DohProvider =
            values().firstOrNull { it.key == raw } ?: CLOUDFLARE

        val bypassHosts: List<String> = listOf(
            "mozilla.cloudflare-dns.com",
            "cloudflare-dns.com",
            "dns.google",
            "dns.quad9.net",
            "1.1.1.1",
            "1.0.0.1",
            "8.8.8.8",
            "8.8.4.4",
            "9.9.9.9"
        )
    }
}

/**
 * In-process authenticated loopback SOCKS5 proxy that resolves hostnames over DoH (RFC 8484)
 * and splits outgoing TLS ClientHello records across the SNI hostname without terminating TLS.
 */
internal class LocalSniProxy {
    private data class DnsCacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val random = SecureRandom()
    val username: String = randomHex(8)
    val password: String = randomHex(16)
    private val expectedUserBytes = username.toByteArray(StandardCharsets.UTF_8)
    private val expectedPassBytes = password.toByteArray(StandardCharsets.UTF_8)

    @Volatile
    private var dohProvider: DohProvider = DohProvider.CLOUDFLARE
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var running = false

    private val dnsCache = ConcurrentHashMap<String, DnsCacheEntry>()
    private val inFlightDns = ConcurrentHashMap<String, CompletableFuture<List<InetAddress>>>()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val threadCounter = AtomicInteger(1)
    private val workers = ThreadPoolExecutor(
        0,
        256,
        30L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        ThreadFactory { runnable ->
            Thread(runnable, "gecklip-sni-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    )

    val port: Int
        get() = serverSocket?.localPort ?: 0

    val isRunning: Boolean
        get() = running && (serverSocket?.isClosed == false)

    fun setDohProvider(provider: DohProvider) {
        if (dohProvider != provider) {
            dohProvider = provider
            dnsCache.clear()
        }
    }

    fun clearDnsCache() {
        dnsCache.clear()
    }

    @Synchronized
    fun start(): Int {
        if (isRunning) return port
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val ss = ServerSocket(0, 64, loopback)
        serverSocket = ss
        running = true
        Thread({ acceptLoop(ss) }, "gecklip-sni-accept").apply {
            isDaemon = true
            start()
        }
        return ss.localPort
    }

    @Synchronized
    fun stop() {
        running = false
        val ss = serverSocket
        serverSocket = null
        runCatching { ss?.close() }
        val open = activeSockets.toList()
        activeSockets.clear()
        open.forEach { runCatching { it.close() } }
        dnsCache.clear()
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running && !ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (_: Exception) {
                break
            }
            if (client.inetAddress?.isLoopbackAddress != true || activeSockets.size >= MAX_ACTIVE_SOCKETS) {
                runCatching { client.close() }
                continue
            }
            try {
                workers.execute { handleClient(client) }
            } catch (_: Exception) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        activeSockets.add(client)
        if (!running) {
            activeSockets.remove(client)
            runCatching { client.close() }
            return
        }
        try {
            client.tcpNoDelay = true
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            val clientIn = client.getInputStream()
            val clientOut = client.getOutputStream()

            // 1. SOCKS5 greeting + mandatory RFC 1929 username/password auth
            val ver = readUnsignedByte(clientIn)
            if (ver != 0x05) return
            val nMethods = readUnsignedByte(clientIn)
            val methods = readExact(clientIn, nMethods)
            if (!methods.contains(0x02.toByte())) {
                clientOut.write(byteArrayOf(0x05, 0xFF.toByte()))
                clientOut.flush()
                return
            }
            clientOut.write(byteArrayOf(0x05, 0x02))
            clientOut.flush()

            // 2. Authenticate loopback client using per-session random credentials
            val authVer = readUnsignedByte(clientIn)
            if (authVer != 0x01) return
            val uLen = readUnsignedByte(clientIn)
            val uBytes = readExact(clientIn, uLen)
            val pLen = readUnsignedByte(clientIn)
            val pBytes = readExact(clientIn, pLen)
            val authed = MessageDigest.isEqual(uBytes, expectedUserBytes) &&
                MessageDigest.isEqual(pBytes, expectedPassBytes)
            if (!authed) {
                clientOut.write(byteArrayOf(0x01, 0x01))
                clientOut.flush()
                return
            }
            clientOut.write(byteArrayOf(0x01, 0x00))
            clientOut.flush()

            // 3. SOCKS5 CONNECT request
            val reqVer = readUnsignedByte(clientIn)
            val cmd = readUnsignedByte(clientIn)
            readUnsignedByte(clientIn) // RSV
            val atyp = readUnsignedByte(clientIn)
            if (reqVer != 0x05 || cmd != 0x01) {
                sendSocksReply(clientOut, 0x07) // Command not supported
                return
            }

            val targets: List<InetAddress> = when (atyp) {
                0x01 -> listOf(InetAddress.getByAddress(readExact(clientIn, 4)))
                0x04 -> listOf(InetAddress.getByAddress(readExact(clientIn, 16)))
                0x03 -> {
                    val hostLen = readUnsignedByte(clientIn)
                    val host = String(readExact(clientIn, hostLen), StandardCharsets.UTF_8)
                    resolveHost(host)
                }
                else -> {
                    sendSocksReply(clientOut, 0x08) // Address type not supported
                    return
                }
            }
            val targetPort = (readUnsignedByte(clientIn) shl 8) or readUnsignedByte(clientIn)
            if (targetPort !in 1..65535) {
                sendSocksReply(clientOut, 0x02)
                return
            }

            // SSRF guard: only allow public routable IP targets
            val safeTargets = targets.filter { SniPacketCodec.isPublicRoutableAddress(it) }
            if (safeTargets.isEmpty()) {
                sendSocksReply(clientOut, 0x02) // Connection not allowed by ruleset
                return
            }

            upstream = connectFirstReachable(safeTargets, targetPort)
            if (upstream == null) {
                sendSocksReply(clientOut, 0x05) // Connection refused / unreachable
                return
            }
            activeSockets.add(upstream)
            if (!running) return

            sendSocksReply(clientOut, 0x00)

            val upstreamIn = upstream.getInputStream()
            val upstreamOut = upstream.getOutputStream()

            // 4. Intercept first TLS ClientHello record and split across SNI before relaying
            if (!forwardFirstPacketWithSniSplit(clientIn, upstreamOut)) {
                return
            }

            client.soTimeout = IDLE_TIMEOUT_MS
            upstream.soTimeout = IDLE_TIMEOUT_MS

            // 5. Bidirectional raw stream relay (TLS remains strictly end-to-end)
            val upstreamSocket = upstream
            val downTask = try {
                workers.submit {
                    relayStream(upstreamIn, clientOut, client)
                }
            } catch (_: Exception) {
                return
            }
            try {
                relayStream(clientIn, upstreamOut, upstreamSocket)
            } finally {
                runCatching { downTask.get() }
            }
        } catch (_: Exception) {
            // Normal connection close / timeout
        } finally {
            upstream?.let {
                activeSockets.remove(it)
                runCatching { it.close() }
            }
            activeSockets.remove(client)
            runCatching { client.close() }
        }
    }

    private fun connectFirstReachable(addresses: List<InetAddress>, port: Int): Socket? {
        for (addr in addresses.take(4)) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS)
                return s
            } catch (_: Exception) {
                runCatching { s.close() }
            }
        }
        return null
    }

    private fun forwardFirstPacketWithSniSplit(clientIn: InputStream, upstreamOut: OutputStream): Boolean {
        val header = ByteArray(5)
        var headRead = 0
        while (headRead < 5) {
            val r = clientIn.read(header, headRead, 5 - headRead)
            if (r < 0) {
                if (headRead > 0) {
                    upstreamOut.write(header, 0, headRead)
                    upstreamOut.flush()
                }
                return false
            }
            headRead += r
            // If first byte isn't TLS Handshake (0x16), forward immediately without waiting for 5 bytes
            if (headRead >= 1 && (header[0].toInt() and 0xFF) != 0x16) {
                upstreamOut.write(header, 0, headRead)
                upstreamOut.flush()
                return true
            }
        }

        val recordLen = SniPacketCodec.tlsHandshakeRecordLength(header, 5)
        if (recordLen < 0) {
            upstreamOut.write(header, 0, 5)
            upstreamOut.flush()
            return true
        }

        val fullRecord = ByteArray(5 + recordLen)
        System.arraycopy(header, 0, fullRecord, 0, 5)
        var payloadRead = 0
        while (payloadRead < recordLen) {
            val r = clientIn.read(fullRecord, 5 + payloadRead, recordLen - payloadRead)
            if (r < 0) {
                upstreamOut.write(fullRecord, 0, 5 + payloadRead)
                upstreamOut.flush()
                return false
            }
            payloadRead += r
        }

        val splitFrames = SniPacketCodec.splitClientHelloRecord(fullRecord, fullRecord.size)
        if (splitFrames == null) {
            upstreamOut.write(fullRecord)
            upstreamOut.flush()
            return true
        }

        for (i in splitFrames.indices) {
            upstreamOut.write(splitFrames[i])
            upstreamOut.flush()
            if (i < splitFrames.lastIndex) {
                try {
                    Thread.sleep(2L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        return true
    }

    private fun relayStream(src: InputStream, dst: OutputStream, dstSocket: Socket) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                if (n > 0) {
                    dst.write(buf, 0, n)
                    dst.flush()
                }
            }
        } catch (_: Exception) {
            // Peer closed
        } finally {
            runCatching { dstSocket.shutdownOutput() }
        }
    }

    private fun resolveHost(host: String): List<InetAddress> {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return emptyList()
        if (isIpLiteral(clean)) {
            return runCatching { listOf(InetAddress.getByName(clean)) }.getOrDefault(emptyList())
        }

        val now = System.currentTimeMillis()
        val cached = dnsCache[clean]
        if (cached != null && cached.expiresAtMs > now) {
            return cached.addresses
        }

        val mine = CompletableFuture<List<InetAddress>>()
        val existing = inFlightDns.putIfAbsent(clean, mine)
        if (existing != null) {
            return runCatching { existing.get(DOH_TIMEOUT_MS * 3L, TimeUnit.MILLISECONDS) }
                .getOrDefault(emptyList())
        }

        try {
            val freshNow = System.currentTimeMillis()
            val freshCached = dnsCache[clean]
            if (freshCached != null && freshCached.expiresAtMs > freshNow) {
                mine.complete(freshCached.addresses)
                return freshCached.addresses
            }

            val aAnswer = queryDoh(clean, SniPacketCodec.DNS_TYPE_A)
            val resolved: List<InetAddress> = when {
                aAnswer != null && aAnswer.addresses.isNotEmpty() -> cacheDnsAnswer(clean, aAnswer, freshNow)
                aAnswer != null && aAnswer.rcode == 3 -> cacheEmpty(clean, freshNow, aAnswer.minTtlSeconds)
                else -> {
                    val aaaaAnswer = queryDoh(clean, SniPacketCodec.DNS_TYPE_AAAA)
                    when {
                        aaaaAnswer != null && aaaaAnswer.addresses.isNotEmpty() ->
                            cacheDnsAnswer(clean, aaaaAnswer, freshNow)
                        aaaaAnswer != null && aaaaAnswer.rcode == 3 ->
                            cacheEmpty(clean, freshNow, aaaaAnswer.minTtlSeconds)
                        // DoH responded (NODATA/SERVFAIL/etc.): never leak the query to system DNS
                        aAnswer != null || aaaaAnswer != null -> emptyList()
                        // Transport failure only: fall back to system DNS on captive/restricted networks
                        else -> runCatching { InetAddress.getAllByName(clean).toList() }.getOrDefault(emptyList())
                    }
                }
            }
            mine.complete(resolved)
            return resolved
        } catch (t: Throwable) {
            mine.complete(emptyList())
            return emptyList()
        } finally {
            inFlightDns.remove(clean, mine)
        }
    }

    private fun cacheDnsAnswer(host: String, answer: SniPacketCodec.DnsAnswer, now: Long): List<InetAddress> {
        val addrs = answer.addresses.mapNotNull { raw ->
            runCatching { InetAddress.getByAddress(host, raw) }.getOrNull()
        }
        if (addrs.isNotEmpty()) {
            if (dnsCache.size >= 512) dnsCache.clear()
            dnsCache[host] = DnsCacheEntry(addrs, now + answer.minTtlSeconds * 1000L)
        }
        return addrs
    }

    private fun cacheEmpty(host: String, now: Long, ttlSeconds: Int): List<InetAddress> {
        if (dnsCache.size >= 512) dnsCache.clear()
        dnsCache[host] = DnsCacheEntry(emptyList(), now + ttlSeconds.coerceIn(10, 60) * 1000L)
        return emptyList()
    }

    /** Returns null only on transport/HTTP failure or malformed DNS payload. */
    private fun queryDoh(host: String, qtype: Int): SniPacketCodec.DnsAnswer? {
        val query = SniPacketCodec.encodeDnsQuery(host, qtype) ?: return null
        var conn: HttpsURLConnection? = null
        return try {
            conn = (URL(dohProvider.directIpDohUrl).openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = DOH_TIMEOUT_MS
                readTimeout = DOH_TIMEOUT_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/dns-message")
                setRequestProperty("Accept", "application/dns-message")
            }
            conn.outputStream.use { it.write(query) }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.use { it.readBytes() }
            val parsed = SniPacketCodec.parseDnsResponse(body)
            if (parsed.rcode < 0) null else parsed
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }
    }

    private fun sendSocksReply(out: OutputStream, status: Int) {
        out.write(byteArrayOf(0x05, status.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
        out.flush()
    }

    private fun readUnsignedByte(input: InputStream): Int {
        val b = input.read()
        if (b < 0) throw EOFException()
        return b
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(out, off, count - off)
            if (n < 0) throw EOFException()
            off += n
        }
        return out
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        val sb = StringBuilder(byteCount * 2)
        for (b in bytes) {
            sb.append(HEX[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val DOH_TIMEOUT_MS = 4_000
        private const val IDLE_TIMEOUT_MS = 300_000
        private const val MAX_ACTIVE_SOCKETS = 200
        private val HEX = "0123456789abcdef".toCharArray()
    }
}
