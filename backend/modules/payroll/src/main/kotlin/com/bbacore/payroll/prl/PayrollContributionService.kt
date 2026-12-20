package com.bbacore.payroll.prl

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-030..032, UC-PRL-042, UC-PRL-043 (BR-PRL-035): the payment of a month's IGSS (the worker's and the employer's shares with
 * INTECAP) or IRTRA. The amount is what the month's approved runs owe of the kind (`payroll_contribution_shares`, the database's own
 * function), never typed; one live payment per kind and month. Locks: the month's periods `FOR NO KEY UPDATE` in id order (a run's
 * approval or void holds its period so, and waits), then the bank account (`BankAccounts.markUsed`), then the posting; the void takes the
 * payment's row, then the posting's void. The database proves it again for every writer (`V20261213040000__prl_contribution_payment`).
 *
 * The entry EG debits one account per share (the worker's IGSS on `IGSS_EMPLOYEE_PAYABLE`, the employer's IGSS with INTECAP on
 * `IGSS_EMPLOYER_PAYABLE`, IRTRA on `IRTRA_PAYABLE`) per the branch, cost centre and business line of the runs' own lines, which is where the
 * runs' entries credited them, and credits the bank for the amount.
 */
@Service
internal class PayrollContributionService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val actors: ActorDirectory,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val bankAccounts: BankAccounts,
) {
    private class Share(
        val share: String,
        val branchId: UUID?,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val amount: Long,
    )

    private class Stored(
        val id: UUID,
        val number: String,
        val kind: ContributionKind,
        val month: YearMonth,
        val bankAccountId: UUID,
        val paymentDate: LocalDate,
        val amount: Long,
        val status: ContributionStatus,
        val entryId: UUID,
        val entryNumber: String?,
        val recordedBy: UUID,
        val recordedAt: Instant,
        val voidReason: String?,
        val voidedBy: UUID?,
        val voidedAt: Instant?,
        val version: Long,
    )

    // ---- UC-PRL-030 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun record(
        request: ContributionRequest,
        session: CurrentSession,
    ): ContributionPaymentResponse {
        val first = request.month.atDay(1)
        // The month's periods, locked as a run's approval locks its own: a run in the middle of its approval or void is waited for.
        val periods =
            jdbc
                .sql("SELECT id FROM payroll_period WHERE tenant_id = :tenant AND period_month = :month ORDER BY id FOR NO KEY UPDATE")
                .param("tenant", TenantContext.require())
                .param("month", first)
                .query(UUID::class.java)
                .list()
        liveOf(request.kind, first)?.let { throw ApiException(PrlErrorCode.PRL_CONTRIBUTION_EXISTS, mapOf("payment" to it.number)) } // E4
        // E5 (BR-PRL-035, RUN-1): what the month owes is what its lots posted; a run with a lot to pay or a case open posts more.
        val pending =
            jdbc
                .sql(
                    "SELECT r.number FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "WHERE r.tenant_id = :tenant AND p.period_month = :month AND r.status = 'APROBADA' AND r.kind <> 'ANTICIPO' " +
                        "AND (EXISTS (SELECT 1 FROM payroll_lot t WHERE t.tenant_id = r.tenant_id AND t.run_id = r.id AND " +
                        "t.status = 'POR_PAGAR') " +
                        "OR EXISTS (SELECT 1 FROM payroll_held_case c WHERE c.tenant_id = r.tenant_id AND c.run_id = r.id " +
                        "AND c.removed_by IS NULL AND c.stage <> 'RESUELTA')) ORDER BY r.number LIMIT 100",
                ).param("tenant", TenantContext.require())
                .param("month", first)
                .query(String::class.java)
                .list()
        if (pending.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_CONTRIBUTION_RUNS_PENDING, mapOf("runs" to pending))
        val shares = shares(request.kind, first)
        val owed = shares.sumOf { it.amount }
        if (periods.isEmpty() || owed <= 0) throw ApiException(PrlErrorCode.PRL_CONTRIBUTION_NOTHING_DUE) // E3
        val latest =
            jdbc
                .sql(
                    "SELECT max(r.period_end) FROM payroll_run r JOIN payroll_period p ON p.tenant_id = " +
                        "r.tenant_id AND p.id = r.period_id " +
                        "WHERE r.tenant_id = :tenant AND p.period_month = :month AND EXISTS (SELECT 1 FROM payroll_posted_line q " +
                        "WHERE q.tenant_id = r.tenant_id AND q.run_id = r.id)",
                ).param("tenant", TenantContext.require())
                .param("month", first)
                .query(LocalDate::class.java)
                .single()
        if (request.date < latest) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to latest.toString()))),
            )
        }
        val bank =
            bankAccounts.find(listOf(request.bankAccountId))[request.bankAccountId]
                ?: throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (!bank.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE) // E5
        if (bank.currency != CURRENCY) throw refuse(BANK_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)

        val accounts =
            shares.map { it.share }.distinct().associateWith { share ->
                val role = ROLE.getValue(share)
                systemAccounts.accountFor(role) ?: throw ApiException(PrlErrorCode.PRL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))
            }
        if (shares.size + 1 > PayrollRunEntry.MAX_LINES) {
            throw ApiException(PrlErrorCode.PRL_ENTRY_TOO_LARGE, mapOf("lines" to shares.size + 1, "maximum" to PayrollRunEntry.MAX_LINES))
        }
        val marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)) { "a foreign key" }
        if (!marked.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE)
        if (marked.ledgerAccountId != bank.ledgerAccountId) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)

        val number = numbers.next(NUMBER_SERIES, request.date.year)
        val id = UuidV7.generate(clock.instant())
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.PAYROLL_CONTRIBUTION_PAYMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = request.date,
                    concept = "Cuotas ${request.kind.name} $number · ${request.month}".take(MAX_CONCEPT),
                    reference = number,
                    lines =
                        shares.map { share ->
                            PostingLine(
                                accountId = accounts.getValue(share.share),
                                debit = share.amount,
                                credit = 0,
                                description = "$number · ${ROLE.getValue(share.share)}".take(MAX_CONCEPT),
                                branchId = share.branchId,
                                costCenterId = share.costCentreId,
                                businessLineId = share.businessLineId,
                            )
                        } +
                            PostingLine(
                                accountId = bank.ledgerAccountId,
                                debit = 0,
                                credit = owed,
                                description = "${bank.name} · $number".take(MAX_CONCEPT),
                            ),
                    actor = session.userId,
                ),
            )
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_contribution_payment (id, tenant_id, number, kind, period_month, bank_account_id, payment_date, " +
                    "amount, status, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :kind, " +
                    ":month, :bank, :date, :amount, 'PAGADO', :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("kind", request.kind.name)
            .param("month", first)
            .param("bank", bank.id)
            .param("date", request.date)
            .param("amount", owed)
            .param("entry", entry.id)
            .param("now", now)
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_contribution.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "kind" to request.kind.name,
                        "month" to request.month.toString(),
                        "status" to ContributionStatus.PAGADO.name,
                        "amount" to owed,
                        "date" to request.date.toString(),
                        "bankAccount" to bank.name,
                        "entry" to entry.number,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PRL-031 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        session: CurrentSession,
    ): ContributionPaymentListResponse {
        mayRead(session)
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        request.filter(KIND).takeIf { it.isNotEmpty() }?.let {
            conditions += "c.kind = ANY(:kind)"
            params["kind"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(STATUS).takeIf { it.isNotEmpty() }?.let {
            conditions += "c.status = ANY(:status)"
            params["status"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(MONTH).singleOrNull()?.let {
            conditions += "c.period_month = :month"
            params["month"] = YearMonth.parse(it).atDay(1)
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + listOf("c.id")).joinToString()
        val total =
            jdbc
                .sql(
                    "SELECT count(*) FROM payroll_contribution_payment c WHERE $where",
                ).params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("$SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> storedOf(rs) }
                .list()
        val page = rows.take(request.size)
        val names = actors.namesOf(page.map { it.recordedBy }.toSet())
        val banks = bankAccounts.find(page.map { it.bankAccountId }.distinct())
        return ContributionPaymentListResponse(
            items =
                page.map {
                    ContributionPaymentItem(
                        id = it.id,
                        number = it.number,
                        kind = it.kind,
                        month = it.month.toString(),
                        dueDate = dueDate(it.month),
                        status = it.status,
                        amount = it.amount,
                        bankAccountId = it.bankAccountId,
                        bankAccountName = banks[it.bankAccountId]?.name,
                        paymentDate = it.paymentDate,
                        entryNumber = it.entryNumber,
                        recordedBy = it.recordedBy,
                        recordedByName = names[it.recordedBy],
                        version = it.version,
                    )
                },
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "month" -> "c.period_month"
                "kind" -> "c.kind"
                "number" -> "c.number"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- UC-PRL-042 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): ContributionPaymentResponse {
        mayRead(session)
        val stored = read(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        return responseOf(stored)
    }

    private fun responseOf(c: Stored): ContributionPaymentResponse {
        val names = actors.namesOf(listOfNotNull(c.recordedBy, c.voidedBy).toSet())
        val bank = bankAccounts.find(listOf(c.bankAccountId))[c.bankAccountId]
        val standing = c.status == ContributionStatus.PAGADO
        return ContributionPaymentResponse(
            id = c.id,
            number = c.number,
            kind = c.kind,
            month = c.month.toString(),
            dueDate = dueDate(c.month),
            status = c.status,
            amount = c.amount,
            bankAccountId = c.bankAccountId,
            bankAccountName = bank?.name,
            paymentDate = c.paymentDate,
            entryId = c.entryId,
            entryNumber = c.entryNumber,
            recordedBy = c.recordedBy,
            recordedByName = names[c.recordedBy],
            recordedAt = c.recordedAt,
            voidReason = c.voidReason,
            voidedBy = c.voidedBy,
            voidedByName = c.voidedBy?.let { names[it] },
            voidedAt = c.voidedAt,
            concepts = if (standing) concepts(c.kind, c.month.atDay(1)) else emptyList(),
            runs = if (standing) runsOf(c.kind, c.month.atDay(1)) else emptyList(),
            version = c.version,
        )
    }

    // ---- UC-PRL-043 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun due(
        month: YearMonth,
        session: CurrentSession,
    ): ContributionDueResponse {
        mayRead(session)
        val first = month.atDay(1)
        return ContributionDueResponse(
            month = month.toString(),
            items =
                ContributionKind.entries.map { kind ->
                    val owed = shares(kind, first).sumOf { it.amount }
                    val live = liveOf(kind, first)
                    val paid = live?.amount ?: 0L
                    ContributionDueItem(
                        kind = kind,
                        dueDate = dueDate(month),
                        owed = owed,
                        paid = paid,
                        left = owed - paid,
                        concepts = concepts(kind, first),
                        paymentId = live?.id,
                        paymentNumber = live?.number,
                    )
                },
        )
    }

    // ---- UC-PRL-032 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ContributionPaymentResponse {
        val payment = read(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        refuseVoidByAuthor(DocumentType.PAYROLL_CONTRIBUTION_PAYMENT, payment.recordedBy, session.userId) // E2, BR-APR-007: the recorder
        if (payment.status != ContributionStatus.PAGADO) {
            throw ApiException(PrlErrorCode.PRL_CONTRIBUTION_STATUS_INVALID, mapOf("status" to payment.status.name))
        }
        if (payment.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to payment.version))
        // E2: the reconciliation's holds answer inside the void (BR-TRE-013, TRE_ENTRY_RECONCILED).
        postings.voidFor(DocumentRef(DocumentType.PAYROLL_CONTRIBUTION_PAYMENT, payment.id), reason, session.userId)
        val moved =
            jdbc
                .sql(
                    "UPDATE payroll_contribution_payment SET status = 'ANULADO', void_reason = :reason, " +
                        "voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id " +
                        "AND status = 'PAGADO'",
                ).param("reason", reason)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", payment.id)
                .update()
        check(moved == 1) { "the payment is locked, so it is still live" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_contribution.void",
                entityType = ENTITY,
                entityId = payment.id,
                before = mapOf("number" to payment.number, "status" to payment.status.name),
                after =
                    mapOf(
                        "number" to payment.number,
                        "status" to ContributionStatus.ANULADO.name,
                        "reason" to reason,
                        "amount" to payment.amount,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return responseOf(checkNotNull(read(payment.id, lock = false)))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** The month's shares of a kind per dimensions, by the database's own function (what the payment's proof reads too). */
    private fun shares(
        kind: ContributionKind,
        month: LocalDate,
    ): List<Share> =
        jdbc
            .sql(
                "SELECT share, branch_id, cost_center_id, business_line_id, amount FROM " +
                    "payroll_contribution_shares(:tenant, :kind, :month) " +
                    "ORDER BY share, branch_id, cost_center_id NULLS FIRST, business_line_id NULLS FIRST",
            ).param("tenant", TenantContext.require())
            .param("kind", kind.name)
            .param("month", month)
            .query { rs, _ ->
                Share(
                    rs.getString("share"),
                    rs.getObject("branch_id", UUID::class.java),
                    rs.getObject("cost_center_id", UUID::class.java),
                    rs.getObject("business_line_id", UUID::class.java),
                    rs.getLong("amount"),
                )
            }.list()

    /** What each concept of the kind owes: the runs' lines of the month that are approved or paid. */
    private fun concepts(
        kind: ContributionKind,
        month: LocalDate,
    ): List<ContributionConcept> =
        jdbc
            .sql(
                "SELECT l.concept, sum(l.amount) AS amount FROM payroll_posted_line l " +
                    "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE l.tenant_id = :tenant AND p.period_month = :month " +
                    "AND l.concept = ANY(:concepts) GROUP BY l.concept HAVING sum(l.amount) <> 0 ORDER BY l.concept",
            ).param("tenant", TenantContext.require())
            .param("month", month)
            .param("concepts", SqlArrayValue("text", *CONCEPTS.getValue(kind).toTypedArray()))
            .query { rs, _ -> ContributionConcept(rs.getString("concept"), rs.getLong("amount")) }
            .list()

    private fun runsOf(
        kind: ContributionKind,
        month: LocalDate,
    ): List<ContributionRun> =
        jdbc
            .sql(
                "SELECT r.id, r.number, sum(l.amount) AS amount FROM payroll_posted_line l " +
                    "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE l.tenant_id = :tenant AND p.period_month = :month " +
                    "AND l.concept = ANY(:concepts) GROUP BY r.id, r.number HAVING sum(l.amount) <> 0 ORDER BY r.number, r.id",
            ).param("tenant", TenantContext.require())
            .param("month", month)
            .param("concepts", SqlArrayValue("text", *CONCEPTS.getValue(kind).toTypedArray()))
            .query { rs, _ -> ContributionRun(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getLong("amount")) }
            .list()

    private fun liveOf(
        kind: ContributionKind,
        month: LocalDate,
    ): Stored? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.kind = :kind AND c.period_month = :month AND c.status = 'PAGADO'")
            .param("tenant", TenantContext.require())
            .param("kind", kind.name)
            .param("month", month)
            .query { rs, _ -> storedOf(rs) }
            .optional()
            .orElse(null)

    private fun read(
        id: UUID,
        lock: Boolean,
    ): Stored? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.id = :id" + if (lock) " FOR NO KEY UPDATE OF c" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> storedOf(rs) }
            .optional()
            .orElse(null)

    private fun storedOf(rs: ResultSet): Stored =
        Stored(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            kind = ContributionKind.valueOf(rs.getString("kind")),
            month = YearMonth.from(rs.getObject("period_month", LocalDate::class.java)),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            paymentDate = rs.getObject("payment_date", LocalDate::class.java),
            amount = rs.getLong("amount"),
            status = ContributionStatus.valueOf(rs.getString("status")),
            entryId = rs.getObject("entry_id", UUID::class.java),
            entryNumber = rs.getString("entry_number"),
            recordedBy = rs.getObject("created_by", UUID::class.java),
            recordedAt = rs.instant("created_at"),
            voidReason = rs.getString("void_reason"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            voidedAt = rs.instantOrNull("voided_at"),
            version = rs.getLong("version"),
        )

    private fun mayRead(session: CurrentSession) {
        if (PrlPermissions.READ !in session.permissions && PrlPermissions.PAY !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.READ))
        }
    }

    private fun refuse(
        field: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code)))

    companion object {
        const val ENTITY = "payroll_contribution_payment"
        const val KIND = "kind"
        const val STATUS = "status"
        const val MONTH = "month"
        private const val DATE = "date"
        private const val BANK_ACCOUNT = "bankAccountId"
        private const val CURRENCY = "GTQ"
        private const val NUMBER_SERIES = "PCS"
        private const val ENTRY_TYPE = "EG"
        private const val MAX_CONCEPT = 200
        private const val DUE_DAY = 20

        /** The role each share's account comes from (BR-PRL-031): the worker's share, the employer's with INTECAP, IRTRA. */
        private val ROLE = mapOf("E" to "IGSS_EMPLOYEE_PAYABLE", "P" to "IGSS_EMPLOYER_PAYABLE", "I" to "IRTRA_PAYABLE")

        private val CONCEPTS =
            mapOf(
                ContributionKind.IGSS to listOf("IGSS_LABORAL", "IGSS_PATRONAL", "INTECAP"),
                ContributionKind.IRTRA to listOf("IRTRA"),
            )

        /** BR-TAX-017: the 20th of the month after. */
        fun dueDate(month: YearMonth): LocalDate = month.plusMonths(1).atDay(DUE_DAY)

        private const val SELECT =
            "SELECT c.id, c.number, c.kind, c.period_month, c.bank_account_id, c.payment_date, c.amount, c.status, c.entry_id, " +
                "e.number AS entry_number, c.created_by, c.created_at, c.void_reason, c.voided_by, c.voided_at, c.version " +
                "FROM payroll_contribution_payment c LEFT JOIN journal_entry e ON e.tenant_id = c.tenant_id AND e.id = c.entry_id"
    }
}
