package com.bbacore.association.aso

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Component
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration

/**
 * BR-ASO-019, BR-ASO-020: the SHA-256 of a stored signed pagaré, computed here because the platform keeps no content hash (the
 * coordinator's ruling of 2026-12-19). The bytes are read through the file's presigned `GET` link and streamed into the digest, never
 * held; the answer is the lowercase hexadecimal text, or null when the object is larger than [maxBytes] (so it can never equal a hash
 * stored at the filing). A store that does not answer, or answers anything but `200`, is `SERVICE_UNAVAILABLE` with `Retry-After`.
 */
@Component
internal class PromissoryHasher {
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    fun hash(
        url: String,
        maxBytes: Long,
    ): String? = read(url, maxBytes, null)

    /** The same read, written to [target] as it goes (the server's own copy of a client's upload); null when it is over [maxBytes]. */
    fun copy(
        url: String,
        maxBytes: Long,
        target: Path,
    ): String? = Files.newOutputStream(target).use { read(url, maxBytes, it) }

    private fun read(
        url: String,
        maxBytes: Long,
        sink: OutputStream?,
    ): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val response =
                http.send(
                    HttpRequest
                        .newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(30))
                        .GET()
                        .build(),
                    HttpResponse.BodyHandlers.ofInputStream(),
                )
            response.body().use { stream ->
                if (response.statusCode() != 200) throw unavailable()
                val buffer = ByteArray(BUFFER)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return null
                    digest.update(buffer, 0, read)
                    sink?.write(buffer, 0, read)
                }
            }
        } catch (_: IOException) {
            throw unavailable()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw unavailable()
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun unavailable() = ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))

    private companion object {
        const val BUFFER = 8192
    }
}
