package com.bbacore.purchasing.pay

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.api.PettyCashFundHolds
import com.bbacore.treasury.api.PettyCashFunds
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-049, UC-PAY-065, UC-PAY-066 (slice 14c-3; BR-PAY-048): the vouchers of a petty-cash fund. A voucher is what the fund's custodian
 * spent from the cash in the box; it posts nothing. Only the custodian records and discards them; the open ones together never exceed
 * the fund's amount; a petty-cash expense report (UC-PAY-043) asks to replenish a set of them. Plain SQL under the fund's lock; the
 * database keeps the same rules (migration `pay_petty_cash`: `petty_cash_voucher_guard`, the deferred `petty_cash_voucher_agrees`).
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order"): the fund, then the voucher.
 */
@Service
internal class PettyCashVoucherService(
    private val jdbc: JdbcClient,
    private val funds: PettyCashFunds,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val noteAccounts: NoteAccountChecks,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val fundId: UUID,
        val voucherNo: Int,
        val voucherDate: LocalDate,
        val description: String,
        val documentKind: PettyCashDocumentKind,
        val documentRef: String,
        val issuerNit: String?,
        val issuerName: String?,
        val accountId: UUID,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val amount: Long,
        val status: PettyCashVoucherStatus,
        val reportId: UUID?,
        val discardReason: String?,
        val discardedAt: Instant?,
        val discardedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    // ---- UC-PAY-049 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-049. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: PettyCashVoucherFilter,
    ): ListResponse<PettyCashVoucherResponse> {
        val conditions = mutableListOf("v.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.fundId?.let {
            conditions += "v.fund_id = :fund"
            params["fund"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "v.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.q?.let {
            conditions += "(v.document_ref ILIKE :q ESCAPE '\\' OR v.description ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val order =
            request.sort.joinToString(", ") { key: SortKey ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "voucherDate" -> "v.voucher_date$d, v.voucher_no$d"
                    "amount" -> "v.amount$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", v.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM petty_cash_voucher v WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-049, one voucher. */
    @Transactional(readOnly = true)
    fun get(id: UUID): PettyCashVoucherResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    // ---- UC-PAY-065 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-065, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun record(
        command: PettyCashVoucherCommand,
        session: CurrentSession,
    ): PettyCashVoucherResponse {
        val tenant = TenantContext.require()
        // Step 3: the fund, locked (E2); active (E4); the caller is its custodian (E3).
        val fund =
            funds.lock(command.fundId)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(FUND_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (fund.custodianUserId != session.userId) throw ApiException(PayErrorCode.PAY_FUND_NOT_CUSTODIAN, mapOf("fund" to fund.name))
        if (!fund.active) throw ApiException(PayErrorCode.PAY_FUND_NOT_ACTIVE, mapOf("status" to fund.status))
        // Step 4: the date, the dimension values and the account, shared (E5, E6).
        val errors = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        if (command.voucherDate.isAfter(today)) {
            errors +=
                FieldError(VOUCHER_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
        }
        val dims = noteAccounts.dimensionsOf(command.branchId, command.costCenterId, command.businessLineId, command.projectId, errors)
        if (dims != null) noteAccounts.account(command.accountId, dims, errors)
        noteAccounts.throwIfAny(errors)
        // Step 5: the open vouchers stay within the fund's amount (E7).
        val open = openAmount(fund.id)
        if (open + command.amount > fund.amount) {
            throw ApiException(PayErrorCode.PAY_FUND_OVER_AMOUNT, mapOf("available" to (fund.amount - open), "amount" to fund.amount))
        }
        // Step 6: the number under the fund's lock and the voucher.
        val number =
            jdbc
                .sql("SELECT coalesce(max(voucher_no), 0) + 1 FROM petty_cash_voucher WHERE tenant_id = :tenant AND fund_id = :fund")
                .param("tenant", tenant)
                .param("fund", fund.id)
                .query(Int::class.java)
                .single()
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO petty_cash_voucher (id, tenant_id, fund_id, voucher_no, voucher_date, description, document_kind, " +
                    "document_ref, issuer_nit, issuer_name, account_id, branch_id, cost_center_id, business_line_id, project_id, amount, " +
                    "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :fund, :no, :date, :description, :kind, " +
                    ":ref, :nit, :issuer, :account, :branch, :costCenter, :businessLine, :project, :amount, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "fund" to fund.id,
                    "no" to number,
                    "date" to command.voucherDate,
                    "description" to command.description,
                    "kind" to command.documentKind.name,
                    "ref" to command.documentRef,
                    "nit" to command.issuerNit,
                    "issuer" to command.issuerName,
                    "account" to command.accountId,
                    "branch" to command.branchId,
                    "costCenter" to command.costCenterId,
                    "businessLine" to command.businessLineId,
                    "project" to command.projectId,
                    "amount" to command.amount,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "petty_cash_voucher.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "fund" to fund.name,
                        "voucherNo" to number,
                        "voucherDate" to command.voucherDate.toString(),
                        "documentRef" to command.documentRef,
                        "account" to accounts.find(listOf(command.accountId))[command.accountId]?.code,
                        "amount" to command.amount,
                        "status" to PettyCashVoucherStatus.ABIERTO.name,
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-PAY-066 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-066. The step and flow numbers are the use case's. */
    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PettyCashVoucherResponse {
        // Step 3: the fund first (the lock order), then the voucher (E2).
        val fundId = find(id, lock = false)?.fundId ?: throw notFound()
        val fund = checkNotNull(funds.lock(fundId)) { "a voucher's fund exists (a foreign key)" }
        val row = find(id, lock = true) ?: throw notFound()
        // E3
        if (fund.custodianUserId != session.userId) throw ApiException(PayErrorCode.PAY_FUND_NOT_CUSTODIAN, mapOf("fund" to fund.name))
        if (row.status != PettyCashVoucherStatus.ABIERTO) {
            throw ApiException(PayErrorCode.PAY_VOUCHER_STATUS_INVALID, mapOf("status" to row.status.name)) // E4
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE petty_cash_voucher SET status = 'DESCARTADO', discard_reason = :reason, discarded_at = :now, " +
                        "discarded_by = :user, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the voucher was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "petty_cash_voucher.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("fund" to fund.name, "voucherNo" to row.voucherNo, "status" to row.status.name, "amount" to row.amount),
                after =
                    mapOf(
                        "fund" to fund.name,
                        "voucherNo" to row.voucherNo,
                        "status" to PettyCashVoucherStatus.DESCARTADO.name,
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** Cents: the fund's open vouchers, `ABIERTO` and `EN_REPOSICION`. */
    private fun openAmount(fundId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(amount), 0) FROM petty_cash_voucher WHERE tenant_id = :tenant AND fund_id = :fund " +
                    "AND status IN ('ABIERTO', 'EN_REPOSICION')",
            ).param("tenant", TenantContext.require())
            .param("fund", fundId)
            .query(Long::class.java)
            .single()

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM petty_cash_voucher v WHERE v.tenant_id = :tenant AND v.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            fundId = rs.getObject("fund_id", UUID::class.java),
            voucherNo = rs.getInt("voucher_no"),
            voucherDate = rs.getObject("voucher_date", LocalDate::class.java),
            description = rs.getString("description"),
            documentKind = PettyCashDocumentKind.valueOf(rs.getString("document_kind")),
            documentRef = rs.getString("document_ref"),
            issuerNit = rs.getString("issuer_nit"),
            issuerName = rs.getString("issuer_name"),
            accountId = rs.getObject("account_id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            projectId = rs.getObject("project_id", UUID::class.java),
            amount = rs.getLong("amount"),
            status = PettyCashVoucherStatus.valueOf(rs.getString("status")),
            reportId = rs.getObject("report_id", UUID::class.java),
            discardReason = rs.getString("discard_reason"),
            discardedAt = rs.instantOrNull("discarded_at"),
            discardedBy = rs.getObject("discarded_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private class ReportFacts(
        val id: UUID,
        val number: String,
        val status: ExpenseReportStatus,
    )

    private fun reportFacts(ids: Collection<UUID>): Map<UUID, ReportFacts> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql("SELECT id, number, status FROM expense_report WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    ReportFacts(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        ExpenseReportStatus.valueOf(rs.getString("status")),
                    )
                }.list()
                .associateBy { it.id }
        }

    private fun responses(rows: List<Row>): List<PettyCashVoucherResponse> {
        if (rows.isEmpty()) return emptyList()
        val fundMap =
            jdbc
                .sql("SELECT id, name, status FROM petty_cash_fund WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rows.map { it.fundId }.distinct().toTypedArray()))
                .query { rs, _ -> VoucherFundRef(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("status")) }
                .list()
                .associateBy { it.id }
        val accountMap = accounts.find(rows.map { it.accountId }.distinct())

        fun dimensionsOf(
            kind: DimensionKind,
            pick: (Row) -> UUID?,
        ) = dimensions.find(kind, rows.mapNotNull(pick).distinct())
        val branches = dimensionsOf(DimensionKind.BRANCH) { it.branchId }
        val costCenters = dimensionsOf(DimensionKind.COST_CENTER) { it.costCenterId }
        val businessLines = dimensionsOf(DimensionKind.BUSINESS_LINE) { it.businessLineId }
        val projects = dimensionsOf(DimensionKind.PROJECT) { it.projectId }
        val reports = reportFacts(rows.mapNotNull { it.reportId }.distinct())
        val people = actors.namesOf(rows.mapNotNull { it.discardedBy }.toSet())

        fun ref(value: DimensionRef?) = value?.let { InvoiceDimensionRef(it.id, it.code, it.name, it.active) }
        return rows.map { row ->
            val account = accountMap.getValue(row.accountId)
            PettyCashVoucherResponse(
                id = row.id,
                fund = fundMap.getValue(row.fundId),
                voucherNo = row.voucherNo,
                voucherDate = row.voucherDate,
                description = row.description,
                documentKind = row.documentKind,
                documentRef = row.documentRef,
                issuerNit = row.issuerNit,
                issuerName = row.issuerName,
                account = InvoiceAccountRef(account.id, account.code, account.name),
                branch = checkNotNull(ref(branches[row.branchId])) { "a foreign key" },
                costCenter = ref(row.costCenterId?.let { costCenters[it] }),
                businessLine = ref(row.businessLineId?.let { businessLines[it] }),
                project = ref(row.projectId?.let { projects[it] }),
                amount = row.amount,
                status = row.status,
                report = row.reportId?.let { reports[it] }?.let { VoucherReportRef(it.id, it.number, it.status) },
                discardReason = row.discardReason,
                discardedAt = row.discardedAt,
                discardedBy = row.discardedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "petty_cash_voucher"
        const val FUND_ID = "fundId"
        const val VOUCHER_DATE = "voucherDate"
        private const val COLUMNS =
            "v.id, v.fund_id, v.voucher_no, v.voucher_date, v.description, v.document_kind, v.document_ref, v.issuer_nit, v.issuer_name, " +
                "v.account_id, v.branch_id, v.cost_center_id, v.business_line_id, v.project_id, v.amount, v.status, v.report_id, " +
                "v.discard_reason, v.discarded_at, v.discarded_by, v.version, v.created_at, v.created_by, v.updated_at, v.updated_by"
    }
}

/**
 * What treasury asks of a fund before it changes it (UC-TRE-035): the vouchers still open, and the reports and restoring payments of
 * the fund that wait for approval. Read under the fund's lock, which the caller holds.
 */
@Component
internal class PettyCashFundOpenWork(
    private val jdbc: JdbcClient,
) : PettyCashFundHolds {
    override fun openVouchers(fundId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(amount), 0) FROM petty_cash_voucher WHERE tenant_id = :tenant AND fund_id = :fund " +
                    "AND status IN ('ABIERTO', 'EN_REPOSICION')",
            ).param("tenant", TenantContext.require())
            .param("fund", fundId)
            .query(Long::class.java)
            .single()

    override fun hasPendingDocuments(fundId: UUID): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM expense_report WHERE tenant_id = :tenant AND fund_id = :fund " +
                    "AND status = 'PENDIENTE_APROBACION') OR EXISTS (SELECT 1 FROM supplier_payment_line l " +
                    "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id WHERE l.tenant_id = :tenant " +
                    "AND l.kind = 'FONDO' AND l.fund_id = :fund AND p.status = 'PENDIENTE_APROBACION')",
            ).param("tenant", TenantContext.require())
            .param("fund", fundId)
            .query(Boolean::class.java)
            .single()
}
