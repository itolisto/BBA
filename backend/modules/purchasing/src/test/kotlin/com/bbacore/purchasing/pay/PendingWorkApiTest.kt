package com.bbacore.purchasing.pay

import com.bbacore.approval.api.PendingCount
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.PurchaseOrderApprovals
import com.bbacore.purchasing.api.WaitingSupplierInvoices
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * UC-REP-004's two lines of slice 12c (user, 2026-12-07), read from their owner's `api` as `reporting` reads them: what each counts for a
 * person is what the endpoints accept from that person now, and `waiting` is what the line's list shows. `reporting`'s own tests check
 * the lines' gates (TC-REP-004-07); the counts are tested here, where the waiting invoices and the revisions can be made.
 */
class PendingWorkApiTest : AbstractApiTest() {
    @Autowired private lateinit var invoices: WaitingSupplierInvoices

    @Autowired private lateinit var orders: PurchaseOrderApprovals

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun PayCompany.toAuthorize(person: TestClient): PendingCount =
        tenantTransaction.execute(tenant) { invoices.toAuthorize(po.idOf(person)) }

    private fun PayCompany.revisionsFor(
        person: TestClient,
        review: Boolean = false,
        approve: Boolean = false,
        unlimited: Boolean = false,
    ): PendingCount = tenantTransaction.execute(tenant) { orders.revisions(po.idOf(person), review, approve, unlimited) }

    /** An approved level-1 order: line 1, 12 units of p1 at Q10.00; line 2, a GASTO of Q150.00. */
    private fun PayCompany.order(): String = approvedOrder(listOf(po.inventory(p1, 12_000, 1000), po.expense(15_000)))

    /** An invoice of [quantity] thousandths of line 1 of [order] at [price] a unit, recorded by [by]; it waits for authorisation. */
    private fun PayCompany.waiting(
        order: String,
        quantity: Long = 6000,
        price: Long = 1100,
        by: TestClient = accountant,
    ): String =
        record(body(listOf(inventory(p1, quantity, price, orderLine = 1)), order = order, number = dte()), by = by)
            .andExpect(status().isCreated)
            .also { assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.status")) }
            .read<String>("$.id")

    private fun PayCompany.invoiceAct(
        by: TestClient,
        id: String,
        action: String,
        body: String? = null,
    ): ResultActions = by.post("$INVOICES/$id/$action", body, ifMatch(version(id)))

    private fun revise(
        by: TestClient,
        c: PayCompany,
        order: String,
        body: String,
    ): ResultActions = by.post("$ORDERS/$order/revisions", body, ifMatch(c.orderVersion(order)))

    private fun revisionAct(
        by: TestClient,
        order: String,
        action: String,
        version: Long,
        body: String? = null,
        n: Int = 1,
    ): ResultActions = by.post("$ORDERS/$order/revisions/$n/$action", body, ifMatch(version))

    @Test
    fun `TC-REP-004-09 supplier invoices to authorise`() {
        val c = company()
        val approver = signedIn(c.tenant, INV_READ, APPROVE)
        // A recorder who also holds the approval: the invoice they recorded waits for someone else (BR-PAY-022).
        val recorder = signedIn(c.tenant, INV_READ, INV_POST, APPROVE)
        val order = c.order()
        val first = c.waiting(order, by = recorder)
        company().let { it.waiting(it.order()) }

        assertEquals(PendingCount(1, 1), c.toAuthorize(approver))
        assertEquals(PendingCount(0, 1), c.toAuthorize(recorder), "the recorder")
        assertEquals(
            "SUBMITTER",
            c.invoiceAct(recorder, first, "authorize").refused(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"),
        )

        // Its difference rejected, the invoice no longer waits for an authorisation: neither counted nor waiting.
        c.invoiceAct(approver, first, "reject-difference", """{"reason":"Precio distinto"}""").andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), c.toAuthorize(approver))

        // Another invoice of the order waits; while a revision of the order is pending it is held (UC-PAY-012 E9).
        val second = c.waiting(order, quantity = 4000)
        assertEquals(PendingCount(1, 1), c.toAuthorize(approver))
        val price = """{"invoiceId":"$first","reason":"Sube el precio","lines":[{"lineNo":1,"quantity":12000,"unitPrice":1100}]}"""
        revise(c.po.buyer2, c, order, price).andExpect(status().isCreated)
        assertEquals(PendingCount(0, 1), c.toAuthorize(approver), "an order under revision")
        c.invoiceAct(approver, second, "authorize").refused(409, "PAY_ORDER_UNDER_REVISION")
        revisionAct(c.po.buyer2, order, "withdraw", 2).andExpect(status().isOk)
        assertEquals(PendingCount(1, 1), c.toAuthorize(approver))

        // A revision approved to the invoiced price changes its differences: it still waits, counted, but the authorisation is refused
        // until the accountant compares it again (UC-PAY-014). The line counts it (a known overcount, UC-REP-004).
        revise(c.po.buyer2, c, order, price).andExpect(status().isCreated)
        revisionAct(c.po.reviewer, order, "review", 2, n = 2).andExpect(status().isOk)
        assertEquals(PendingCount(1, 1), c.toAuthorize(approver), "its differences changed")
        c.invoiceAct(approver, second, "authorize").refused(409, "PAY_DIFFERENCES_CHANGED")

        // Discarded, it is gone from the line (its round withdrawn with it).
        c.invoiceAct(c.accountant, second, "discard", """{"reason":"Duplicada"}""").andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), c.toAuthorize(approver))
        assertEquals(PendingCount(0, 0), c.toAuthorize(recorder))
    }

    @Test
    fun `TC-REP-004-10 order revisions to review or authorise`() {
        val c = company()
        val reviewer = c.po.reviewer
        val manager = c.po.manager
        val director = c.po.director
        val admin = c.po.admin
        // A buyer who also reviews: the revision they propose waits for someone else (BR-APR-002).
        val proposer = signedIn(c.tenant, PO_READ, PO_CREATE, PO_REVIEW)

        // Level 1, one step: the review approves it (R3's table, as UC-PUR-012 applies it).
        val small = c.order()
        val rejected = c.waiting(small)
        c.invoiceAct(signedIn(c.tenant, INV_READ, APPROVE), rejected, "reject-difference", """{"reason":"No"}""").andExpect(status().isOk)
        val price = """{"invoiceId":"$rejected","reason":"Sube el precio","lines":[{"lineNo":1,"quantity":12000,"unitPrice":1100}]}"""
        assertEquals(1, revise(proposer, c, small, price).andExpect(status().isCreated).read<Int>("$.revisions[0].approvalLevel"))
        assertEquals(PendingCount(1, 1), c.revisionsFor(reviewer, review = true))
        assertEquals(PendingCount(0, 1), c.revisionsFor(proposer, review = true), "the proposer")
        assertEquals(PendingCount(0, 1), c.revisionsFor(manager, approve = true), "a level-1 revision is the review's")
        assertEquals(
            "SUBMITTER",
            revisionAct(proposer, small, "review", 2).refused(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"),
        )
        revisionAct(reviewer, small, "review", 2).andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), c.revisionsFor(reviewer, review = true))

        // Level 3, two steps: the review validates it, then an authoriser with the unlimited code approves it (BR-PUR-001, BR-PUR-002).
        val big = c.order()
        val other = c.waiting(big)
        c.invoiceAct(signedIn(c.tenant, INV_READ, APPROVE), other, "reject-difference", """{"reason":"No"}""").andExpect(status().isOk)
        val raise =
            """{"invoiceId":"$other","reason":"Se amplía la orden","quoteReference":"COT-77",""" +
                """"lines":[{"lineNo":1,"quantity":3000000,"unitPrice":1000}]}"""
        assertEquals(3, revise(c.po.buyer2, c, big, raise).andExpect(status().isCreated).read<Int>("$.revisions[0].approvalLevel"))
        assertEquals(PendingCount(1, 1), c.revisionsFor(admin, review = true, approve = true, unlimited = true))
        assertEquals(PendingCount(0, 1), c.revisionsFor(director, approve = true, unlimited = true), "not yet at its authorisation")
        revisionAct(admin, big, "review", 2).andExpect(status().isOk)
        assertEquals(PendingCount(0, 1), c.revisionsFor(admin, review = true, approve = true, unlimited = true), "the validator")
        assertEquals(PendingCount(0, 1), c.revisionsFor(reviewer, review = true), "a reviewer at the authorisation")
        assertEquals(PendingCount(0, 1), c.revisionsFor(manager, approve = true), "level 3 without the unlimited code")
        revisionAct(manager, big, "approve", 3).andExpect(status().isForbidden)
        revisionAct(admin, big, "approve", 3).refused(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals(PendingCount(1, 1), c.revisionsFor(director, approve = true, unlimited = true))
        revisionAct(director, big, "approve", 3).andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), c.revisionsFor(director, approve = true, unlimited = true))
    }

    private companion object {
        const val ORDERS = "/api/v1/purchase-orders"
        const val INV_READ = "supplier_invoice.read"
        const val INV_POST = "supplier_invoice.post"
        const val APPROVE = "supplier_invoice.approve"
        const val PO_READ = "purchase_order.read"
        const val PO_CREATE = "purchase_order.create"
        const val PO_REVIEW = "purchase_order.review"
    }
}
