package com.bbacore.sales.bil

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.partners.api.Customers
import com.bbacore.payroll.api.VerifiedHours
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.sales.sal.SaleCommand
import com.bbacore.sales.sal.SaleCondition
import com.bbacore.sales.sal.SaleFel
import com.bbacore.sales.sal.SaleLineCommand
import com.bbacore.sales.sal.SaleService
import com.bbacore.tax.api.SalesParameters
import org.slf4j.LoggerFactory
import org.springframework.dao.CannotAcquireLockException
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-BIL-010: the emission of reviewed pre-invoices as credit sales (BR-BIL-010, BR-BIL-012). Each pre-invoice is its own
 * transaction, its own result, and a refusal rolls only it back (E3..E9); the certifier is asked after each commit, outside it
 * (ADR-0018). The sale is made by the sale's own path ([SaleIssuing], UC-SAL-003), never copied.
 *
 * Lock order, one pre-invoice at a time: the pre-invoice `FOR UPDATE`, payroll's validated periods `FOR SHARE`
 * (`VerifiedHours`, read before any customer lock), the customer `FOR NO KEY UPDATE`, the contract's rows `FOR SHARE`, then the
 * sale's own locks (the dimensions, the products, the counter, the entries). A void or a rejection locks the sale, the
 * pre-invoice it names, then the customer, so the two never wait on each other: a pre-invoice names its sale only once the sale's
 * transaction commits.
 */
@Service
internal class BillingEmission(
    private val store: BillingStore,
    private val contracts: CustomerContracts,
    private val customers: Customers,
    private val verified: VerifiedHours,
    private val sales: SaleService,
    private val fel: SaleFel,
    private val parameters: SalesParameters,
    private val tenantTransaction: TenantTransaction,
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(BillingEmission::class.java)

    /** UC-BIL-010 steps 3 to 8: [items] in the request's order, each in its own transaction. */
    fun emit(
        items: List<BillVersionRef>,
        session: CurrentSession,
    ): EmitResponse {
        // E1 (BR-APR-005): `billing.emit` is the endpoint's; the sale's own permission is checked here, on the server.
        if (SalPermissions.SALE_CREATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.SALE_CREATE))
        }
        // BR-INT-006, as UC-SAL-003 E4: with no certifier nothing is emitted, and never through the simulated one by default.
        if (!fel.configured()) throw ApiException(SalErrorCode.SAL_CERTIFIER_NOT_CONFIGURED)
        val tenant = TenantContext.require()
        val emitted = mutableMapOf<UUID, UUID>()
        val results =
            items.map { item ->
                try {
                    val sale = tenantTransaction.execute(tenant) { emitOne(item, session) }
                    emitted[item.id] = sale
                    null
                } catch (refused: ApiException) {
                    failed(item.id, refused.errorCode.code, refused.params, refused.fieldErrors)
                } catch (busy: PessimisticLockingFailureException) {
                    log.warn("pre-invoice {} not emitted, a lock wait: {}", item.id, busy.javaClass.simpleName)
                    failed(item.id, GenericErrorCode.SERVICE_UNAVAILABLE.code, emptyMap(), emptyList())
                } catch (busy: CannotAcquireLockException) {
                    log.warn("pre-invoice {} not emitted, a lock wait: {}", item.id, busy.javaClass.simpleName)
                    failed(item.id, GenericErrorCode.SERVICE_UNAVAILABLE.code, emptyMap(), emptyList())
                } catch (broken: RuntimeException) {
                    // A deferred check of the database at commit, never an expected answer: the sale and the pre-invoice rolled back.
                    log.error("pre-invoice {} not emitted", item.id, broken)
                    failed(item.id, GenericErrorCode.INTERNAL_ERROR.code, emptyMap(), emptyList())
                }
            }
        // Step 7, A1: the certifier after each commit; a rejection voids the sale and its pre-invoice (BR-BIL-011) in its own
        // transaction, so what each result shows is read after it.
        emitted.forEach { (_, sale) -> fel.afterIssue(tenant, sale, session.userId) }
        val after =
            if (emitted.isEmpty()) {
                emptyMap()
            } else {
                tenantTransaction.execute(tenant) { emitted.keys.mapNotNull { store.bill(it, lock = false) }.associateBy { it.id } }
            }
        return EmitResponse(
            items.mapIndexed { index, item ->
                results[index] ?: after[item.id]?.let { row ->
                    EmitResult(
                        item.id,
                        row.status,
                        row.version,
                        EmitSale(checkNotNull(row.saleId), checkNotNull(row.saleNumber), row.saleFelStatus),
                        null,
                    )
                } ?: failed(item.id, GenericErrorCode.RESOURCE_NOT_FOUND.code, emptyMap(), emptyList())
            },
        )
    }

    private fun failed(
        id: UUID,
        code: String,
        params: Map<String, Any?>,
        fields: List<FieldError>,
    ) = EmitResult(
        id,
        null,
        null,
        null,
        BillResultError(
            code,
            if (fields.isEmpty()) {
                params
            } else {
                params +
                    ("fields" to fields.map { mapOf("field" to it.field, "code" to it.code) })
            },
        ),
    )

    /** One pre-invoice in the transaction [emit] opened: the sale's id. */
    private fun emitOne(
        item: BillVersionRef,
        session: CurrentSession,
    ): UUID {
        val row = store.bill(item.id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.status != BillStatus.REVISADA) {
            // E6: an emitted one also names its sale, so a request sent twice answers with the sale it made.
            throw ApiException(
                BilErrorCode.BIL_STATUS_INVALID,
                mapOf("status" to row.status.name) +
                    (row.saleId?.let { mapOf("sale" to it.toString(), "number" to row.saleNumber) } ?: emptyMap()),
            )
        }
        if (row.version != item.version) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val lines = store.lines(row.id)
        val period = row.period
        // E4: the days still validated, read before the customer is locked (payroll's order). Rentals alone need no validated day.
        if (lines.any { it.kind != BillLineKind.RENTA }) {
            val pending = verified.pendingDays(period.start, period.end)
            if (pending.isNotEmpty()) {
                throw ApiException(
                    BilErrorCode.BIL_HOURS_NOT_VALIDATED,
                    mapOf("from" to pending.first().toString(), "to" to pending.last().toString()),
                )
            }
        }
        // The customer's lock before the contract's rows (a contract is written under it); `issue` takes it again, held already.
        val customer = customers.lock(row.customerId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val contract =
            contracts.shareContracts(listOf(row.contractId))[row.contractId] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

        fun notBillable(reason: String): Nothing =
            throw ApiException(BilErrorCode.BIL_CONTRACT_NOT_BILLABLE, mapOf("reason" to reason, "contract" to contract.reference))
        // E5.
        when {
            customer.status != ACTIVO || contract.customerSegment != ContractLineRef.INSTITUCIONAL -> notBillable("CUSTOMER_NOT_ACTIVE")
            !customer.creditEnabled -> notBillable("NO_CREDIT")
            !contract.inForceOver(
                period.start,
                period.end,
            ) ||
                !contract.inForceOver(row.invoiceDate, row.invoiceDate) -> notBillable("NOT_IN_FORCE")
        }
        val branch = contract.branchId ?: notBillable("NO_BRANCH")
        // E3: the rate in force at the period's end, as generated, and on the invoice date, as the sale lists it.
        val named = lines.map { it.contractLineId }.distinct()
        val ofLines = contracts.lines(named)
        val atEnd = contracts.ratesOn(named, period.end)
        val onDate = contracts.ratesOn(named, row.invoiceDate)
        lines.forEach { line ->
            val current = if (atEnd[line.contractLineId] != line.rate) atEnd[line.contractLineId] else onDate[line.contractLineId]
            if (current == null) notBillable("NO_RATE")
            if (current != line.rate) throw ApiException(BilErrorCode.BIL_RATE_CHANGED, mapOf("line" to line.lineNo, "rate" to current))
            val ref = ofLines[line.contractLineId]
            if (ref == null || ref.contractId != contract.id || !ref.inForce(row.invoiceDate)) notBillable("NOT_IN_FORCE")
        }
        // Step 6: the sale's own path. Lines that bill nothing are left out (a sale line is at least a cent).
        val billed = lines.filter { it.amount > 0 }
        val today = BusinessDate.today(clock)
        val min = maxOf(today.minusDays(parameters.dteEmissionBackDays(today).toLong()), MIN_SALE_DATE)
        val dateErrors = mutableListOf<FieldError>()
        if (row.invoiceDate.isAfter(today)) {
            dateErrors +=
                FieldError(SALE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
        }
        if (row.invoiceDate.isBefore(min)) dateErrors += FieldError(SALE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to min.toString()))
        if (billed.size > MAX_SALE_LINES) {
            dateErrors += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_SALE_LINES))
        }
        if (dateErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = dateErrors)
        val sale =
            sales.issue(
                SaleCommand(
                    customerId = row.customerId,
                    saleDate = row.invoiceDate,
                    branchId = branch,
                    costCenterId = null,
                    businessLineId = null,
                    projectId = contract.projectId,
                    condition = SaleCondition.CREDITO,
                    receivedIn = null,
                    discount = 0,
                    notes = row.description,
                    lines =
                        billed.map { line ->
                            val ref = ofLines.getValue(line.contractLineId)
                            SaleLineCommand(
                                productId = ref.productId,
                                description = line.description(ref),
                                quantity = line.billableHours,
                                unitPrice = line.rate,
                                contractLineId = line.contractLineId,
                            )
                        },
                    contractId = contract.id,
                    billId = row.id,
                ),
                session,
            )
        // The sale is the pre-invoice's to the cent (a customer's exemption that changed would split another IVA): E8's rollback.
        if (sale.total != row.total || sale.base != lines.sumOf { it.base } || sale.vat != lines.sumOf { it.vat }) {
            notBillable("VAT_CHANGED")
        }
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE billing_bill SET status = 'EMITIDA', sale_id = :sale, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REVISADA'",
                ).param("sale", sale.id)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the pre-invoice is locked and reviewed" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "billing_bill.emit",
                entityType = BillingService.BILL,
                entityId = row.id,
                before = mapOf("status" to BillStatus.REVISADA.name),
                after = mapOf("status" to BillStatus.EMITIDA.name, "sale" to sale.number, "total" to row.total),
            ),
        )
        return sale.id
    }

    private fun LineRow.description(line: ContractLineRef): String? =
        when (kind) {
            BillLineKind.ADICIONAL -> listOfNotNull("Servicios adicionales", line.description).joinToString(" · ").take(MAX_DESCRIPTION)
            else -> line.description
        }

    companion object {
        const val ACTIVO = "ACTIVO"
        const val SALE_DATE = "saleDate"
        const val LINES = "lines"
        const val MAX_SALE_LINES = 50
        const val MAX_DESCRIPTION = 200
        val MIN_SALE_DATE: LocalDate = LocalDate.of(2026, 1, 1)
    }
}

/**
 * BR-BIL-011 (slice 21b): what a sale's void or rejection does to the pre-invoice it emitted, in the sale's own transaction
 * (UC-SAL-004 A5, UC-SAL-003 A2). Called by `SaleFelRecorder.reverse` after the sale is locked and before the customer is.
 */
@org.springframework.stereotype.Component
internal class EmittedBills(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    fun voided(
        saleId: UUID,
        person: UUID,
        reason: String,
    ) {
        val tenant = TenantContext.require()
        val bill =
            jdbc
                .sql(
                    "SELECT id, version FROM billing_bill WHERE tenant_id = :tenant AND sale_id = :sale AND status = 'EMITIDA' " +
                        "FOR UPDATE",
                ).param("tenant", tenant)
                .param("sale", saleId)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getLong("version") }
                .optional()
                .orElse(null) ?: return
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE billing_bill SET status = 'ANULADA', updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            ).param("now", now.toSqlTimestamp())
            .param("user", person)
            .param("tenant", tenant)
            .param("id", bill.first)
            .param("version", bill.second)
            .update()
            .also { check(it == 1) { "the pre-invoice is locked" } }
        // Its extra services are billable again: a new pre-invoice may take them (BR-BIL-004, BR-BIL-011).
        jdbc
            .sql(
                "UPDATE billing_extra_service SET status = 'PENDIENTE', bill_id = NULL, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND bill_id = :id AND status = 'FACTURADO'",
            ).param("now", now.toSqlTimestamp())
            .param("user", person)
            .param("tenant", tenant)
            .param("id", bill.first)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(person),
                action = "billing_bill.annul",
                entityType = BillingService.BILL,
                entityId = bill.first,
                before = mapOf("status" to BillStatus.EMITIDA.name),
                after = mapOf("status" to BillStatus.ANULADA.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
    }
}
