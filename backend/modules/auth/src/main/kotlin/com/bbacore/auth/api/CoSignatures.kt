package com.bbacore.auth.api

import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import java.time.Instant
import java.util.UUID

/**
 * An operation another user may authorise on the requester's screen (UC-AUTH-015, BR-AUTH-010, ADR-0006 as amended 2026-12-07):
 * implemented by the module that owns the operation, found by [code]. A new purpose (slice 15's credit note at the till, c-51 a)
 * is a new implementation, never a new endpoint. `auth` asks it before any attempt is counted, and checks the password itself:
 * the purpose never sees it.
 */
interface CoSignPurpose {
    /** `UPPER_SNAKE_CASE`, unique among the purposes (for example `PRICE_OVERRIDE`). */
    val code: String

    /** The code the requester must hold to ask (checked first, uncounted). */
    val requesterPermission: String

    /** The fields the request's `subject` may carry; any other is `UNKNOWN_FIELD` under `subject.`. */
    val subjectFields: Set<String>

    /**
     * Reads and checks [subject] for [session], inside a transaction bound to the session's company, and answers the terms. It
     * reads with [JsonBody] and calls [JsonBody.validate] itself, so its field errors come back under `subject.`; any other refusal
     * is an `ApiException` of its own module. Nothing it refuses is counted on a limit.
     */
    fun terms(
        subject: JsonBody,
        session: CurrentSession,
    ): CoSignTerms
}

/**
 * What a co-signature binds (BR-AUTH-011): [bound], the canonical values the proof is good for, compared whole when it is used;
 * [cosignerPermission], the code the co-signer must hold now.
 */
data class CoSignTerms(
    val cosignerPermission: String,
    val bound: Map<String, Any?>,
)

/** The document that used a proof: its type (`SALE`), its id and the line (0 for the whole document). */
data class CoSignUse(
    val documentType: String,
    val documentId: UUID,
    val line: Int,
)

/** A proof used: who co-signed, why, and when the proof was made. */
data class CoSigned(
    val id: UUID,
    val cosignerId: UUID,
    val reason: String,
    val createdAt: Instant,
)

/**
 * The proofs of UC-AUTH-015 (BR-AUTH-011), for the module that owns a purpose: it consumes one inside its own transaction, which
 * gives it back if that transaction rolls back.
 */
interface CoSignatures {
    /**
     * Locks the proof [id] `FOR UPDATE` and records its use by [use]: only for [requesterId] (a proof of another user, of another
     * company or unknown answers [CoSignatureRefused.Reason.NOT_FOUND]), for [purpose] and exactly [bound], unused, before it
     * expires. Joins the caller's transaction; throws [CoSignatureRefused] otherwise.
     */
    fun consume(
        id: UUID,
        purpose: String,
        bound: Map<String, Any?>,
        requesterId: UUID,
        use: CoSignUse,
    ): CoSigned

    /**
     * The proofs among [ids] of the company bound to the caller's transaction (slice 12d stage 3: a sale that used one shows who
     * co-signed it, UC-SAL-002 and UC-SAL-013); an id that is not one is missing from the answer.
     */
    fun find(ids: Collection<UUID>): Map<UUID, CoSigned>
}

/**
 * Why [CoSignatures.consume] refused; the caller maps it to its own code. [stored] is the bound values the proof was given, set
 * only with [Reason.MISMATCH] (so only on the requester's own proof), so the caller can tell which value moved (UC-SAL-003: the
 * list price, since slice 12d stage 3).
 */
class CoSignatureRefused(
    val reason: Reason,
    val stored: Map<String, Any?>? = null,
) : RuntimeException("co-signature refused: $reason") {
    enum class Reason { NOT_FOUND, EXPIRED, USED, MISMATCH }
}
