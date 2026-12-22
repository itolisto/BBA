package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.api.SalaryAdvanceWindow
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-071, UC-PAY-073 and the salary advance's side of UC-PAY-062..064 (BR-PAY-053, BR-PAY-054; T-TRE stage 2). A salary advance
 * is an advance of kind `SUELDO` and the employee payment that pays it, written together; the payment is approved, rejected and voided
 * by [EmployeePaymentService], which calls the hooks here. **Lock order of a preparation** (UC-PAY-071): the employee
 * (`Employees.lock`), the branch `FOR SHARE`, payroll's window read (no lock), the bank `FOR SHARE`, the cheque check, the registry's
 * claim, the `AEM` counter, the `PAG` counter, the approval round, then the inserts.
 */
@Service
internal class SalaryAdvanceService(
    private val jdbc: JdbcClient,
    private val employees: Employees,
    private val dimensions: Dimensions,
    private val bankAccounts: BankAccounts,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val systemAccounts: SystemAccounts,
    private val bankReferences: BankReferences,
    private val payments: SupplierPaymentService,
    private val advances: AdvanceService,
    private val window: SalaryAdvanceWindow,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-PAY-073: the employees payroll lets receive a salary advance on [date], in the order of their company codes. */
    @Transactional(readOnly = true)
    fun eligibleEmployees(date: LocalDate): SalaryAdvanceEmployeesResponse {
        val ids = window.eligible(date)
        val people = employees.byIds(ids)
        return SalaryAdvanceEmployeesResponse(
            ids.mapNotNull { people[it] }.map { EmployeePaymentEmployee(it.id, it.code, it.name) },
        )
    }

    /** UC-PAY-071: the advance and its payment, in the transaction of the idempotent request; answers the payment's id. */
    @Transactional
    fun prepare(
        command: SalaryAdvanceCommand,
        session: CurrentSession,
    ): UUID {
        val errors = mutableListOf<FieldError>()
        val employee = employees.lock(command.employeeId)
        if (employee == null) errors += FieldError(EmployeePaymentService.EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(command.branchId), forShare = true)[command.branchId]
        when {
            branch == null -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !branch.active -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        if (employee != null && errors.isEmpty()) {
            // E3, E4 (BR-PAY-044): the employee is active and, for a transfer, has bank details another person verified.
            EmployeePaymentService.checkEmployee(employee, command.method)
            // E-ELIG (BR-PAY-053), E9: payroll's window on the advance date, then the payee is not the preparer.
            checkWindow(employee, command.advanceDate)
            refuseOwn(employee, session)
        }
        val bank = bankAccounts.find(listOf(command.bankAccountId), forShare = true)[command.bankAccountId]
        when {
            bank == null -> errors += FieldError(EmployeePaymentService.BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !bank.active -> errors += FieldError(EmployeePaymentService.BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
            bank.currency != SupplierPaymentService.CURRENCY_GTQ ->
                errors +=
                    FieldError(
                        EmployeePaymentService.BANK_ACCOUNT_ID,
                        FieldErrorCode.NOT_ALLOWED_VALUE,
                        mapOf("allowed" to listOf(SupplierPaymentService.CURRENCY_GTQ)),
                    )
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(employee)
        checkNotNull(branch)
        checkNotNull(bank)
        payments.checkDestination(command.method, bank.bankCode, employee.bankCode)
        if (command.method == PaymentMethod.CHEQUE) {
            payments
                .chequeHolder(command.bankAccountId, SupplierPaymentService.keyOf(command.method, checkNotNull(command.reference)))
                ?.let { throw ApiException(PayErrorCode.PAY_CHEQUE_DUPLICATE, mapOf("payment" to it)) }
        }
        // E8: the role ADVANCES names the account the advance lives on, fixed at its payment's approval.
        systemAccounts.accountForShare(ROLE_ADVANCES)
            ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_ADVANCES))
        val now = clock.instant()
        val tenant = TenantContext.require()
        val paymentId = UuidV7.generate(now)
        SupplierPaymentService.voucherKindOf(command.method)?.let { kind ->
            command.reference?.let {
                bankReferences.claim(bank.id, kind, it, DocumentRef(DocumentType.SUPPLIER_PAYMENT, paymentId), session.userId)
            }
        }
        val advanceNumber = numbers.next(AdvanceService.EMPLOYEE_SERIES, command.advanceDate.year)
        val paymentNumber = numbers.next(SupplierPaymentService.SERIES, command.advanceDate.year)
        val round = approvals.submit(Subject(SubjectType.PAYMENT, paymentId), session.userId)
        val advanceId = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO advance (id, tenant_id, number, kind, employee_id, branch_id, advance_date, currency, amount, purpose, " +
                    "discount_date, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'SUELDO', " +
                    ":employee, :branch, :date, 'GTQ', :amount, :purpose, :discount, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to advanceId,
                    "tenant" to tenant,
                    "number" to advanceNumber,
                    "employee" to employee.id,
                    "branch" to branch.id,
                    "date" to command.advanceDate,
                    "amount" to command.amount,
                    "purpose" to command.purpose,
                    "discount" to command.discountDate,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        jdbc
            .sql(
                "INSERT INTO supplier_payment (id, tenant_id, number, payee_kind, employee_id, bank_account_id, bank_ledger_account_id, " +
                    "method, reference, payment_date, total, isr_total, bank_amount, line_count, notes, current_round_id, " +
                    "payee_fingerprint, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'EMPLOYEE', " +
                    ":employee, :bank, :ledger, :method, :reference, :date, 0, 0, :amount, 1, NULL, :round, :payee, " +
                    ":now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to paymentId,
                    "tenant" to tenant,
                    "number" to paymentNumber,
                    "employee" to employee.id,
                    "bank" to bank.id,
                    "ledger" to bank.ledgerAccountId,
                    "method" to command.method.name,
                    "reference" to command.reference,
                    "date" to command.advanceDate,
                    "amount" to command.amount,
                    "round" to round.id,
                    "payee" to EmployeePaymentService.fingerprintOf(employee),
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        jdbc
            .sql(
                "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, advance_id, amount, isr_suggested, isr_amount) " +
                    "VALUES (:tenant, :payment, 1, 'ANTICIPO', :advance, :amount, 0, 0)",
            ).param("tenant", tenant)
            .param("payment", paymentId)
            .param("advance", advanceId)
            .param("amount", command.amount)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance.create",
                entityType = AdvanceService.ENTITY,
                entityId = advanceId,
                after =
                    mapOf(
                        "number" to advanceNumber,
                        "kind" to AdvanceKind.SUELDO.name,
                        "status" to AdvanceStatus.PENDIENTE_PAGO.name,
                        "employee" to employee.code,
                        "branch" to branch.code,
                        "advanceDate" to command.advanceDate.toString(),
                        "discountDate" to command.discountDate.toString(),
                        "amount" to command.amount,
                        "purpose" to command.purpose,
                    ),
            ),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.prepare",
                entityType = EmployeePaymentService.ENTITY,
                entityId = paymentId,
                after =
                    mapOf(
                        "number" to paymentNumber,
                        "status" to PaymentStatus.PENDIENTE_APROBACION.name,
                        "employee" to employee.code,
                        "bankAccount" to bank.name,
                        "method" to command.method.name,
                        "reference" to command.reference,
                        "paymentDate" to command.advanceDate.toString(),
                        "bankAmount" to command.amount,
                        "advances" to listOf(mapOf("advance" to advanceNumber, "amount" to command.amount)),
                        "funds" to emptyList<Any>(),
                    ),
            ),
        )
        return paymentId
    }

    // ---- the hooks of the employee payment (UC-PAY-062..064) ----------------------------------------------------------------------

    /** BR-PAY-053: payroll's window on the date of the advance, the employee being locked by the caller. */
    fun checkWindow(
        employee: EmployeeRef,
        date: LocalDate,
    ) {
        val answer = window.check(employee.id, date)
        if (!answer.eligible) {
            throw ApiException(
                PayErrorCode.PAY_SALARY_ADVANCE_NOT_ELIGIBLE,
                mapOf("reason" to checkNotNull(answer.reason).name, "employee" to employee.code),
            )
        }
    }

    /** BR-PAY-053: the employee paid, through the user linked to them, neither prepares nor approves their own advance. */
    fun refuseOwn(
        employee: EmployeeRef,
        session: CurrentSession,
    ) {
        if (employee.userId != null && employee.userId == session.userId) {
            throw ApiException(PayErrorCode.PAY_SALARY_ADVANCE_OWN, mapOf("employee" to employee.code))
        }
    }

    /** UC-PAY-062: what the approval asks again of a salary [advance]: the payee is not the approver, the window still lets it. */
    fun checkAtApproval(
        advance: AdvanceService.Locked,
        employee: EmployeeRef,
        session: CurrentSession,
    ) {
        refuseOwn(employee, session)
        checkWindow(employee, advance.advanceDate)
    }

    /** UC-PAY-063: the rejected payment's salary [advance] is cancelled with the rejection's reason (BR-PAY-053). */
    fun cancelOnReject(
        advance: AdvanceService.Locked,
        reason: String,
        session: CurrentSession,
    ) {
        advances.markCancelled(advance, reason, session.userId)
        auditCancel(advance, reason, session)
    }

    /**
     * UC-PAY-064, before the void: a run of payroll that counts the salary [advance] (a `DESCONTAR` decision `VIGENTE` or `LIQUIDADA`)
     * keeps its payment from being voided (BR-PAY-054).
     */
    fun refuseWhileClaimed(advance: AdvanceService.Locked) {
        claimedBy(advance.id)?.let {
            throw ApiException(PayErrorCode.PAY_ADVANCE_IN_USE, mapOf("advance" to advance.number, "document" to it))
        }
    }

    /**
     * UC-PAY-064, after the void: the deferrals payroll recorded on the salary [advance] are released, and the advance goes back to
     * `PENDIENTE_PAGO` and is cancelled with the void's reason (BR-PAY-053).
     */
    fun cancelOnVoid(
        advance: AdvanceService.Locked,
        reason: String,
        session: CurrentSession,
    ) {
        val tenant = TenantContext.require()
        val deferred =
            jdbc
                .sql(
                    "SELECT id, version, run_number FROM salary_advance_decision WHERE tenant_id = :tenant AND advance_id = :advance " +
                        "AND status = 'VIGENTE' ORDER BY id FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("advance", advance.id)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getLong("version"), rs.getString("run_number")) }
                .list()
        deferred.forEach { (id, version, runNumber) ->
            jdbc
                .sql(
                    "UPDATE salary_advance_decision SET status = 'LIBERADA', released_by = :user, released_at = :now, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    mapOf(
                        "user" to session.userId,
                        "now" to clock.instant().toSqlTimestamp(),
                        "tenant" to tenant,
                        "id" to id,
                        "version" to version,
                    ),
                ).update()
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "salary_advance.release",
                    entityType = AdvanceService.ENTITY,
                    entityId = advance.id,
                    after = mapOf("advance" to advance.number, "run" to runNumber, "cause" to "PAYMENT_VOIDED"),
                ),
            )
        }
        advances.markUnpaid(advance, session)
        advances.markCancelled(advance, reason, session.userId, afterUnpaid = true)
        auditCancel(advance, reason, session)
    }

    /** The run number of the `DESCONTAR` decision that counts the advance [id] (`VIGENTE` or `LIQUIDADA`), or null. */
    fun claimedBy(id: UUID): String? =
        jdbc
            .sql(
                "SELECT run_number FROM salary_advance_decision WHERE tenant_id = :tenant AND advance_id = :advance " +
                    "AND decision = 'DESCONTAR' AND status IN ('VIGENTE', 'LIQUIDADA') LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("advance", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun auditCancel(
        advance: AdvanceService.Locked,
        reason: String,
        session: CurrentSession,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance.cancel",
                entityType = AdvanceService.ENTITY,
                entityId = advance.id,
                before = mapOf("number" to advance.number, "status" to advance.status.name),
                after = mapOf("number" to advance.number, "status" to AdvanceStatus.CANCELADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
    }

    private companion object {
        const val BRANCH_ID = "branchId"
        const val ROLE_ADVANCES = "ADVANCES"
    }
}
