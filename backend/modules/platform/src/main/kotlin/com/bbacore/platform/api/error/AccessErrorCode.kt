package com.bbacore.platform.api.error

import com.bbacore.kernel.ErrorCode

/**
 * The two answers of the checks every authenticated request runs (UseCase-AUTH.md, "Every authenticated
 * request"). They carry the AUTH prefix but live here, because `platform` raises them for every module.
 */
enum class AccessErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    AUTH_FORBIDDEN(403),
    AUTH_UNAUTHENTICATED(401),
    ;

    override val code: String get() = name
}
