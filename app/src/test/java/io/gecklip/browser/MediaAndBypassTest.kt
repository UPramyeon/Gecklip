package io.gecklip.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

class MediaAndBypassTest {

    @Test
    fun detectedMediaClassifiesHlsByFlagMimeOrUrl() {
        val byFlag = DetectedMedia("https://cdn.example.com/stream", "application/octet-stream", -1L, true, "https://example.com/")
        val byMime = DetectedMedia("https://cdn.example.com/stream", "application/vnd.apple.mpegurl; charset=utf-8", -1L, false, "https://example.com/")
        val byUrl = DetectedMedia("https://cdn.example.com/master.m3u8?t=1", "text/plain", -1L, false, "https://example.com/")
        val directMp4 = DetectedMedia("https://cdn.example.com/video.mp4", "video/mp4", 102400L, false, "https://example.com/")

        assertTrue(byFlag.isHlsStream)
        assertTrue(byMime.isHlsStream)
        assertTrue(byUrl.isHlsStream)
        assertFalse(directMp4.isHlsStream)
    }

    @Test
    fun headerIgnoreCaseFindsMatchingHeader() {
        val headers = mapOf("Content-Type" to "image/webp", "Content-Length" to "1234")
        assertEquals("image/webp", headerIgnoreCase(headers, "content-type"))
        assertEquals("1234", headerIgnoreCase(headers, "CONTENT-LENGTH"))
        assertNull(headerIgnoreCase(headers, "x-missing"))
    }

    @Test
    fun bypassEnumsFallbackSafely() {
        assertEquals(HttpsBypassMode.OFF, HttpsBypassMode.fromKey("unknown"))
        assertEquals(HttpsBypassMode.SNI, HttpsBypassMode.fromKey("sni"))
        assertEquals(DohProvider.CLOUDFLARE, DohProvider.fromKey(null))
        assertEquals(DohProvider.QUAD9, DohProvider.fromKey("quad9"))
        assertTrue(DohProvider.bypassHosts.contains("1.1.1.1"))
    }

    @Test
    fun localSniProxyRejectsBadCredentialsAndStopsCleanly() {
        val proxy = LocalSniProxy()
        val port = proxy.start()
        assertTrue(port > 0)
        assertTrue(proxy.isRunning)
        try {
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                val out = s.getOutputStream()
                val input = s.getInputStream()

                // SOCKS5 greeting offering user/pass auth (0x02)
                out.write(byteArrayOf(0x05, 0x01, 0x02))
                out.flush()
                val greet = ByteArray(2)
                assertEquals(2, input.read(greet))
                assertArrayEquals(byteArrayOf(0x05, 0x02), greet)

                // Wrong credentials must fail with status 0x01
                val badUser = "wrong".toByteArray()
                val badPass = "creds".toByteArray()
                out.write(byteArrayOf(0x01, badUser.size.toByte()) + badUser + byteArrayOf(badPass.size.toByte()) + badPass)
                out.flush()
                val authReply = ByteArray(2)
                assertEquals(2, input.read(authReply))
                assertArrayEquals(byteArrayOf(0x01, 0x01), authReply)
            }
        } finally {
            proxy.stop()
        }
        assertFalse(proxy.isRunning)
    }

    @Test
    fun localSniProxyBlocksLoopbackSsrfAfterValidAuth() {
        val proxy = LocalSniProxy()
        val port = proxy.start()
        try {
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                val out = s.getOutputStream()
                val input = s.getInputStream()

                out.write(byteArrayOf(0x05, 0x01, 0x02))
                out.flush()
                val greet = ByteArray(2)
                assertEquals(2, input.read(greet))
                assertArrayEquals(byteArrayOf(0x05, 0x02), greet)

                val user = proxy.username.toByteArray()
                val pass = proxy.password.toByteArray()
                out.write(byteArrayOf(0x01, user.size.toByte()) + user + byteArrayOf(pass.size.toByte()) + pass)
                out.flush()
                val authReply = ByteArray(2)
                assertEquals(2, input.read(authReply))
                assertArrayEquals(byteArrayOf(0x01, 0x00), authReply)

                // CONNECT 127.0.0.1:443 must be blocked by SSRF ruleset (0x02)
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01, 127, 0, 0, 1, 0x01, 0xBB.toByte()))
                out.flush()
                val connectReply = ByteArray(10)
                assertEquals(10, input.read(connectReply))
                assertEquals(0x02.toByte(), connectReply[1])
            }
        } finally {
            proxy.stop()
        }
    }
}
