package com.bbacore.payroll.prl.benefit

import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.segregationOfDuties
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
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What a request carries once its body is read (UC-PRL-067): the controller has checked the shape of each field. */
internal class BenefitApplicationInput(
    val benefit: BenefitKind,
    val amount: Long,
    val date: LocalDate,
    val reference: String,
)

/** What a payment carries once its body is read (UC-PRL-071): the controller has checked the voucher against its method. */
internal class BenefitPaymentInput(
    val bankAccountId: UUID,
    val date: LocalDate,
    val method: VoucherMethod,
    val reference: String,
)

/** The filters of UC-PRL-068, already checked. */
internal class BenefitApplicationFilter(
    val statuses: List<String>,
    val benefits: List<String>,
    val employeeId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
)

/**
 * UC-PRL-067..072 (BR-PRL-050, BR-PRL-048): the cash applications of aguinaldo, Bono 14 and severance. Requested by one holder of
 * `payroll.employee`, approved or rejected by another holder of `payroll_change.approve`, paid by a holder of `payroll.pay` who is neither,
 * from an active GTQ bank account, with one entry EG that debits the benefit's provision on the employee's branch, cost centre and
 * business line and credits the bank; voided by a holder of `payroll.void` other than the payer, never while a 20h run nets it. Payroll's
 * own checks, proved again by the database (`V20261214580100__prl_benefit_accounts`, `V20261214580200__prl_benefit_posting`).
 *
 * Locks: a request holds the file `FOR SHARE` and then inserts; an approval reads the application to find its file, locks the file
 * `FOR NO KEY UPDATE`, then the application, then the cycle's other `AUTORIZADA` applications in id order; a payment locks the
 * application, the employee's bank details (`Employees.lockAll`, a transfer only), the bank account (`markUsed`), the bank reference,
 * then the posting; a void locks the application, then `Postings.voidFor`.
 */
@Service
internal class BenefitApplicationService(
    private val jdbc: JdbcClient,
    private val accounts: BenefitAccountService,
    private val audit: AuditWriter,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val employees: Employees,
    private val bankAccounts: BankAccounts,
    private val bankReferences: BankReferences,
    private val clock: Clock,
) {
    private class Locked(
        val id: UUID,
        val fileId: UUID,
        val benefit: BenefitKind,
        val cycleStart: LocalDate,
        val amount: Long,
        val date: LocalDate,
        val reference: String,
        val status: ApplicationStatus,
        val proposedBy: UUID,
        val approvedBy: UUID?,
        val paidBy: UUID?,
        val nettedRunId: UUID?,
        val version: Long,
    )

    // ---- UC-PRL-067 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun request(
        fileId: UUID,
        input: BenefitApplicationInput,
        session: CurrentSession,
    ): BenefitApplicationResponse {
        val file = accounts.file(fileId, " FOR SHARE") ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        val cycleStart = BenefitCycles.start(input.benefit, input.date, file.hireDate)
        val today = BusinessDate.today(clock)
        if (input.date.isAfter(today) || input.date.isBefore(cycleStart) || input.date.isBefore(file.hireDate)) { // E3
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))),
            )
        }
        checkBalance(file, input.benefit, cycleStart, input.date, null, input.amount) // E4
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_benefit_application (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, " +
                    "application_date, reference, status, proposed_by, created_at, created_by, updated_at, updated_by) VALUES " +
                    "(:id, :tenant, :file, :benefit, :cycle, :amount, :date, :reference, 'PENDIENTE', :user, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("benefit", input.benefit.name)
            .param("cycle", cycleStart)
            .param("amount", input.amount)
            .param("date", input.date)
            .param("reference", input.reference)
            .param("user", session.userId)
            .param("now", now)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_application.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "employeeCode" to file.code,
                        "benefit" to input.benefit.name,
                        "cycleStart" to cycleStart.toString(),
                        "amount" to input.amount,
                        "date" to input.date.toString(),
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    /** BR-PRL-050: [amount] is at most the cycle's balance at [date] less its other `AUTORIZADA` applications ([excluding] aside). */
    private fun checkBalance(
        file: BenefitFile,
        benefit: BenefitKind,
        cycleStart: LocalDate,
        date: LocalDate,
        excluding: UUID?,
        amount: Long,
    ): Long {
        val available = maxOf(accounts.availableFor(file, benefit, cycleStart, date, excluding), 0L)
        if (amount > available) {
            throw ApiException(PrlErrorCode.PRL_BENEFIT_BALANCE_EXCEEDED, mapOf("available" to available, "requested" to amount))
        }
        return available
    }

    // ---- UC-PRL-069 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BenefitApplicationResponse {
        val fileId = fileOf(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val file = checkNotNull(accounts.file(fileId, " FOR NO KEY UPDATE")) { "an application's file is never deleted" }
        val application = lockPending(id, expectedVersion) // E2, E3
        if (application.proposedBy == session.userId) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER) // E4
        lockOthers(application) // the cycle's other AUTORIZADA applications, in id order
        val available =
            checkBalance(file, application.benefit, application.cycleStart, application.date, application.id, application.amount) // E5
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_application SET status = 'AUTORIZADA', approved_by = :user, approved_at = :now, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("user", session.userId)
                .param("now", now)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", application.version)
                .update()
        check(updated == 1) { "the application was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_application.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to ApplicationStatus.PENDIENTE.name),
                after =
                    mapOf(
                        "status" to ApplicationStatus.AUTORIZADA.name,
                        "benefit" to application.benefit.name,
                        "cycleStart" to application.cycleStart.toString(),
                        "amount" to application.amount,
                        "available" to available,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-070 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BenefitApplicationResponse {
        val application = lockPending(id, expectedVersion) // E2, E3
        if (application.proposedBy == session.userId) throw segregationOfDuties(StepKind.REJECT, RoundRole.SUBMITTER) // E4
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_application SET status = 'RECHAZADA', rejected_by = :user, rejected_at = :now, " +
                        "reject_reason = :reason, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("user", session.userId)
                .param("now", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", application.version)
                .update()
        check(updated == 1) { "the application was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_application.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to ApplicationStatus.PENDIENTE.name),
                after =
                    mapOf(
                        "status" to ApplicationStatus.RECHAZADA.name,
                        "benefit" to application.benefit.name,
                        "amount" to application.amount,
                        "reason" to reason,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-071 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun pay(
        id: UUID,
        input: BenefitPaymentInput,
        session: CurrentSession,
    ): BenefitApplicationResponse {
        val application = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        if (application.status != ApplicationStatus.AUTORIZADA) throw statusInvalid(application.status) // E3
        // E4, BR-PRL-050: the payer is neither the requester nor the approver (the database proves it too).
        if (session.userId == application.proposedBy) throw ApiException(PrlErrorCode.PRL_PAYER_NOT_INDEPENDENT, mapOf("role" to PROPOSER))
        if (session.userId == application.approvedBy) throw ApiException(PrlErrorCode.PRL_PAYER_NOT_INDEPENDENT, mapOf("role" to APPROVER))
        val today = BusinessDate.today(clock)
        if (input.date.isBefore(application.date) || input.date.isAfter(today)) { // E5
            throw refuse(DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to application.date.toString(), "max" to today.toString()))
        }
        val file = checkNotNull(accounts.file(application.fileId, "")) { "an application's file is never deleted" }
        val bank =
            bankAccounts.find(listOf(input.bankAccountId))[input.bankAccountId]
                ?: throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND, emptyMap())
        if (!bank.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE, emptyMap()) // E5
        if (bank.currency != CURRENCY) throw refuse(BANK_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE, emptyMap()) // E5
        // BR-SUP-023, BR-PAY-015, BR-PRL-050: a transfer goes to an employee whose bank details are verified, held (`lockAll`, before the
        // bank account's own lock) so they cannot change under the payment; a cheque needs none.
        if (input.method == VoucherMethod.TRANSFERENCIA) {
            val locked = employees.lockAll(listOf(file.employeeId))[file.employeeId]
            if (locked?.bankVerified != true) {
                throw ApiException(PrlErrorCode.PRL_BANK_NOT_VERIFIED, mapOf("employees" to listOf(file.code)))
            }
        }
        checkBalance(file, application.benefit, application.cycleStart, application.date, application.id, application.amount) // E7
        val role = application.benefit.provisionRole
        val account =
            systemAccounts.accountFor(role) ?: throw ApiException(PrlErrorCode.PRL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role)) // E8
        if (file.costCentreId == null || file.businessLineId == null) { // E9
            throw ApiException(PrlErrorCode.PRL_EMPLOYEE_DIMENSION_MISSING, mapOf("employees" to listOf(file.code)))
        }
        val marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)) { "a foreign key" }
        if (!marked.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE, emptyMap())
        if (marked.ledgerAccountId != bank.ledgerAccountId) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND, emptyMap())
        val document = DocumentRef(DocumentType.PAYROLL_BENEFIT_PAYMENT, application.id)
        val kind = if (input.method == VoucherMethod.CHEQUE) VoucherKind.CHEQUE else VoucherKind.TRANSFERENCIA
        bankReferences.claim(bank.id, kind, input.reference, document, session.userId) // E6
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = input.date,
                    concept = "Pago de ${LABEL.getValue(application.benefit)} ${file.code}".take(MAX_CONCEPT),
                    reference = input.reference,
                    lines =
                        listOf(
                            PostingLine(
                                accountId = account,
                                debit = application.amount,
                                credit = 0,
                                description = "${file.code} · $role".take(MAX_CONCEPT),
                                branchId = file.branchId,
                                costCenterId = file.costCentreId,
                                businessLineId = file.businessLineId,
                            ),
                            PostingLine(
                                accountId = bank.ledgerAccountId,
                                debit = 0,
                                credit = application.amount,
                                description = "${bank.name} · ${input.reference}".take(MAX_CONCEPT),
                            ),
                        ),
                    actor = session.userId,
                ),
            )
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_application SET status = 'PAGADA', paid_by = :user, paid_at = :now, bank_account_id = :bank, " +
                        "payment_kind = :kind, payment_reference = :reference, payment_date = :date, entry_id = :entry, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("user", session.userId)
                .param("now", now)
                .param("bank", bank.id)
                .param("kind", input.method.name)
                .param("reference", input.reference)
                .param("date", input.date)
                .param("entry", entry.id)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", application.version)
                .update()
        check(updated == 1) { "the application was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_application.pay",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to ApplicationStatus.AUTORIZADA.name),
                after =
                    mapOf(
                        "status" to ApplicationStatus.PAGADA.name,
                        "benefit" to application.benefit.name,
                        "amount" to application.amount,
                        "date" to input.date.toString(),
                        "method" to input.method.name,
                        "bankAccount" to bank.name,
                        "entry" to entry.number,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-072 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BenefitApplicationResponse {
        val application = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        if (application.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to application.version))
        }
        if (application.status != ApplicationStatus.PAGADA) throw statusInvalid(application.status) // E3
        application.nettedRunId?.let { throw ApiException(PrlErrorCode.PRL_APPLICATION_NETTED, mapOf("run" to it.toString())) } // E4
        refuseVoidByAuthor(DocumentType.PAYROLL_BENEFIT_PAYMENT, application.paidBy, session.userId) // E5, BR-APR-007: the payer
        val document = DocumentRef(DocumentType.PAYROLL_BENEFIT_PAYMENT, application.id)
        // E6, E8: the reconciliation's holds and the period answer inside the void (BR-TRE-013, BR-JRN-019).
        postings.voidFor(document, reason, session.userId)
        // BR-TRE-018, c-82 c: a transfer's reference is free again; a cheque's number stays claimed.
        bankReferences.release(document, VoucherKind.TRANSFERENCIA, session.userId)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_benefit_application SET status = 'ANULADA', voided_by = :user, voided_at = :now, " +
                        "void_reason = :reason, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("user", session.userId)
                .param("now", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", application.version)
                .update()
        check(updated == 1) { "the application was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_benefit_application.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to ApplicationStatus.PAGADA.name),
                after =
                    mapOf(
                        "status" to ApplicationStatus.ANULADA.name,
                        "benefit" to application.benefit.name,
                        "amount" to application.amount,
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-068 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: BenefitApplicationFilter,
        session: CurrentSession,
    ): BenefitApplicationListResponse {
        if (PrlPermissions.READ !in session.permissions && PrlPermissions.PAY !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.READ)) // E1
        }
        val conditions = mutableListOf("a.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "a.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.statuses.toTypedArray())
        }
        if (filter.benefits.isNotEmpty()) {
            conditions += "a.benefit = ANY(:benefits)"
            params["benefits"] = SqlArrayValue("text", *filter.benefits.toTypedArray())
        }
        filter.employeeId?.let {
            conditions += "a.payroll_employee_id = :employee"
            params["employee"] = it
        }
        filter.from?.let {
            conditions += "a.application_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "a.application_date <= :to"
            params["to"] = it
        }
        val idOrder = if (request.sort.last().descending) "a.id DESC" else "a.id"
        val order = (request.sort.map { orderOf(it) } + idOrder).joinToString()
        val rows =
            jdbc
                .sql("$APPLICATION_SELECT WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> applicationOf(rs) }
                .list()
        return BenefitApplicationListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "createdAt" -> "a.created_at"
                "date" -> "a.application_date"
                "amount" -> "a.amount"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- reads and locks ----------------------------------------------------------------------------------------------------

    private fun read(id: UUID): BenefitApplicationResponse? =
        jdbc
            .sql("$APPLICATION_SELECT WHERE a.tenant_id = :tenant AND a.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> applicationOf(rs) }
            .optional()
            .orElse(null)

    /** The file of application [id], read without a lock: UC-PRL-069 locks the file first. */
    private fun fileOf(id: UUID): UUID? =
        jdbc
            .sql("SELECT payroll_employee_id FROM payroll_benefit_application WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /** E2, E3: the application locked, at the version the client read and still `PENDIENTE`. */
    private fun lockPending(
        id: UUID,
        expectedVersion: Long,
    ): Locked {
        val application = lock(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (application.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to application.version))
        }
        if (application.status != ApplicationStatus.PENDIENTE) throw statusInvalid(application.status)
        return application
    }

    /** The cycle's other `AUTORIZADA` applications, locked in id order, so that approvals of one cycle never wait in a cycle. */
    private fun lockOthers(application: Locked) {
        jdbc
            .sql(
                "SELECT id FROM payroll_benefit_application WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                    "AND benefit = :benefit AND cycle_start = :cycle AND status = 'AUTORIZADA' AND id <> :id ORDER BY id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("file", application.fileId)
            .param("benefit", application.benefit.name)
            .param("cycle", application.cycleStart)
            .param("id", application.id)
            .query(UUID::class.java)
            .list()
    }

    private fun lock(id: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, payroll_employee_id, benefit, cycle_start, amount, application_date, reference, status, proposed_by, " +
                    "approved_by, paid_by, netted_run_id, version FROM payroll_benefit_application " +
                    "WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    benefit = BenefitKind.valueOf(rs.getString("benefit")),
                    cycleStart = rs.getObject("cycle_start", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    date = rs.getObject("application_date", LocalDate::class.java),
                    reference = rs.getString("reference"),
                    status = ApplicationStatus.valueOf(rs.getString("status")),
                    proposedBy = rs.getObject("proposed_by", UUID::class.java),
                    approvedBy = rs.getObject("approved_by", UUID::class.java),
                    paidBy = rs.getObject("paid_by", UUID::class.java),
                    nettedRunId = rs.getObject("netted_run_id", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun statusInvalid(status: ApplicationStatus) =
        ApiException(PrlErrorCode.PRL_BENEFIT_STATUS_INVALID, mapOf("status" to status.name))

    private fun refuse(
        field: String,
        code: FieldErrorCode,
        params: Map<String, Any?>,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code, params)))

    companion object {
        const val ENTITY = "payroll_benefit_application"
        private const val DATE = "date"
        private const val BANK_ACCOUNT = "bankAccountId"
        private const val CURRENCY = "GTQ"
        private const val ENTRY_TYPE = "EG"
        private const val MAX_CONCEPT = 200
        private const val PROPOSER = "PROPOSER"
        private const val APPROVER = "APPROVER"
        private val LABEL =
            mapOf(
                BenefitKind.AGUINALDO to "aguinaldo",
                BenefitKind.BONO14 to "Bono 14",
                BenefitKind.INDEMNIZACION to "indemnización",
                BenefitKind.VACACION to "vacaciones",
            )
    }
}
