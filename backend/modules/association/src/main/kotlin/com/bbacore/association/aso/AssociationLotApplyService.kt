package com.bbacore.association.aso

import com.bbacore.association.loan.Owed
import com.bbacore.association.loan.PaymentSplit
import com.bbacore.association.loan.Standing
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.DownloadLink
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-ASO-066 (BR-ASO-022, BR-ASO-026): the lot's last clean return is applied, once: one `LOTE` payment per loan of the lot, zeros included
 * (BR-ASO-026), each split once by `PaymentSplit` (BR-ASO-023), the lot `APLICADO`. One transaction; no entry is posted in S5.
 *
 * Lock order (`V20261219061000__aso_collections`): the lot `FOR NO KEY UPDATE`, the loans in id order `FOR NO KEY UPDATE`, the lot's update
 * to `APLICADO` (the payments' guard reads the lot applied), the advisory lock `association.loan:<tenant>` (the numbers `CB-`, taken once),
 * then each payment and its loan's update. A manual payment takes its loan, then the same advisory lock, and only reads a lot, so
 * the two never wait for each other in a cycle.
 */
@Service
internal class AssociationLotApplyService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: AssociationLotStore,
    private val checks: AsoLotEntryChecks,
    private val collections: AsoCollectionsStore,
    private val numbers: LoanNumbers,
    private val files: FileStorage,
    private val hasher: PromissoryHasher,
    private val tenants: TenantTransaction,
    private val clock: Clock,
) {
    private class LoanState(
        val id: UUID,
        val status: String,
        val version: Long,
        val standing: Standing,
        val taken: Int,
        val seq: Int,
        val owed: List<Owed>,
        val interest: Long,
        val capital: Long,
    )

    /**
     * Two steps and no network read under a lock (as the release's signature): a first short transaction reads, with no lock, the return
     * the apply would use and names its copy; the copy is hashed outside any transaction; the second transaction locks the lot and finds
     * the same return and the same hash, or refuses. `NOT_SUPPORTED` suspends the idempotency's transaction around both.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun apply(
        id: UUID,
        expectedVersion: Long,
        confirmTotal: Long,
        session: CurrentSession,
    ): AssociationLotResponse {
        val tenant = TenantContext.require()
        val seen = tenants.execute(tenant) { readable(id, expectedVersion, confirmTotal) }
        val hashed = seen?.let { (last, link) -> Hashed(last.id, link?.let { hasher.hash(it.url, AssociationLotReturnService.MAX_SIZE) }) }
        return try {
            tenants.execute(tenant) { applyLocked(id, expectedVersion, confirmTotal, session, hashed) }
        } catch (duplicate: DuplicateKeyException) {
            // Two lots with the same file applied together: the unique index of the applied hash let the other one in first. Its own
            // transaction is gone, so the other lot is named in a new one (BR-ASO-026); anything else is the service's bug.
            hashed?.sha256?.let { hash -> tenants.execute(tenant) { checks.hash(id, hash) } }
            throw duplicate
        }
    }

    /** What the second step must find again: the return whose copy was hashed and the hash (null: the copy was not there to read). */
    private class Hashed(
        val returnId: UUID,
        val sha256: String?,
    )

    /**
     * Step 1: with no lock, the last clean return and its copy's link when the apply could pass its own checks (a sent lot at the version,
     * no cancellation waiting, the total retyped right); null otherwise, and the locked step then answers the precise error.
     */
    private fun readable(
        id: UUID,
        expectedVersion: Long,
        confirmTotal: Long,
    ): Pair<ReturnRecord, DownloadLink?>? {
        gate.require()
        val lot = store.require(id)
        if (lot.version != expectedVersion || lot.cancelPending || lot.status != "ENVIADO") return null
        val last = store.lastReturn(id)?.takeIf { store.clean(it) && confirmTotal == it.total } ?: return null
        return last to files.downloadLinks(listOf(last.fileId))[last.fileId]
    }

    private fun applyLocked(
        id: UUID,
        expectedVersion: Long,
        confirmTotal: Long,
        session: CurrentSession,
        hashed: Hashed?,
    ): AssociationLotResponse {
        gate.require()
        val lot = store.require(id, lock = true)
        if (lot.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to lot.version))
        // E4: only a sent lot with no cancellation waiting and a clean last return is applied.
        if (lot.cancelPending) throw invalid(lot, "CANCEL_PENDING")
        if (lot.status == "EMITIDO") throw ApiException(AsoErrorCode.ASO_LOT_NOT_SENT, mapOf("status" to lot.status))
        if (lot.status != "ENVIADO") throw invalid(lot, null)
        val last = store.lastReturn(id)?.takeIf { store.clean(it) } ?: throw invalid(lot, "NO_CLEAN_RETURN")
        // E5, E6, E7: the return is validated again, the day of the apply.
        if (confirmTotal != last.total) {
            throw ApiException(AsoErrorCode.ASO_LOT_TOTAL_MISMATCH, mapOf("expected" to last.total, "actual" to confirmTotal))
        }
        val rows = store.rows(lot).map { store.row(it) }
        val loanIds = rows.map { it.loanId }
        checkCopy(last, hashed, lot)
        checks.hash(lot.id, last.sha256)
        checks.date(loanIds, last.date)
        checks.period(last.date) // BR-ASO-029: the month may have closed since the return
        checks.reference(lot.id, loanIds, last.reference)

        // The loans, in id order; each is what the lot froze or the lot is stale.
        val sorted = loanIds.sorted()
        jdbc
            .sql("SELECT id FROM association_loan WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("ids", sorted)
            .query(UUID::class.java)
            .list()
        val states = loadStates(loanIds)
        val deductions = store.deductions(last).associateBy { it.loanId }
        val stale =
            rows.filter { row ->
                val state = states[row.loanId]
                state == null ||
                    state.status != "VIGENTE" ||
                    state.version != row.loanVersion ||
                    state.taken + 1 != row.instalment ||
                    state.standing.balance != row.opening ||
                    state.interest + state.capital != row.planned ||
                    deductions[row.loanId] == null
            }
        if (stale.isNotEmpty()) {
            throw ApiException(
                AsoErrorCode.ASO_LOT_LOANS_CHANGED,
                mapOf("count" to stale.size, "loanIds" to stale.take(MAX_PARAM_IDS).map { it.loanId }),
            )
        }

        val now = clock.instant().toSqlTimestamp()
        val by = session.userId
        val moved =
            jdbc
                .sql(
                    "UPDATE association_lot SET status = 'APLICADO', applied_return_id = :ret, applied_sha256 = :hash, applied_by = :by, " +
                        "applied_at = :at, updated_at = :at, updated_by = :by, version = version + 1 WHERE tenant_id = :tenant " +
                        "AND id = :id AND version = :version AND status = 'ENVIADO' AND cancel_round_id IS NULL",
                ).param("ret", last.id)
                .param("hash", last.sha256)
                .param("by", by)
                .param("at", now)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", lot.version)
                .update()
        check(moved == 1) { "the lot was locked, so the conditional update must find it" }

        // The advisory lock, once: the numbers are one after the other from the company's next `CB-`.
        val first = numbers.next(LoanSeries.PAYMENT).substringAfter('-').toLong()
        var total = 0L
        rows.forEachIndexed { index, row ->
            val state = checkNotNull(states[row.loanId])
            val deduction = checkNotNull(deductions[row.loanId])
            val number = "CB-" + (first + index).toString().padStart(NUMBER_DIGITS, '0')
            pay(lot, last.date, last.reference, row, state, deduction, number, now, by)
            total += deduction.deducted
            journal.log(
                by,
                "association_payment.create",
                LOAN_SUBJECT,
                row.loanId,
                mapOf(
                    "number" to number,
                    "loanNumber" to row.loanNumber,
                    "kind" to "LOTE",
                    "amount" to deduction.deducted,
                    "lot" to lot.number,
                ),
                flag = deduction.deducted != row.expected,
            )
        }
        journal.record(
            by,
            "association_lot.apply",
            LOT_SUBJECT,
            id,
            mapOf("number" to lot.number, "rows" to rows.size, "total" to total, "sha256" to last.sha256, "returnId" to last.id),
        )
        return store.response(id)
    }

    /**
     * E7: the stored copy still hashes to what the return recorded (a copy altered through the store is a return that is not valid). The
     * hash was taken in step 1; under the lock the return must be the same one, else the lot moved in between (`VERSION_CONFLICT`, retry).
     */
    private fun checkCopy(
        last: ReturnRecord,
        hashed: Hashed?,
        lot: LotRecord,
    ) {
        if (hashed == null ||
            hashed.returnId != last.id
        ) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to lot.version))
        }
        if (hashed.sha256 != last.sha256) {
            throw ApiException(
                AsoErrorCode.ASO_LOT_RETURN_INVALID,
                mapOf("returnId" to last.id, "cells" to listOf(mapOf("cell" to null, "code" to "FILE_CHANGED")), "count" to 1),
            )
        }
    }

    private fun invalid(
        lot: LotRecord,
        reason: String?,
    ) = ApiException(
        AsoErrorCode.ASO_LOT_STATUS_INVALID,
        listOfNotNull("status" to lot.status, "action" to "APPLY", reason?.let { "reason" to it }).toMap(),
    )

    /** The loans' standings, their last live payment's carry, their next sequence number and next plan row: four reads, not four per loan. */
    private fun loadStates(ids: List<UUID>): Map<UUID, LoanState> {
        val tenant = TenantContext.require()
        val loans =
            jdbc
                .sql(
                    "SELECT l.id, l.status, l.version, l.balance, l.interest_due, l.arrears, l.instalments_taken, " +
                        "coalesce((SELECT max(p.seq) FROM association_loan_payment p WHERE " +
                        "p.tenant_id = l.tenant_id AND p.loan_id = l.id), 0) + 1 AS seq, " +
                        "pr.int_amt, pr.cap_amt FROM association_loan l " +
                        "LEFT JOIN LATERAL association_plan_row(l.tenant_id, l.id, l.instalments_taken + 1) pr ON true " +
                        "WHERE l.tenant_id = :tenant AND l.id IN (:ids)",
                ).param("tenant", tenant)
                .param("ids", ids)
                .query { rs, _ ->
                    LoanRead(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("status"),
                        rs.getLong("version"),
                        Standing(rs.getLong("balance"), rs.getLong("interest_due"), rs.getLong("arrears"), rs.getInt("instalments_taken")),
                        rs.getInt("seq"),
                        rs.getLong("int_amt"),
                        rs.getLong("cap_amt"),
                    )
                }.list()
        val carry =
            jdbc
                .sql(
                    "SELECT DISTINCT ON (loan_id) loan_id, carry_after::text AS carry FROM association_loan_payment " +
                        "WHERE tenant_id = :tenant AND loan_id IN (:ids) AND status = 'REGISTRADO' ORDER BY loan_id, seq DESC",
                ).param("tenant", tenant)
                .param("ids", ids)
                .query { rs, _ -> rs.getObject("loan_id", UUID::class.java) to rs.getString("carry") }
                .list()
                .toMap()
        return loans.associate {
            it.id to
                LoanState(
                    it.id,
                    it.status,
                    it.version,
                    it.standing,
                    it.standing.taken,
                    it.seq,
                    carry[it.id]?.let(collections::owed) ?: emptyList(),
                    it.interest,
                    it.capital,
                )
        }
    }

    private class LoanRead(
        val id: UUID,
        val status: String,
        val version: Long,
        val standing: Standing,
        val seq: Int,
        val interest: Long,
        val capital: Long,
    )

    /** One loan's `LOTE` payment and its loan's move, as a manual payment's (UC-ASO-069) with the lot's columns. */
    private fun pay(
        lot: LotRecord,
        paidOn: LocalDate,
        reference: String,
        row: AssociationLotRowResponse,
        state: LoanState,
        deduction: Deduction,
        number: String,
        now: java.time.OffsetDateTime,
        by: UUID,
    ) {
        val before = state.standing
        val taking = Owed(row.instalment, row.dueOn, state.interest, state.capital)
        val split = PaymentSplit.apply(false, deduction.deducted, before, state.owed, taking)
        val after = split.after
        val settled = after.balance == 0L && after.interestDue == 0L
        jdbc
            .sql(
                "INSERT INTO association_loan_payment (id, tenant_id, number, loan_id, seq, kind, lot_id, exception_id, paid_on, " +
                    "reference, instalment, taken_interest, taken_capital, planned, requested, amount, interest, capital, reason, lines, " +
                    "balance_before, interest_due_before, arrears_before, taken_before, " +
                    "balance_after, interest_due_after, arrears_after, " +
                    "taken_after, carry_after, status, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, " +
                    ":loan, :seq, 'LOTE', :lot, :exception, :paidOn, :reference, :instalment, :takenInterest, :takenCapital, :planned, " +
                    ":requested, :amount, :interest, :capital, :reason, CAST(:lines AS jsonb), :balanceBefore, :interestDueBefore, " +
                    ":arrearsBefore, :takenBefore, :balanceAfter, :interestDueAfter, :arrearsAfter, :takenAfter, CAST(:carry AS jsonb), " +
                    "'REGISTRADO', :at, :by, :at, :by)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("loan", row.loanId)
            .param("seq", state.seq)
            .param("lot", lot.id)
            .param("exception", row.exceptionId)
            .param("paidOn", paidOn)
            .param("reference", reference)
            .param("instalment", row.instalment)
            .param("takenInterest", state.interest)
            .param("takenCapital", state.capital)
            .param("planned", row.planned)
            .param("requested", row.expected)
            .param("amount", deduction.deducted)
            .param("interest", split.interest)
            .param("capital", split.capital)
            .param("reason", deduction.reason)
            .param(
                "lines",
                Json.write(
                    split.lines.map { linkedMapOf("instalment" to it.instalment, "interest" to it.interest, "capital" to it.capital) },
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
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = :status, balance = :balance, interest_due = :interestDue, arrears = :arrears, " +
                        "payments_applied = payments_applied + 1, instalments_taken = :taken, updated_at = :at, updated_by = :by, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'VIGENTE'",
                ).param("status", if (settled) "PAGADO" else "VIGENTE")
                .param("balance", after.balance)
                .param("interestDue", after.interestDue)
                .param("arrears", after.arrears)
                .param("taken", after.taken)
                .param("at", now)
                .param("by", by)
                .param("tenant", TenantContext.require())
                .param("id", row.loanId)
                .param("version", state.version)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
    }

    private companion object {
        const val LOT_SUBJECT = "ASSOCIATION_LOT"
        const val LOAN_SUBJECT = "ASSOCIATION_LOAN"
        const val MAX_PARAM_IDS = 20
        const val NUMBER_DIGITS = 6
    }
}
