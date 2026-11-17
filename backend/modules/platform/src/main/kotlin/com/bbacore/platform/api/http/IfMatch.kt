package com.bbacore.platform.api.http

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode

/** Optimistic concurrency headers (API_CONVENTIONS.md, section 7): `ETag: "<version>"` out, `If-Match: "<version>"` in. */
object IfMatch {
    private val format = Regex("^\"(\\d{1,18})\"$")

    /** The version the client read. Missing is `428 VERSION_REQUIRED`; anything but a quoted number is a validation error. */
    fun parse(header: String?): Long {
        if (header.isNullOrBlank()) throw ApiException(GenericErrorCode.VERSION_REQUIRED)
        val match =
            format.matchEntire(header.trim())
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("If-Match", FieldErrorCode.INVALID_FORMAT)),
                )
        return match.groupValues[1].toLong()
    }

    fun etag(version: Long): String = "\"$version\""
}
