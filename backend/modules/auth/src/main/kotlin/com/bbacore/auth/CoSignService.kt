package com.bbacore.auth

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.auth.api.CoSignPurpose
import com.bbacore.auth.api.CoSignTerms
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** UC-AUTH-015's body once read (step 3). The password lives only here and in the one Argon2 check. */
internal class CoSignRequest(
    val purpose: CoSignPurpose,
    val subject: JsonBody,
    val reason: String,
    val email: String,
    val password: String,
) {
    override fun toString(): String = "CoSignRequest(purpose=${purpose.code})"
}

/** The requester's own user, for E3. */
private data class OwnUser(
    val email: String,
    val identityId: UUID,
)

/** The user of the session's company a typed email names (step 7). */
private data class CoSigner(
    val id: UUID,
    val name: String,
    val active: Boolean,
    val accepted: Boolean,
    val permitted: Boolean,
)

/**
 * UC-AUTH-015: a supervisor co-signs an operation on another user's screen (BR-AUTH-010, BR-AUTH-011, ADR-0006 as amended
 * 2026-12-07). Not one transaction: the limits' claims and the password's check run outside any, as sign-in's do; a failure's
 * audit commits in a transaction of its own before the refusal is thrown; a success inserts the proof and its event in one, and
 * gives the claims back after it commits.
 *
 * The password is handed to Argon2 only: it reaches no row, no audit event, no log and no idempotency record (the controller
 * never calls the idempotency store).
 */
@Service
internal class CoSignService(
    purposes: List<CoSignPurpose>,
    private val directory: IdentityDirectory,
    private val passwords: PasswordHasher,
    private val tenantTransaction: TenantTransaction,
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val mapper: JsonMapper,
    private val clock: Clock,
) {
    private val byCode: Map<String, CoSignPurpose> =
        purposes.groupBy { it.code }.mapValues { (code, found) ->
            check(found.size == 1) { "co-signature purpose $code is declared ${found.size} times" }
            check(PURPOSE_CODE.matches(code)) { "co-signature purpose $code is not UPPER_SNAKE_CASE" }
            found.single()
        }

    /** Step 3, first part: the body (E1). Nothing is counted. */
    fun read(node: JsonNode?): CoSignRequest {
        val body = JsonBody.of(node, "purpose", "subject", "reason", "email", "password")
        val code = body.string("purpose", required = true, maxLength = PURPOSE_MAX_LENGTH, singleLine = true)
        val purpose = code?.let(byCode::get)
        // With no known purpose there is nothing to read the subject against: `purpose` alone is named.
        val subject = purpose?.let { body.nested("subject", *it.subjectFields.toTypedArray()) }
        val reason =
            body.string(
                "reason",
                required = true,
                maxLength = AuthPolicy.COSIGN_REASON_MAX_LENGTH,
                trim = true,
                singleLine = true,
                minLength = AuthPolicy.COSIGN_REASON_MIN_LENGTH,
            )
        val email = body.string("email", required = true, maxLength = AuthPolicy.EMAIL_MAX_LENGTH, trim = true, singleLine = true)
        val password = body.string("password", required = true, maxLength = AuthPolicy.PASSWORD_MAX_LENGTH)
        body.validate()
        if (purpose == null) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("purpose", FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        return CoSignRequest(purpose, checkNotNull(subject), checkNotNull(reason), checkNotNull(email), checkNotNull(password))
    }

    /** Steps 3 to 9. */
    fun coSign(
        request: CoSignRequest,
        session: CurrentSession,
    ): CoSignatureResponse {
        val purpose = request.purpose
        if (purpose.requesterPermission !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to purpose.requesterPermission))
        }
        val terms = tenantTransaction.execute(session.tenantId) { purpose.terms(request.subject, session) }
        val email = normaliseEmail(request.email)
        // The person the email names, read before any claim (no password is involved yet). E3, uncounted: the requester's own
        // email, or any spelling of it that names the requester's own person.
        val identity = directory.findIdentity(email)
        val own = ownUser(session)
        if (email == own.email || identity?.id == own.identityId) throw ApiException(AuthErrorCode.AUTH_COSIGN_SELF)

        val now = clock.instant()
        // Both limits' keys name the requester's person, never the company nor the session's user: one person in several companies has
        // one budget (BR-AUTH-010 as revised 2026-12-07). The email counts on the person it names, so no spelling of their email
        // gets guesses of its own; an email nobody has counts as typed (BR-AUTH-004: both stop after the same 3).
        val counted = identity?.let { "person:${it.id}" } ?: "email:$email"
        val requesterKey = sha256("${AuthPolicy.COSIGN_REQUESTER.purpose}\n${own.identityId}")
        val pairKey = sha256("${AuthPolicy.COSIGN_PAIR.purpose}\n${own.identityId}\n$counted")
        val byRequester = directory.reserveAttempt(requesterKey, now, AuthPolicy.COSIGN_REQUESTER)
        if (!byRequester.granted) throw stopped(session, purpose, null, LockScope.REQUESTER, byRequester.lockedUntil ?: now, now)
        val byPair = directory.reserveAttempt(pairKey, now, AuthPolicy.COSIGN_PAIR)
        if (!byPair.granted) {
            directory.releaseAttempt(requesterKey, AuthPolicy.COSIGN_REQUESTER)
            throw stopped(session, purpose, identity, LockScope.PAIR, byPair.lockedUntil ?: now, now)
        }
        val giveBack = {
            directory.releaseAttempt(pairKey, AuthPolicy.COSIGN_PAIR)
            directory.releaseAttempt(requesterKey, AuthPolicy.COSIGN_REQUESTER)
        }

        val answer =
            try {
                // Step 6: exactly one Argon2 check, against the dummy hash for an unknown email (BR-AUTH-004).
                val hash = identity?.passwordHash
                val matches = passwords.matches(request.password, hash ?: passwords.dummyHash) && hash != null
                tenantTransaction.execute(session.tenantId) {
                    val cosigner = identity?.let { cosignerOf(it.id, terms.cosignerPermission) }
                    val failure =
                        when {
                            cosigner == null -> Failure.NOT_A_USER
                            !matches -> Failure.WRONG_PASSWORD
                            !cosigner.active || !cosigner.accepted -> Failure.INACTIVE
                            !cosigner.permitted -> Failure.NOT_PERMITTED
                            else -> null
                        }
                    if (failure != null) {
                        refused(session, purpose, cosigner?.id, failure)
                        alertIfCrossed(session, purpose, cosigner?.id, counted, now)
                        null
                    } else {
                        record(session, purpose, terms, checkNotNull(cosigner), request.reason)
                    }
                }
            } catch (failure: RuntimeException) {
                giveBack() // not the caller's fault
                throw failure
            }
        if (answer == null) throw ApiException(AuthErrorCode.AUTH_COSIGN_REFUSED) // E4: the failure stays counted
        giveBack()
        return answer
    }

    /** Step 8, inside the company's transaction. */
    private fun record(
        session: CurrentSession,
        purpose: CoSignPurpose,
        terms: CoSignTerms,
        cosigner: CoSigner,
        reason: String,
    ): CoSignatureResponse {
        val id = UUID.randomUUID() // version 4, from a secure source: the proof (BR-AUTH-011)
        val createdAt = clock.instant().truncatedTo(ChronoUnit.MICROS)
        val expiresAt = createdAt.plus(AuthPolicy.COSIGN_LIFETIME)
        val bound = mapper.writeValueAsString(terms.bound)
        jdbc
            .sql(
                """
                INSERT INTO co_signature (id, tenant_id, purpose, requester_id, cosigner_id, bound, reason, created_at, expires_at)
                VALUES (:id, :tenant, :purpose, :requester, :cosigner, CAST(:bound AS jsonb), :reason, :createdAt, :expiresAt)
                """.trimIndent(),
            ).param("id", id)
            .param("tenant", session.tenantId)
            .param("purpose", purpose.code)
            .param("requester", session.userId)
            .param("cosigner", cosigner.id)
            .param("bound", bound)
            .param("reason", reason)
            .param("createdAt", createdAt.toSqlTimestamp())
            .param("expiresAt", expiresAt.toSqlTimestamp())
            .update()
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                "auth.cosign",
                CO_SIGNATURE_ENTITY,
                id,
                after =
                    mapOf(
                        "purpose" to purpose.code,
                        "cosignerId" to cosigner.id,
                        "bound" to terms.bound,
                        "reason" to reason,
                        "expiresAt" to expiresAt.toString(),
                    ),
            ),
        )
        return CoSignatureResponse(id, purpose.code, expiresAt, CoSignerView(cosigner.id, cosigner.name), terms.bound)
    }

    /** E4's event, inside the company's transaction that then commits. */
    private fun refused(
        session: CurrentSession,
        purpose: CoSignPurpose,
        cosignerId: UUID?,
        failure: Failure,
    ) {
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                "auth.cosign_failed",
                UserService.USER_ENTITY,
                cosignerId,
                after = mapOf("purpose" to purpose.code, "reason" to failure.name),
                severity = AuditSeverity.WARNING,
            ),
        )
    }

    /**
     * A3 (BR-AUTH-010): one failure more naming the email at this company's tills, from any of its requesters; the one that reaches
     * 10 within the window writes `auth.cosign_alert` (WARNING) for this company's administrator. Keyed by the company and the
     * email (user decision 2026-12-07): each company counts only its own failures, unlike the two limits, which follow the
     * requester's person everywhere. Counted only on a checked failure and never given back, so a later success cannot bring the
     * count under the threshold and fire it twice; the limit's "lock" only keeps it quiet for the window. Nothing is ever stopped
     * by it.
     */
    private fun alertIfCrossed(
        session: CurrentSession,
        purpose: CoSignPurpose,
        cosignerId: UUID?,
        counted: String,
        now: Instant,
    ) {
        val limit = AuthPolicy.COSIGN_ALERT
        val claim = directory.reserveAttempt(sha256("${limit.purpose}\n${session.tenantId}\n$counted"), now, limit)
        if (!claim.granted || claim.attempts != limit.attempts) return
        audit.write(
            AuditEvent(
                AuditActor.User(session.userId),
                "auth.cosign_alert",
                UserService.USER_ENTITY,
                cosignerId,
                after = mapOf("purpose" to purpose.code, "failures" to limit.attempts, "windowMinutes" to limit.window.toMinutes()),
                severity = AuditSeverity.WARNING,
            ),
        )
    }

    /** E5: audited, then `429`. The co-signer is named only for the pair's stop, and only when this company has them. */
    private fun stopped(
        session: CurrentSession,
        purpose: CoSignPurpose,
        identity: Identity?,
        scope: LockScope,
        until: Instant,
        now: Instant,
    ): ApiException {
        tenantTransaction.execute(session.tenantId) {
            val cosignerId = identity?.let { userOf(it.id) }
            audit.write(
                AuditEvent(
                    AuditActor.User(session.userId),
                    "auth.cosign_failed",
                    UserService.USER_ENTITY,
                    cosignerId,
                    after = mapOf("purpose" to purpose.code, "reason" to "LOCKED", "scope" to scope.name),
                    severity = AuditSeverity.WARNING,
                ),
            )
        }
        val seconds =
            Duration
                .between(now, until)
                .plusMillis(MILLIS_TO_ROUND_UP)
                .seconds
                .coerceAtLeast(1)
        return ApiException(
            AuthErrorCode.AUTH_COSIGN_LOCKED,
            params = mapOf("retryAfterSeconds" to seconds, "scope" to scope.name),
            headers = mapOf(HttpHeaders.RETRY_AFTER to seconds.toString()),
        )
    }

    /** The session's own user: its email, normalised as a typed one, and its person (E3). */
    private fun ownUser(session: CurrentSession): OwnUser =
        tenantTransaction.execute(session.tenantId) {
            jdbc
                .sql("SELECT email, identity_id FROM app_user WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", session.tenantId)
                .param("id", session.userId)
                .query { row, _ -> OwnUser(normaliseEmail(row.getString("email")), row.getObject("identity_id", UUID::class.java)) }
                .single()
        }

    private fun userOf(identityId: UUID): UUID? =
        jdbc
            .sql("SELECT id FROM app_user WHERE tenant_id = :tenant AND identity_id = :identity")
            .param("tenant", TenantContext.require())
            .param("identity", identityId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /** Step 7: the user of the person in this company, and whether they may co-sign with [permission] now. */
    private fun cosignerOf(
        identityId: UUID,
        permission: String,
    ): CoSigner? =
        jdbc
            .sql(
                """
                SELECT u.id, u.name, u.active, u.accepted_at IS NOT NULL AS accepted,
                       EXISTS (SELECT 1 FROM profile_permission p
                               WHERE p.tenant_id = u.tenant_id AND p.profile_id = u.profile_id AND p.permission = :permission) AS permitted
                FROM app_user u
                WHERE u.tenant_id = :tenant AND u.identity_id = :identity
                """.trimIndent(),
            ).param("tenant", TenantContext.require())
            .param("identity", identityId)
            .param("permission", permission)
            .query { row, _ ->
                CoSigner(
                    row.getObject("id", UUID::class.java),
                    row.getString("name"),
                    row.getBoolean("active"),
                    row.getBoolean("accepted"),
                    row.getBoolean("permitted"),
                )
            }.optional()
            .orElse(null)

    private enum class Failure { NOT_A_USER, WRONG_PASSWORD, INACTIVE, NOT_PERMITTED }

    private enum class LockScope { REQUESTER, PAIR }

    companion object {
        const val CO_SIGNATURE_ENTITY = "co_signature"
        private val PURPOSE_CODE = Regex("^[A-Z][A-Z0-9_]{2,39}$")
        private const val PURPOSE_MAX_LENGTH = 40
        private const val MILLIS_TO_ROUND_UP = 999L
    }
}
