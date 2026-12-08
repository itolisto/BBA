package com.bbacore.auth

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import java.time.Duration

/**
 * The numbers of the session and of the sign-in lock. They are decisions, not settings, so they are written
 * once here and not read from configuration.
 */
internal object AuthPolicy {
    /** ADR-0006: the access token lives 15 minutes. */
    val ACCESS_TOKEN_TTL: Duration = Duration.ofMinutes(15)

    /** ADR-0006: a session ends after 4 h without a renewal. */
    val IDLE_LIMIT: Duration = Duration.ofHours(4)

    /** ADR-0006: a session ends 8 h after sign-in, whatever the activity. */
    val ABSOLUTE_LIMIT: Duration = Duration.ofHours(8)

    /** BR-AUTH-003: the fifth consecutive failure locks. */
    const val LOCK_AFTER_FAILURES = 5

    /** BR-AUTH-003: failures older than this no longer add up. */
    val FAILURE_WINDOW: Duration = Duration.ofMinutes(15)

    /** BR-AUTH-003: the lock lasts 15 minutes. */
    val LOCK_DURATION: Duration = Duration.ofMinutes(15)

    /** User decision 2026-11-18: a session and its refresh tokens are deleted 90 days after the session ended. */
    val SESSION_RETENTION: Duration = Duration.ofDays(90)

    /** User decision 2026-11-18: a sign-in lock row is deleted 1 day after its last failure or lock. */
    val THROTTLE_RETENTION: Duration = Duration.ofDays(1)

    /** UC-AUTH-001, step 3. */
    const val EMAIL_MAX_LENGTH = 254
    const val PASSWORD_MAX_LENGTH = 128

    /** BR-AUTH-002: at least 10 characters, different from the last 5 (the current one included). */
    const val PASSWORD_MIN_LENGTH = 10
    const val PASSWORD_HISTORY = 5

    /** BR-AUTH-007: an invitation's link works 72 hours, a reset link 60 minutes. */
    val INVITATION_TTL: Duration = Duration.ofHours(72)
    val RESET_TTL: Duration = Duration.ofMinutes(60)

    /** BR-AUTH-008: a person is sent at most 3 reset links in 60 minutes. */
    const val RESETS_PER_PERSON_PER_HOUR = 3

    /** BR-AUTH-008: an address asks for at most 5 reset links in 15 minutes, then waits 15 minutes. */
    val RESET_REQUESTS = ThrottleLimit("password-reset", attempts = 5, window = Duration.ofMinutes(15), lock = Duration.ofMinutes(15))

    /** BR-AUTH-008: a password typed outside sign-in, 5 failures in 15 minutes per address, counted apart from sign-in. */
    val PASSWORD_CHECKS = ThrottleLimit("password-check", attempts = 5, window = Duration.ofMinutes(15), lock = Duration.ofMinutes(15))

    /** BR-AUTH-003, the sign-in lock, in the same shape. */
    val SIGN_IN = ThrottleLimit("sign-in", LOCK_AFTER_FAILURES, FAILURE_WINDOW, LOCK_DURATION)

    /**
     * BR-AUTH-010 (as revised 2026-12-07): 5 failed co-signatures by one requester (their person, in every company) in 15 minutes
     * stop that requester's requests for 15 minutes.
     */
    val COSIGN_REQUESTER = ThrottleLimit("cosign-requester", attempts = 5, window = Duration.ofMinutes(15), lock = Duration.ofMinutes(15))

    /**
     * BR-AUTH-010 (as revised 2026-12-07): 3 failed co-signatures by one requester naming one email in 15 minutes stop that
     * requester's requests naming it for 15 minutes; other requesters are not affected.
     */
    val COSIGN_PAIR = ThrottleLimit("cosign-pair", attempts = 3, window = Duration.ofMinutes(15), lock = Duration.ofMinutes(15))

    /**
     * BR-AUTH-010 (as revised 2026-12-07): 10 failed co-signatures naming one email in an hour, by any requesters of one company,
     * raise one WARNING event in that company. Nothing is stopped by it: its "lock" only keeps the alert from repeating for an hour.
     */
    val COSIGN_ALERT = ThrottleLimit("cosign-alert", attempts = 10, window = Duration.ofHours(1), lock = Duration.ofHours(1))

    /** BR-AUTH-011: a co-signature's proof works for 5 minutes. */
    val COSIGN_LIFETIME: Duration = Duration.ofMinutes(5)

    /** UC-AUTH-015: the reason a supervisor gives. */
    const val COSIGN_REASON_MIN_LENGTH = 5
    const val COSIGN_REASON_MAX_LENGTH = 200

    /** Text fields of a user (UC-AUTH-007). */
    const val NAME_MAX_LENGTH = 200

    /** A link's token is 43 characters of base64url; anything longer is not one. */
    const val TOKEN_MAX_LENGTH = 64

    /** Links are kept 30 days after they expire, then purged nightly. */
    val LINK_RETENTION: Duration = Duration.ofDays(30)
}

/**
 * A count per network address kept in `auth_sign_in_throttle` (the table of BR-AUTH-003). [purpose] keeps each count apart:
 * the key is a hash of the purpose and the address, so failing a password check never touches the sign-in lock (BR-AUTH-008).
 */
internal data class ThrottleLimit(
    val purpose: String,
    val attempts: Int,
    val window: Duration,
    val lock: Duration,
)

/** `bba.auth.*`: what differs between deployments, which is the signing key and the cost of a password hash. */
@ConfigurationProperties("bba.auth")
internal data class AuthProperties(
    val jwt: Jwt = Jwt(),
    val argon2: Argon2 = Argon2(),
) {
    data class Jwt(
        /** RSA private key, PKCS#8 PEM. The tokens are signed with it and verified with its public half (ADR-0006). */
        val privateKey: String? = null,
        /**
         * Makes a key at start-up when none is configured. For development and tests only: every restart
         * ends every session, and two instances would not accept each other's tokens.
         */
        val ephemeralKey: Boolean = false,
    )

    /** Argon2id cost. The defaults are OWASP's minimum (19 MiB, 2 passes, 1 lane); tests lower them. */
    data class Argon2(
        val memoryKib: Int = 19456,
        val iterations: Int = 2,
        val parallelism: Int = 1,
    )
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties::class)
internal class AuthConfiguration
