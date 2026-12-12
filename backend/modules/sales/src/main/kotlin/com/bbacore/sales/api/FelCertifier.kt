package com.bbacore.sales.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One item of a DTE: what the sale line says, IVA included (cents, thousandths). [goods] is a `PRODUCTO` line (B), else a service (S). */
data class FelItem(
    val lineNo: Int,
    val goods: Boolean,
    val description: String,
    val quantity: Long,
    val unitPrice: Long,
    val discount: Long,
    val base: Long,
    val vat: Long,
    val total: Long,
)

/** The issuer of a DTE as it was when the sale was issued (ADR-0018 amendment 3, BR-INT-013): the company's profile, snapshotted on the sale. */
data class FelIssuer(
    val nit: String,
    val legalName: String,
    val tradeName: String?,
    val fiscalAddress: String,
    val dteEmail: String?,
)

/** The SAT establishment a DTE is issued from, as its branch had it when the sale was issued (BR-ORG-003, BR-INT-013). */
data class FelEstablishment(
    val code: Int,
    val name: String,
    val address: String,
)

/**
 * The DTE of a sale (type FACT) as `sales` sends it to the certifier (ADR-0018). [reference] is the sale's id, the issuer's reference
 * that makes a retry safe: `find` answers whether the certifier already holds a DTE for it. [issuer] and [establishment] are what the
 * sale recorded at its issue, null for a sale issued before slice 23e or while the company had no profile or the branch no
 * establishment (the simulated certifier needs neither); a real certifier refuses to send a document without them (BR-INT-013).
 */
data class FelDocument(
    val reference: UUID,
    val number: String,
    val date: LocalDate,
    val receiverNit: String,
    /** `NIT`, `CUI` (13 digits, a person's; T-AR, BR-CLI-002) or `CF`, the consumer final's. */
    val receiverIdKind: String,
    val receiverName: String,
    val vatExempt: Boolean,
    val currency: String,
    val items: List<FelItem>,
    val total: Long,
    val vat: Long,
    val issuer: FelIssuer? = null,
    val establishment: FelEstablishment? = null,
    /** The DTE's type (slice 15d, ADR-0018 amendment 4): `FACT` a sale's, `NCRE` a credit note, `NDEB` a debit note. */
    val type: String = "FACT",
    /** A note's reference to the sale's DTE it modifies: the sale's id, which [reference] is for a sale (`NCRE`, `NDEB`). */
    val relatedReference: UUID? = null,
)

/** The certifier's authorisation of a DTE (BR-INT-001). */
data class FelAuthorization(
    val uuid: UUID,
    val series: String,
    val number: String,
    val certifiedAt: Instant,
)

/** The answer to `certify`. */
sealed interface FelCertification {
    data class Certified(
        val authorization: FelAuthorization,
    ) : FelCertification

    /** The certifier refused the DTE; [code] is its code (BR-SAL-013). */
    data class Rejected(
        val code: String,
    ) : FelCertification
}

/** The answer to `cancel`. */
sealed interface FelCancellation {
    data class Cancelled(
        val cancelledAt: Instant,
    ) : FelCancellation

    /** The certifier refused to cancel (SAT's window over, a DTE in a filing); [code] is its code (BR-SAL-001). */
    data class Refused(
        val code: String,
    ) : FelCancellation
}

/** The answer to `find`: whether the certifier holds a DTE for a reference, and in what state. */
sealed interface FelLookup {
    data object None : FelLookup

    data class Valid(
        val authorization: FelAuthorization,
    ) : FelLookup

    data class Cancelled(
        val authorization: FelAuthorization,
        val cancelledAt: Instant,
    ) : FelLookup
}

/** The certifier could not be reached: nothing was sent, so the call is safe to repeat as it was. */
class FelUnreachableException(
    message: String,
) : RuntimeException(message)

/** No answer came in time: the outcome is unknown, and the next attempt asks `find` before sending again. */
class FelTimeoutException(
    message: String,
) : RuntimeException(message)

/**
 * The FEL certifier (ADR-0018), declared by `sales` and implemented above it in `integrations`: the simulated certifier in the
 * development and test profiles, the chosen certifier's adapter later (question a-11). Every call carries the sale's id as the
 * issuer's reference. A call is made with no database transaction open. Each method answers, or throws [FelUnreachableException]
 * or [FelTimeoutException]; any other exception counts as a certifier error (`CERTIFIER_ERROR`, an unknown outcome).
 *
 * Requirement on a real adapter (a-11): each call gives up (throws [FelTimeoutException]) within 10 s, since a call starts only
 * with 15 s of its outbox claim left (`SaleFelOutbox.CALL`, of a 60 s `CLAIM`), so no worker can take the row and ask `find`
 * while a call is still in flight; and, where
 * the certifier allows it, `certify` is idempotent by the issuer's reference, so even that race cannot give one sale two DTEs.
 *
 * Each call is fenced on the outbox claim: `sales` calls only while its claim still holds the row and has not run out, so a worker
 * whose claim was taken by another never sends a second time (security review 2026-11-25, M1).
 *
 * The adapter maps the certifier's values into the formats the sale stores (`V20261125100300__sal_sale`): a DTE's series and
 * number `^[A-Za-z0-9-]{1,40}$`, a rejection's code and a refused cancellation's code `^[A-Za-z0-9._-]{1,40}$`. A value outside
 * them is not recorded: `sales` raises an ops alert naming the sale and the field and leaves the row open as a certifier error,
 * retried with its backoff, so the sale stays pending (and its period cannot close) until the adapter maps it (L2).
 *
 * With the setting `bba.fel.certifier` absent no implementation is active, and every issue and void refuses with
 * `SAL_CERTIFIER_NOT_CONFIGURED` (BR-INT-006): `sales` never falls back to a simulated certifier.
 */
interface FelCertifier {
    /**
     * Whether this is a real certifier, one that sends the DTE to SAT's certifier (BR-INT-013): `sales` then refuses, before posting,
     * a sale whose issuer or whose branch's establishment is incomplete (`SAL_FEL_ISSUER_INCOMPLETE`). The simulated certifier says
     * `false` and nothing changes for it.
     */
    val real: Boolean get() = true

    fun certify(document: FelDocument): FelCertification

    fun cancel(
        reference: UUID,
        reason: String,
    ): FelCancellation

    fun find(reference: UUID): FelLookup
}
