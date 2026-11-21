package com.bbacore.platform.api.error

/** Codes used in `fieldErrors[].code`. Registry: ERROR_CODES.md, "Field error codes". */
enum class FieldErrorCode {
    REQUIRED,
    INVALID_FORMAT,
    TOO_SHORT,
    TOO_LONG,
    OUT_OF_RANGE,
    NOT_ALLOWED_VALUE,
    NOT_UNIQUE,
    REFERENCE_NOT_FOUND,
    REFERENCE_INACTIVE,
    REFERENCE_NOT_ALLOWED,
    UNKNOWN_FIELD,
}
