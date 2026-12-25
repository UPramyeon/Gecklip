package io.gecklip.browser;

import java.io.ByteArrayOutputStream;
import java.net.IDN;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure byte-level helpers for TLS ClientHello SNI record splitting, RFC 8484 DNS wireformat
 * encoding/decoding, and SSRF-safe public IP validation. Kept pure Java for CI checks.
 */
public final class SniPacketCodec {
    private SniPacketCodec() {}

    public static final int DNS_TYPE_A = 1;
    public static final int DNS_TYPE_AAAA = 28;

    public static final class DnsAnswer {
        public final List<byte[]> addresses;
        public final int minTtlSeconds;
        /** DNS RCODE (0 = NOERROR, 3 = NXDOMAIN), or -1 if the response was malformed/truncated. */
        public final int rcode;

        public DnsAnswer(List<byte[]> addresses, int minTtlSeconds, int rcode) {
            this.addresses = addresses;
            this.minTtlSeconds = minTtlSeconds;
            this.rcode = rcode;
        }
    }

    /**
     * Checks whether the first 5 bytes look like a TLS Handshake record header.
     * Returns the record payload length (1..16384), or -1 if not a valid TLS Handshake header.
     */
    public static int tlsHandshakeRecordLength(byte[] header, int len) {
        if (header == null || len < 5) return -1;
        if ((header[0] & 0xFF) != 0x16) return -1;
        if ((header[1] & 0xFF) != 0x03) return -1;
        int minor = header[2] & 0xFF;
        if (minor > 0x04) return -1;
        int recordLen = ((header[3] & 0xFF) << 8) | (header[4] & 0xFF);
        if (recordLen < 1 || recordLen > 16384) return -1;
        return recordLen;
    }

    /**
     * Finds the byte offset range [start, end) of the SNI host_name inside a TLS ClientHello
     * record payload (starting at handshake byte 0 = 0x01), or null if absent/malformed.
     */
    public static int[] findSniHostRange(byte[] payload, int offset, int length) {
        if (payload == null || offset < 0 || length < 42 || offset + length > payload.length) {
            return null;
        }
        int end = offset + length;
        int p = offset;
        if ((payload[p] & 0xFF) != 0x01) return null; // ClientHello handshake type
        int hsLen = ((payload[p + 1] & 0xFF) << 16)
                | ((payload[p + 2] & 0xFF) << 8)
                | (payload[p + 3] & 0xFF);
        p += 4;
        if (hsLen <= 0 || p + hsLen > end) return null;
        int hsEnd = p + hsLen;

        // legacy_version (2) + random (32)
        p += 34;
        if (p + 1 > hsEnd) return null;

        // session_id
        int sessionIdLen = payload[p] & 0xFF;
        p += 1 + sessionIdLen;
        if (p + 2 > hsEnd) return null;

        // cipher_suites
        int cipherSuitesLen = ((payload[p] & 0xFF) << 8) | (payload[p + 1] & 0xFF);
        p += 2 + cipherSuitesLen;
        if (p + 1 > hsEnd) return null;

        // compression_methods
        int compLen = payload[p] & 0xFF;
        p += 1 + compLen;
        if (p + 2 > hsEnd) return null;

        // extensions
        int extTotalLen = ((payload[p] & 0xFF) << 8) | (payload[p + 1] & 0xFF);
        p += 2;
        if (p + extTotalLen > hsEnd) return null;
        int extEnd = p + extTotalLen;

        while (p + 4 <= extEnd) {
            int extType = ((payload[p] & 0xFF) << 8) | (payload[p + 1] & 0xFF);
            int extLen = ((payload[p + 2] & 0xFF) << 8) | (payload[p + 3] & 0xFF);
            p += 4;
            if (p + extLen > extEnd) return null;
            if (extType == 0x0000 && extLen >= 5) { // server_name extension
                int listLen = ((payload[p] & 0xFF) << 8) | (payload[p + 1] & 0xFF);
                int q = p + 2;
                int listEnd = Math.min(p + extLen, q + listLen);
                while (q + 3 <= listEnd) {
                    int nameType = payload[q] & 0xFF;
                    int nameLen = ((payload[q + 1] & 0xFF) << 8) | (payload[q + 2] & 0xFF);
                    q += 3;
                    if (q + nameLen > listEnd) break;
                    if (nameType == 0x00 && nameLen > 0) {
                        return new int[]{q - offset, (q + nameLen) - offset};
                    }
                    q += nameLen;
                }
            }
            p += extLen;
        }
        return null;
    }

    /**
     * Splits a single complete TLS ClientHello record (5-byte header + payload) into 2 or 3
     * RFC-compliant TLS Handshake records cut across the SNI hostname so middlebox SNI DPI
     * cannot match the domain even if TCP segments are coalesced.
     * Returns null if the input is not a splittable ClientHello record.
     */
    public static List<byte[]> splitClientHelloRecord(byte[] record, int length) {
        int payloadLen = tlsHandshakeRecordLength(record, length);
        if (payloadLen < 42 || length < 5 + payloadLen) return null;
        if ((record[5] & 0xFF) != 0x01) return null; // Not ClientHello

        byte verMajor = record[1];
        byte verMinor = record[2];
        int[] sniRange = findSniHostRange(record, 5, payloadLen);

        int[] cutPoints;
        if (sniRange != null && (sniRange[1] - sniRange[0]) >= 4) {
            int hostStart = sniRange[0];
            int hostLen = sniRange[1] - sniRange[0];
            int cut1 = hostStart + Math.max(1, hostLen / 3);
            int cut2 = hostStart + Math.max(cut1 - hostStart + 1, (hostLen * 2) / 3);
            if (cut2 < payloadLen) {
                cutPoints = new int[]{cut1, cut2};
            } else {
                cutPoints = new int[]{cut1};
            }
        } else if (sniRange != null && (sniRange[1] - sniRange[0]) >= 2) {
            cutPoints = new int[]{sniRange[0] + 1};
        } else {
            int cut1 = Math.min(24, payloadLen / 2);
            if (cut1 < 1 || cut1 >= payloadLen) return null;
            cutPoints = new int[]{cut1};
        }

        List<byte[]> frames = new ArrayList<>(cutPoints.length + 1);
        int prev = 0;
        for (int cut : cutPoints) {
            if (cut > prev && cut < payloadLen) {
                frames.add(wrapTlsRecord(verMajor, verMinor, record, 5 + prev, cut - prev));
                prev = cut;
            }
        }
        if (prev < payloadLen) {
            frames.add(wrapTlsRecord(verMajor, verMinor, record, 5 + prev, payloadLen - prev));
        }
        return frames.size() >= 2 ? frames : null;
    }

    private static byte[] wrapTlsRecord(byte verMajor, byte verMinor, byte[] src, int srcOff, int chunkLen) {
        byte[] out = new byte[5 + chunkLen];
        out[0] = 0x16;
        out[1] = verMajor;
        out[2] = verMinor;
        out[3] = (byte) ((chunkLen >>> 8) & 0xFF);
        out[4] = (byte) (chunkLen & 0xFF);
        System.arraycopy(src, srcOff, out, 5, chunkLen);
        return out;
    }

    /**
     * Builds a minimal RFC 1035 / RFC 8484 DNS query packet for a hostname and record type.
     */
    public static byte[] encodeDnsQuery(String host, int qtype) {
        if (host == null) return null;
        String clean = host.trim();
        while (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1);
        if (clean.isEmpty()) return null;
        String ascii;
        try {
            ascii = IDN.toASCII(clean, IDN.ALLOW_UNASSIGNED);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (ascii.isEmpty() || ascii.length() > 253) return null;

        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        // Header: ID=0, Flags=0x0100 (standard query, RD=1), QDCOUNT=1, AN=0, NS=0, AR=0
        out.write(0x00); out.write(0x00);
        out.write(0x01); out.write(0x00);
        out.write(0x00); out.write(0x01);
        out.write(0x00); out.write(0x00);
        out.write(0x00); out.write(0x00);
        out.write(0x00); out.write(0x00);

        String[] labels = ascii.split("\\.");
        for (String label : labels) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            if (bytes.length == 0 || bytes.length > 63) return null;
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0x00); // Root label
        out.write((qtype >>> 8) & 0xFF);
        out.write(qtype & 0xFF);
        out.write(0x00);
        out.write(0x01); // QCLASS = IN
        return out.toByteArray();
    }

    /**
     * Parses A (4-byte) and AAAA (16-byte) IP addresses, minimum TTL, and RCODE from an RFC 1035 DNS reply.
     */
    public static DnsAnswer parseDnsResponse(byte[] resp) {
        if (resp == null || resp.length < 12) return new DnsAnswer(new ArrayList<>(), 60, -1);
        int flags = ((resp[2] & 0xFF) << 8) | (resp[3] & 0xFF);
        int rcode = flags & 0x0F;
        if (rcode != 0) return new DnsAnswer(new ArrayList<>(), 30, rcode);

        int qdCount = ((resp[4] & 0xFF) << 8) | (resp[5] & 0xFF);
        int anCount = ((resp[6] & 0xFF) << 8) | (resp[7] & 0xFF);
        int pos = 12;

        for (int i = 0; i < qdCount; i++) {
            pos = skipDnsName(resp, pos);
            if (pos < 0 || pos + 4 > resp.length) return new DnsAnswer(new ArrayList<>(), 60, -1);
            pos += 4; // QTYPE + QCLASS
        }

        List<byte[]> results = new ArrayList<>();
        int minTtl = Integer.MAX_VALUE;
        for (int i = 0; i < anCount; i++) {
            pos = skipDnsName(resp, pos);
            if (pos < 0 || pos + 10 > resp.length) return new DnsAnswer(new ArrayList<>(), 60, -1);
            int type = ((resp[pos] & 0xFF) << 8) | (resp[pos + 1] & 0xFF);
            int clazz = ((resp[pos + 2] & 0xFF) << 8) | (resp[pos + 3] & 0xFF);
            int ttl = ((resp[pos + 4] & 0xFF) << 24)
                    | ((resp[pos + 5] & 0xFF) << 16)
                    | ((resp[pos + 6] & 0xFF) << 8)
                    | (resp[pos + 7] & 0xFF);
            int rdLen = ((resp[pos + 8] & 0xFF) << 8) | (resp[pos + 9] & 0xFF);
            pos += 10;
            if (pos + rdLen > resp.length) return new DnsAnswer(new ArrayList<>(), 60, -1);

            if (clazz == 1 && ((type == DNS_TYPE_A && rdLen == 4) || (type == DNS_TYPE_AAAA && rdLen == 16))) {
                byte[] addr = new byte[rdLen];
                System.arraycopy(resp, pos, addr, 0, rdLen);
                results.add(addr);
                if (ttl > 0 && ttl < minTtl) minTtl = ttl;
            }
            pos += rdLen;
        }
        if (minTtl == Integer.MAX_VALUE) minTtl = 60;
        return new DnsAnswer(results, Math.max(30, Math.min(minTtl, 600)), 0);
    }

    private static int skipDnsName(byte[] buf, int start) {
        int pos = start;
        int steps = 0;
        while (pos < buf.length && steps < 128) {
            int len = buf[pos] & 0xFF;
            if (len == 0) return pos + 1;
            if ((len & 0xC0) == 0xC0) {
                return (pos + 2 <= buf.length) ? pos + 2 : -1;
            }
            if ((len & 0xC0) != 0) return -1;
            pos += 1 + len;
            steps++;
        }
        return -1;
    }

    /**
     * Rejects loopback, link-local, private RFC1918/ULA, CGNAT, reserved, and multicast addresses
     * to prevent SSRF via the local SOCKS5 proxy.
     */
    public static boolean isPublicRoutableAddress(InetAddress addr) {
        if (addr == null || addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress() || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return false;
        }
        byte[] raw = addr.getAddress();
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            return b0 != 0 && !(b0 == 100 && b1 >= 64 && b1 <= 127) && b0 < 224;
        }
        return raw.length == 16 && (raw[0] & 0xFE) != 0xFC; // reject fc00::/7 ULA
    }
}
