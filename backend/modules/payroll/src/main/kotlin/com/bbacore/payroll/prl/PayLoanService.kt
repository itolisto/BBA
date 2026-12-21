package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * UC-PRL-055 (the loans) and the movements of a loan's balance (BR-PRL-046, BR-PRL-032): a run's close lowers it, a void restores it.
 * The balance is document state, not a counter: it moves only by an atomic conditional update (`balance - :x WHERE balance >= :x`,
 * `balance + :x`), the loans locked in id order (UC-PRL-049, UC-PRL-025).
 */
@Service
internal class PayLoanService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-PRL-055 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        statuses: List<String>,
        employeeId: UUID?,
    ): LoanListResponse {
        val conditions = mutableListOf("l.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (statuses.isNotEmpty()) {
            conditions += "l.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *statuses.toTypedArray())
        }
        employeeId?.let {
            conditions += "l.payroll_employee_id = :employee"
            params["employee"] = it
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "l.id").joinToString()
        val rows =
            jdbc
                .sql(
                    "SELECT l.id, l.payroll_employee_id, f.employee_code, l.principal, l.instalment, l.balance, l.authorisation, " +
                        "l.change_id, l.status, l.created_at FROM payroll_loan l " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    val fileId = rs.getObject("payroll_employee_id", UUID::class.java)
                    LoanResponse(
                        id = rs.getObject("id", UUID::class.java),
                        employee = FileRef(fileId, rs.getString("employee_code")),
                        principal = rs.getLong("principal"),
                        instalment = rs.getLong("instalment"),
                        balance = rs.getLong("balance"),
                        recovered = rs.getLong("principal") - rs.getLong("balance"),
                        authorisation = rs.getString("authorisation"),
                        changeId = rs.getObject("change_id", UUID::class.java),
                        status = LoanStatus.valueOf(rs.getString("status")),
                        createdAt = rs.instant("created_at"),
                    )
                }.list()
        return LoanListResponse(rows.take(request.size), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "createdAt" -> "l.created_at"
                "balance" -> "l.balance"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    /** UC-PRL-005: the file's loans, newest first. */
    fun ofFile(fileId: UUID): List<LoanResponse> =
        jdbc
            .sql(
                "SELECT l.id, f.employee_code, l.principal, l.instalment, l.balance, l.authorisation, " +
                    "l.change_id, l.status, l.created_at " +
                    "FROM payroll_loan l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = :file ORDER BY l.created_at DESC, l.id",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ ->
                LoanResponse(
                    id = rs.getObject("id", UUID::class.java),
                    employee = FileRef(fileId, rs.getString("employee_code")),
                    principal = rs.getLong("principal"),
                    instalment = rs.getLong("instalment"),
                    balance = rs.getLong("balance"),
                    recovered = rs.getLong("principal") - rs.getLong("balance"),
                    authorisation = rs.getString("authorisation"),
                    changeId = rs.getObject("change_id", UUID::class.java),
                    status = LoanStatus.valueOf(rs.getString("status")),
                    createdAt = rs.instant("created_at"),
                )
            }.list()

    // ---- the movements ------------------------------------------------------------------------------------------------------

    /** What a run's `PRESTAMO_ABONO` lines say each employee owes now: file id to line amount, in the file's id order. */
    fun runLines(runId: UUID): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, sum(amount) AS amount FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run " +
                    "AND concept = 'PRESTAMO_ABONO' GROUP BY payroll_employee_id ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()

    private class Active(
        val id: UUID,
        val fileId: UUID,
        val balance: Long,
        val instalment: Long,
        val code: String,
    )

    /**
     * UC-PRL-049 step 4: locks the `ACTIVO` loans of the run's employees in id order, compares each instalment capped at its balance
     * with the run's line and answers the codes of the employees that differ (the close refuses, `PRL_DEDUCTION_CHANGED`); otherwise
     * lowers each balance by its line (`SALDADO` at 0) and writes one `payroll_loan.update` event each.
     */
    fun lowerForClose(
        runId: UUID,
        userId: UUID,
    ): List<String> = lowerForLines(runLines(runId), runId, userId)

    /** BR-PRL-060 (RUN-4): the loan instalments the preparer overrode for the settlement [runId], by labour file. */
    private fun overrides(runId: UUID): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, loan_amount FROM payroll_run_deduction WHERE tenant_id = :tenant AND run_id = :run " +
                    "AND loan_amount IS NOT NULL ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("loan_amount") }
            .list()
            .toMap()

    /** What a lot's `PRESTAMO_ABONO` lines say each of its employees owes now (T-PRL-RUN RUN-1: a lot's payment lowers its own loans). */
    fun lotLines(lotId: UUID): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, sum(amount) AS amount FROM payroll_lot_lines(:tenant, :lot) " +
                    "WHERE concept = 'PRESTAMO_ABONO' GROUP BY payroll_employee_id ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()

    /** [lowerForClose] over the given lines (a run's, or a lot's). */
    fun lowerForLines(
        lines: Map<UUID, Long>,
        runId: UUID,
        userId: UUID,
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val active = lockActive(lines.keys)
        val differing = sortedSetOf<String>()
        val byFile = active.associateBy { it.fileId }
        val overrides = overrides(runId)
        for ((fileId, amount) in lines) {
            val loan = byFile[fileId]
            // BR-PRL-060: the month's override of the instalment (0 up to the balance) is what the run's line says; else the standing one.
            val expected =
                overrides[fileId]?.takeIf { loan != null && it <= loan.balance } ?: loan?.let { minOf(it.instalment, it.balance) }
            if (loan == null || expected != amount) {
                differing += loan?.code ?: codeOf(fileId)
            }
        }
        if (differing.isNotEmpty()) return differing.toList()
        for (loan in active) move(loan, -lines.getValue(loan.fileId), runId, "close", userId)
        return emptyList()
    }

    /**
     * UC-PRL-025: restores the balance each loan lost at the run's close, by the run's line of its employee (a `SALDADO` loan whose
     * balance rises is `ACTIVO` again); the loans are locked in id order. An employee with no loan of the run's (never possible for a
     * closed run) is skipped.
     */
    fun restoreForVoid(
        runId: UUID,
        closedAt: Instant,
        userId: UUID,
    ) = restoreForLines(runLines(runId), runId, closedAt, userId)

    /** [restoreForVoid] over the given lines (a run's, or a voided lot payment's). */
    fun restoreForLines(
        lines: Map<UUID, Long>,
        runId: UUID,
        closedAt: Instant,
        userId: UUID,
    ) {
        if (lines.isEmpty()) return
        for (loan in lockLoansOf(lines.keys, closedAt)) move(loan, lines.getValue(loan.fileId), runId, "void", userId)
    }

    private fun lockActive(files: Collection<UUID>): List<Active> =
        jdbc
            .sql(
                "SELECT l.id, l.payroll_employee_id, l.balance, l.instalment, f.employee_code FROM payroll_loan l " +
                    "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = ANY(:files) AND l.status = 'ACTIVO' " +
                    "ORDER BY l.id FOR UPDATE OF l",
            ).param("tenant", TenantContext.require())
            .param("files", SqlArrayValue("uuid", *files.toTypedArray()))
            .query { rs, _ -> activeOf(rs) }
            .list()

    /** The loans a close lowered: the run's line belongs to the file's newest loan that already existed when the run was closed. */
    private fun lockLoansOf(
        files: Collection<UUID>,
        closedAt: Instant,
    ): List<Active> =
        jdbc
            .sql(
                "SELECT DISTINCT ON (l.payroll_employee_id) l.id, l.payroll_employee_id, l.balance, l.instalment, f.employee_code " +
                    "FROM payroll_loan l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = ANY(:files) AND l.created_at <= :closedAt " +
                    "ORDER BY l.payroll_employee_id, l.created_at DESC, l.id",
            ).param("tenant", TenantContext.require())
            .param("files", SqlArrayValue("uuid", *files.toTypedArray()))
            .param("closedAt", closedAt.toSqlTimestamp())
            .query { rs, _ -> activeOf(rs) }
            .list()
            .sortedBy { it.id }
            .also { loans ->
                // Lock in id order (the close's order), after the rows were chosen.
                jdbc
                    .sql("SELECT id FROM payroll_loan WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR UPDATE")
                    .param("tenant", TenantContext.require())
                    .param("ids", SqlArrayValue("uuid", *loans.map { it.id }.toTypedArray()))
                    .query(UUID::class.java)
                    .list()
            }

    private fun activeOf(rs: java.sql.ResultSet) =
        Active(
            id = rs.getObject("id", UUID::class.java),
            fileId = rs.getObject("payroll_employee_id", UUID::class.java),
            balance = rs.getLong("balance"),
            instalment = rs.getLong("instalment"),
            code = rs.getString("employee_code"),
        )

    private fun codeOf(fileId: UUID): String =
        jdbc
            .sql("SELECT employee_code FROM payroll_employee WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", fileId)
            .query(String::class.java)
            .single()

    /** One atomic conditional update of the balance by [delta] (negative at a close), the status following it, and its audit event. */
    private fun move(
        loan: Active,
        delta: Long,
        runId: UUID,
        why: String,
        userId: UUID,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_loan SET balance = balance + :delta, " +
                        "status = CASE WHEN balance + :delta = 0 THEN 'SALDADO' ELSE 'ACTIVO' END, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND balance + :delta >= 0",
                ).param("delta", delta)
                .param("now", now)
                .param("user", userId)
                .param("tenant", TenantContext.require())
                .param("id", loan.id)
                .update()
        check(updated == 1) { "the loan was locked and its line checked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(userId),
                action = "payroll_loan.update",
                entityType = ENTITY,
                entityId = loan.id,
                before = mapOf("balance" to loan.balance),
                after = mapOf("balance" to loan.balance + delta, "run" to runId.toString(), "on" to why),
            ),
        )
    }

    companion object {
        const val ENTITY = "payroll_loan"
    }
}
