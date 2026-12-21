package com.bbacore.payroll.prl.hr

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * BR-PRL-073: reads a stored suspension proof back through its presigned `GET` link into a file of the server's own, so that the object
 * the movement keeps is a copy no client holds a link for (the client's presigned `PUT` stays valid until its upload expires, ADR-0019,
 * and could overwrite the upload after the store checked it). The bytes are streamed, never held; the answer is false when the object is
 * larger than the limit given. A store that does not answer, or answers anything but `200`, is `SERVICE_UNAVAILABLE` with `Retry-After`.
 * The same shape as the association's pagaré copy (T-ASOC S4, `PromissoryHasher`): modules do not share it.
 */
@Component
internal class SuspensionProofHasher(
    /** The whole read's wall-clock limit: the connection, the headers and every chunk of the body. */
    @Value("\${bba.payroll.proof-read-limit:PT30S}") private val limit: Duration,
) {
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    /** Writes the object at [url] to [target]; false when it is over [maxBytes] (the file is then not to be used). */
    fun copy(
        url: String,
        maxBytes: Long,
        target: Path,
    ): Boolean {
        val deadline = System.nanoTime() + limit.toNanos()
        var watchdog: ScheduledFuture<*>? = null
        try {
            val response =
                http
                    .sendAsync(
                        HttpRequest
                            .newBuilder(URI.create(url))
                            .timeout(limit)
                            .GET()
                            .build(),
                        HttpResponse.BodyHandlers.ofInputStream(),
                    ).get(limit.toNanos(), TimeUnit.NANOSECONDS)
            response.body().use { stream ->
                watchdog =
                    WATCHDOGS.schedule(
                        { runCatching { stream.close() } },
                        (deadline - System.nanoTime()).coerceAtLeast(0),
                        TimeUnit.NANOSECONDS,
                    )
                if (response.statusCode() != 200) throw unavailable()
                Files.newOutputStream(target).use { sink ->
                    val buffer = ByteArray(BUFFER)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        if (System.nanoTime() - deadline > 0) throw unavailable()
                        total += read
                        if (total > maxBytes) return false
                        sink.write(buffer, 0, read)
                    }
                }
            }
        } catch (_: IOException) {
            throw unavailable()
        } catch (_: TimeoutException) {
            throw unavailable()
        } catch (_: ExecutionException) {
            throw unavailable()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw unavailable()
        } finally {
            watchdog?.cancel(false)
        }
        return true
    }

    private fun unavailable() = ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))

    private companion object {
        const val BUFFER = 8192
        val WATCHDOGS: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "suspension-proof-read-watchdog").apply { isDaemon = true } }
    }
}
