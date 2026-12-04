package com.bbacore.platform.api.error

import com.bbacore.kernel.ErrorCode

/** Codes any endpoint can return. Registry: ERROR_CODES.md, "Generic (`platform`)". */
enum class GenericErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    CSRF_TOKEN_INVALID(403),
    CURSOR_INVALID(400),
    FILE_NOT_UPLOADED(422),
    FILE_TOO_LARGE(422),
    FILE_TYPE_NOT_ALLOWED(422),
    FILE_UPLOAD_NOT_FOUND(422),
    IDEMPOTENCY_IN_PROGRESS(409),
    IDEMPOTENCY_KEY_REUSED(422),
    INTERNAL_ERROR(500),
    MALFORMED_REQUEST(400),
    METHOD_NOT_ALLOWED(405),
    PAGE_SIZE_INVALID(400),
    PAYLOAD_TOO_LARGE(413),
    QUERY_PARAM_INVALID(400),
    RATE_LIMITED(429),
    RESOURCE_NOT_FOUND(404),
    SERVICE_UNAVAILABLE(503),
    SORT_FIELD_INVALID(400),
    UNSUPPORTED_MEDIA_TYPE(415),
    VALIDATION_FAILED(400),
    VERSION_CONFLICT(412),
    VERSION_REQUIRED(428),
    ;

    override val code: String get() = name
}
