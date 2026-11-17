package com.bbacore.kernel

/**
 * A code the API can return in the error envelope (API_CONVENTIONS.md, section 11).
 *
 * Each module declares its own enum that implements this interface; the generic codes live in `platform`.
 * The registry test in `app` compares every implementation with ERROR_CODES.md.
 */
interface ErrorCode {
    /** Stable `UPPER_SNAKE_CASE` code, never reused or renamed once released. */
    val code: String

    /** HTTP status the code is returned with. */
    val httpStatus: Int
}
