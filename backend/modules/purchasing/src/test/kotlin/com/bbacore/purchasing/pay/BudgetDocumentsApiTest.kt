package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.BudgetDocument
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentState
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.purchasing.api.BudgetDocuments
import com.bbacore.purchasing.api.InvoicedBase
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

/**
 * `purchasing.api.BudgetDocuments` (T-BUD B3, BR-REP-033, ADR-0029): the state of the documents a reservation names, and what the
 * invoices billing an order have debited per cell. `reporting` is its caller from stage 3; here it is read directly.
 */
class BudgetDocumentsApiTest : AbstractApiTest() {
    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var documents: BudgetDocuments

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun PayCompany.states(vararg refs: BudgetDocumentRef): Map<BudgetDocumentRef, BudgetDocument> =
        tenantTransaction.execute(tenant) { documents.states(refs.toList()) }

    private fun invoiceRef(id: String) = BudgetDocumentRef(BudgetDocumentType.SUPPLIER_INVOICE, UUID.fromString(id))

    private fun orderRef(id: String) = BudgetDocumentRef(BudgetDocumentType.PURCHASE_ORDER, UUID.fromString(id))

    @Test
    fun `BR-REP-033 the state of invoices and orders`() {
        val c = company()
        val posted = c.recorded()
        val voided = c.recorded().also { c.voided(it) }
        // A price above the order's: the invoice waits for its authorisation.
        val order = c.approvedOrder(listOf(c.po.expense(15_000)))
        val waiting = c.recorded(c.body(listOf(c.expense(16_500, orderLine = 1)), order = order))
        assertEquals("PENDIENTE_AUTORIZACION", c.reader.get("$INVOICES/$waiting").read<String>("$.status"))
        val missing = BudgetDocumentRef(BudgetDocumentType.SUPPLIER_INVOICE, UUID.randomUUID())
        val foreign = invoiceRef(company().recorded())
        val answer = c.states(invoiceRef(posted), invoiceRef(voided), invoiceRef(waiting), orderRef(order), missing)
        assertEquals(BudgetDocumentState.POSTED, answer.getValue(invoiceRef(posted)).state)
        assertEquals(BudgetDocumentState.VOIDED, answer.getValue(invoiceRef(voided)).state)
        assertEquals(BudgetDocumentState.NOT_POSTED, answer.getValue(invoiceRef(waiting)).state)
        assertEquals(BudgetDocumentState.NOT_POSTED, answer.getValue(orderRef(order)).state, "an order never posts")
        assertEquals(false, answer.getValue(orderRef(order)).fullyInvoiced, "an approved order is not FACTURADA")
        assertEquals(false, answer.getValue(invoiceRef(posted)).fullyInvoiced, "only an order is ever fully invoiced")
        // As the owner with the order's guards off: the database ties FACTURADA to the posted invoices' quantities (BR-PUR-004).
        c.owner(
            "ALTER TABLE purchase_order DISABLE TRIGGER USER",
            "UPDATE purchase_order SET status = 'FACTURADA', version = version + 1 WHERE id = '$order'",
            "ALTER TABLE purchase_order ENABLE TRIGGER USER",
        )
        assertEquals(true, c.states(orderRef(order)).getValue(orderRef(order)).fullyInvoiced, "a FACTURADA order is settled")
        assertEquals(
            c.query("SELECT number FROM supplier_invoice WHERE id = ?::uuid", posted).single()["number"],
            answer.getValue(invoiceRef(posted)).number,
        )
        assertNull(answer[missing], "a missing document is missing")
        assertEquals(emptySet<BudgetDocumentRef>(), c.states(foreign).keys, "another company's, the same")
        assertEquals(emptyMap<BudgetDocumentRef, BudgetDocument>(), c.states())
    }

    @Test
    fun `BR-REP-033 the base the posted invoices of an order debited, per cell`() {
        val c = company()
        val line = TestDimensions.businessLine(c.tenant, "21")
        val order =
            c.approvedOrder(
                listOf(c.po.inventory(c.p1, 12_000, 1000), c.po.expense(15_000), c.po.expense(5_000, account = Codes.OTHER_EXPENSE)),
                extra = """"businessLineId":"$line","costCenterId":"${c.cc}"""",
            )
        val none = c.approvedOrder(listOf(c.po.expense(1_000)))

        fun invoiced(vararg orders: String) = tenantTransaction.execute(c.tenant) { documents.invoicedBase(orders.map(UUID::fromString)) }
        assertEquals(emptyList<InvoicedBase>(), invoiced(order).getValue(UUID.fromString(order)), "nothing billed yet")
        val extra = """"costCenterId":"${c.cc}","businessLineId":"$line""""
        val first =
            c.recorded(
                c.body(
                    listOf(c.inventory(c.p1, 12_000, 1000, orderLine = 1), c.expense(15_000, Codes.EXPENSE, orderLine = 2)),
                    order = order,
                    extra = extra,
                ),
            )
        val entry = c.entryLines(c.entryOf(first)["id"])
        val debits = entry.filter { (it["debit"] as Number).toLong() > 0 && it["line_no"] as Int <= 2 }
        val answer = invoiced(order, none)
        val billed = answer.getValue(UUID.fromString(order))
        assertEquals(2, billed.size, "one per cell")
        assertEquals(debits.sumOf { (it["debit"] as Number).toLong() }, billed.sumOf { it.base }, "the base, IVA credited out")
        assertEquals(
            c.account(Codes.EXPENSE),
            billed
                .first {
                    it.base ==
                        (debits.first { d -> d["code"] == Codes.EXPENSE }["debit"] as Number).toLong()
                }.accountId,
        )
        assertEquals(setOf(c.cc), billed.map { it.costCenterId }.toSet())
        assertEquals(setOf(line), billed.map { it.businessLineId }.toSet())
        assertEquals(emptyList<InvoicedBase>(), answer.getValue(UUID.fromString(none)))
        // A voided invoice bills nothing.
        c.voided(first)
        assertEquals(emptyList<InvoicedBase>(), invoiced(order).getValue(UUID.fromString(order)))
    }
}
