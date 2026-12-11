package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-SAL-003: issuing a sale invoice (the main flow, the error flows E2 to E17 and A4 to A10). */
class SaleIssueApiTest : SaleTestBase() {
    private fun SalesCompany.sample(customer: UUID = credit) =
        body(
            lines = listOf(line(goods, 120_000, 5_000), line(service, 1_000, 520_000, "Noviembre 2026, puesto 3")),
            customer = customer,
            discount = 20_000,
            discountProof = discountProof(1_120_000, 20_000, customer),
        )

    @Test
    fun `TC-SAL-003-03 a credit sale posts its two entries`() {
        val c = company()
        val answer = c.issue(c.sample()).andExpect(status().isCreated).andExpect(header().exists("Location"))
        assertEquals("\"${answer.read<Int>("$.version")}\"", answer.andReturn().response.getHeader("ETag"))
        val id = answer.read<String>("$.id")
        assertEquals("VTA-${c.today().year}-000001", answer.read("$.number"))
        assertEquals("EMITIDA", answer.read("$.status"))
        assertEquals("CERTIFICADO", answer.read("$.felStatus"))
        assertNotNull(answer.read<String>("$.fel.uuid"))
        assertEquals(c.today().plusDays(30).toString(), answer.read("$.dueDate"))
        assertEquals(c.today().toString(), answer.read("$.stockDate"))
        assertEquals(1_120_000, answer.read<Number>("$.subtotal").toInt())
        assertEquals(1_100_000, answer.read<Number>("$.total").toInt())
        assertEquals(982_143, answer.read<Number>("$.base").toInt())
        assertEquals(117_857, answer.read<Number>("$.vat").toInt())
        assertEquals(1_100_000, answer.read<Number>("$.balance").toInt())
        assertEquals(listOf(10_714, 9_286), answer.read<List<Number>>("$.lines[*].discount").map { it.toInt() })

        val entries = c.entries(id)
        val main = entries.single { it["document_purpose"] == "MAIN" }
        assertEquals("VE", main["type"])
        assertEquals("SALES", main["origin"])
        assertEquals("POSTED", main["status"])
        assertEquals(answer.read<String>("$.number"), main["reference"])
        assertEquals(c.today(), (main["entry_date"] as java.sql.Date).toLocalDate())
        assertTrue((main["number"] as String).startsWith("VE-${c.today().year}-"))
        val mainLines = c.entryLines(main["id"])
        assertEquals(
            listOf(
                Triple(Codes.RECEIVABLES, 1_100_000L, 0L),
                Triple(Codes.SALES, 0L, 526_148L),
                Triple(Codes.SALES, 0L, 455_995L),
                Triple(Codes.VAT_DEBIT, 0L, 117_857L),
            ),
            mainLines.map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertTrue(mainLines.all { it["branch_id"] == c.b1 })
        val cost = entries.single { it["document_purpose"] == "COST" }
        assertEquals(
            listOf(Triple(Codes.COST, 312_000L, 0L), Triple(Codes.INVENTORY, 0L, 312_000L)),
            c.entryLines(cost["id"]).map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertEquals(1_100_000, c.balance())
        // UC-JRN-003 names the document; UC-JRN-004 refuses to void either entry (BR-JRN-014).
        val journal = c.accountant.get("/api/v1/journal-entries/${main["id"]}").andExpect(status().isOk)
        assertEquals("SALE", journal.read("$.document.type"))
        assertEquals("MAIN", journal.read("$.document.purpose"))
        listOf(main, cost).forEach { entry ->
            val version = c.accountant.get("/api/v1/journal-entries/${entry["id"]}").read<Number>("$.version")
            signedIn(c.tenant, "journal.read", "journal.void")
                .post("/api/v1/journal-entries/${entry["id"]}/void", """{"reason":"Prueba"}""", ifMatch(version))
                .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
                .also { assertEquals("SALE", it.read<String>("$.params.documentType")) }
        }
    }

    @Test
    fun `TC-SAL-003-04 IVA split, discount sharing and rounding`() {
        val c = company()
        val lines = listOf(c.line(c.service, 1000, 100), c.line(c.service, 1000, 1), c.line(c.service, 1000, 99_999))
        val discounted = c.issue(c.body(lines, discount = 50, discountProof = c.discountProof(100_100, 50))).andExpect(status().isCreated)
        assertEquals(listOf(0, 0, 50), discounted.read<List<Number>>("$.lines[*].discount").map { it.toInt() })
        // Bases per the formula on each net: round half up(net × 10 000 / 11 200).
        assertEquals(listOf(89, 1, 89_240), discounted.read<List<Number>>("$.lines[*].base").map { it.toInt() })
        assertEquals(listOf(11, 0, 10_709), discounted.read<List<Number>>("$.lines[*].vat").map { it.toInt() })
        assertEquals(1200, discounted.read<Number>("$.vatRate").toInt())
        assertEquals(100_050, discounted.read<Number>("$.total").toInt())
        val plain = c.issue(c.body(lines)).andExpect(status().isCreated)
        assertEquals(listOf(0, 0, 0), plain.read<List<Number>>("$.lines[*].discount").map { it.toInt() })
        assertEquals(listOf(89, 1, 89_285), plain.read<List<Number>>("$.lines[*].base").map { it.toInt() })

        val exempt = c.customer(validUntil = c.today().plusYears(1))
        val free =
            c
                .issue(c.body(lines, customer = exempt, discount = 50, discountProof = c.discountProof(100_100, 50, exempt)))
                .andExpect(status().isCreated)
        assertEquals(listOf(100, 1, 99_949), free.read<List<Number>>("$.lines[*].base").map { it.toInt() })
        assertEquals(0, free.read<Number>("$.vat").toInt())
        assertEquals(true, free.read<Boolean>("$.vatExempt"))
        assertNotNull(free.read<String>("$.exemptionDocument"))
        val main = c.entries(free.read("$.id")).single { it["document_purpose"] == "MAIN" }
        assertTrue((main["concept"] as String).endsWith(" · Cliente exento IVA"))
        assertTrue(c.entryLines(main["id"]).none { it["code"] == Codes.VAT_DEBIT })
    }

    @Test
    fun `TC-SAL-003-05 cash sales - Caja and a bank account`() {
        val c = company()
        val cash = c.issue(c.cash()).andExpect(status().isCreated)
        assertEquals("CASH", cash.read("$.receivedIn.kind"))
        assertEquals(c.today().toString(), cash.read("$.dueDate"))
        assertEquals(0, cash.read<Number>("$.balance").toInt())
        assertEquals(
            Codes.CASH,
            c.entryLines(c.entries(cash.read("$.id")).single { it["document_purpose"] == "MAIN" }["id"]).first()["code"],
        )

        val bankBody = c.cash(extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""")
        val banked = c.issue(bankBody).andExpect(status().isCreated)
        assertEquals("BANK_ACCOUNT", banked.read("$.receivedIn.kind"))
        assertEquals(c.bank.toString(), banked.read("$.receivedIn.bankAccount.id"))
        assertEquals(
            Codes.BANK,
            c.entryLines(c.entries(banked.read("$.id")).single { it["document_purpose"] == "MAIN" }["id"]).first()["code"],
        )
        assertEquals(true, c.query("SELECT has_movements FROM bank_account WHERE id = ?", c.bank).single()["has_movements"])
        // UC-TRE-004 then refuses a change of its ledger account.
        val treasurer = signedIn(c.tenant, "bank.read", "bank_account.update")
        val version = treasurer.get("/api/v1/bank-accounts/${c.bank}").read<Number>("$.version")
        treasurer
            .patch("/api/v1/bank-accounts/${c.bank}", """{"ledgerAccountId":"${c.account(Codes.OTHER_BANK)}"}""", "\"$version\"")
            .expectError(409, "TRE_BANK_ACCOUNT_HAS_MOVEMENTS")
        // A second sale on the account, which has movements now: read FOR SHARE and checked.
        c.issue(bankBody).andExpect(status().isCreated)
        // The inactive account; an unknown one. (A bank account in another currency cannot exist: bank_account_currency_ck.)
        c
            .issue(c.cash(extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.closedBank}","reference":"TRF-15B"}"""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("receivedIn.bankAccountId" to "REFERENCE_INACTIVE"), it.fieldErrors()) }
        c
            .issue(c.cash(extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${UUID.randomUUID()}","reference":"TRF-15B"}"""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("receivedIn.bankAccountId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        assertEquals(0, c.balance(c.finalConsumer))
    }

    @Test
    fun `TC-SAL-003-28 a cash sale on a bank account needs bank-read, Caja does not (E17)`() {
        val c = company()
        // The seller holds no bank.read: Caja is offered and issued, a bank account is refused on the server.
        c.issue(c.cash(), by = c.seller).andExpect(status().isCreated)
        val bankBody = c.cash(extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""")
        val before = c.counter("VTA")
        c
            .issue(bankBody, by = c.seller)
            .expectError(403, "AUTH_FORBIDDEN")
            .also { assertEquals("bank.read", it.read<String>("$.params.permission")) }
        assertEquals(before, c.counter("VTA"))
        assertEquals(false, c.query("SELECT has_movements FROM bank_account WHERE id = ?", c.bank).single()["has_movements"])
        // The accountant of the test holds bank.read: the same body is issued.
        c.issue(bankBody, by = c.accountant).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-003-06 the customer's own accounts and the posting check (BR-CLI-012)`() {
        val c = company()
        val receivables = c.customer(receivables = Codes.RECEIVABLES_SIBLING)
        val sales = c.customer(sales = Codes.SALES_SIBLING)
        val vat = c.customer(vat = Codes.VAT_DEBIT)
        listOf(receivables to Codes.RECEIVABLES_SIBLING, sales to null, vat to null).forEach { (customer, debit) ->
            val id = c.issued(c.body(customer = customer))
            val lines = c.entryLines(c.entries(id).single { it["document_purpose"] == "MAIN" }["id"])
            assertEquals(debit ?: Codes.RECEIVABLES, lines.first()["code"])
            if (customer == sales) assertEquals(Codes.SALES_SIBLING, lines[1]["code"])
            val cost = c.entryLines(c.entries(id).single { it["document_purpose"] == "COST" }["id"])
            assertEquals(listOf(Codes.COST, Codes.INVENTORY), cost.map { it["code"] })
        }
        // Saved before a rule or a role moved: an IVA account beside the role's; a receivables account a bank account holds; one
        // naming a receivables account while the role names none.
        val besideVat = c.customer(vat = Codes.VAT_OTHER)
        val held = c.customer(receivables = Codes.BANK) // the ledger account of the company's bank account
        val orphan = c.customer(receivables = Codes.RECEIVABLES_SIBLING)
        val before = c.counter("VTA")
        c
            .issue(c.body(customer = besideVat))
            .expectError(422, "SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED")
            .also {
                assertEquals(
                    "vatDebitAccountId" to Codes.VAT_OTHER,
                    it.read<String>("$.params.field") to it.read<String>("$.params.account"),
                )
            }
        c
            .issue(c.body(customer = held))
            .expectError(422, "SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED")
            .also { assertEquals("receivablesAccountId", it.read<String>("$.params.field")) }
        c.role("RECEIVABLES", null)
        c
            .issue(c.body(customer = orphan))
            .expectError(422, "SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED")
            .also { assertEquals(Codes.RECEIVABLES_SIBLING, it.read<String>("$.params.account")) }
        assertEquals(before, c.counter("VTA"))
    }

    @Test
    fun `TC-SAL-003-07 stock out, kardex and book (UC-INV-003)`() {
        val c = company()
        val yesterday = c.today().minusDays(1)
        val answer =
            c
                .issue(c.body(listOf(c.line(c.goods, 30_000), c.line(c.goods, 50_000), c.line(c.service)), date = yesterday))
                .andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        val moves = c.movements(id)
        assertEquals(listOf("VENTA", "VENTA"), moves.map { it["kind"] })
        assertTrue(moves.all { (it["movement_date"] as java.sql.Date).toLocalDate() == c.today() })
        // At the average cost one after the other: 520 000 × 30 000 / 200 000, then the rest's share.
        assertEquals(listOf(78_000L, 130_000L), moves.map { it["value_out"] })
        assertEquals(listOf(30_000L, 50_000L), moves.map { it["quantity_out"] })
        assertEquals(listOf(78_000, 130_000, null), answer.read<List<Number?>>("$.lines[*].cost").map { it?.toInt() })
        val kardex =
            signedIn(c.tenant, "product.read", "stock.read")
                .get("/api/v1/products/${c.goods}/movements", "branchId" to c.b1.toString())
                .andExpect(status().isOk)
        assertEquals("SALE", kardex.read<List<String?>>("$.items[*].documentType").first())
        assertEquals(answer.read<String>("$.number"), kardex.read<List<String?>>("$.items[*].documentNumber").first())
        assertEquals("VENTA", kardex.read<List<String>>("$.items[*].kind").first())
        val cost = c.entries(id).single { it["document_purpose"] == "COST" }
        assertEquals(yesterday, (cost["entry_date"] as java.sql.Date).toLocalDate())
    }

    @Test
    fun `TC-SAL-003-08 insufficient stock`() {
        val c = company()
        val p = c.product()
        c.opening(p, quantity = 5_000, value = 50_000)
        val before = c.counter("VTA")
        listOf(
            listOf(c.line(p, 6_000)) to (5_000 to 6_000),
            listOf(c.line(p, 3_000), c.line(p, 3_000)) to (5_000 to 6_000),
        ).forEach { (lines, expected) ->
            c
                .issue(c.body(lines))
                .expectError(422, "INV_INSUFFICIENT_STOCK")
                .also {
                    assertEquals(expected.first, it.read<Number>("$.params.available").toInt())
                    assertEquals(expected.second, it.read<Number>("$.params.requested").toInt())
                    assertEquals("0101", it.read<String>("$.params.branch"))
                }
        }
        c
            .issue(c.body(listOf(c.line(p, 6_000)), branch = c.b2))
            .expectError(422, "INV_INSUFFICIENT_STOCK")
            .also { assertEquals(0, it.read<Number>("$.params.available").toInt()) }
        assertEquals(before, c.counter("VTA"))
        assertEquals(0L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-09 credit checks`() {
        val c = company()
        val cashCustomer = c.customer(limit = 0)

        // T-AR (BR-SAL-004 as revised): the reason, a customer without credit or a segment that buys on cash only.
        fun refusal(customer: UUID) =
            c.issue(c.body(customer = customer)).expectError(422, "SAL_CREDIT_NOT_ALLOWED").read<String>("$.params.reason")
        assertEquals("NO_CREDIT", refusal(cashCustomer))
        assertEquals("SEGMENT", refusal(c.finalConsumer))
        assertEquals("SEGMENT", refusal(c.customer(limit = 0, segment = "EMPLEADO")))
        assertEquals("NO_CREDIT", refusal(c.customer(limit = 0, associate = true)))
        val limited = c.customer(limit = 1_000_000)
        c.issued(c.body(listOf(c.line(c.service, 1_000, 900_000)), customer = limited))
        c.issue(c.body(listOf(c.line(c.service, 1_000, 100_000)), customer = limited)).andExpect(status().isCreated)
        c
            .issue(c.body(listOf(c.line(c.service, 1_000, 1)), customer = limited))
            .expectError(422, "SAL_CREDIT_LIMIT_EXCEEDED")
            .also {
                assertEquals(1_000_000, it.read<Number>("$.params.limit").toInt())
                assertEquals(1_000_000, it.read<Number>("$.params.balance").toInt())
                assertEquals(1, it.read<Number>("$.params.total").toInt())
            }
        // A pending sale counts (BR-SAL-011).
        val other = c.customer(limit = 100_000)
        mode(com.bbacore.integrations.api.SimulatedMode.UNREACHABLE)
        assertEquals("PENDIENTE", c.issue(c.body(listOf(c.line(c.service, 1_000, 100_000)), customer = other)).read("$.felStatus"))
        c.issue(c.body(listOf(c.line(c.service, 1_000, 1)), customer = other)).expectError(422, "SAL_CREDIT_LIMIT_EXCEEDED")
    }

    @Test
    fun `TC-SAL-003-10 customer not active`() {
        val c = company()
        listOf("PENDIENTE_VALIDACION", "INACTIVO", "BLOQUEADO").forEach { status ->
            val customer = c.customer(status = status)
            c
                .issue(c.body(customer = customer))
                .expectError(422, "SAL_CUSTOMER_NOT_ACTIVE")
                .also { assertEquals(status, it.read<String>("$.params.status")) }
        }
        c
            .issue(c.body(customer = UUID.randomUUID()))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("customerId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        assertEquals(0L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-11 exemption ended`() {
        val c = company()
        val yesterday = c.today().minusDays(1)
        val ended = c.customer(validUntil = yesterday)
        val valid = c.customer(validUntil = c.today())
        c
            .issue(c.body(customer = ended))
            .expectError(422, "SAL_EXEMPTION_EXPIRED")
            .also { assertEquals(yesterday.toString(), it.read<String>("$.params.validUntil")) }
        c.issue(c.body(customer = valid)).andExpect(status().isCreated)
        c.issue(c.body(customer = ended, date = yesterday)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-003-12 consumer-final limit (BR-TAX-004)`() {
        val c = company()
        c.issue(c.cash(listOf(c.line(c.service, 1_000, 249_999)))).andExpect(status().isCreated)
        c
            .issue(
                c.body(
                    listOf(c.line(c.service, 1_000, 250_100)),
                    customer = c.finalConsumer,
                    condition = "CONTADO",
                    discount = 100,
                    discountProof = c.discountProof(250_100, 100, c.finalConsumer),
                ),
            ).expectError(422, "SAL_FINAL_CONSUMER_LIMIT")
            .also {
                assertEquals(250_000, it.read<Number>("$.params.limit").toInt())
                assertEquals(250_000, it.read<Number>("$.params.total").toInt())
            }
        c.issue(c.cash(listOf(c.line(c.service, 1_000, 250_001)))).expectError(422, "SAL_FINAL_CONSUMER_LIMIT")
        val named = c.customer(limit = 0)
        listOf(249_999L, 250_000L, 250_001L).forEach {
            c.issue(c.body(listOf(c.line(c.service, 1_000, it)), customer = named, condition = "CONTADO")).andExpect(status().isCreated)
        }
    }

    @Test
    fun `TC-SAL-003-13 invalid body and dates`() {
        val c = company()
        val zero = c.product(price = 0)
        c.opening(zero)
        val today = c.today()
        val min = listOf(today.minusDays(5), java.time.LocalDate.of(2026, 1, 1)).max()

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = c.issue(body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused(c.body(emptyList()), "lines" to "OUT_OF_RANGE")
        refused(c.body(List(51) { c.line() }), "lines" to "OUT_OF_RANGE")
        refused(c.body(listOf("""{"description":"x"}""")), "lines[0].productId" to "REQUIRED", "lines[0].quantity" to "REQUIRED")
        refused(c.body(listOf(c.line(quantity = 0))), "lines[0].quantity" to "OUT_OF_RANGE")
        refused(c.body(listOf(c.line(unitPrice = 0))), "lines[0].unitPrice" to "OUT_OF_RANGE")
        refused(c.body(listOf(c.line(zero))), "lines[0].unitPrice" to "OUT_OF_RANGE")
        c
            .issue(c.body(listOf(c.line(c.service, 1_000, 10_000)), discount = 10_001))
            .expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(setOf("discount" to "OUT_OF_RANGE"), it.fieldErrors())
                assertEquals(10_000, it.read<Number>("$.fieldErrors[0].params.max").toInt())
            }
        c
            .issue(c.body(date = today.plusDays(1)))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(today.toString(), it.read<String>("$.fieldErrors[0].params.max")) }
        refused(c.body(date = java.time.LocalDate.of(2025, 12, 31)), "saleDate" to "OUT_OF_RANGE")
        c
            .issue(c.body(date = min.minusDays(1)))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(min.toString(), it.read<String>("$.fieldErrors[0].params.min")) }
        refused(c.body(extra = """"receivedIn":{"kind":"CASH"}"""), "receivedIn" to "NOT_ALLOWED_VALUE")
        refused(c.body(extra = """"currency":"USD""""), "currency" to "NOT_ALLOWED_VALUE")
        refused(c.body(extra = """"felStatus":"CERTIFICADO""""), "felStatus" to "UNKNOWN_FIELD")
        refused(c.body(extra = """"foo":1"""), "foo" to "UNKNOWN_FIELD")
        // Every error in one answer.
        refused(
            c.body(listOf(c.line(quantity = 0)), date = today.plusDays(1), extra = """"currency":"USD""""),
            "lines[0].quantity" to "OUT_OF_RANGE",
            "saleDate" to "OUT_OF_RANGE",
            "currency" to "NOT_ALLOWED_VALUE",
        )
        assertEquals(0L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-14 references`() {
        val c = company()
        val inactiveBranch =
            com.bbacore.testsupport.TestDimensions.branch(
                c.tenant,
                c.query("SELECT id FROM region").single()["id"] as UUID,
                "0199",
                active = false,
            )
        val inactiveProduct = c.product(active = false)
        val inactiveCenter =
            com.bbacore.testsupport.TestDimensions
                .costCenter(c.tenant, "99", active = false)
        c
            .issue(c.body(branch = inactiveBranch))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("branchId" to "REFERENCE_INACTIVE"), it.fieldErrors()) }
        c
            .issue(c.body(listOf(c.line(inactiveProduct))))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("lines[0].productId" to "REFERENCE_INACTIVE"), it.fieldErrors()) }
        c
            .issue(c.body(extra = """"costCenterId":"$inactiveCenter""""))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("costCenterId" to "REFERENCE_INACTIVE"), it.fieldErrors()) }
        c
            .issue(c.body(listOf(c.line(UUID.randomUUID()))))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("lines[0].productId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        assertEquals(0L, c.saleCount())
    }

    @Test
    fun `TC-SAL-003-15 the posting is refused`() {
        val c = company()
        c.closePeriod(c.today().year, c.today().monthValue)
        c.issue(c.body()).expectError(409, "JRN_PERIOD_CLOSED")
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE status = 'CLOSED'",
        )
        // A company whose year has no periods.
        val unopened = company(years = emptyList())
        unopened.issue(unopened.body()).expectError(409, "JRN_PERIOD_MISSING")
        assertEquals(0L, unopened.saleCount())
        val before = c.counter("VTA")
        c.role("SALES", null)
        c.issue(c.body()).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").also { assertEquals("SALES", it.read<String>("$.params.role")) }
        c.role("SALES", Codes.SALES)
        c.role("COST_OF_SALES", null)
        c.issue(c.body()).expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("COST_OF_SALES", it.read<String>("$.params.role"))
        }
        assertEquals(before, c.counter("VTA"))
        assertEquals(0, certifier.certifyCalls.get())
        // A service needs no cost role; the next sale takes the number the refused ones would have.
        val service = c.issue(c.body(listOf(c.line(c.service)))).andExpect(status().isCreated)
        assertEquals("VTA-${c.today().year}-000001", service.read("$.number"))
        c.role("COST_OF_SALES", Codes.COST)
        c.owner("UPDATE account SET require_project = true, version = version + 1 WHERE id = '${c.account(Codes.SALES)}'")
        c.issue(c.body()).expectError(422, "JRN_LINE_DIMENSION_REQUIRED").also { assertEquals(2, it.read<Number>("$.params.line").toInt()) }
    }

    @Test
    fun `TC-SAL-003-25 idempotent replay, audit, tenant isolation and no permission`() {
        val c = company()
        val body = c.sample()
        val k = key()
        val first = c.issue(body, key = k).andExpect(status().isCreated)
        assertEquals("CERTIFICADO", first.read("$.felStatus"))
        val replay = c.issue(body, key = k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), replay.read<String>("$.id"))
        assertEquals("PENDIENTE", replay.read("$.felStatus")) // A5: the answer stored at the commit
        c.issue(c.body(), key = k).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        c.issue(body, key = emptyMap()).expectError(400, "VALIDATION_FAILED")
        assertEquals(1L, c.saleCount())
        assertEquals(1L, c.counter("VTA"))
        assertEquals(1, certifier.certifyCalls.get())
        assertEquals(1, c.movements(first.read("$.id")).size)

        val issue = auditEvents(c.tenant, "sale.issue").single()
        assertEquals("INFO", issue.severity)
        listOf(
            "\"number\"",
            "\"customer\"",
            "\"receiverNit\"",
            "\"total\"",
            "\"lineCount\": 2",
            "\"branch\": \"0101\"",
            "\"entry\"",
        ).forEach {
            assertTrue(issue.after!!.contains(it), "sale.issue has $it: ${issue.after}")
        }
        assertTrue(!issue.after!!.contains("\"lines\""))
        val certify = auditEvents(c.tenant, "sale.certify").single()
        assertTrue(certify.after!!.contains(first.read<String>("$.fel.uuid")))

        // Another tenant's references are not found there; nothing saved in either.
        val other = company()
        other
            .issue(
                other.body(
                    lines = listOf(other.line(c.goods)),
                    customer = c.credit,
                    extra = """"costCenterId":"${c.cc}"""",
                ),
            ).expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("customerId" to "REFERENCE_NOT_FOUND"), it.fieldErrors()) }
        other
            .issue(
                other.cash(
                    lines = listOf(other.line(c.goods)),
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""",
                ),
            ).expectError(400, "VALIDATION_FAILED")
            .also {
                assertEquals(
                    setOf("lines[0].productId" to "REFERENCE_NOT_FOUND", "receivedIn.bankAccountId" to "REFERENCE_NOT_FOUND"),
                    it.fieldErrors(),
                )
            }
        assertEquals(0L, TestTenants.query(other.tenant, "SELECT count(*) AS n FROM sale").single()["n"])
        c.issue(body, by = c.auditor).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals("sale.create", it.read<String>("$.params.permission"))
        }
        c.issue(body, by = c.finance).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(1L, c.saleCount())
        assertNull(c.counter("VE", c.today().year + 1))
    }
}
