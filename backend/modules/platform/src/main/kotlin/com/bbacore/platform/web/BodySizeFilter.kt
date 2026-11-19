package com.bbacore.platform.web

import com.bbacore.platform.api.error.GenericErrorCode
import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.json.JsonMapper
import java.io.IOException

/** Raised by [BodySizeFilter] when a body without a declared length grows past the limit; answered `413 PAYLOAD_TOO_LARGE`. */
internal class BodyTooLargeException : IOException("request body over the limit")

/**
 * No JSON body over 1 MB (security review of 2026-11-18): the whole tree is parsed before any field limit is checked, so a huge
 * body from one signed-in user would fill the memory every tenant shares. A declared `Content-Length` over the limit is refused
 * before anything is read; a body sent without one is read through a counting stream that fails at the limit. The largest real
 * body, a 500-line journal entry, is about 150 KB. File uploads, when they exist, get their own limit (API_CONVENTIONS.md).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
internal class BodySizeFilter(
    private val json: JsonMapper,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        if (request.contentLengthLong > MAX_BYTES) {
            // The envelope of every other error, written here: the body is never read, so no controller is involved.
            val answer = errorResponse(GenericErrorCode.PAYLOAD_TOO_LARGE)
            response.status = answer.statusCode.value()
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            json.writeValue(response.outputStream, answer.body)
            return
        }
        chain.doFilter(LimitedRequest(request), response)
    }

    private class LimitedRequest(
        request: HttpServletRequest,
    ) : HttpServletRequestWrapper(request) {
        private val stream by lazy { LimitedStream(request.inputStream) }

        override fun getInputStream(): ServletInputStream = stream
    }

    private class LimitedStream(
        private val inner: ServletInputStream,
    ) : ServletInputStream() {
        private var read = 0L

        override fun read(): Int {
            val byte = inner.read()
            if (byte >= 0) count(1)
            return byte
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            val n = inner.read(buffer, offset, length)
            if (n > 0) count(n.toLong())
            return n
        }

        private fun count(n: Long) {
            read += n
            if (read > MAX_BYTES) throw BodyTooLargeException()
        }

        override fun isFinished(): Boolean = inner.isFinished

        override fun isReady(): Boolean = inner.isReady

        override fun setReadListener(listener: ReadListener) = inner.setReadListener(listener)
    }

    companion object {
        const val MAX_BYTES = 1_048_576L
    }
}
