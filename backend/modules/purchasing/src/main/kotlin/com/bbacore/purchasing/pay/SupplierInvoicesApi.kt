package com.bbacore.purchasing.pay

import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.ExpenseInvoiceCommand
import com.bbacore.purchasing.api.InvoiceState
import com.bbacore.purchasing.api.RecordedEntry
import com.bbacore.purchasing.api.RecordedInvoice
import com.bbacore.purchasing.api.SupplierInvoiceCommand
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID

/**
 * `purchasing.api.SupplierInvoices` (UseCase-PAY.md, "What increment 10b adds"; caller `integrations`, UC-INT-001..006): the states
 * of invoices (stage 1, moved here from `ReceivedDtes`), and UC-PAY-003's own parser and record (stage 2): [parse] is the parser of
 * `POST /api/v1/supplier-invoices`, [record] the same `SupplierInvoiceService.record` its controller calls, [recordExpenses] the
 * service's bulk of one-line expense invoices. The writes join the caller's transaction; the service checks `supplier_invoice.post`.
 */
@Component
internal class SupplierInvoicesApi(
    private val jdbc: JdbcClient,
    private val parser: SupplierInvoiceParser,
    private val service: SupplierInvoiceService,
) : SupplierInvoices {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun states(ids: Collection<UUID>): Map<UUID, InvoiceState> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, number, status FROM supplier_invoice WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toSet().toTypedArray()))
            .query { rs, _ -> InvoiceState(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getString("status")) }
            .list()
            .associateBy { it.id }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun voided(since: Instant): List<UUID> =
        jdbc
            .sql("SELECT id FROM supplier_invoice WHERE tenant_id = :tenant AND status = 'ANULADA' AND voided_at >= :since ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("since", since.toSqlTimestamp())
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()

    override fun parse(body: JsonNode?): SupplierInvoiceCommand = SupplierInvoiceCommand(parser.parse(body))

    @Transactional(propagation = Propagation.MANDATORY)
    override fun record(
        command: SupplierInvoiceCommand,
        session: CurrentSession,
    ): RecordedInvoice = answer(service.record(command.command, session))

    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordExpenses(
        commands: List<ExpenseInvoiceCommand>,
        session: CurrentSession,
    ): List<RecordedInvoice> = service.recordExpenses(commands, session).map(::answer)

    private fun answer(recorded: SupplierInvoiceService.Recorded) =
        RecordedInvoice(
            id = recorded.id,
            number = recorded.number,
            status = recorded.status.name,
            entry = recorded.entryId?.let { RecordedEntry(it, checkNotNull(recorded.entryNumber)) },
            total = recorded.total,
            vat = recorded.vat,
            supplierId = recorded.supplierId,
            supplierNit = recorded.supplierNit,
        )
}
