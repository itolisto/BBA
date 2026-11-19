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
}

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
