package com.bbacore.payroll.prl

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostedEntry
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.payroll.prl.operator.OperatorMakers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * T-PRL-RUN RUN-1 (BR-PRL-051, BR-PRL-053): the recipients' snapshot a submission takes, the makers of a run, the payment lots an approval
 * and a released case make, their posting where no payment is made (a zero lot) and the provisions' entry of a paid lot, and the lot's
 * page (UC-PRL-074). Every method joins the caller's transaction, which holds the period and the run (the run's service locks them).
 * The database proves each fact again for every writer (`V20261219050000__prl_run_lots_v338`).
 */
@Service
internal class PayrollLotService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val actors: ActorDirectory,
    private val employees: Employees,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val bankAccounts: BankAccounts,
    private val control: PersonnelControl,
    private val advanceLedger: PayrollAdvanceLedger,
    private val salaryAdvances: ObjectProvider<SalaryAdvances>,
    private val operatorMakers: OperatorMakers,
) {
    /** One employee of a run with the net of its lines and the labour file's method. */
    internal class Net(
        val fileId: UUID,
        val partnerId: UUID,
        val code: String,
        val fileMethod: PaymentMethod,
        val net: Long,
    )

    /** One row of the recipients' snapshot, or the payment instruction of a lot's line. */
    internal class Instruction(
        val fileId: UUID,
        val code: String,
        val method: PaymentMethod,
        val bankName: String?,
        val accountType: String?,
        val accountNumber: String?,
        val net: Long,
    )

    internal class LotRow(
        val id: UUID,
        val runId: UUID,
        val number: String,
        val sequence: Int,
        val status: LotStatus,
        val amount: Long,
        val bankAccountId: UUID?,
        val createdBy: UUID,
        val createdAt: Instant,
        val version: Long,
    )

    internal class LotLine(
        val fileId: UUID,
        val partnerId: UUID,
        val code: String,
        val source: String,
        val heldCaseId: UUID?,
        val method: PaymentMethod,
        val bankName: String?,
        val accountType: String?,
        val accountNumber: String?,
        val net: Long,
    )

    // ---- the snapshot (UC-PRL-021) --------------------------------------------------------------------------------------------

    /** Each employee of [runId] with the net of its lines (the gross concepts less the deductions) and its file's method, by code. */
    internal fun netsOf(runId: UUID): List<Net> =
        jdbc
            .sql(
                "SELECT f.id AS file_id, f.employee_id, f.employee_code, f.payment_method, sum(CASE WHEN l.concept = " +
                    "ANY(:gross) THEN l.amount " +
                    "WHEN l.concept = ANY(:deductions) THEN -l.amount ELSE 0 END) AS net " +
                    "FROM payroll_run_line l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = :run GROUP BY f.id, f.employee_id, f.employee_code, f.payment_method " +
                    "ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
            .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
            .query { rs, _ ->
                Net(
                    rs.getObject("file_id", UUID::class.java),
                    rs.getObject("employee_id", UUID::class.java),
                    rs.getString("employee_code"),
                    PaymentMethod.valueOf(rs.getString("payment_method")),
                    rs.getLong("net"),
                )
            }.list()

    /**
     * What an employee's instruction is now: a transfer (every employee of an advance, those of the file otherwise) names the bank
     * details of the employee's record; a transfer of a zero net with no details is recorded as a cheque, which pays nothing.
     */
    private fun desired(
        net: Net,
        partner: EmployeeRef?,
        advance: Boolean,
    ): Instruction {
        val transfer = advance || net.fileMethod == PaymentMethod.TRANSFERENCIA
        val details = partner?.bankName != null && partner.bankAccountType != null && partner.bankAccountNumber != null
        return if (transfer && details) {
            Instruction(
                net.fileId,
                net.code,
                PaymentMethod.TRANSFERENCIA,
                partner?.bankName,
                partner?.bankAccountType,
                partner?.bankAccountNumber,
                net.net,
            )
        } else {
            Instruction(net.fileId, net.code, PaymentMethod.CHEQUE, null, null, null, net.net)
        }
    }

    private fun mustBeVerified(
        net: Net,
        partner: EmployeeRef?,
        advance: Boolean,
    ) = (advance || net.fileMethod == PaymentMethod.TRANSFERENCIA) && net.net > 0 && partner?.bankVerified != true

    /**
     * UC-PRL-021: replaces the run's snapshot with one row for each employee, read from the employees' records locked in id order. A
     * transfer recipient with a net above 0 whose details are not verified refuses the submission (`PRL_BANK_NOT_VERIFIED`, BR-SUP-023).
     */
    fun takeSnapshot(
        run: PayrollRunService.Run,
        actor: UUID,
    ) {
        val advance = run.kind == RunKind.ANTICIPO
        jdbc
            .sql("DELETE FROM payroll_run_recipient WHERE tenant_id = :tenant AND run_id = :run")
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .update()
        val nets = netsOf(run.id)
        val partners = employees.lockAll(nets.map { it.partnerId })
        val unverified = nets.filter { mustBeVerified(it, partners[it.partnerId], advance) }.map { it.code }
        if (unverified.isNotEmpty()) {
            throw ApiException(
                PrlErrorCode.PRL_BANK_NOT_VERIFIED,
                mapOf("employees" to unverified.take(MAX_LISTED)),
            )
        }
        val now = clock.instant().toSqlTimestamp()
        nets.forEach { net ->
            val row = desired(net, partners[net.partnerId], advance)
            jdbc
                .sql(
                    "INSERT INTO payroll_run_recipient (tenant_id, run_id, payroll_employee_id, method, bank_name, account_type, " +
                        "account_number, net, created_at, created_by) VALUES (:tenant, :run, :file, :method, :bank, :type, :account, " +
                        ":net, :now, :user)",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("file", row.fileId)
                .param("method", row.method.name)
                .param("bank", row.bankName)
                .param("type", row.accountType)
                .param("account", row.accountNumber)
                .param("net", row.net)
                .param("now", now)
                .param("user", actor)
                .update()
        }
    }

    /** The run's snapshot, by employee code. */
    internal fun recipients(runId: UUID): List<Instruction> =
        jdbc
            .sql(
                "SELECT q.payroll_employee_id, f.employee_code, q.method, q.bank_name, q.account_type, q.account_number, q.net " +
                    "FROM payroll_run_recipient q JOIN payroll_employee f ON f.tenant_id = q.tenant_id AND f.id = q.payroll_employee_id " +
                    "WHERE q.tenant_id = :tenant AND q.run_id = :run ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                Instruction(
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getString("employee_code"),
                    PaymentMethod.valueOf(rs.getString("method")),
                    rs.getString("bank_name"),
                    rs.getString("account_type"),
                    rs.getString("account_number"),
                    rs.getLong("net"),
                )
            }.list()

    /**
     * UC-PRL-022 E8 (BR-PRL-051): the codes of the employees whose payment method or verified bank details are not what the snapshot
     * holds, the employees' records locked in id order. Empty when every recipient stands.
     */
    fun changedRecipients(run: PayrollRunService.Run): List<String> {
        val advance = run.kind == RunKind.ANTICIPO
        val stored = recipients(run.id).associateBy { it.fileId }
        val nets = netsOf(run.id).filter { it.fileId in stored }
        val partners = employees.lockAll(nets.map { it.partnerId })
        return nets
            .filter { net ->
                val was = stored.getValue(net.fileId)
                val now = desired(net, partners[net.partnerId], advance)
                was.method != now.method ||
                    was.bankName != now.bankName ||
                    was.accountType != now.accountType ||
                    was.accountNumber != now.accountNumber ||
                    was.net != net.net ||
                    mustBeVerified(net, partners[net.partnerId], advance)
            }.map { it.code }
    }

    // ---- the makers (BR-PRL-053) ----------------------------------------------------------------------------------------------

    /**
     * The run's makers (BR-PRL-053): its preparer, everyone who proposed a pay change that took effect in its period for an employee of
     * it, and the movements' and declarations' recorders T-PRL-HR reports, the savers of its cards and the generator of its latest operator report
     * (RUN-5, `OperatorMakers`). Recorded once (a later recomputation only adds); the
     * submission notes them as editors of the round.
     */
    fun recordMakers(run: PayrollRunService.Run): Set<UUID> {
        val found = mutableSetOf<Pair<UUID, String>>(run.preparedBy to "PREPARER")
        jdbc
            .sql(
                "SELECT DISTINCT c.proposed_by FROM payroll_pay_change c WHERE c.tenant_id = :tenant AND c.status = 'APROBADO' " +
                    "AND c.effective_from BETWEEN :start AND :end AND c.payroll_employee_id IN (SELECT DISTINCT l.payroll_employee_id " +
                    "FROM payroll_run_line l WHERE l.tenant_id = :tenant AND l.run_id = :run) ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("start", run.periodStart)
            .param("end", run.periodEnd)
            .param("run", run.id)
            .query(UUID::class.java)
            .list()
            .filterNotNull()
            .forEach { found.add(it to "PAY_CHANGE") }
        control.makers(run.periodId, run.frequency).forEach { found.add(it.userId to it.source) }
        // RUN-3 (BR-PRL-057): who saved a monthly entry the run holds (frozen into it by this submission).
        jdbc
            .sql(
                "SELECT DISTINCT saved_by FROM payroll_monthly_entry WHERE tenant_id = :tenant AND run_id = :run AND status = 'EN_PLANILLA' ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .query(UUID::class.java)
            .list()
            .filterNotNull()
            .forEach { found.add(it to "MONTHLY_ENTRY") }
        // RUN-4 (BR-PRL-053): who saved a deduction, a salary advance decision or the operator's ISR was recorded at the save.
        jdbc
            .sql(
                "SELECT user_id, source FROM payroll_run_maker WHERE tenant_id = :tenant AND run_id = :run AND source IN ('DEDUCTION', 'ISR')",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .query { rs, _ -> rs.getObject("user_id", UUID::class.java) to rs.getString("source") }
            .list()
            .forEach { found.add(it) }
        // RUN-5 (BR-PRL-053, BR-PRL-062): the saver of each card of the run and the generator of its latest operator report.
        operatorMakers.of(run.id).forEach { found.add(it) }
        found.forEach { (user, source) ->
            jdbc
                .sql(
                    "INSERT INTO payroll_run_maker (tenant_id, run_id, user_id, source, created_at) VALUES (:tenant, " +
                        ":run, :user, :source, :now) " +
                        "ON CONFLICT DO NOTHING",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("user", user)
                .param("source", source)
                .param("now", clock.instant().toSqlTimestamp())
                .update()
        }
        return found.map { it.first }.toSet()
    }

    /**
     * The run's makers with the source each was recorded for: `PREPARER` when the person is the preparer (who often declares the control
     * and records movements too: the preparer's own refusal is the one he has always had), else the first source in alphabetical order.
     */
    fun makersOf(runId: UUID): Map<UUID, String> =
        jdbc
            .sql("SELECT user_id, source FROM payroll_run_maker WHERE tenant_id = :tenant AND run_id = :run ORDER BY user_id, source")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("user_id", UUID::class.java) to rs.getString("source") }
            .list()
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, sources) -> sources.firstOrNull { it == "PREPARER" } ?: sources.first() }

    /** The people who answered or released a held case of the run (BR-PRL-040: barred from paying). */
    fun caseDeciders(runId: UUID): Set<UUID> =
        jdbc
            .sql(
                "SELECT answered_by FROM payroll_held_case WHERE tenant_id = :tenant AND run_id = :run AND answered_by IS NOT NULL " +
                    "UNION SELECT released_by FROM payroll_held_case WHERE tenant_id = :tenant AND run_id = :run AND released_by IS NOT NULL",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query(UUID::class.java)
            .list()
            .filterNotNull()
            .toSet()

    // ---- the lots -----------------------------------------------------------------------------------------------------------

    /** The lots of [runId], oldest first. */
    internal fun lotsOf(runId: UUID): List<LotRow> =
        jdbc
            .sql("$SELECT_LOT WHERE t.tenant_id = :tenant AND t.run_id = :run ORDER BY t.sequence, t.id")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> lotOf(rs) }
            .list()

    /**
     * Locks the run's lots in id order, `FOR NO KEY UPDATE`: the one lock order of everything that moves a lot, taken by a lot's payment, the
     * void of a payment, a case's release and the drop of the lots by a return: the period, the run (`PayrollRunService.lockRun`), the run's
     * held cases (one at a time, by id), then its lots here, then the employees of the lines (`Employees.lockAll`, id order), the loans and
     * applications, the bank account, the bank references and the posting. The run's own lock already serialises two writers of one run;
     * the order keeps a path that reaches a lot first from taking the rows against it (the migration's header says the same).
     */
    internal fun lockLotsOf(runId: UUID) {
        jdbc
            .sql("SELECT id FROM payroll_lot WHERE tenant_id = :tenant AND run_id = :run ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query(UUID::class.java)
            .list()
    }

    internal fun lot(
        id: UUID,
        lock: Boolean,
    ): LotRow? =
        jdbc
            .sql("$SELECT_LOT WHERE t.tenant_id = :tenant AND t.id = :id" + if (lock) " FOR NO KEY UPDATE OF t" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> lotOf(rs) }
            .optional()
            .orElse(null)

    private fun lotOf(rs: java.sql.ResultSet) =
        LotRow(
            id = rs.getObject("id", UUID::class.java),
            runId = rs.getObject("run_id", UUID::class.java),
            number = rs.getString("number"),
            sequence = rs.getInt("sequence"),
            status = LotStatus.valueOf(rs.getString("status")),
            amount = rs.getLong("amount"),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            createdBy = rs.getObject("created_by", UUID::class.java),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            version = rs.getLong("version"),
        )

    /** One line a new lot takes: the employee's instruction and where its lines come from. */
    internal class Spec(
        val instruction: Instruction,
        val source: String,
        val heldCaseId: UUID?,
    )

    /** The lines of the lot [lotId], by employee code. */
    internal fun linesOf(lotId: UUID): List<LotLine> =
        jdbc
            .sql(
                "SELECT x.payroll_employee_id, f.employee_id, f.employee_code, x.source, x.held_case_id, x.method, x.bank_name, " +
                    "x.account_type, x.account_number, x.net FROM payroll_lot_line x " +
                    "JOIN payroll_employee f ON f.tenant_id = x.tenant_id AND f.id = x.payroll_employee_id " +
                    "WHERE x.tenant_id = :tenant AND x.lot_id = :lot ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query { rs, _ ->
                LotLine(
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    partnerId = rs.getObject("employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    source = rs.getString("source"),
                    heldCaseId = rs.getObject("held_case_id", UUID::class.java),
                    method = PaymentMethod.valueOf(rs.getString("method")),
                    bankName = rs.getString("bank_name"),
                    accountType = rs.getString("account_type"),
                    accountNumber = rs.getString("account_number"),
                    net = rs.getLong("net"),
                )
            }.list()

    /**
     * Makes a lot of [run] with [specs] as its lines (UC-PRL-022, UC-PRL-078): `POR_PAGAR`, or `PAGADO` at once when its amount is 0 (a
     * zero lot, posted by [postZeroLot]). [sequence] is 0 for the run's first lot. The run is `APROBADA`.
     */
    fun createLot(
        run: PayrollRunService.Run,
        sequence: Int,
        specs: List<Spec>,
        actor: UUID,
    ): LotRow {
        val id = UuidV7.generate(clock.instant())
        val amount = specs.sumOf { it.instruction.net }
        val now = clock.instant().toSqlTimestamp()
        val number = numberFor(run)
        jdbc
            .sql(
                "INSERT INTO payroll_lot (id, tenant_id, run_id, number, sequence, status, amount, created_at, created_by, updated_at, " +
                    "updated_by, version) VALUES (:id, :tenant, :run, :number, :sequence, :status, :amount, :now, :user, :now, :user, 1)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("number", number)
            .param("sequence", sequence)
            .param("status", if (amount == 0L) LotStatus.PAGADO.name else LotStatus.POR_PAGAR.name)
            .param("amount", amount)
            .param("now", now)
            .param("user", actor)
            .update()
        specs.forEach { spec ->
            val row = spec.instruction
            jdbc
                .sql(
                    "INSERT INTO payroll_lot_line (tenant_id, lot_id, payroll_employee_id, source, held_case_id, method, bank_name, " +
                        "account_type, account_number, net, created_at, created_by) VALUES (:tenant, :lot, :file, :source, " +
                        ":case, :method, " +
                        ":bank, :type, :account, :net, :now, :user)",
                ).param("tenant", TenantContext.require())
                .param("lot", id)
                .param("file", row.fileId)
                .param("source", spec.source)
                .param("case", spec.heldCaseId)
                .param("method", row.method.name)
                .param("bank", row.bankName)
                .param("type", row.accountType)
                .param("account", row.accountNumber)
                .param("net", row.net)
                .param("now", now)
                .param("user", actor)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "payroll_lot.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("number" to number, "run" to run.number, "amount" to amount, "lines" to specs.size, "sequence" to sequence),
            ),
        )
        return checkNotNull(lot(id, lock = false))
    }

    /**
     * BR-PRL-051: `LOT-YYYY-MM-<Q1, Q2 or MES>`, and `-Cnn` from the run's second lot; another run of the same period that holds the
     * name already takes the next free `-Cnn` (provisional: the name is unique in the company, the period alone does not make it so).
     */
    private fun numberFor(run: PayrollRunService.Run): String {
        val base = "LOT-${run.periodMonth}-${run.periodKind.name}"
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "payroll.lot:${TenantContext.require()}:$base")
            .query { _, _ -> 1 }
            .list()
        val used =
            jdbc
                .sql("SELECT number FROM payroll_lot WHERE tenant_id = :tenant AND number LIKE :like")
                .param("tenant", TenantContext.require())
                .param("like", "$base%")
                .query(String::class.java)
                .list()
                .toSet()
        for (n in 0..MAX_SEQUENCE) {
            val candidate = if (n == 0) base else "$base-C${"%02d".format(n)}"
            if (candidate !in used) return candidate
        }
        throw ApiException(GenericErrorCode.VALIDATION_FAILED)
    }

    // ---- posting -------------------------------------------------------------------------------------------------------------

    internal class DimensionCheck

    /** The sums of a lot's lines per concept and dimensions; [provisions] picks the four provisions or everything else, null all. */
    internal fun sumsOf(
        lotId: UUID,
        provisions: Boolean?,
    ): List<ConceptSum> =
        jdbc
            .sql(
                "SELECT concept, branch_id, cost_centre_id, business_line_id, project_id, sum(amount) AS amount " +
                    "FROM payroll_lot_lines(:tenant, :lot) WHERE (CAST(:provisions AS boolean) IS NULL OR " +
                    "(concept = ANY(:provisionConcepts)) = CAST(:provisions AS boolean)) " +
                    "GROUP BY concept, branch_id, cost_centre_id, business_line_id, project_id " +
                    "ORDER BY concept, branch_id, cost_centre_id, business_line_id, project_id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .param("provisions", provisions)
            .param("provisionConcepts", SqlArrayValue("text", *Computation.PROVISIONS.toTypedArray()))
            .query { rs, _ ->
                ConceptSum(
                    concept = rs.getString("concept"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                )
            }.list()

    /**
     * BR-PRL-031, BR-PRL-041: the lines of the lot's entry, as the database's `payroll_lot_entry_lines` answers them (the one home of what a lot
     * posts: the payment's and the lot's proofs compare the entry with the same function). [provisions] false the NOM's (with the net on
     * `SALARIES_PAYABLE`), true the PROV's, null both (a zero lot's).
     */
    internal fun entryGroups(
        lotId: UUID,
        provisions: Boolean?,
    ): List<EntryGroup> =
        jdbc
            .sql(
                "SELECT role, account_id, debit, credit, branch_id, cost_centre_id, business_line_id, project_id " +
                    "FROM payroll_lot_entry_lines(:tenant, :lot, CAST(:provisions AS boolean))",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .param("provisions", provisions)
            .query { rs, _ ->
                EntryGroup(
                    role = rs.getString("role"),
                    debit = rs.getLong("debit"),
                    credit = rs.getLong("credit"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    accountId = rs.getObject("account_id", UUID::class.java),
                )
            }.list()
            .onEach { check(it.debit >= 0 && it.credit >= 0) { "a line of the lot's entry would be negative: ${it.role}" } }

    /** UC-PRL-026 E9 (BR-PRL-041): the codes of the lot's employees whose lines carry no cost centre or no business line. */
    fun refuseMissingDimensions(lotId: UUID) {
        val codes =
            jdbc
                .sql(
                    "SELECT DISTINCT f.employee_code FROM payroll_lot_lines(:tenant, :lot) l " +
                        "JOIN payroll_employee f ON f.tenant_id = :tenant AND f.id = l.payroll_employee_id " +
                        "WHERE l.cost_centre_id IS NULL OR l.business_line_id IS NULL ORDER BY f.employee_code",
                ).param("tenant", TenantContext.require())
                .param("lot", lotId)
                .query(String::class.java)
                .list()
        if (codes.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_EMPLOYEE_DIMENSION_MISSING, mapOf("employees" to codes))
    }

    internal fun accountOf(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(PrlErrorCode.PRL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    internal fun checkSize(count: Int) {
        if (count > PayrollRunEntry.MAX_LINES) {
            throw ApiException(PrlErrorCode.PRL_ENTRY_TOO_LARGE, mapOf("lines" to count, "maximum" to PayrollRunEntry.MAX_LINES))
        }
    }

    internal fun linesOf(
        groups: List<EntryGroup>,
        label: String,
    ): List<PostingLine> =
        groups.map { group ->
            PostingLine(
                accountId = group.accountId ?: accountOf(group.role),
                debit = group.debit,
                credit = group.credit,
                description = "$label · ${group.role}".take(MAX_CONCEPT),
                branchId = group.branchId,
                costCenterId = group.costCentreId,
                businessLineId = group.businessLineId,
                projectId = group.projectId,
            )
        }

    /**
     * BR-PRL-031: the lot's PROV, the four provisions of its employees, a `PL` of the document `PAYROLL_LOT` dated on the run's period end.
     * Null when the lot has no provision (nothing is posted).
     */
    fun postProvision(
        run: PayrollRunService.Run,
        lot: LotRow,
        actor: UUID,
    ): PostedEntry? {
        val groups = entryGroups(lot.id, provisions = true)
        if (groups.isEmpty()) return null
        checkSize(groups.size)
        PayrollRunEntry.checkPairs(groups)
        return postings.post(
            PostingCommand(
                document = DocumentRef(DocumentType.PAYROLL_LOT, lot.id),
                purpose = PostingPurpose.MAIN,
                type = ENTRY_TYPE,
                date = run.periodEnd,
                concept = "Provisiones lote ${lot.number}".take(MAX_CONCEPT),
                reference = lot.number,
                lines = linesOf(groups, lot.number),
                actor = actor,
            ),
        )
    }

    /**
     * BR-PRL-031: a zero lot (every net 0, made `PAGADO` with a case open) posts its one `PL` on `PAYROLL_LOT`, NOM and PROV together,
     * and pays nothing. Its lines carry no net: the function drops the zero `SALARIES_PAYABLE` groups.
     */
    fun postZeroLot(
        run: PayrollRunService.Run,
        lot: LotRow,
        actor: UUID,
    ): PostedEntry? {
        val groups = entryGroups(lot.id, provisions = null)
        if (groups.isEmpty()) return null
        // BR-PRL-056: the zero lot's entry carries the settlement's credit on the advances' account, so the books must agree first.
        advanceLedger.requireReconciled(run)
        checkSize(groups.size)
        PayrollRunEntry.checkPairs(groups)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.PAYROLL_LOT, lot.id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = run.periodEnd,
                    concept = "Planilla ${run.number} · lote ${lot.number}".take(MAX_CONCEPT),
                    reference = lot.number,
                    lines = linesOf(groups, lot.number),
                    actor = actor,
                ),
            )
        // BR-PRL-059: a zero lot pays nothing, so its entry is what settles the salary advances its employees discounted (T-TRE's seam).
        salaryAdvances.getIfAvailable()?.settle(run.id, partnersOf(lot.id), entry.id, actor)
        return entry
    }

    /** The `partners` ids of a lot's employees (its lines, from the run or from a released case). */
    private fun partnersOf(lotId: UUID): List<UUID> =
        jdbc
            .sql(
                "SELECT DISTINCT f.employee_id FROM payroll_lot_lines(:tenant, :lot) l JOIN payroll_employee f ON " +
                    "f.tenant_id = :tenant AND f.id = l.payroll_employee_id ORDER BY f.employee_id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    // ---- UC-PRL-074 ----------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): PayrollLotResponse {
        if (PrlPermissions.PAY !in session.permissions && PrlPermissions.READ !in session.permissions) {
            throw ApiException(
                com.bbacore.platform.api.error.AccessErrorCode.AUTH_FORBIDDEN,
                mapOf("permission" to PrlPermissions.READ),
            )
        }
        val lot = lot(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val run =
            jdbc
                .sql(
                    "SELECT r.number, r.kind, p.period_month, p.kind AS period_kind FROM payroll_run r " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "WHERE r.tenant_id = :tenant AND r.id = :run",
                ).param("tenant", TenantContext.require())
                .param("run", lot.runId)
                .query { rs, _ ->
                    arrayOf(
                        rs.getString("number"),
                        rs.getString("kind"),
                        rs.getObject("period_month", java.time.LocalDate::class.java).let {
                            java.time.YearMonth
                                .from(it)
                                .toString()
                        },
                        rs.getString("period_kind"),
                    )
                }.single()
        val lines = linesOf(lot.id)
        val partners = employees.byIds(lines.map { it.partnerId })
        val payment =
            jdbc
                .sql(
                    "SELECT y.id, y.payment_date, y.transfer_reference, e.number AS entry_number, " +
                        "(SELECT pe.number FROM journal_entry pe WHERE pe.tenant_id = y.tenant_id AND pe.document_type = 'PAYROLL_LOT' " +
                        "AND pe.document_id = y.lot_id AND pe.status = 'POSTED' ORDER BY pe.id LIMIT 1) AS provision_number " +
                        "FROM payroll_payment y JOIN journal_entry e ON e.tenant_id = y.tenant_id AND e.id = y.entry_id " +
                        "WHERE y.tenant_id = :tenant AND y.lot_id = :lot AND y.status = 'PAGADO'",
                ).param("tenant", TenantContext.require())
                .param("lot", lot.id)
                .query { rs, _ ->
                    LotPaymentResponse(
                        id = rs.getObject("id", UUID::class.java),
                        paymentDate = rs.getObject("payment_date", java.time.LocalDate::class.java),
                        transferReference = rs.getString("transfer_reference"),
                        entryNumber = rs.getString("entry_number"),
                        provisionEntryNumber = rs.getString("provision_number"),
                    )
                }.optional()
                .orElse(null)
        val bank = lot.bankAccountId?.let { bankAccounts.find(listOf(it))[it] }
        val names = actors.namesOf(setOf(lot.createdBy))
        return PayrollLotResponse(
            id = lot.id,
            number = lot.number,
            sequence = lot.sequence,
            status = lot.status,
            amount = lot.amount,
            bankAccountId = lot.bankAccountId,
            bankAccountName = bank?.name,
            runId = lot.runId,
            runNumber = run[0],
            runKind = RunKind.valueOf(run[1]),
            periodMonth = run[2],
            periodKind = PayrollPeriodKind.valueOf(run[3]),
            createdBy = lot.createdBy,
            createdByName = names[lot.createdBy],
            createdAt = lot.createdAt,
            payment = payment,
            lines =
                lines.map { line ->
                    LotLineResponse(
                        employeeId = line.fileId,
                        employeeCode = line.code,
                        name = partners[line.partnerId]?.name,
                        source = line.source,
                        heldCaseId = line.heldCaseId,
                        method = line.method,
                        bankName = line.bankName,
                        accountType = line.accountType,
                        accountNumberMasked = line.accountNumber?.let(::mask),
                        net = line.net,
                    )
                },
            version = lot.version,
        )
    }

    /** The account number with only its last four characters shown. */
    internal fun mask(number: String): String = "*".repeat(maxOf(0, number.length - 4)) + number.takeLast(4)

    companion object {
        const val ENTITY = "payroll_lot"
        private const val ENTRY_TYPE = "PL"
        private const val MAX_CONCEPT = 200
        private const val MAX_LISTED = 100
        private const val MAX_SEQUENCE = 99
        private const val SELECT_LOT =
            "SELECT t.id, t.run_id, t.number, t.sequence, t.status, t.amount, t.bank_account_id, t.created_by, t.created_at, t.version " +
                "FROM payroll_lot t"
    }
}
