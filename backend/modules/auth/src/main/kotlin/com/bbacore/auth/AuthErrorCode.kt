package com.bbacore.auth

import com.bbacore.kernel.ErrorCode

/**
 * Registry: ERROR_CODES.md, "AUTH". The other two AUTH codes (`AUTH_UNAUTHENTICATED`, `AUTH_FORBIDDEN`) are
 * raised for every module by `platform` and live there (`AccessErrorCode`).
 */
internal enum class AuthErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    AUTH_ACCOUNT_LOCKED(429),
    AUTH_INVALID_CREDENTIALS(401),
    AUTH_SESSION_EXPIRED(401),
    ;

    override val code: String get() = name
}
