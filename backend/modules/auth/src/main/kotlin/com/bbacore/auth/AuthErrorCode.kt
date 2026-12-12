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

    /** BR-AUTH-010: the requester's or the typed email's co-signature limit is in force. */
    AUTH_COSIGN_LOCKED(429),

    /** BR-AUTH-010: a co-signature refused, whatever the reason (never 401). */
    AUTH_COSIGN_REFUSED(422),

    /** BR-AUTH-010: the requester typed their own email. */
    AUTH_COSIGN_SELF(422),
    AUTH_INVALID_CREDENTIALS(401),

    /** BR-AUTH-009: no active, accepted user would hold `user.update` after the change. */
    AUTH_LAST_USER_ADMIN(422),

    /** BR-AUTH-007: an invitation or reset link that does not work, whatever the reason. */
    AUTH_LINK_INVALID(400),

    /** BR-AUTH-009: a user changing their own profile or active flag. */
    AUTH_OWN_USER_CHANGE(422),

    /** BR-AUTH-008: the current password typed outside sign-in is wrong. */
    AUTH_PASSWORD_INCORRECT(422),

    /** BR-AUTH-002: the new password is one of the last ones. */
    AUTH_PASSWORD_REUSED(422),

    /** BR-AUTH-012: a code the profile would hold lacks the code it needs (`code`, `needs`). */
    AUTH_PERMISSION_NEEDS(422),

    /** BR-AUTH-013: the editor grants a code they do not hold (`code`). */
    AUTH_PERMISSION_NOT_HELD(403),

    /** BR-AUTH-012: a code the backend does not declare (`code`). */
    AUTH_PERMISSION_UNKNOWN(422),

    /** BR-AUTH-012: the profile code is already used in the company. */
    AUTH_PROFILE_CODE_TAKEN(409),

    /** BR-AUTH-012: the profile is held by active users (`userCount`). */
    AUTH_PROFILE_IN_USE(409),

    /** BR-AUTH-012: an inactive profile is assigned to nobody. */
    AUTH_PROFILE_INACTIVE(422),

    /** BR-AUTH-012: a seeded profile never changes. */
    AUTH_PROFILE_SEEDED(409),
    AUTH_SESSION_EXPIRED(401),

    /** BR-AUTH-007: the invitation cannot be sent again, the user is not pending. */
    AUTH_USER_NOT_PENDING(409),
    ;

    override val code: String get() = name
}
