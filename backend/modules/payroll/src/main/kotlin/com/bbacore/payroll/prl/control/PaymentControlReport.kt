package com.bbacore.payroll.prl.control

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.CaseOutcome
import com.bbacore.payroll.prl.CaseStage
import com.bbacore.payroll.prl.Computation
import com.bbacore.payroll.prl.LotStatus
import com.bbacore.payroll.prl.PayrollLotService
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-094, BR-PRL-063 (T-PRL-RUN RUN-5): the management payment-control report of one run, read-only. Per employee it sets the net
 * authorised (the recipients' snapshot of the submission, BR-PRL-051), the net in the run's lots, the net the books hold as paid
 * (`payroll_posted_line`, BR-PRL-031) and the difference, with the lots, their payments, the held cases and the people who acted. It
 * writes nothing and takes no lock.
 */
@Service
internal class PaymentControlReport(
    private val jdbc: JdbcClient,
    private val lots: PayrollLotService,
    private val employees: Employees,
    private val actors: ActorDirectory,
    private val bankAccounts: BankAccounts,
) {
    private class Head(
        val run: PaymentControlRun,
        val preparedBy: UUID,
        val preparedAt: Instant?,
        val reviewedBy: UUID?,
        val reviewedAt: Instant?,
        val approvedBy: UUID?,
        val approvedAt: Instant?,
    )

    private class Payment(
        val lotId: UUID?,
        val date: LocalDate,
        val reference: String?,
        val by: UUID,
        val at: Instant,
        val entryNumber: String?,
        val provisionNumber: String?,
    )

    private class File(
        val id: UUID,
        val partnerId: UUID,
        val code: String,
    )

    private class CaseRow(
        val id: UUID,
        val fileId: UUID,
        val stage: CaseStage,
        val outcome: CaseOutcome?,
        val finalNet: Long?,
    )

    @Transactional(readOnly = true)
    fun report(runId: UUID): PaymentControlResponse {
        val head = head(runId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val approved = head.run.status in PaymentControlFigures.APPROVED
        val snapshot = snapshot(runId)
        // A run older than the snapshot (a legacy run) has none: what it was authorised for is its own lines' net.
        val authorised =
            when {
                !approved -> snapshot.mapValues { 0L }
                snapshot.isNotEmpty() -> snapshot
                else -> lots.netsOf(runId).associate { it.fileId to it.net }
            }
        val liveLots = lots.lotsOf(runId).filter { it.status != LotStatus.ANULADO }
        val lines =
            liveLots.flatMap { lot ->
                lots.linesOf(lot.id).map { PaymentControlFigures.LineIn(lot.id, it.fileId, it.net) }
            }
        val posted = posted(runId)
        val cases = cases(runId)
        val files = files(authorised.keys + lines.map { it.fileId } + posted.map { it.fileId } + cases.map { it.fileId })
        val built =
            PaymentControlFigures.build(
                PaymentControlFigures.Input(
                    status = head.run.status,
                    authorised = authorised,
                    lots = liveLots.map { PaymentControlFigures.LotIn(it.id, it.number, it.status) },
                    lines = lines,
                    posted = posted,
                    openCases = cases.filter { it.stage != CaseStage.RESUELTA }.map { it.fileId }.toSet(),
                    order = compareBy<UUID> { files[it]?.code.orEmpty() }.thenBy { it },
                ),
            )
        val payments = payments(runId)
        val partners = employees.byIds(files.values.map { it.partnerId })
        val banks = bankAccounts.find(liveLots.mapNotNull { it.bankAccountId })
        val lotNumber = liveLots.associate { it.id to it.number }
        val names =
            actors.namesOf(
                listOfNotNull(head.preparedBy, head.reviewedBy, head.approvedBy) + payments.map { it.by },
            )

        fun person(
            id: UUID?,
            at: Instant?,
        ) = id?.let { PaymentControlPerson(it, names[it], at) }
        return PaymentControlResponse(
            run = head.run,
            state = built.state,
            people =
                PaymentControlPeople(
                    preparedBy = checkNotNull(person(head.preparedBy, head.preparedAt)),
                    reviewedBy = person(head.reviewedBy, head.reviewedAt),
                    approvedBy = person(head.approvedBy, head.approvedAt),
                    payers = payments.map { PaymentControlPayer(it.lotId?.let(lotNumber::get), it.by, names[it.by], it.at) },
                ),
            lots =
                liveLots.map { lot ->
                    val payment = payments.firstOrNull { it.lotId == lot.id }
                    PaymentControlLot(
                        id = lot.id,
                        number = lot.number,
                        sequence = lot.sequence,
                        status = lot.status,
                        amount = lot.amount,
                        bankAccount = lot.bankAccountId?.let { id -> banks[id]?.let { PaymentControlBank(id, it.name) } },
                        transferReference = payment?.reference,
                        paidOn = payment?.date,
                        entryNumber = payment?.entryNumber,
                        provisionEntryNumber = payment?.provisionNumber,
                    )
                },
            employees =
                built.rows.map { row ->
                    val file = checkNotNull(files[row.fileId]) { "an employee of the report has a labour file" }
                    PaymentControlEmployee(
                        employeeId = row.fileId,
                        code = file.code,
                        name = partners[file.partnerId]?.name,
                        authorised = row.authorised,
                        batched = row.batched,
                        posted = row.posted,
                        difference = row.difference,
                        lots = row.lots,
                    )
                },
            totals = built.totals,
            heldCases =
                cases.map {
                    PaymentControlCase(it.id, it.fileId, files.getValue(it.fileId).code, it.stage, it.outcome, it.finalNet)
                },
        )
    }

    private fun head(runId: UUID): Head? =
        jdbc
            .sql(
                "SELECT r.id, r.number, r.kind, r.status, p.start_date, p.end_date, r.prepared_by, r.created_at, r.reviewed_by, " +
                    "r.reviewed_at, r.approved_by, r.approved_at FROM payroll_run r " +
                    "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = :tenant AND r.id = :run",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                Head(
                    run =
                        PaymentControlRun(
                            id = rs.getObject("id", UUID::class.java),
                            number = rs.getString("number"),
                            kind = RunKind.valueOf(rs.getString("kind")),
                            status = RunStatus.valueOf(rs.getString("status")),
                            periodStart = rs.getObject("start_date", LocalDate::class.java),
                            periodEnd = rs.getObject("end_date", LocalDate::class.java),
                        ),
                    preparedBy = rs.getObject("prepared_by", UUID::class.java),
                    preparedAt = rs.instantOrNull("created_at"),
                    reviewedBy = rs.getObject("reviewed_by", UUID::class.java),
                    reviewedAt = rs.instantOrNull("reviewed_at"),
                    approvedBy = rs.getObject("approved_by", UUID::class.java),
                    approvedAt = rs.instantOrNull("approved_at"),
                )
            }.optional()
            .orElse(null)

    /** The recipients' snapshot of the submission: each employee's net, by labour file. */
    private fun snapshot(runId: UUID): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, net FROM payroll_run_recipient WHERE tenant_id = :tenant AND run_id = :run ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("net") }
            .list()
            .toMap()

    /** What the books hold as paid: the earnings less the deductions of each employee's rows of `payroll_posted_line`, by lot. */
    private fun posted(runId: UUID): List<PaymentControlFigures.PostedIn> =
        jdbc
            .sql(
                "SELECT l.payroll_employee_id, l.lot_id, coalesce(sum(CASE WHEN l.concept = ANY(:gross) THEN l.amount " +
                    "WHEN l.concept = ANY(:deductions) THEN -l.amount ELSE 0 END), 0) AS net FROM payroll_posted_line l " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = :run GROUP BY l.payroll_employee_id, l.lot_id " +
                    "ORDER BY l.payroll_employee_id, l.lot_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
            .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
            .query { rs, _ ->
                PaymentControlFigures.PostedIn(
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getObject("lot_id", UUID::class.java),
                    rs.getLong("net"),
                )
            }.list()

    /** The run's live held cases (a taken-back mark is not live), by employee code then id. */
    private fun cases(runId: UUID): List<CaseRow> =
        jdbc
            .sql(
                "SELECT c.id, c.payroll_employee_id, c.stage, c.outcome, c.final_net FROM payroll_held_case c " +
                    "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id " +
                    "WHERE c.tenant_id = :tenant AND c.run_id = :run AND c.removed_at IS NULL ORDER BY f.employee_code, c.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                CaseRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    CaseStage.valueOf(rs.getString("stage")),
                    rs.getString("outcome")?.let(CaseOutcome::valueOf),
                    rs.getLong("final_net").takeUnless { rs.wasNull() },
                )
            }.list()

    /** The run's live payments (a voided one is not live) with their NOM and PROV entries, by lot's sequence then time. */
    private fun payments(runId: UUID): List<Payment> =
        jdbc
            .sql(
                "SELECT y.lot_id, y.payment_date, y.transfer_reference, y.created_by, y.created_at, e.number AS entry_number, " +
                    "(SELECT pe.number FROM journal_entry pe WHERE pe.tenant_id = y.tenant_id AND pe.document_type = 'PAYROLL_LOT' " +
                    "AND pe.document_id = y.lot_id AND pe.status = 'POSTED' ORDER BY pe.id LIMIT 1) AS provision_number " +
                    "FROM payroll_payment y JOIN journal_entry e ON e.tenant_id = y.tenant_id AND e.id = y.entry_id " +
                    "LEFT JOIN payroll_lot t ON t.tenant_id = y.tenant_id AND t.id = y.lot_id " +
                    "WHERE y.tenant_id = :tenant AND y.run_id = :run AND y.status = 'PAGADO' " +
                    "ORDER BY t.sequence NULLS FIRST, y.created_at, y.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                Payment(
                    lotId = rs.getObject("lot_id", UUID::class.java),
                    date = rs.getObject("payment_date", LocalDate::class.java),
                    reference = rs.getString("transfer_reference"),
                    by = rs.getObject("created_by", UUID::class.java),
                    at = checkNotNull(rs.instantOrNull("created_at")),
                    entryNumber = rs.getString("entry_number"),
                    provisionNumber = rs.getString("provision_number"),
                )
            }.list()

    private fun files(ids: Collection<UUID>): Map<UUID, File> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, employee_id, employee_code FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                File(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("employee_id", UUID::class.java),
                    rs.getString("employee_code"),
                )
            }.list()
            .associateBy { it.id }
    }
}
