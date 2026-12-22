package com.bbacore.purchasing.pay

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Employees
import com.bbacore.partners.api.Suppliers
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
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-027..029, UC-PAY-040: the advances to suppliers and imports (BR-PAY-045, slice 14c-1). Plain SQL with a lock and a
 * conditional update for every write; the database keeps the same rules (migration `pay_advance`: `advance_guard` and the deferred
 * `advance_agrees`). An advance is recorded `PENDIENTE_PAGO` and paid whole by a supplier payment's `ANTICIPO` line
 * ([SupplierPaymentService], which calls [lockAll], [markPaid] and [markUnpaid] under its own locks), or cancelled unpaid. Its open
 * balance is computed by the database's `advance_balance`, never stored.
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order", slice 14c-1): a record takes the order `FOR SHARE`, then the supplier and
 * the branch `FOR SHARE`, then the `ANT` counter; a cancel locks the advance alone; a payment's writers lock the supplier before its
 * advances.
 */
@Service
internal class AdvanceService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val employees: Employees,
    private val dimensions: Dimensions,
    private val accounts: Accounts,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val salaryStates: SalaryAdvanceStates,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val kind: AdvanceKind,
        val supplierId: UUID?,
        val branchId: UUID,
        val advanceDate: LocalDate,
        val currency: String,
        val amount: Long,
        val balance: Long,
        val applied: Long,
        val isr: Long,
        val refunded: Long,
        val purpose: String,
        val purchaseOrderId: UUID?,
        val accountId: UUID?,
        val status: AdvanceStatus,
        val cancelReason: String?,
        val cancelledAt: Instant?,
        val cancelledBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** An advance as a payment's writers lock it. */
    internal class Locked(
        val id: UUID,
        val number: String,
        val kind: AdvanceKind,
        val supplierId: UUID?,
        val branchId: UUID,
        val advanceDate: LocalDate,
        val amount: Long,
        val status: AdvanceStatus,
        val accountId: UUID?,
        val version: Long,
        /** Slice 14c-2: the employee of an `EMPLEADO` advance (BR-PAY-044), null for the other kinds. */
        val employeeId: UUID? = null,
        /** c-27 a: the order the advance is for; an invoice applies it only when it bills that order (slice 14c-1 part b). */
        val purchaseOrderId: UUID? = null,
    )

    // ---- UC-PAY-027, UC-PAY-028 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-027. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: AdvanceFilter,
    ): ListResponse<AdvanceResponse> {
        // An employee's advance is served apart.
        val conditions = mutableListOf("a.tenant_id = :tenant", "a.kind IN ('PROVEEDOR', 'IMPORTACION')")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "a.supplier_id = :supplier"
            params["supplier"] = it
        }
        if (filter.kinds.isNotEmpty()) {
            conditions += "a.kind = ANY(:kinds)"
            params["kinds"] =
                SqlArrayValue(
                    "text",
                    *filter.kinds
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "a.status = ANY(:statuses)"
            params["statuses"] =
                SqlArrayValue(
                    "text",
                    *filter.statuses
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        filter.branchId?.let {
            conditions += "a.branch_id = :branch"
            params["branch"] = it
        }
        filter.purchaseOrderId?.let {
            conditions += "a.purchase_order_id = :order"
            params["order"] = it
        }
        when (filter.open) {
            true -> conditions += "a.status = 'PAGADO' AND advance_balance(a.tenant_id, a.id) > 0"
            false -> conditions += "NOT (a.status = 'PAGADO' AND advance_balance(a.tenant_id, a.id) > 0)"
            null -> Unit
        }
        filter.from?.let {
            conditions += "a.advance_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "a.advance_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(a.number ILIKE :q ESCAPE '\\' OR a.purpose ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "advanceDate" -> "a.advance_date$direction, a.number$direction"
                    "number" -> "a.number$direction"
                    "amount" -> "a.amount$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", a.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM advance a WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-028. */
    @Transactional(readOnly = true)
    fun get(id: UUID): AdvanceResponse {
        val row = find(id, lock = false) ?: throw notFound()
        val payments =
            jdbc
                .sql(
                    "SELECT p.id, p.number, p.status, p.payment_date, l.amount FROM supplier_payment_line l " +
                        "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                        "WHERE l.tenant_id = :tenant AND l.advance_id = :advance ORDER BY p.created_at, p.id",
                ).param("tenant", TenantContext.require())
                .param("advance", id)
                .query { rs, _ ->
                    AdvancePaymentRef(
                        id = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        status = PaymentStatus.valueOf(rs.getString("status")),
                        paymentDate = rs.getObject("payment_date", LocalDate::class.java),
                        amount = rs.getLong("amount"),
                    )
                }.list()
        // Slice 14c-1 part b (BR-PAY-032, BR-PAY-046): the invoices that name it, in any status, newest first.
        val invoices =
            jdbc
                .sql(
                    "SELECT id, number, status, invoice_date, total, advance_applied, advance_isr FROM supplier_invoice " +
                        "WHERE tenant_id = :tenant AND advance_id = :advance ORDER BY invoice_date DESC, number DESC, id DESC",
                ).param("tenant", TenantContext.require())
                .param("advance", id)
                .query { rs, _ ->
                    AdvanceInvoiceRef(
                        id = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        status = InvoiceStatus.valueOf(rs.getString("status")),
                        invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
                        total = rs.getLong("total"),
                        applied = rs.getLong("advance_applied"),
                        isr = rs.getLong("advance_isr"),
                    )
                }.list()
        // Slice 14c-1 part c (BR-PAY-031): its refunds, in any status, newest first.
        val refunds =
            jdbc
                .sql(
                    "SELECT id, number, status, refund_date, amount FROM advance_refund " +
                        "WHERE tenant_id = :tenant AND advance_id = :advance " +
                        "ORDER BY refund_date DESC, number DESC, id DESC",
                ).param("tenant", TenantContext.require())
                .param("advance", id)
                .query { rs, _ ->
                    AdvanceRefundRef(
                        id = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        status = AdvanceRefundStatus.valueOf(rs.getString("status")),
                        refundDate = rs.getObject("refund_date", LocalDate::class.java),
                        amount = rs.getLong("amount"),
                    )
                }.list()
        return responses(listOf(row)).single().copy(payments = payments, invoices = invoices, refunds = refunds)
    }

    // ---- UC-PAY-029 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-029. Runs in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun create(
        command: AdvanceCommand,
        session: CurrentSession,
    ): AdvanceResponse {
        val tenant = TenantContext.require()
        val errors = mutableListOf<FieldError>()
        // Step 4: the order, shared (c-27 a): the supplier's, open (E3, E6).
        val order =
            command.purchaseOrderId?.let { orderId ->
                jdbc
                    .sql("SELECT id, number, supplier_id, status FROM purchase_order WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                    .param("tenant", tenant)
                    .param("id", orderId)
                    .query { rs, _ -> OrderRow(rs) }
                    .optional()
                    .orElse(null)
                    .also { if (it == null) errors += FieldError(PURCHASE_ORDER_ID, FieldErrorCode.REFERENCE_NOT_FOUND) }
            }
        // Step 5: the supplier and the branch, shared (E3, E4).
        val supplier = suppliers.find(listOf(command.supplierId), forShare = true)[command.supplierId]
        if (supplier == null) errors += FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(command.branchId), forShare = true)[command.branchId]
        when {
            branch == null -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !branch.active -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        if (order != null && supplier != null && order.supplierId != supplier.id) {
            errors += FieldError(PURCHASE_ORDER_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3
        checkNotNull(supplier)
        checkNotNull(branch)
        if (supplier.status != SUPPLIER_ACTIVE) {
            throw ApiException(PayErrorCode.PAY_SUPPLIER_NOT_ACTIVE, mapOf("supplier" to supplier.code, "status" to supplier.status)) // E5
        }
        if (order != null && order.status !in OPEN_ORDER) {
            throw ApiException(PayErrorCode.PAY_ORDER_NOT_OPEN, mapOf("status" to order.status)) // E6
        }

        // Step 6: the number, the advance, the audit event.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.advanceDate.year)
        jdbc
            .sql(
                "INSERT INTO advance (id, tenant_id, number, kind, supplier_id, branch_id, advance_date, currency, amount, purpose, " +
                    "purchase_order_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :kind, :supplier, " +
                    ":branch, :date, 'GTQ', :amount, :purpose, :order, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "kind" to command.kind.name,
                    "supplier" to supplier.id,
                    "branch" to branch.id,
                    "date" to command.advanceDate,
                    "amount" to command.amount,
                    "purpose" to command.purpose,
                    "order" to order?.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "kind" to command.kind.name,
                        "status" to AdvanceStatus.PENDIENTE_PAGO.name,
                        "supplier" to supplier.code,
                        "branch" to branch.code,
                        "advanceDate" to command.advanceDate.toString(),
                        "amount" to command.amount,
                        "purpose" to command.purpose,
                        "purchaseOrder" to order?.number,
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-PAY-029 as revised by slice 14c-2 -------------------------------------------------------------------------------------

    /**
     * An employee advance (kind `EMPLEADO`, BR-PAY-044): the employee shared-locked (active), the branch shared, the AEM number; the
     * advance waits for its payment as any other. Served apart from the supplier advances (`EmployeeAdvanceController`).
     */
    @Transactional
    fun createForEmployee(
        command: EmployeeAdvanceCommand,
        session: CurrentSession,
    ): EmployeeAdvanceResponse {
        val tenant = TenantContext.require()
        val errors = mutableListOf<FieldError>()
        val employee = employees.share(command.employeeId)
        if (employee == null) errors += FieldError("employeeId", FieldErrorCode.REFERENCE_NOT_FOUND)
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(command.branchId), forShare = true)[command.branchId]
        when {
            branch == null -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !branch.active -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(employee)
        checkNotNull(branch)
        if (employee.status != "ACTIVO") {
            throw ApiException(PayErrorCode.PAY_EMPLOYEE_NOT_ACTIVE, mapOf("employee" to employee.code, "status" to employee.status))
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(EMPLOYEE_SERIES, command.advanceDate.year)
        jdbc
            .sql(
                "INSERT INTO advance (id, tenant_id, number, kind, employee_id, branch_id, advance_date, currency, amount, purpose, " +
                    "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'EMPLEADO', :employee, :branch, " +
                    ":date, 'GTQ', :amount, :purpose, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "employee" to employee.id,
                    "branch" to branch.id,
                    "date" to command.advanceDate,
                    "amount" to command.amount,
                    "purpose" to command.purpose,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "kind" to AdvanceKind.EMPLEADO.name,
                        "status" to AdvanceStatus.PENDIENTE_PAGO.name,
                        "employee" to employee.code,
                        "branch" to branch.code,
                        "advanceDate" to command.advanceDate.toString(),
                        "amount" to command.amount,
                        "purpose" to command.purpose,
                    ),
            ),
        )
        return getEmployeeAdvance(id)
    }

    /** UC-PAY-068: the advances to employees, which UC-PAY-027 leaves out. */
    @Transactional(readOnly = true)
    fun listEmployees(
        request: ListRequest,
        filter: EmployeeAdvanceFilter,
    ): ListResponse<EmployeeAdvanceResponse> {
        val conditions = mutableListOf("a.tenant_id = :tenant", "a.kind IN ('EMPLEADO', 'SUELDO')")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.kinds.isNotEmpty()) {
            conditions += "a.kind = ANY(:kinds)"
            params["kinds"] =
                SqlArrayValue(
                    "text",
                    *filter.kinds
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        filter.discountMonth?.let {
            conditions += "a.discount_date >= :discountFrom AND a.discount_date < :discountTo"
            params["discountFrom"] = it.atDay(1)
            params["discountTo"] = it.plusMonths(1).atDay(1)
        }
        filter.employeeId?.let {
            conditions += "a.employee_id = :employee"
            params["employee"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "a.status = ANY(:statuses)"
            params["statuses"] =
                SqlArrayValue(
                    "text",
                    *filter.statuses
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        filter.from?.let {
            conditions += "a.advance_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "a.advance_date <= :to"
            params["to"] = it
        }
        filter.q?.let { text ->
            conditions += "(a.number ILIKE :q ESCAPE '\\' OR a.purpose ILIKE :q ESCAPE '\\' OR a.employee_id = ANY(:matching))"
            params["q"] = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            params["matching"] = SqlArrayValue("uuid", *employees.idsMatching(text).toTypedArray())
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "advanceDate" -> "a.advance_date$direction, a.number$direction"
                    "number" -> "a.number$direction"
                    "amount" -> "a.amount$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", a.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT a.id, a.number, a.status, a.amount, a.advance_date, a.purpose, a.employee_id, a.branch_id, a.version, " +
                        "a.kind, " +
                        "a.discount_date, advance_balance(a.tenant_id, a.id) AS balance FROM advance a " +
                        "WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> employeeAdvanceRow(rs) }
                .list()
        val page = rows.take(request.size)
        val people = employees.byIds(page.map { it.second }.distinct())
        val views = salaryStates.of(page.filter { it.first.kind == AdvanceKind.SUELDO }.map { it.first.id })
        val items =
            page.map { (advance, employeeId) ->
                val employee = checkNotNull(people[employeeId]) { "a foreign key" }
                val view = views[advance.id]
                advance.copy(
                    employee = EmployeePaymentEmployee(employee.id, employee.code, employee.name),
                    confirmed = view?.confirmed,
                    payroll = view?.payroll,
                )
            }
        return ListResponse(items, PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    private fun employeeAdvanceRow(rs: ResultSet): Pair<EmployeeAdvanceResponse, UUID> {
        val employeeId = rs.getObject("employee_id", UUID::class.java)
        return EmployeeAdvanceResponse(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = AdvanceStatus.valueOf(rs.getString("status")),
            employee = EmployeePaymentEmployee(employeeId, "", ""), // replaced once the page's employees are read together
            branchId = rs.getObject("branch_id", UUID::class.java),
            advanceDate = rs.getObject("advance_date", LocalDate::class.java),
            amount = rs.getLong("amount"),
            balance = rs.getLong("balance"),
            purpose = rs.getString("purpose"),
            version = rs.getLong("version"),
            kind = AdvanceKind.valueOf(rs.getString("kind")),
            discountDate = rs.getObject("discount_date", LocalDate::class.java),
        ) to employeeId
    }

    /** An employee advance by id, with its balance. */
    @Transactional(readOnly = true)
    fun getEmployeeAdvance(id: UUID): EmployeeAdvanceResponse =
        jdbc
            .sql(
                "SELECT a.id, a.number, a.status, a.amount, a.advance_date, a.purpose, a.employee_id, a.branch_id, a.version, " +
                    "a.kind, " +
                    "a.discount_date, advance_balance(a.tenant_id, a.id) AS balance FROM advance a " +
                    "WHERE a.tenant_id = :tenant AND a.id = :id AND a.kind IN ('EMPLEADO', 'SUELDO')",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                val employee = checkNotNull(employees.find(rs.getObject("employee_id", UUID::class.java))) { "a foreign key" }
                val view = salaryStates.of(listOf(rs.getObject("id", UUID::class.java)))[rs.getObject("id", UUID::class.java)]
                EmployeeAdvanceResponse(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    status = AdvanceStatus.valueOf(rs.getString("status")),
                    employee = EmployeePaymentEmployee(employee.id, employee.code, employee.name),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    advanceDate = rs.getObject("advance_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    balance = rs.getLong("balance"),
                    purpose = rs.getString("purpose"),
                    version = rs.getLong("version"),
                    kind = AdvanceKind.valueOf(rs.getString("kind")),
                    discountDate = rs.getObject("discount_date", LocalDate::class.java),
                    confirmed = view?.confirmed,
                    payroll = view?.payroll,
                )
            }.optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    // ---- UC-PAY-040 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-040. The step and flow numbers are the use case's. */
    @Transactional
    fun cancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AdvanceResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        if (row.status != AdvanceStatus.PENDIENTE_PAGO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_STATUS_INVALID, mapOf("status" to row.status.name, "advance" to row.number)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        // E4: a payment pending approval pays it (its preparation locked the advance, so it is seen here once committed).
        pendingPayment(id)?.let {
            throw ApiException(PayErrorCode.PAY_ADVANCE_IN_USE, mapOf("advance" to row.number, "document" to it))
        }
        val now = clock.instant()
        update(
            row.id,
            row.version,
            "status = 'CANCELADO', cancel_reason = :reason, cancelled_at = :now, cancelled_by = :user",
            mapOf("reason" to reason, "now" to now.toSqlTimestamp(), "user" to session.userId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance.cancel",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to AdvanceStatus.CANCELADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id)
    }

    // ---- for the supplier payments (UC-PAY-008..011) ------------------------------------------------------------------------------

    /** The advances among [ids], locked `FOR NO KEY UPDATE` in id order (after the supplier); an id not the tenant's is missing. */
    fun lockAll(ids: Collection<UUID>): Map<UUID, Locked> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, kind, supplier_id, employee_id, branch_id, advance_date, amount, status, account_id, version, " +
                    "purchase_order_id " +
                    "FROM advance " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    kind = AdvanceKind.valueOf(rs.getString("kind")),
                    supplierId = rs.getObject("supplier_id", UUID::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    advanceDate = rs.getObject("advance_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    status = AdvanceStatus.valueOf(rs.getString("status")),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    version = rs.getLong("version"),
                    employeeId = rs.getObject("employee_id", UUID::class.java),
                    purchaseOrderId = rs.getObject("purchase_order_id", UUID::class.java),
                )
            }.list()
            .associateBy { it.id }
    }

    /** The number of a payment pending approval, other than [except], whose `ANTICIPO` line pays the advance [id]; null when none. */
    fun pendingPayment(
        id: UUID,
        except: UUID? = null,
    ): String? =
        jdbc
            .sql(
                "SELECT p.number FROM supplier_payment_line l " +
                    "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                    "WHERE l.tenant_id = :tenant AND l.advance_id = :advance AND p.status = 'PENDIENTE_APROBACION' " +
                    "AND p.id IS DISTINCT FROM :except ORDER BY p.number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("advance", id)
            .param("except", except)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /**
     * Slice 14c-1 part b (BR-PAY-045, BR-PAY-032): the number of a posted invoice that applies the advance [id], read under the
     * advance's lock (every application takes it); null when none. A payment that paid it is not voided while one does (UC-PAY-010 E13).
     */
    fun applyingInvoice(
        id: UUID,
        except: UUID? = null,
    ): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND advance_id = :advance AND status = 'CONTABILIZADA' " +
                    "AND id IS DISTINCT FROM CAST(:except AS uuid) ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("advance", id)
            .param("except", except)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /**
     * Slice 14c-1 part c (BR-PAY-031, BR-PAY-045): the number of a live refund of the advance [id], read under the advance's lock
     * (every refund and its void take it); null when none. The payment that paid it is not voided while one lives (UC-PAY-010 E13),
     * and an invoice whose ISR to recover a refund returned is not voided first (UC-PAY-004 E18).
     */
    fun liveRefund(id: UUID): String? =
        jdbc
            .sql(
                "SELECT number FROM advance_refund WHERE tenant_id = :tenant AND advance_id = :advance AND status = 'CONTABILIZADO' " +
                    "ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("advance", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /**
     * N-13 a (slice 14c-1 part b, BR-PAY-032): the numbers of [supplierId]'s open advances an invoice could apply, `PROVEEDOR`,
     * `PAGADO` and holding a balance, by number; read under the supplier's lock, which every payment and application takes first.
     */
    fun openOf(supplierId: UUID): List<String> =
        jdbc
            .sql(
                "SELECT a.number FROM advance a WHERE a.tenant_id = :tenant AND a.supplier_id = :supplier AND a.kind = 'PROVEEDOR' " +
                    "AND a.status = 'PAGADO' AND advance_balance(a.tenant_id, a.id) > 0 ORDER BY a.number",
            ).param("tenant", TenantContext.require())
            .param("supplier", supplierId)
            .query { rs, _ -> rs.getString("number") }
            .list()

    /** BR-PAY-045: what the advance [id] holds now (`advance_balance`); read under its lock by an application. */
    fun balance(id: UUID): Long =
        jdbc
            .sql("SELECT advance_balance(:tenant, :id)")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(Long::class.java)
            .single()

    /** BR-PAY-045: the locked [advance] paid by a posted payment; its account set the first time and kept afterwards. */
    fun markPaid(
        advance: Locked,
        accountId: UUID,
        session: CurrentSession,
    ) = update(
        advance.id,
        advance.version,
        "status = 'PAGADO', account_id = :account",
        mapOf("account" to (advance.accountId ?: accountId)),
        session,
    )

    /** BR-PAY-045: the locked [advance] back to `PENDIENTE_PAGO`, its payment voided; its account kept. */
    fun markUnpaid(
        advance: Locked,
        session: CurrentSession,
    ) = update(advance.id, advance.version, "status = 'PENDIENTE_PAGO'", emptyMap(), session)

    /** BR-PAY-047: the locked employee [advance] settled by an approved expense report (`PAGADO` to `LIQUIDADO`). */
    fun markSettled(
        advance: Locked,
        session: CurrentSession,
    ) = update(advance.id, advance.version, "status = 'LIQUIDADO'", emptyMap(), session)

    /** BR-PAY-047: the locked employee [advance] open again, its report voided (`LIQUIDADO` back to `PAGADO`). */
    fun markReopened(
        advance: Locked,
        session: CurrentSession,
    ) = update(advance.id, advance.version, "status = 'PAGADO'", emptyMap(), session)

    /**
     * BR-PAY-053: the locked salary [advance], waiting for its payment, cancelled with the rejection's reason. [afterUnpaid] is true
     * right after [markUnpaid] in the same transaction (a void: `PAGADO` to `PENDIENTE_PAGO` to `CANCELADO`), the version one up.
     */
    fun markCancelled(
        advance: Locked,
        reason: String,
        actor: UUID,
        afterUnpaid: Boolean = false,
    ) = updateBy(
        advance.id,
        advance.version + if (afterUnpaid) 1 else 0,
        "status = 'CANCELADO', cancel_reason = :reason, cancelled_at = :now, cancelled_by = :user",
        mapOf("reason" to reason, "now" to clock.instant().toSqlTimestamp(), "user" to actor),
        actor,
    )

    /** BR-PAY-054: the locked salary [advance] settled by the entry that pays the net (`PAGADO` to `LIQUIDADO`). */
    fun markSettledBy(
        advance: Locked,
        actor: UUID,
    ) = updateBy(advance.id, advance.version, "status = 'LIQUIDADO'", emptyMap(), actor)

    /** BR-PAY-054: the locked salary [advance] open again, the payment that settled it voided (`LIQUIDADO` back to `PAGADO`). */
    fun markReopenedBy(
        advance: Locked,
        actor: UUID,
    ) = updateBy(advance.id, advance.version, "status = 'PAGADO'", emptyMap(), actor)

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private class OrderRow(
        rs: ResultSet,
    ) {
        val id: UUID = rs.getObject("id", UUID::class.java)
        val number: String = rs.getString("number")
        val supplierId: UUID = rs.getObject("supplier_id", UUID::class.java)
        val status: String = rs.getString("status")
    }

    private fun update(
        id: UUID,
        version: Long,
        assignments: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) = updateBy(id, version, assignments, params, session.userId)

    private fun updateBy(
        id: UUID,
        version: Long,
        assignments: String,
        params: Map<String, Any?>,
        actor: UUID,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE advance SET $assignments, updated_at = :updatedAt, updated_by = :updatedBy, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to actor,
                            "tenant" to TenantContext.require(),
                            "id" to id,
                            "version" to version,
                        ),
                ).update()
        check(updated == 1) { "the advance was locked, so the conditional update must find it" }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM advance a WHERE a.tenant_id = :tenant AND a.id = :id AND a.kind IN ('PROVEEDOR', 'IMPORTACION')" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            kind = AdvanceKind.valueOf(rs.getString("kind")),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            advanceDate = rs.getObject("advance_date", LocalDate::class.java),
            currency = rs.getString("currency"),
            amount = rs.getLong("amount"),
            balance = rs.getLong("balance"),
            applied = rs.getLong("applied"),
            isr = rs.getLong("isr"),
            refunded = rs.getLong("refunded"),
            purpose = rs.getString("purpose"),
            purchaseOrderId = rs.getObject("purchase_order_id", UUID::class.java),
            accountId = rs.getObject("account_id", UUID::class.java),
            status = AdvanceStatus.valueOf(rs.getString("status")),
            cancelReason = rs.getString("cancel_reason"),
            cancelledAt = rs.instantOrNull("cancelled_at"),
            cancelledBy = rs.getObject("cancelled_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(rows: List<Row>): List<AdvanceResponse> {
        if (rows.isEmpty()) return emptyList()
        val supplierMap = suppliers.find(rows.mapNotNull { it.supplierId }.distinct())
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val accountMap = accounts.find(rows.mapNotNull { it.accountId }.distinct())
        val orderIds = rows.mapNotNull { it.purchaseOrderId }.distinct()
        val orders =
            if (orderIds.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT id, number, supplier_id, status FROM purchase_order WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
                    ).param("tenant", TenantContext.require())
                    .param("ids", SqlArrayValue("uuid", *orderIds.toTypedArray()))
                    .query { rs, _ -> OrderRow(rs) }
                    .list()
                    .associateBy { it.id }
            }
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.cancelledBy }).toSet())
        return rows.map { row ->
            // 14c-1 records supplier advances only (an employee's, 14c-2, is refused at the record).
            val supplier = supplierMap.getValue(checkNotNull(row.supplierId) { "a supplier advance" })
            val branch = branches.getValue(row.branchId)
            AdvanceResponse(
                id = row.id,
                number = row.number,
                kind = row.kind,
                supplier = InvoiceSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                branch = InvoiceDimensionRef(branch.id, branch.code, branch.name, branch.active),
                advanceDate = row.advanceDate,
                currency = row.currency,
                amount = row.amount,
                balance = row.balance,
                applied = row.applied,
                refunded = row.refunded,
                isrToRecover = row.isr,
                purpose = row.purpose,
                purchaseOrder = row.purchaseOrderId?.let { orders.getValue(it) }?.let { AdvanceOrderRef(it.id, it.number, it.status) },
                status = row.status,
                account = row.accountId?.let { accountMap.getValue(it) }?.let { InvoiceAccountRef(it.id, it.code, it.name) },
                cancelReason = row.cancelReason,
                cancelledAt = row.cancelledAt,
                cancelledBy = row.cancelledBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                recordedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "advance"
        const val SERIES = "ANT"

        /** An employee's advance, kinds `EMPLEADO` and `SUELDO` (BR-NUM-004); `ANT` stays the supplier's and the import's. */
        const val EMPLOYEE_SERIES = "AEM"
        const val SUPPLIER_ID = "supplierId"
        const val BRANCH_ID = "branchId"
        const val PURCHASE_ORDER_ID = "purchaseOrderId"
        private const val SUPPLIER_ACTIVE = "ACTIVO"

        /** BR-PUR-005: an order still being billed. */
        private val OPEN_ORDER = setOf("APROBADA", "FACTURADA_PARCIAL")

        /** BR-PAY-032, BR-PAY-046: what posted invoices apply of an advance and the ISR they withheld from it (its own index). */
        private const val APPLIED =
            "(SELECT coalesce(sum(i.advance_applied), 0) FROM supplier_invoice i WHERE i.tenant_id = a.tenant_id " +
                "AND i.advance_id = a.id AND i.status = 'CONTABILIZADA')"
        private const val ISR =
            "(SELECT coalesce(sum(i.advance_isr), 0) FROM supplier_invoice i WHERE i.tenant_id = a.tenant_id " +
                "AND i.advance_id = a.id AND i.status = 'CONTABILIZADA')"

        /** BR-PAY-031: what live refunds returned of an advance (their own index). */
        private const val REFUNDED =
            "(SELECT coalesce(sum(r.amount), 0) FROM advance_refund r WHERE r.tenant_id = a.tenant_id AND r.advance_id = a.id " +
                "AND r.status = 'CONTABILIZADO')"

        private const val COLUMNS =
            "a.id, a.number, a.kind, a.supplier_id, a.branch_id, a.advance_date, a.currency, a.amount, " +
                "advance_balance(a.tenant_id, a.id) AS balance, $APPLIED AS applied, $ISR AS isr, $REFUNDED AS refunded, " +
                "a.purpose, a.purchase_order_id, " +
                "a.account_id, a.status, a.cancel_reason, " +
                "a.cancelled_at, a.cancelled_by, a.version, a.created_at, a.created_by, a.updated_at, a.updated_by"
    }
}
