package com.bbacore.association.aso

import com.bbacore.platform.api.error.ApiException
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration

/** The pagaré's SHA-256 through a link (BR-ASO-019, BR-ASO-020), against a local server standing in for the store; invented bytes. */
class PromissoryHasherTest {
    private val hasher = PromissoryHasher(Duration.ofSeconds(30))

    private fun serve(
        status: Int,
        bytes: ByteArray,
        test: (String) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/file") { exchange ->
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            test("http://127.0.0.1:${server.address.port}/file")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the lowercase hexadecimal SHA-256 of the bytes served`() {
        val bytes = "%PDF-1.4 documento de prueba".toByteArray().let { it + ByteArray(30_000) { i -> (i % 251).toByte() } }
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        serve(200, bytes) { assertEquals(expected, hasher.hash(it, 8_000_000)) }
    }

    @Test
    fun `the copy written is the bytes hashed`() {
        val bytes = "%PDF-1.4 otro documento de prueba".toByteArray() + ByteArray(20_000) { i -> (i % 199).toByte() }
        val target = Files.createTempFile("hasher-test-", ".bin")
        try {
            serve(200, bytes) {
                val hash = hasher.copy(it, 8_000_000, target)
                assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { b -> "%02x".format(b) }, hash)
                assertArrayEquals(bytes, Files.readAllBytes(target))
            }
        } finally {
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun `an object larger than the policy has no hash`() {
        serve(200, ByteArray(101)) { assertNull(hasher.hash(it, 100)) }
        serve(200, ByteArray(100)) { assertEquals(64, hasher.hash(it, 100)!!.length) }
    }

    @Test
    fun `a store that answers anything but 200 or does not answer is unavailable`() {
        serve(404, ByteArray(0)) {
            val refused = assertThrows(ApiException::class.java) { hasher.hash(it, 100) }
            assertEquals("SERVICE_UNAVAILABLE", refused.errorCode.code)
            assertEquals("5", refused.headers["Retry-After"])
        }
        val gone = assertThrows(ApiException::class.java) { hasher.hash("http://127.0.0.1:1/file", 100) }
        assertEquals("SERVICE_UNAVAILABLE", gone.errorCode.code)
    }

    @Test
    fun `a body that trickles or stalls is cut at the deadline`() {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/trickle") { exchange ->
            exchange.sendResponseHeaders(200, 100_000)
            exchange.responseBody.use { out ->
                runCatching {
                    repeat(100_000) {
                        out.write(1)
                        out.flush()
                        Thread.sleep(50)
                    }
                }
            }
        }
        server.createContext("/stall") { exchange ->
            exchange.sendResponseHeaders(200, 100_000)
            runCatching { Thread.sleep(5_000) }
            exchange.close()
        }
        server.start()
        try {
            val quick = PromissoryHasher(Duration.ofMillis(600))
            for (path in listOf("trickle", "stall")) {
                val began = System.nanoTime()
                val refused =
                    assertThrows(ApiException::class.java) { quick.hash("http://127.0.0.1:${server.address.port}/$path", 8_000_000) }
                assertEquals("SERVICE_UNAVAILABLE", refused.errorCode.code)
                assertEquals("5", refused.headers["Retry-After"])
                assertTrue(Duration.ofNanos(System.nanoTime() - began) < Duration.ofSeconds(3), "$path was cut at the deadline")
            }
        } finally {
            server.stop(0)
        }
    }
}
