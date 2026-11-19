package com.bbacore.platform.web

import com.bbacore.kernel.ErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.RequestMetadata
import com.bbacore.platform.api.security.PublicEndpoint
import io.swagger.v3.oas.annotations.Hidden
import jakarta.servlet.RequestDispatcher
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.boot.webmvc.error.ErrorController
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.dao.QueryTimeoutException
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.NoHandlerFoundException
import org.springframework.web.servlet.resource.NoResourceFoundException
import java.sql.SQLException

/** The error envelope (API_CONVENTIONS.md, section 11). There is no `message` field, on purpose. */
internal data class ApiErrorBody(
    val code: String,
    val params: Map<String, Any?>,
    val fieldErrors: List<FieldError>,
    val traceId: String,
)

internal fun errorResponse(
    code: ErrorCode,
    params: Map<String, Any?> = emptyMap(),
    fieldErrors: List<FieldError> = emptyList(),
    headers: Map<String, String> = emptyMap(),
): ResponseEntity<ApiErrorBody> {
    val traceId = RequestMetadata.currentOrNull()?.traceId ?: ""
    return ResponseEntity
        .status(code.httpStatus)
        .contentType(MediaType.APPLICATION_JSON)
        .headers { http -> headers.forEach { (name, value) -> http.set(name, value) } }
        .body(ApiErrorBody(code.code, params, fieldErrors, traceId))
}

/**
 * The one place where a failure becomes a response, so no framework text reaches the client
 * (CLAUDE.md, "Errors are codes, not text"). Anything not listed is a `500 INTERNAL_ERROR` that carries only
 * the trace id; the cause goes to the log.
 */
@RestControllerAdvice
internal class ApiExceptionHandler {
    private val log = LoggerFactory.getLogger(ApiExceptionHandler::class.java)

    @ExceptionHandler(ApiException::class)
    fun api(failure: ApiException) = errorResponse(failure.errorCode, failure.params, failure.fieldErrors, failure.headers)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadableBody(failure: HttpMessageNotReadableException) =
        if (generateSequence<Throwable>(failure) { it.cause }.any { it is BodyTooLargeException }) {
            errorResponse(GenericErrorCode.PAYLOAD_TOO_LARGE)
        } else {
            errorResponse(GenericErrorCode.MALFORMED_REQUEST)
        }

    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun method(failure: HttpRequestMethodNotSupportedException) =
        errorResponse(
            GenericErrorCode.METHOD_NOT_ALLOWED,
            mapOf("allowed" to (failure.supportedMethods?.sorted() ?: emptyList())),
            headers = failure.supportedMethods?.let { mapOf(HttpHeaders.ALLOW to it.sorted().joinToString(", ")) } ?: emptyMap(),
        )

    @ExceptionHandler(HttpMediaTypeNotSupportedException::class)
    fun mediaType(failure: HttpMediaTypeNotSupportedException) =
        errorResponse(
            GenericErrorCode.UNSUPPORTED_MEDIA_TYPE,
            mapOf("allowed" to failure.supportedMediaTypes.map { it.toString() }.sorted()),
        )

    @ExceptionHandler(NoResourceFoundException::class, NoHandlerFoundException::class)
    fun noSuchPath() = errorResponse(GenericErrorCode.RESOURCE_NOT_FOUND)

    /**
     * A path value of the wrong type (an id that is not a UUID) names a resource that does not exist: `404`,
     * the same answer as an unknown id. A query value of the wrong type is `QUERY_PARAM_INVALID`.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun wrongType(failure: MethodArgumentTypeMismatchException) =
        if (failure.parameter.hasParameterAnnotation(PathVariable::class.java)) {
            errorResponse(GenericErrorCode.RESOURCE_NOT_FOUND)
        } else {
            errorResponse(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to failure.name))
        }

    @ExceptionHandler(MissingServletRequestParameterException::class)
    fun missingParameter(failure: MissingServletRequestParameterException) =
        errorResponse(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to failure.parameterName))

    @ExceptionHandler(Throwable::class)
    fun unexpected(failure: Throwable): ResponseEntity<ApiErrorBody> {
        if (givesUpWaiting(failure)) return busy(failure)
        log.error("Unexpected failure", failure)
        return errorResponse(GenericErrorCode.INTERNAL_ERROR)
    }

    /**
     * A lock the request waited for too long (the role's `lock_timeout`), a deadlock, a serialization failure or a statement
     * that ran out of time: the work was rolled back whole, so the caller may simply try again. Spring translates some of
     * these and leaves others as an uncategorized SQL exception, so the SQLSTATE of the root cause decides.
     */
    private fun busy(failure: Throwable): ResponseEntity<ApiErrorBody> {
        log.warn("Request gave up waiting: {}", failure.javaClass.simpleName)
        // A lock wait passes quickly, so an immediate retry is invited. A statement that ran out of time would only run out of
        // time again: no Retry-After, the client narrows the request instead (security review of 2026-11-18).
        val ranOutOfTime =
            generateSequence(failure) { it.cause }.any {
                it is QueryTimeoutException ||
                    (it is SQLException && it.sqlState == QUERY_CANCELED)
            }
        return errorResponse(
            GenericErrorCode.SERVICE_UNAVAILABLE,
            headers = if (ranOutOfTime) emptyMap() else mapOf(HttpHeaders.RETRY_AFTER to "1"),
        )
    }

    private fun givesUpWaiting(failure: Throwable): Boolean =
        generateSequence(failure) { it.cause }.any {
            it is PessimisticLockingFailureException ||
                it is QueryTimeoutException ||
                (it is SQLException && it.sqlState in WAITING_SQLSTATES)
        }

    private companion object {
        /** lock_not_available, deadlock_detected, serialization_failure, query_canceled. */
        val WAITING_SQLSTATES = setOf("55P03", "40P01", "40001", "57014")
        const val QUERY_CANCELED = "57014"
    }
}

/**
 * Replaces Spring Boot's error page, whose body has English text. It serves failures that never reach a
 * controller (a request the servlet container refuses, a filter that throws).
 */
@RestController
@Hidden
internal class ApiErrorController : ErrorController {
    @PublicEndpoint
    @RequestMapping("\${server.error.path:/error}")
    fun error(request: HttpServletRequest): ResponseEntity<ApiErrorBody> {
        val status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) as? Int
        val code =
            when (status) {
                null, 404 -> GenericErrorCode.RESOURCE_NOT_FOUND
                400 -> GenericErrorCode.MALFORMED_REQUEST
                405 -> GenericErrorCode.METHOD_NOT_ALLOWED
                413 -> GenericErrorCode.PAYLOAD_TOO_LARGE
                415 -> GenericErrorCode.UNSUPPORTED_MEDIA_TYPE
                503 -> GenericErrorCode.SERVICE_UNAVAILABLE
                else -> GenericErrorCode.INTERNAL_ERROR
            }
        return errorResponse(code)
    }
}
