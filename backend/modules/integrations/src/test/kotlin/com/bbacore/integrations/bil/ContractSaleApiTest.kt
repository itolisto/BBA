package com.bbacore.integrations.bil

import com.bbacore.integrations.sal.RECEIPTS
import com.bbacore.integrations.sal.RefundDocDesk
import com.bbacore.integrations.sal.Returns
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.long
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate

/** UC-SAL-003 A16 and E28 (a sale naming a contract) and UC-SAL-046 (a contract's sales), slice 21b, BR-BIL-012, BR-SAL-050. */
class ContractSaleApiTest : SaleTestBase() {
    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun emissionDesk(c: SalesCompany = company()) = EmissionDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun typed(
        d: EmissionDesk,
        contract: EmissionDesk.Contract,
        post: EmissionDesk.Post,
        unitPrice: Long? = null,
        withContract: Boolean = true,
    ) = d.c.issue(
        d.c.body(
            lines =
                listOf(
                    """{"productId":"${d.c.service}","quantity":1000,"contractLineId":"${post.id}"""" +
                        (unitPrice?.let { ""","unitPrice":$it""" } ?: "") + "}",
                ),
            customer = contract.customer,
            extra = if (withContract) """"contractId":"${contract.id}"""" else "",
        ),
    )

    @Test
    fun `TC-SAL-046-03 a sale naming a contract`() {
        val d = emissionDesk()
        val c = d.c
        val customer = c.customer()
        val contract = d.contract(customer, "CT-A")
        val post = d.post(contract, 1, 11_500)
        // At the contract's rate: no co-signature, the contract's project, the line's contract line.
        val id = typed(d, contract, post).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(contract.id, c.query("SELECT contract_id FROM sale WHERE id = ?::uuid", id).single()["contract_id"])
        assertEquals(post.id, c.query("SELECT contract_line_id FROM sale_line WHERE sale_id = ?::uuid", id).single()["contract_line_id"])
        assertEquals(11_500L, c.query("SELECT list_price FROM sale_line WHERE sale_id = ?::uuid", id).single()["list_price"])
        // Another price needs the supervisor.
        typed(d, contract, post, unitPrice = 12_000).expectError(422, "SAL_PRICE_COSIGNATURE_REQUIRED")
        // Another customer's, an ended and an associate's contract.
        val other = d.contract(c.customer(), "CT-B")
        val otherPost = d.post(other, 1)
        c
            .issue(
                c.body(
                    listOf("""{"productId":"${c.service}","quantity":1000,"contractLineId":"${otherPost.id}"}"""),
                    customer = customer,
                    extra = """"contractId":"${other.id}"""",
                ),
            ).expectError(422, "SAL_CONTRACT_NOT_IN_FORCE")
        val ended = d.contract(customer, "CT-C", validTo = LocalDate.of(2026, 11, 10))
        typed(d, ended, d.post(ended, 1)).expectError(422, "SAL_CONTRACT_NOT_IN_FORCE")
        // A line naming a contract line with no contract on the sale.
        typed(d, contract, post, withContract = false)
            .andExpect(status().isBadRequest)
            .also { assertEquals(setOf("lines[0].contractLineId" to "NOT_ALLOWED_VALUE"), it.fieldErrors()) }
        assertEquals(1L, c.query("SELECT count(*) AS n FROM sale WHERE contract_id IS NOT NULL").single()["n"])
    }

    @Test
    fun `TC-SAL-046-01 a contract's sales`() {
        val d = emissionDesk()
        val f = d.Fleet(days = 3)
        val customer = f.customers.first()
        val first = d.reviewed(f)
        val firstSale = d.emit(first).andExpect(status().isOk).read<String>("$.results[0].sale.id")
        runWorkerFor(d.c)
        // Two sales typed naming the contract, one of them voided; and a sale of the customer naming no contract.
        val voided = typed(d, f.contract, f.post).andExpect(status().isCreated).read<String>("$.id")
        val live = typed(d, f.contract, f.post).andExpect(status().isCreated).read<String>("$.id")
        runWorkerFor(d.c)
        d.c.void(voided).andExpect(status().isOk)
        d.c.issued(d.c.body(listOf(d.c.line(d.c.service)), customer = customer))
        val read = signedIn(d.c.tenant, "sale.read")
        val page =
            read
                .get("/api/v1/customer-contracts/${f.contract.id}/sales")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.contract.reference").value("CT-1"))
                .andExpect(jsonPath("$.items.length()").value(3))
        // Sale date descending, then number descending: the two typed ones (today), then the batch one (the 15th).
        assertEquals(listOf(live, voided, firstSale), page.read<List<String>>("$.items[*].id"))
        assertEquals(listOf("EMITIDA", "ANULADA", "EMITIDA"), page.read<List<String>>("$.items[*].status"))
        page.andExpect(jsonPath("$.items[2].bill.periodEnd").value("2026-11-15"))
        page.andExpect(jsonPath("$.items[0].bill").doesNotExist())
        val totals = page.read<List<Number>>("$.items[?(@.status == 'EMITIDA')].total").sumOf { it.toLong() }
        assertEquals(totals, page.read<Number>("$.totals.billed").toLong())
        // A range.
        read
            .get("/api/v1/customer-contracts/${f.contract.id}/sales", "to" to "2026-11-16")
            .andExpect(jsonPath("$.items.length()").value(1))
    }

    @Test
    fun `TC-SAL-046-05 a voided sale of a contract that owes again`() {
        val d = emissionDesk()
        val c = d.c
        val customer = c.customer()
        val contract = d.contract(customer, "CT-A")
        val post = d.post(contract, 1, 11_500)
        // Two credit sales on the contract: one of 11 500, paid by cheque and then voided, and one of 23 000 (two units) that stays open.
        val sale = typed(d, contract, post).andExpect(status().isCreated).read<String>("$.id")
        c.issued(
            c.body(
                listOf("{\"productId\":\"${c.service}\",\"quantity\":2000,\"contractLineId\":\"${post.id}\"}"),
                customer = customer,
                extra = "\"contractId\":\"${contract.id}\"",
            ),
        )
        assertEquals(
            listOf("CREDITO" to "CERTIFICADO"),
            c.query("SELECT condition, fel_status FROM sale WHERE id = ?::uuid", sale).map { it["condition"] to it["fel_status"] },
        )
        val signer = { permissions: Array<out String> -> signedIn(c.tenant, *permissions) }
        val returns = Returns(c, signer)
        val refunds = RefundDocDesk(c, signer)
        val read = signedIn(c.tenant, "sale.read")

        /** The voided sale's balance, then `totals.billed` and `totals.balance`. */
        fun figures(): Triple<Long, Long, Long> {
            val page = read.get("/api/v1/customer-contracts/${contract.id}/sales").andExpect(status().isOk)
            return Triple(
                page.read<List<Number>>("$.items[?(@.id == '$sale')].balance").single().toLong(),
                page.read<Number>("$.totals.billed").toLong(),
                page.read<Number>("$.totals.balance").toLong(),
            )
        }
        val cheque = returns.cheque(listOf(sale to 11_500L), customer = customer)
        refunds.admin
            .post("$RECEIPTS/$cheque/confirm-cheque", "{\"fundsReleasedOn\":\"${c.today()}\"}", ifMatch(returns.version(cheque)))
            .andExpect(status().isOk)
        assertEquals(Triple(0L, 34_500L, 23_000L), figures(), "collected, before the void")

        val version = c.query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long()
        c.void(sale, version = version, by = returns.finance).andExpect(status().isOk)
        assertEquals(Triple(0L, 23_000L, 23_000L), figures(), "voided: its money is owed to the customer")
        // Part of it is refunded: 7 000 of the 11 500.
        refunds.approved(refunds.prepared(sale, 7_000))
        assertEquals(Triple(0L, 23_000L, 23_000L), figures(), "refunded")
        returns.returned(cheque)
        // The cheque's money is gone and 7 000 of it was paid back: the customer owes those again, on top of the open sale.
        assertEquals(Triple(7_000L, 23_000L, 30_000L), figures(), "the cheque returned")
        assertEquals("ANULADA", c.query("SELECT status FROM sale WHERE id = ?::uuid", sale).single()["status"])
    }

    @Test
    fun `TC-SAL-046-04 tenancy, permission, parameters`() {
        val d = emissionDesk()
        val f = d.Fleet(days = 1)
        val other = emissionDesk()
        val foreign = other.Fleet(days = 1)
        val read = signedIn(d.c.tenant, "sale.read")
        read.get("/api/v1/customer-contracts/${foreign.contract.id}/sales").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(d.c.tenant, "customer.read")
            .get("/api/v1/customer-contracts/${f.contract.id}/sales")
            .expectError(403, "AUTH_FORBIDDEN")
        read
            .get("/api/v1/customer-contracts/${f.contract.id}/sales", "from" to "2026-12-02", "to" to "2026-12-01")
            .expectError(400, "QUERY_PARAM_INVALID")
        read
            .get("/api/v1/customer-contracts/${f.contract.id}/sales", "sort" to "total")
            .expectError(400, "SORT_FIELD_INVALID")
    }
}
