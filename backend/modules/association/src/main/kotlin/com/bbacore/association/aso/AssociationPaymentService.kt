package com.bbacore.association.aso

import com.bbacore.association.loan.Amortisation
import com.bbacore.association.loan.Owed
import com.bbacore.association.loan.PaymentSplit
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What UC-ASO-069's controller read from the body. */
internal class PaymentCommand(
    val kind: String,
    val amount: Long,
    val paidOn: LocalDate,
    val reference: String,
    val reason: String?,
)

/**
 * UC-ASO-069 and UC-ASO-070 (BR-ASO-022, BR-ASO-023, BR-APR-007): a manual payment (an instalment, a recovery of arrears or an extra
 * capital payment) and its void. The split and the standing are computed once, in [PaymentSplit]; the database re-proves them (the
 * payment's guard, the revision's guard, the loan's guard and the agreements at commit), so a refusal from it is a bug here and is never
 * caught. S5 posts nothing: no `Postings` call, `entry_id` stays empty.
 *
 * Lock order (`V20261219061000__aso_collections`): the payment: the loan `FOR NO KEY UPDATE`, the counter of `CB-`
 * (its own row, the payment date's year), the payment's insert, an extra payment's revision rows in number order, the loan's conditional update; an open lot is read in a
 * plain query after the loan's lock, never locked (a lot's apply takes the lot, then the loans). The void: the payment's loan id read
 * unlocked, the loan, the payment `FOR NO KEY UPDATE`, the payment's update, the loan's update.
 */
@Service
internal class AssociationPaymentService(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val collections: AsoCollectionsStore,
    private val numbers: LoanNumbers,
    private val postings: Postings,
    private val clock: Clock,
) {
    /** UC-ASO-069: records the payment, writes its revision when it shortens the plan, and moves the loan's standing. */
    @Transactional
    fun create(
        loanId: UUID,
        request: PaymentCommand,
        session: CurrentSession,
    ): AssociationPaymentResponse {
        gate.require()
        val row = store.require(loanId, lock = true)
        // E4, E5, E6: a loan that takes no payment, one held by an open lot or by an open exception on its next instalment.
        if (row.status != VIGENTE) throw loanStatusInvalid(row, PAYMENT)
        collections.holdingLot(row.id)?.let {
            throw ApiException(
                AsoErrorCode.ASO_LOAN_IN_OPEN_LOT,
                mapOf(
                    "lotId" to it.id,
                    "number" to it.number,
                ),
            )
        }
        val loan = collections.standing(row.id)
        val before = loan.standing
        collections.openException(row.id, before.taken + 1)?.let {
            throw ApiException(
                AsoErrorCode.ASO_EXCEPTION_OPEN,
                mapOf("exceptionId" to it.id, "number" to it.number, "status" to it.status),
            )
        }

        // E7, E8, E9, E10: the kind's rules.
        val last = collections.lastLive(row.id)
        val owedBefore = last?.owed ?: emptyList()
        var taking: Owed? = null
        var instalment: Int? = null
        var planned = 0L
        var reason: String? = null
        val amount = request.amount
        when (request.kind) {
            CUOTA -> {
                val next =
                    collections.planRow(row.id, before.taken + 1)
                        ?: throw ApiException(
                            AsoErrorCode.ASO_PAYMENT_KIND_INVALID,
                            mapOf("kind" to CUOTA, "reason" to "NO_INSTALMENT"),
                        )
                planned = next.interest + next.capital
                if (amount > planned) throw ApiException(AsoErrorCode.ASO_PAYMENT_OVER_PLANNED, mapOf("max" to planned))
                if (amount < planned && request.reason == null) {
                    throw ApiException(AsoErrorCode.ASO_PAYMENT_DIFFERENCE_REASON, mapOf("planned" to planned))
                }
                if (amount == planned && request.reason != null) throw reasonNotAllowed()
                reason = request.reason
                instalment = before.taken + 1
                taking = Owed(instalment, next.dueOn, next.interest, next.capital)
            }
            RECOVERY -> {
                if (before.arrears == 0L) {
                    throw ApiException(AsoErrorCode.ASO_PAYMENT_KIND_INVALID, mapOf("kind" to RECOVERY, "reason" to "NO_ARREARS"))
                }
                planned = before.arrears
                if (amount > planned) throw ApiException(AsoErrorCode.ASO_PAYMENT_OVER_PLANNED, mapOf("max" to planned))
                // A recovery takes no reason, however partial (the table's `association_payment_reason_shape_ck`; UC-ASO-069 E3).
            }
            else -> {
                if (amount > before.balance) throw ApiException(AsoErrorCode.ASO_PAYMENT_OVER_PLANNED, mapOf("max" to before.balance))
                if (amount == before.balance && before.interestDue > 0) {
                    throw ApiException(AsoErrorCode.ASO_INTEREST_DUE_FIRST, mapOf("interestDue" to before.interestDue))
                }
            }
        }

        // E11: not before the loan's last movement (the controller has refused a date after today).
        val moved = collections.lastPaidOn(row.id)?.takeIf { it.isAfter(row.disbursedOn) } ?: row.disbursedOn
        if (request.paidOn.isBefore(moved)) {
            throw ApiException(
                AsoErrorCode.ASO_PAYMENT_DATE_BACKWARDS,
                mapOf("lastOn" to moved.toString(), "paidOn" to request.paidOn.toString()),
            )
        }
        // E13 (BR-ASO-029): the month of the date takes the posting, else the payment would wait in the queue for good.
        postings.checkPeriod(request.paidOn)
        // E12: the reference among the loan's live payments and its disbursement's, case and repeated spaces ignored.
        duplicateReference(row.id, request.reference)?.let {
            throw ApiException(AsoErrorCode.ASO_PAYMENT_REFERENCE_DUPLICATE, mapOf("number" to it))
        }

        // The split and the standing, once (BR-ASO-023).
        val split = PaymentSplit.apply(request.kind == EXTRA, amount, before, owedBefore, taking)
        val after = split.after
        val settled = after.balance == 0L && after.interestDue == 0L
        val remaining = after.balance - (after.arrears - after.interestDue)
        val revision =
            if (request.kind == EXTRA && split.lines.any { it.instalment == null } && remaining > 0) {
                Amortisation.remaining(collections.spec(row), collections.originalPlan(row.id), after.taken + 1, remaining)
            } else {
                emptyList()
            }

        val id = UuidV7.generate(clock.instant())
        val number = numbers.next(LoanSeries.PAYMENT, request.paidOn)
        val now = clock.instant().toSqlTimestamp()
        val by = session.userId
        jdbc
            .sql(
                "INSERT INTO association_loan_payment (id, tenant_id, number, loan_id, seq, kind, lot_id, " +
                    "exception_id, paid_on, reference, " +
                    "instalment, taken_interest, taken_capital, planned, requested, amount, interest, capital, reason, lines, " +
                    "balance_before, interest_due_before, arrears_before, taken_before, balance_after, " +
                    "interest_due_after, arrears_after, " +
                    "taken_after, carry_after, status, created_at, created_by, updated_at, updated_by) VALUES (:id, " +
                    ":tenant, :number, :loan, " +
                    ":seq, :kind, NULL, NULL, :paidOn, :reference, :instalment, :takenInterest, :takenCapital, " +
                    ":planned, :requested, :amount, " +
                    ":interest, :capital, :reason, CAST(:lines AS jsonb), :balanceBefore, :interestDueBefore, " +
                    ":arrearsBefore, :takenBefore, " +
                    ":balanceAfter, :interestDueAfter, :arrearsAfter, :takenAfter, CAST(:carry AS jsonb), 'REGISTRADO', :at, :by, :at, :by)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("loan", row.id)
            .param("seq", collections.nextSeq(row.id))
            .param("kind", request.kind)
            .param("paidOn", request.paidOn)
            .param("reference", request.reference)
            .param("instalment", instalment)
            .param("takenInterest", taking?.interest ?: 0L)
            .param("takenCapital", taking?.capital ?: 0L)
            .param("planned", planned)
            .param("requested", planned)
            .param("amount", amount)
            .param("interest", split.interest)
            .param("capital", split.capital)
            .param("reason", reason)
            .param(
                "lines",
                Json.write(
                    split.lines.map {
                        linkedMapOf(
                            "instalment" to it.instalment,
                            "interest" to it.interest,
                            "capital" to it.capital,
                        )
                    },
                ),
            ).param("balanceBefore", before.balance)
            .param("interestDueBefore", before.interestDue)
            .param("arrearsBefore", before.arrears)
            .param("takenBefore", before.taken)
            .param("balanceAfter", after.balance)
            .param("interestDueAfter", after.interestDue)
            .param("arrearsAfter", after.arrears)
            .param("takenAfter", after.taken)
            .param(
                "carry",
                Json.write(
                    split.carryAfter.map {
                        linkedMapOf("instalment" to it.instalment, "dueOn" to it.dueOn, "interest" to it.interest, "capital" to it.capital)
                    },
                ),
            ).param("at", now)
            .param("by", by)
            .update()
        for (instalmentRow in revision) {
            jdbc
                .sql(
                    "INSERT INTO association_loan_plan_revision (tenant_id, loan_id, payment_id, number, due_on, " +
                        "opening, interest, capital, " +
                        "payment, closing, created_at, created_by) VALUES (:tenant, :loan, :payment, :number, :dueOn, " +
                        ":opening, :interest, " +
                        ":capital, :amount, :closing, :at, :by)",
                ).param("tenant", TenantContext.require())
                .param("loan", row.id)
                .param("payment", id)
                .param("number", instalmentRow.number)
                .param("dueOn", instalmentRow.dueOn)
                .param("opening", instalmentRow.opening)
                .param("interest", instalmentRow.interest)
                .param("capital", instalmentRow.capital)
                .param("amount", instalmentRow.payment)
                .param("closing", instalmentRow.closing)
                .param("at", now)
                .param("by", by)
                .update()
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = :status, balance = :balance, interest_due = :interestDue, arrears = :arrears, " +
                        "payments_applied = payments_applied + 1, instalments_taken = :taken, updated_at = :at, updated_by = :by, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'VIGENTE'",
                ).param("status", if (settled) PAID else VIGENTE)
                .param("balance", after.balance)
                .param("interestDue", after.interestDue)
                .param("arrears", after.arrears)
                .param("taken", after.taken)
                .param("at", now)
                .param("by", by)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            by,
            "association_payment.create",
            SUBJECT,
            row.id,
            mapOf("paymentId" to id, "number" to number, "loanNumber" to row.loanNumber, "kind" to request.kind, "amount" to amount),
            flag = request.kind != EXTRA && amount != planned,
        )
        return response(id)
    }

    /** UC-ASO-070: voids the loan's last manual payment, by another person than its recorder, and restores the standing before it. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationPaymentResponse {
        gate.require()
        // The loan first (its lock is the one every move of the loan holds), so the payment's loan is read unlocked.
        val loanId =
            jdbc
                .sql("SELECT loan_id FROM association_loan_payment WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(UUID::class.java)
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val loan = store.require(loanId, lock = true)
        val payment = lockedPayment(id)
        if (payment.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to payment.version))
        // E5, E6: the payment is not voided; the order of the reasons is the order of the cheapest to the dearest check.
        if (payment.status != "REGISTRADO") throw refused("ALREADY_VOIDED")
        if (payment.kind == "LOTE") throw refused("FROM_LOT")
        if (payment.posted) throw refused("POSTED")
        if (collections.lastLive(loan.id)?.seq != payment.seq) throw refused("NOT_LAST")
        if (loan.status != VIGENTE) throw refused("LOAN_PAID")
        collections.holdingLot(loan.id)?.let {
            throw ApiException(
                AsoErrorCode.ASO_LOAN_IN_OPEN_LOT,
                mapOf(
                    "lotId" to it.id,
                    "number" to it.number,
                ),
            )
        }
        // E4, BR-APR-007: the recorder does not void, the administrator holding both permissions included.
        refuseVoidByAuthor("ASSOCIATION_PAYMENT", payment.createdBy, session.userId)

        val now = clock.instant().toSqlTimestamp()
        val voided =
            jdbc
                .sql(
                    "UPDATE association_loan_payment SET status = 'ANULADO', void_reason = :reason, voided_at = :at, voided_by = :by, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADO'",
                ).param("reason", reason)
                .param("at", now)
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(voided == 1) { "the payment was locked, so the conditional update must find it" }
        // The standing the previous live payment left, or the disbursement's (the amount, nothing owed, nothing taken).
        val standing = collections.standing(loan.id)
        val previous =
            jdbc
                .sql(
                    "SELECT balance_after, interest_due_after, arrears_after, taken_after FROM association_loan_payment " +
                        "WHERE tenant_id = :tenant AND loan_id = :loan AND status = 'REGISTRADO' AND seq < :seq ORDER BY seq DESC LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("loan", loan.id)
                .param("seq", payment.seq)
                .query { rs, _ ->
                    listOf(
                        rs.getLong("balance_after"),
                        rs.getLong("interest_due_after"),
                        rs.getLong("arrears_after"),
                        rs.getLong("taken_after"),
                    )
                }.optional()
                .orElse(listOf(loan.amount, 0L, 0L, 0L))
        val back =
            jdbc
                .sql(
                    "UPDATE association_loan SET balance = :balance, interest_due = :interestDue, arrears = :arrears, " +
                        "payments_applied = payments_applied - 1, instalments_taken = :taken, updated_at = :at, updated_by = :by, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'VIGENTE'",
                ).param("balance", previous[0])
                .param("interestDue", previous[1])
                .param("arrears", previous[2])
                .param("taken", previous[3].toInt())
                .param("at", now)
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", loan.id)
                .param("version", standing.version)
                .update()
        check(back == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_payment.void",
            SUBJECT,
            loan.id,
            mapOf(
                "paymentId" to id,
                "number" to payment.number,
                "loanNumber" to loan.loanNumber,
                "kind" to payment.kind,
                "amount" to payment.amount,
            ),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return response(id)
    }

    // ---------------------------------------------------------------------------------------------------------------

    private class Locked(
        val number: String,
        val seq: Int,
        val kind: String,
        val status: String,
        val amount: Long,
        val posted: Boolean,
        val createdBy: UUID,
        val version: Long,
    )

    /** The payment `FOR NO KEY UPDATE`, after its loan. */
    private fun lockedPayment(id: UUID): Locked =
        jdbc
            .sql(
                "SELECT number, seq, kind, status, amount, entry_id IS NOT NULL AS posted, created_by, version FROM " +
                    "association_loan_payment " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    rs.getString("number"),
                    rs.getInt("seq"),
                    rs.getString("kind"),
                    rs.getString("status"),
                    rs.getLong("amount"),
                    rs.getBoolean("posted"),
                    rs.getObject("created_by", UUID::class.java),
                    rs.getLong("version"),
                )
            }.optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    /** The number of the live payment, or of the live disbursement, that holds [reference] on the loan. */
    private fun duplicateReference(
        loanId: UUID,
        reference: String,
    ): String? =
        jdbc
            .sql(
                "SELECT number FROM (" +
                    "SELECT number FROM association_loan_payment WHERE tenant_id = :tenant AND loan_id = :loan AND status = 'REGISTRADO' " +
                    "AND lower(regexp_replace(reference, '[[:space:]]+', ' ', 'g')) = " +
                    "lower(regexp_replace(CAST(:reference AS text), '[[:space:]]+', ' ', 'g')) " +
                    "UNION ALL SELECT number FROM association_disbursement WHERE tenant_id = :tenant AND loan_id = " +
                    ":loan AND status = 'REGISTRADO' " +
                    "AND lower(regexp_replace(reference, '[[:space:]]+', ' ', 'g')) = " +
                    "lower(regexp_replace(CAST(:reference AS text), '[[:space:]]+', ' ', 'g'))" +
                    ") x ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .param("reference", reference)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun response(id: UUID): AssociationPaymentResponse {
        val revision =
            jdbc
                .sql(
                    "SELECT number, due_on, opening, interest, capital, payment, closing FROM association_loan_plan_revision " +
                        "WHERE tenant_id = :tenant AND payment_id = :id ORDER BY number",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    AssociationRevisionInstalmentResponse(
                        rs.getInt("number"),
                        rs.getObject("due_on", LocalDate::class.java),
                        rs.getLong("opening"),
                        rs.getLong("interest"),
                        rs.getLong("capital"),
                        rs.getLong("payment"),
                        rs.getLong("closing"),
                    )
                }.list()
        return jdbc
            .sql(
                "SELECT p.id, p.number, p.loan_id, l.loan_number, p.seq, p.kind, p.lot_id, p.exception_id, p.paid_on, p.reference, " +
                    "p.instalment, p.planned, p.requested, p.amount, p.interest, p.capital, p.reason, p.lines::text AS lines, " +
                    "p.balance_before, p.balance_after, p.interest_due_before, p.interest_due_after, p.arrears_before, p.arrears_after, " +
                    "p.status, p.void_reason, p.voided_at, p.voided_by, p.created_at, p.created_by, p.version, " +
                    "l.status AS loan_status, l.balance, l.interest_due, l.arrears, l.payments_applied, l.instalments_taken, " +
                    "l.version AS loan_version FROM association_loan_payment p JOIN association_loan l " +
                    "ON l.tenant_id = p.tenant_id AND l.id = p.loan_id WHERE p.tenant_id = :tenant AND p.id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                AssociationPaymentResponse(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    loanId = rs.getObject("loan_id", UUID::class.java),
                    loanNumber = rs.getString("loan_number"),
                    seq = rs.getInt("seq"),
                    kind = rs.getString("kind"),
                    lotId = rs.getObject("lot_id", UUID::class.java),
                    exceptionId = rs.getObject("exception_id", UUID::class.java),
                    paidOn = rs.getObject("paid_on", LocalDate::class.java),
                    reference = rs.getString("reference"),
                    instalment = rs.getObject("instalment", Int::class.javaObjectType),
                    planned = rs.getLong("planned"),
                    requested = rs.getLong("requested"),
                    amount = rs.getLong("amount"),
                    interest = rs.getLong("interest"),
                    capital = rs.getLong("capital"),
                    reason = rs.getString("reason"),
                    lines =
                        json.readTree(rs.getString("lines")).map {
                            AssociationPaymentLineResponse(
                                it.get("instalment")?.takeUnless { n -> n.isNull }?.asInt(),
                                it.get("interest").asLong(),
                                it.get("capital").asLong(),
                            )
                        },
                    standing =
                        AssociationPaymentStandingResponse(
                            rs.getLong("balance_before"),
                            rs.getLong("balance_after"),
                            rs.getLong("interest_due_before"),
                            rs.getLong("interest_due_after"),
                            rs.getLong("arrears_before"),
                            rs.getLong("arrears_after"),
                        ),
                    status = rs.getString("status"),
                    voidReason = rs.getString("void_reason"),
                    voidedAt = rs.instantOrNull("voided_at"),
                    voidedBy = rs.getObject("voided_by", UUID::class.java),
                    createdAt = checkNotNull(rs.instantOrNull("created_at")),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                    version = rs.getLong("version"),
                    loan =
                        AssociationPaymentLoanResponse(
                            rs.getString("loan_status"),
                            rs.getLong("balance"),
                            rs.getLong("interest_due"),
                            rs.getLong("arrears"),
                            rs.getInt("payments_applied"),
                            rs.getInt("instalments_taken"),
                            rs.getLong("loan_version"),
                        ),
                    revision = if (revision.isEmpty()) null else AssociationPaymentRevisionResponse(revision),
                )
            }.single()
    }

    private fun refused(reason: String) = ApiException(AsoErrorCode.ASO_PAYMENT_VOID_REFUSED, mapOf("reason" to reason))

    private fun reasonNotAllowed() =
        ApiException(
            GenericErrorCode.VALIDATION_FAILED,
            fieldErrors = listOf(FieldError("reason", FieldErrorCode.NOT_ALLOWED_VALUE)),
        )

    private companion object {
        const val VIGENTE = "VIGENTE"
        const val PAID = "PAGADO"
        const val PAYMENT = "PAYMENT"
        const val CUOTA = "CUOTA"
        const val RECOVERY = "RECUPERACION"
        const val EXTRA = "ABONO_CAPITAL"
        const val SUBJECT = "ASSOCIATION_LOAN"
    }
}
