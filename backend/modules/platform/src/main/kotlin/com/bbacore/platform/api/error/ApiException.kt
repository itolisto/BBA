package com.bbacore.platform.api.error

import com.bbacore.kernel.ErrorCode

/**
 * The one way a use case refuses a request: a code from ERROR_CODES.md, machine values in [params], and the
 * fields at fault in [fieldErrors]. Never text for a person (CLAUDE.md, "Errors are codes, not text").
 *
 * It is a RuntimeException, so throwing it inside a transaction rolls the transaction back. A flow that must
 * keep what it wrote (an audited failure) commits first and throws afterwards.
 */
class ApiException(
    val errorCode: ErrorCode,
    val params: Map<String, Any?> = emptyMap(),
    val fieldErrors: List<FieldError> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
) : RuntimeException(errorCode.code)

/** One entry of `fieldErrors` (API_CONVENTIONS.md, section 11). [field] is a path such as `lines[2].accountId`. */
data class FieldError(
    val field: String,
    val code: String,
    val params: Map<String, Any?> = emptyMap(),
) {
    constructor(field: String, code: FieldErrorCode, params: Map<String, Any?> = emptyMap()) : this(field, code.name, params)
}
