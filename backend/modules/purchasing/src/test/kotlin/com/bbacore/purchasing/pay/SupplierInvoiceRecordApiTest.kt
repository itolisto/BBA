package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.body
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PAY-003: record a supplier invoice (BR-PAY-001..003, 007..010, 012; BR-INV-011; BR-PUR-004, 005; BR-JRN-013). */
class SupplierInvoiceRecordApiTest : AbstractApiTest() {
    private fun company(
        roles: Boolean = true,
        years: List<Int>? = null,
    ) = if (years == null) {
        PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) }, roles)
    } else {
        PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) }, roles, years)
    }

    private fun ResultActions.created(): ResultActions = andExpect(status().isCreated)

    private fun ResultActions.invalid(vararg expected: Pair<String, String>): ResultActions {
        andExpect(status().isBadRequest)
        assertEquals("VALIDATION_FAILED", read<String>("$.code"))
        val errors = fieldErrors()
        expected.forEach { assertTrue(it in errors, "$it in $errors") }
        return this
    }

    @Test
    fun `TC-PAY-003-03 a direct invoice posts its entry`() {
        val c = company()
        val created =
            c
                .record(c.body(listOf(c.inventory(c.p1, 12_000, 44_800), c.expense(112_000, description = "Fumigación"))))
                .created()
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/v1/supplier-invoices/")))
                .andExpect(header().string("ETag", "\"1\""))
        val id = created.read<String>("$.id")
        assertEquals("CMP-${c.today().year}-000001", created.read<String>("$.number"))
        assertEquals("CONTABILIZADA", created.read<String>("$.status"))
        assertEquals(649_600, created.read<Any>("$.total").long())
        assertEquals(580_000, created.read<Any>("$.base").long())
        assertEquals(69_600, created.read<Any>("$.vat").long())
        assertEquals(649_600, created.read<Any>("$.balance").long())
        assertEquals(c.today().plusDays(30).toString(), created.read<String>("$.dueDate"))
        assertEquals(c.today().toString(), created.read<String>("$.stockDate"))
        assertEquals(listOf(537_600L, 112_000L), created.read<List<Any>>("$.lines[*].amount").map { it.long() })
        assertEquals(listOf(480_000L, 100_000L), created.read<List<Any>>("$.lines[*].base").map { it.long() })
        assertEquals(listOf(57_600L, 12_000L), created.read<List<Any>>("$.lines[*].vat").map { it.long() })
        val entry = c.entryOf(id)
        assertEquals(created.read<String>("$.entry.number"), entry["number"])
        assertTrue((entry["number"] as String).startsWith("CO-${c.today().year}-"))
        assertEquals("POSTED", entry["status"])
        assertEquals("PURCHASING", entry["origin"])
        assertEquals("SUPPLIER_INVOICE", entry["document_type"])
        assertEquals(UUID.fromString(id), entry["document_id"])
        assertEquals("MAIN", entry["document_purpose"])
        assertEquals(created.read<String>("$.number"), entry["reference"])
        assertEquals(c.today(), (entry["entry_date"] as java.sql.Date).toLocalDate())
        val lines = c.entryLines(entry["id"])
        assertEquals(
            listOf(
                Triple(Codes.INVENTORY, 480_000L, 0L),
                Triple(Codes.EXPENSE, 100_000L, 0L),
                Triple(Codes.VAT_CREDIT, 69_600L, 0L),
                Triple(Codes.SUPPLIERS, 0L, 649_600L),
            ),
            lines.map { Triple(it["code"], it["debit"], it["credit"]) },
        )
        assertTrue(lines.all { it["branch_id"] == c.b1 }, "every line carries the branch")
        assertEquals(649_600, c.balance())
    }

    @Test
    fun `TC-PAY-003-46 a supplier from abroad`() {
        val c = company()
        val foreign = c.supplier(origin = "EXTERIOR")
        c.record(c.body(supplier = foreign)).refused(422, "PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE")
        assertTrue(c.query("SELECT 1 FROM supplier_invoice WHERE supplier_id = ?", foreign).isEmpty(), "nothing recorded")
        assertTrue(c.query("SELECT 1 FROM number_sequence WHERE type = 'CMP'").isEmpty(), "no number taken")
    }

    @Test
    fun `TC-PAY-003-04 IVA split per line and rounding`() {
        val c = company()

        fun lines() = listOf(c.expense(100), c.expense(1), c.expense(99_999), c.inventory(c.p1, 1000, 1120))
        val credited = c.record(c.body(lines())).created()
        assertEquals(1200, credited.read<Int>("$.vatRate"))
        assertEquals(listOf(89L, 1L, 89_285L, 1000L), credited.read<List<Any>>("$.lines[*].base").map { it.long() })
        assertEquals(listOf(11L, 0L, 10_714L, 120L), credited.read<List<Any>>("$.lines[*].vat").map { it.long() })
        assertEquals(89L + 1 + 89_285 + 1000, credited.read<Any>("$.base").long())
        assertEquals(11L + 10_714 + 120, credited.read<Any>("$.vat").long())
        assertEquals(100L + 1 + 99_999 + 1120, credited.read<Any>("$.total").long())
        assertEquals(1000L, c.movements(credited.read("$.id")).single()["value_in"])
        val plain = c.record(c.body(lines(), vatCredit = false)).created()
        assertEquals(listOf(100L, 1L, 99_999L, 1120L), plain.read<List<Any>>("$.lines[*].base").map { it.long() })
        assertEquals(listOf(0L, 0L, 0L, 0L), plain.read<List<Any>>("$.lines[*].vat").map { it.long() })
        assertEquals(0, plain.read<Any>("$.vat").long())
        val entry = c.entryOf(plain.read("$.id"))
        assertEquals(5, c.entryLines(entry["id"]).size, "four debits and the payables: no IVA line")
        assertEquals(1120L, c.movements(plain.read("$.id")).single()["value_in"], "the stock enters at the whole amount")
    }

    @Test
    fun `TC-PAY-003-05 the supplier's own accounts`() {
        val c = company()
        // The own IVA credit account may only be the role's account itself (BR-SUP-010 as narrowed 2026-11-24); it is still the one
        // the entry names, so a later change of the role does not move it.
        val own = c.supplier(payables = Codes.OTHER_PAYABLES, vat = Codes.VAT_CREDIT, debit = Codes.OTHER_EXPENSE)
        val id = c.recorded(c.body(listOf(c.inventory(c.p1, 1000, 1120), c.expense(1120)), supplier = own))
        assertEquals(
            listOf(Codes.INVENTORY, Codes.EXPENSE, Codes.VAT_CREDIT, Codes.OTHER_PAYABLES),
            c.entryLines(c.entryOf(id)["id"]).map { it["code"] },
        )
    }

    @Test
    fun `TC-PAY-003-06 stock in, kardex and book`() {
        val c = company()
        c.opening(c.p1, quantity = 10_000, value = 100_000)
        val yesterday = c.today().minusDays(1)
        val created = c.record(c.body(listOf(c.inventory(c.p1, 2000, 11_200), c.expense(1000)), date = yesterday)).created()
        val movement = c.movements(created.read("$.id")).single()
        assertEquals("COMPRA", movement["kind"])
        assertEquals(c.today(), (movement["movement_date"] as java.sql.Date).toLocalDate(), "dated today, not the invoice date")
        assertEquals(2000L, movement["quantity_in"])
        assertEquals(20_000L, movement["value_in"])
        assertEquals(created.read<String>("$.number"), movement["document_number"])
        val keeper = signedIn(c.tenant, "stock.read", "stock_cost.read")
        val kardex = keeper.get("/api/v1/products/${c.p1}/movements", "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals("COMPRA", kardex.read<String>("$.items[0].kind"))
        assertEquals("SUPPLIER_INVOICE", kardex.read<String>("$.items[0].documentType"))
        assertEquals(created.read<String>("$.number"), kardex.read<String>("$.items[0].documentNumber"))
        assertEquals(12_000, kardex.read<Any>("$.items[0].balanceQuantity").long())
        assertEquals(120_000, kardex.read<Any>("$.items[0].balanceValue").long(), "BR-INV-001: the average follows the base")
    }

    @Test
    fun `TC-PAY-003-07 billing an order changes it`() {
        val c = company()
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000), c.po.expense(15_000)))
        val before = c.orderVersion(order)
        val orderEvents = { ORDER_ACTIONS.sumOf { auditEvents(c.tenant, it).size } }
        val eventsBefore = orderEvents()
        c.recorded(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1)), order = order))
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        assertEquals(before + 1, c.orderVersion(order))
        val partial =
            c.po.reader
                .get("/api/v1/purchase-orders", "status" to "FACTURADA_PARCIAL")
                .read<List<String>>("$.items[*].id")
        assertEquals(listOf(order), partial)
        c.recorded(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1), c.expense(15_000, orderLine = 2)), order = order))
        assertEquals("FACTURADA", c.orderStatus(order))
        val detail =
            c.po.admin
                .get("/api/v1/purchase-orders/$order")
                .andExpect(status().isOk)
        assertEquals(2, detail.read<List<Any>>("$.invoices").size)
        assertEquals(listOf(12_000L, 1000L), detail.read<List<Any>>("$.lines[*].invoicedQuantity").map { it.long() })
        assertEquals(
            listOf(order),
            c.po.reader
                .get("/api/v1/purchase-orders", "status" to "FACTURADA")
                .read<List<String>>("$.items[*].id"),
        )
        assertTrue(
            c.po.reader
                .get("/api/v1/purchase-orders", "status" to "FACTURADA_PARCIAL")
                .read<List<String>>("$.items[*].id")
                .isEmpty(),
        )
        val events = auditEvents(c.tenant, "supplier_invoice.record")
        assertTrue(events.last().after!!.contains("\"orderStatus\": \"FACTURADA\""), events.last().after)
        assertEquals(eventsBefore, orderEvents(), "no separate order event")
    }

    @Test
    fun `TC-PAY-003-08 over-billing and lines that do not match`() {
        val c = company()
        val q = c.product()
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000), c.po.expense(15_000)))
        c.recorded(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1)), order = order))
        val version = c.orderVersion(order)
        // Slice 12c (BR-PUR-009): a line above its pending no longer refuses the invoice; it waits with the difference.
        val over =
            c
                .record(
                    c.body(listOf(c.inventory(c.p1, 6001, 1000, orderLine = 1)), order = order),
                ).andExpect(status().isCreated)
        assertEquals("PENDIENTE_AUTORIZACION", over.read<String>("$.status"))
        assertEquals("QUANTITY", over.read<String>("$.differences[0].kind"))
        assertEquals(1, over.read<Int>("$.differences[0].lineNo"))
        assertEquals(6000, over.read<Any>("$.differences[0].pending").long())
        assertEquals(6001, over.read<Any>("$.differences[0].invoiced").long())
        c.record(c.body(listOf(c.inventory(c.p1, 1000, 1000, orderLine = 3)), order = order)).invalid(
            "lines[0].orderLineNo" to "REFERENCE_NOT_FOUND",
        )
        c
            .record(
                c.body(listOf(c.inventory(c.p1, 1000, 1000, orderLine = 1), c.inventory(c.p1, 1000, 1000, orderLine = 1)), order = order),
            ).invalid("lines[1].orderLineNo" to "NOT_UNIQUE")
        c.record(c.body(listOf(c.expense(1000, orderLine = 1)), order = order)).invalid("lines[0].kind" to "NOT_ALLOWED_VALUE")
        c.record(c.body(listOf(c.inventory(q, 1000, 1000, orderLine = 1)), order = order)).invalid(
            "lines[0].productId" to "NOT_ALLOWED_VALUE",
        )
        c.record(c.body(listOf(c.inventory(c.p1, 1000, 1000)), order = order)).invalid("lines[0].orderLineNo" to "REQUIRED")
        assertEquals(version, c.orderVersion(order), "a waiting invoice leaves its order alone")
        assertEquals(2, c.query("SELECT id FROM supplier_invoice").size, "nothing saved but the waiting invoice")
    }

    @Test
    fun `TC-PAY-003-09 orders that cannot be billed, and an invoiced order cannot be cancelled`() {
        val c = company()
        val line = c.po.expense(10_000)
        val draft = c.po.draft()
        val pending = c.po.pending()
        val rejected = c.po.pending().also { c.po.reject(it).andExpect(status().isOk) }
        val cancelled = c.po.approved().also { c.po.cancel(it).andExpect(status().isOk) }
        val billed = c.approvedOrder(listOf(line)).also { c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = it)) }
        mapOf(
            draft to "BORRADOR",
            pending to "PENDIENTE_REVISION",
            rejected to "RECHAZADA",
            cancelled to "CANCELADA",
            billed to "FACTURADA",
        ).forEach { (order, status) ->
            val refused = c.record(c.body(listOf(c.expense(10_000, orderLine = 1)), order = order)).refused(409, "PAY_ORDER_NOT_OPEN")
            assertEquals(status, refused.read<String>("$.params.status"))
            assertEquals(status, c.orderStatus(order))
        }
        val other = c.approvedOrder(listOf(line), supplier = c.supplier())
        c.record(c.body(listOf(c.expense(10_000, orderLine = 1)), order = other)).invalid("purchaseOrderId" to "REFERENCE_NOT_ALLOWED")
        val partial = c.approvedOrder(listOf(c.po.expense(10_000).replace("\"quantity\":1000", "\"quantity\":2000")))
        c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = partial))
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(partial))
        val cancel = c.po.cancel(partial).refused(409, "PUR_ORDER_STATUS_INVALID")
        assertEquals("FACTURADA_PARCIAL", cancel.read<String>("$.params.status"))
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(partial))
    }

    @Test
    fun `TC-PAY-003-10 supplier not active`() {
        val c = company()
        listOf("PENDIENTE_VALIDACION", "INACTIVO", "BLOQUEADO").forEach { status ->
            val supplier = c.supplier(status)
            val refused = c.record(c.body(supplier = supplier)).refused(422, "PAY_SUPPLIER_NOT_ACTIVE")
            assertEquals(status, refused.read<String>("$.params.status"))
            assertTrue(refused.read<String>("$.params.supplier").startsWith("PRV-"))
        }
        c.record(c.body(supplier = UUID.randomUUID())).invalid("supplierId" to "REFERENCE_NOT_FOUND")
        assertNull(c.counter("CMP"), "no number taken")
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty())
    }

    @Test
    fun `TC-PAY-003-11 supplier whose ISR must be withheld`() {
        val c = company()
        listOf(
            c.supplier(mode = "AUTO") to ("AUTO" to "UTILIDADES"),
            c.supplier(mode = "MANUAL") to ("MANUAL" to "UTILIDADES"),
            c.supplier(mode = "NO_APLICA", isrRegime = "OPCIONAL_SIMPLIFICADO") to ("NO_APLICA" to "OPCIONAL_SIMPLIFICADO"),
            c.supplier(isrRegime = "NO_RESIDENTE") to ("NO_APLICA" to "NO_RESIDENTE"),
        ).forEach { (supplier, expected) ->
            val refused = c.record(c.body(supplier = supplier)).refused(422, "PAY_WITHHOLDING_NOT_AVAILABLE")
            assertEquals(expected.first, refused.read<String>("$.params.mode"))
            assertEquals(expected.second, refused.read<String>("$.params.regime"))
        }
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty(), "nothing saved for the refusals")
        c.record(c.body(supplier = c.supplier(mode = "AUTO", paidDirectly = true))).created()
        c.record(c.body(supplier = c.supplier(isrRegime = "UTILIDADES", mode = "NO_APLICA"))).created()
    }

    @Test
    fun `TC-PAY-003-12 IVA credit only for GENERAL_12`() {
        val c = company()
        listOf("PEQUENO", "EXENTO").forEach { regime ->
            val supplier = c.supplier(vatRegime = regime)
            val refused = c.record(c.body(supplier = supplier, vatCredit = true)).refused(422, "PAY_VAT_CREDIT_NOT_ALLOWED")
            assertEquals(regime, refused.read<String>("$.params.vatRegime"))
            val plain = c.record(c.body(supplier = supplier, vatCredit = false)).created()
            assertEquals(0, plain.read<Any>("$.vat").long())
        }
    }

    @Test
    fun `TC-PAY-003-13 duplicate DTE`() {
        val c = company()
        val live = c.record(c.body(series = "A1B2", number = "123")).created()
        val voided = c.recorded(c.body(series = "X", number = "9"))
        c.voided(voided)
        val other = c.supplier()
        c.record(c.body(supplier = other, series = "A1B2", number = "123")).created()
        val refused = c.record(c.body(series = "a1b2", number = "123")).refused(409, "PAY_DUPLICATE_INVOICE")
        assertEquals(live.read<String>("$.number"), refused.read<String>("$.params.invoice"))
        c.record(c.body(series = "X", number = "9")).created()
        c.record(c.body(supplier = c.supplier(), series = "A1B2", number = "123")).created()
        // The partial unique index behind the application's check.
        val reversal = c.entryOf(voided)["reversed_by"]
        val source = live.read<String>("$.id")
        val error =
            c.ownerError(
                "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, " +
                    "stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, created_by, " +
                    "dte_type, supplier_nit, supplier_name, posted_at, posted_by) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, 'CMP-${c.today().year}-999999', supplier_id, 'a1b2', dte_number, " +
                    "invoice_date, " +
                    "due_date, stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, '$reversal', " +
                    "created_by, dte_type, supplier_nit, supplier_name, posted_at, created_by FROM supplier_invoice WHERE id = '$source'",
            )
        assertTrue(error!!.contains("supplier_invoice_dte_uq"), error)
    }

    @Test
    fun `TC-PAY-003-14 credit limit`() {
        val c = company()
        val limited = c.supplier(creditLimit = 1_000_000)
        c.record(c.body(listOf(c.expense(900_000)), supplier = limited)).created()
        c.record(c.body(listOf(c.expense(100_000)), supplier = limited)).created()
        val refused = c.record(c.body(listOf(c.expense(100_001)), supplier = limited)).refused(422, "PAY_CREDIT_LIMIT_EXCEEDED")
        assertEquals(1_000_000, refused.read<Any>("$.params.limit").long())
        assertEquals(1_000_000, refused.read<Any>("$.params.balance").long())
        assertEquals(100_001, refused.read<Any>("$.params.total").long())
        assertEquals(2, c.query("SELECT id FROM supplier_invoice WHERE supplier_id = ?", limited).size, "the refused one saved nothing")
        c.record(c.body(listOf(c.expense(5_000_000_000)), supplier = c.supplier(creditLimit = 0))).created()
    }

    @Test
    fun `TC-PAY-003-15 the posting is refused`() {
        val c = company(years = emptyList())
        val today = c.today()
        val previous = today.minusMonths(1)
        c.owner(
            "INSERT INTO accounting_period (tenant_id, year, month) VALUES ('${c.tenant}', ${today.year}, ${today.monthValue})",
            "INSERT INTO accounting_period (tenant_id, year, month) VALUES ('${c.tenant}', ${previous.year}, ${previous.monthValue})",
        )
        c.closePeriod(previous.year, previous.monthValue)
        // Since slice 13b (BR-JRN-018): an invoice of a closed month posts today in the current month, keeping its own date; refused
        // only while the current month is closed too, for the current month.
        c.closePeriod(today.year, today.monthValue)
        val closed = c.record(c.body(date = previous)).refused(409, "JRN_PERIOD_CLOSED")
        assertEquals(today.monthValue, closed.read<Int>("$.params.month"))
        c.owner(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                "WHERE year = ${today.year} AND month = ${today.monthValue}",
        )
        // A month with no period, not before the first IVA rate on record (2026-01-01, BR-PAY-009).
        val missing = today.minusMonths(2)
        if (!missing.isBefore(LocalDate.of(2026, 1, 1))) c.record(c.body(date = missing)).refused(409, "JRN_PERIOD_MISSING")
        c.role("SUPPLIERS", null)
        assertEquals("SUPPLIERS", c.record(c.body()).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING").read<String>("$.params.role"))
        c.role("SUPPLIERS", Codes.SUPPLIERS)
        c.role("INVENTORY", null)
        assertEquals(
            "INVENTORY",
            c.record(c.body(listOf(c.inventory(c.p1)))).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING").read<String>("$.params.role"),
        )
        c.role("INVENTORY", Codes.INVENTORY)
        c.owner("UPDATE account SET require_project = true, version = version + 1 WHERE id = '${c.account(Codes.OTHER_EXPENSE)}'")
        val dimension =
            c
                .record(
                    c.body(listOf(c.expense(1000), c.expense(1000, Codes.OTHER_EXPENSE))),
                ).refused(422, "JRN_LINE_DIMENSION_REQUIRED")
        assertEquals(2, dimension.read<Int>("$.params.line"))
        TestDimensions.setActive(c.tenant, "cost_center", c.cc, false)
        c.record(c.body(extra = """"costCenterId":"${c.cc}"""")).invalid("costCenterId" to "REFERENCE_INACTIVE")
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty())
        assertTrue(c.query("SELECT id FROM journal_entry").isEmpty())
        assertTrue(c.query("SELECT id FROM stock_movement").isEmpty())
        assertNull(c.counter("CMP"), "no number taken")
        assertEquals("CMP-${today.year}-000001", c.record(c.body()).created().read<String>("$.number"))
        // The previous month still closed, the current one open: posted late (BR-JRN-018), its inventory line's stock entering on the
        // day it posts, as its entry (BR-INV-011; ADR-0023 amendment 1, point 6).
        val posted = c.record(c.body(listOf(c.expense(1000), c.inventory(c.p1)), date = previous)).created()
        val late = UUID.fromString(posted.read<String>("$.entry.id"))
        val dates = c.query("SELECT entry_date::text AS e, document_date::text AS d FROM journal_entry WHERE id = ?", late).single()
        assertEquals(today.toString(), dates["e"])
        assertEquals(previous.toString(), dates["d"])
        assertEquals(listOf(today), c.movements(posted.read("$.id")).map { (it["movement_date"] as java.sql.Date).toLocalDate() })
    }

    @Test
    fun `TC-PAY-003-16 invalid body`() {
        val c = company()
        c.record(c.body(emptyList())).invalid("lines" to "OUT_OF_RANGE")
        c.record(c.body(List(51) { c.expense(100) })).invalid("lines" to "OUT_OF_RANGE")
        c.record(c.body(listOf("""{"kind":"INVENTARIO","quantity":1000,"unitPrice":100}"""))).invalid("lines[0].productId" to "REQUIRED")
        c
            .record(
                c.body(
                    listOf(
                        """{"kind":"INVENTARIO","productId":"${c.p1}","accountId":"${c.account(
                            Codes.EXPENSE,
                        )}","quantity":1000,"unitPrice":100}""",
                    ),
                ),
            ).invalid("lines[0].accountId" to "NOT_ALLOWED_VALUE")
        c
            .record(c.body(listOf("""{"kind":"GASTO","accountId":"${c.account(Codes.EXPENSE)}","quantity":1000,"unitPrice":100}""")))
            .invalid("lines[0].description" to "REQUIRED")
        c.record(c.body(listOf("""{"kind":"GASTO","description":"x","quantity":1000,"unitPrice":100}"""))).invalid(
            "lines[0].accountId" to "REQUIRED",
        )
        c.record(c.body(listOf(c.expense(100, quantity = 0)))).invalid("lines[0].quantity" to "OUT_OF_RANGE")
        c.record(c.body(listOf(c.expense(1_000_000_000_001)))).invalid("lines[0].unitPrice" to "OUT_OF_RANGE")
        c.record(c.body(series = "A 1")).invalid("dteSeries" to "INVALID_FORMAT")
        c.record(c.body(number = "1".repeat(21))).invalid("dteNumber" to "TOO_LONG")
        c.record(c.body(extra = """"dteAuthorization":"abc"""")).invalid("dteAuthorization" to "INVALID_FORMAT")
        c.record(c.body(extra = """"currency":"USD"""")).invalid("currency" to "NOT_ALLOWED_VALUE")
        c.record(c.body(extra = """"status":"ANULADA"""")).invalid("status" to "UNKNOWN_FIELD")
        c.record(c.body(listOf(c.expense(100, orderLine = 1)))).invalid("lines[0].orderLineNo" to "UNKNOWN_FIELD")
        c
            .record(
                """{"supplierId":"${c.supplier}","dteType":"FACT","dteSeries":"A 1","dteNumber":"${"1".repeat(
                    21,
                )}","invoiceDate":"2025-12-31",""" +
                    """"branchId":"${c.b1}","lines":[${c.expense(100, quantity = 0)}]}""",
            ).invalid(
                "dteSeries" to "INVALID_FORMAT",
                "dteNumber" to "TOO_LONG",
                "invoiceDate" to "OUT_OF_RANGE",
                "vatCredit" to "REQUIRED",
                "lines[0].quantity" to "OUT_OF_RANGE",
            )
        assertNull(c.counter("CMP"))
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty())
    }

    @Test
    fun `TC-PAY-003-17 references and the line account`() {
        val c = company()
        TestDimensions.setActive(c.tenant, "branch", c.b2, false)
        c.record(c.body(branch = c.b2)).invalid("branchId" to "REFERENCE_INACTIVE")
        val inactive = c.product().also { c.po.setProductActive(it, false) }
        c.record(c.body(listOf(c.inventory(inactive)))).invalid("lines[0].productId" to "REFERENCE_INACTIVE")
        c.record(c.body(listOf(c.inventory(c.product("SERVICIO"))))).invalid("lines[0].productId" to "REFERENCE_NOT_ALLOWED")
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(Codes.OTHER_EXPENSE)}'")
        c.record(c.body(listOf(c.expense(100, Codes.OTHER_EXPENSE)))).invalid("lines[0].accountId" to "REFERENCE_INACTIVE")
        listOf(
            Codes.GROUP,
            Codes.CASH,
            Codes.BANK,
            Codes.RECEIVABLES,
            Codes.VAT_CREDIT,
            Codes.INVENTORY,
            Codes.SUPPLIERS,
            Codes.SUPPLIERS_SIBLING,
            Codes.OTHER_BANK,
            Codes.CLOSED_BANK,
        ).forEach { code ->
            c.record(c.body(listOf(c.expense(100, code)))).invalid("lines[0].accountId" to "REFERENCE_NOT_ALLOWED")
        }
        // BR-AST-007 (slice 19a stage 2): an asset line names an active class's asset account.
        c.record(c.body(listOf(c.expense(100, Codes.EXPENSE, kind = "ACTIVO_FIJO")))).invalid(
            "lines[0].accountId" to "REFERENCE_NOT_ALLOWED",
        )
        c.assetClass()
        c.record(c.body(listOf(c.expense(100, FIXED_ASSET, kind = "ACTIVO_FIJO")))).created()
    }

    @Test
    fun `TC-PAY-003-45 an asset line names a class's asset account in whole units`() {
        val c = company()
        c.assetClass()
        // Not a class's asset account (an expense account; a class inactive since).
        c.record(c.body(listOf(c.expense(100, Codes.EXPENSE, kind = "ACTIVO_FIJO")))).invalid(
            "lines[0].accountId" to "REFERENCE_NOT_ALLOWED",
        )
        // Whole units, 1 to 100 (BR-AST-007): 1.5 units, 101 units.
        c
            .record(c.body(listOf(c.expense(100, FIXED_ASSET, quantity = 1500, kind = "ACTIVO_FIJO"))))
            .invalid("lines[0].quantity" to "NOT_ALLOWED_VALUE")
        c
            .record(c.body(listOf(c.expense(100, FIXED_ASSET, quantity = 101_000, kind = "ACTIVO_FIJO"))))
            .invalid("lines[0].quantity" to "OUT_OF_RANGE")
        // A unit costs at least a cent (BR-AST-005): 100 units at a cent each, IVA included, leave a base of 89 cents.
        c.record(c.body(listOf(c.expense(1, FIXED_ASSET, quantity = 100_000, kind = "ACTIVO_FIJO")))).invalid("lines[0]" to "OUT_OF_RANGE")
        // A GASTO line may still post to the class's asset account (decision 2 of the 19 list: no, the account is not controlled).
        c.record(c.body(listOf(c.expense(100, FIXED_ASSET)))).created()
        c.record(c.body(listOf(c.expense(100, FIXED_ASSET, quantity = 100_000, kind = "ACTIVO_FIJO")))).created()
        c.owner("UPDATE fixed_asset_class SET active = false, version = version + 1")
        c.record(c.body(listOf(c.expense(100, FIXED_ASSET, kind = "ACTIVO_FIJO")))).invalid("lines[0].accountId" to "REFERENCE_NOT_ALLOWED")
    }

    @Test
    fun `TC-PAY-003-18 idempotent replay`() {
        val c = company()
        val key = key()
        val body = c.body(listOf(c.inventory(c.p1)))
        val first = c.record(body, key = key).created().read<String>("$.id")
        assertEquals(first, c.record(body, key = key).created().read<String>("$.id"))
        c.record(c.body(listOf(c.inventory(c.p1, 2000))), key = key).refused(422, "IDEMPOTENCY_KEY_REUSED")
        val missing = c.record(body, key = emptyMap()).refused(400, "VALIDATION_FAILED")
        assertEquals("Idempotency-Key", missing.read<String>("$.fieldErrors[0].field"))
        assertEquals(1, c.query("SELECT id FROM supplier_invoice").size)
        assertEquals(1, c.query("SELECT id FROM journal_entry").size)
        assertEquals(1, c.movements(first).size)
        assertEquals(1, c.counter("CMP"))
        assertEquals(1, c.counter("CO"))
        assertEquals(1120, c.balance())
    }

    @Test
    fun `TC-PAY-003-19 audit event`() {
        val c = company()
        val order = c.approvedOrder(listOf(c.po.expense(10_000)))
        val id = c.recorded(c.body(listOf(c.expense(10_000, orderLine = 1)), order = order))
        val event = auditEvents(c.tenant, "supplier_invoice.record").single()
        assertEquals("INFO", event.severity)
        assertEquals("supplier_invoice", event.entityType)
        assertEquals(UUID.fromString(id), event.entityId)
        val after = event.after!!
        listOf(
            "number",
            "supplier",
            "dteSeries",
            "dteNumber",
            "invoiceDate",
            "total",
            "base",
            "vat",
            "lineCount",
            "order",
            "orderStatus",
            "entry",
        ).forEach { assertTrue(after.contains("\"$it\""), "$it in $after") }
        assertTrue(after.contains("\"FACTURADA\""))
        assertFalse(after.contains("\"lines\""), "no line array")
        val entry = c.entryOf(id)["id"] as UUID
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.entityId == entry })
    }

    @Test
    fun `TC-PAY-003-20 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val order = a.approvedOrder(listOf(a.po.expense(10_000)))
        b.record(b.body(supplier = a.supplier)).invalid("supplierId" to "REFERENCE_NOT_FOUND")
        b.record(b.body(listOf(b.expense(10_000, orderLine = 1)), order = order)).invalid("purchaseOrderId" to "REFERENCE_NOT_FOUND")
        b
            .record(
                b.body(
                    listOf(
                        """{"kind":"GASTO","description":"x","accountId":"${a.account(Codes.EXPENSE)}","quantity":1000,"unitPrice":100}""",
                    ),
                ),
            ).invalid("lines[0].accountId" to "REFERENCE_NOT_FOUND")
        listOf(b.reader, b.finance).forEach {
            val refused = b.record(b.body(), by = it).refused(403, "AUTH_FORBIDDEN")
            assertEquals(INV_POST, refused.read<String>("$.params.permission"))
        }
        assertTrue(a.query("SELECT id FROM supplier_invoice").isEmpty())
        assertTrue(b.query("SELECT id FROM supplier_invoice").isEmpty())
    }

    @Test
    fun `TC-PAY-003-21 concurrency on one supplier and one order`() {
        val c = company()
        val limited = c.supplier(creditLimit = 1_000_000)
        val second = signedIn(c.tenant, INV_READ, INV_POST)
        c.accountant.get("/api/v1/me")
        val results =
            together({ c.record(c.body(listOf(c.expense(600_000)), supplier = limited)) }, {
                c.record(c.body(listOf(c.expense(600_000)), supplier = limited), by = second)
            })
        assertEquals(listOf(201, 422), results.map { it.andReturn().response.status }.sorted())
        assertEquals("PAY_CREDIT_LIMIT_EXCEEDED", results.first { it.andReturn().response.status == 422 }.read<String>("$.code"))
        assertEquals(600_000, c.balance(limited))
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000), c.po.expense(15_000)))
        c.recorded(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1)), order = order))
        val billing = { by: com.bbacore.testsupport.TestClient ->
            c.record(c.body(listOf(c.inventory(c.p1, 6000, 1000, orderLine = 1)), order = order), by = by)
        }
        val raced = together({ billing(c.accountant) }, { billing(second) })
        // Slice 12c (BR-PUR-009): the second, under the order's lock, finds nothing pending and waits instead of being refused.
        assertEquals(listOf(201, 201), raced.map { it.andReturn().response.status })
        assertEquals(
            listOf("CONTABILIZADA", "PENDIENTE_AUTORIZACION"),
            raced.map { it.read<String>("$.status") }.sorted(),
        )
        val lost = raced.first { it.read<String>("$.status") == "PENDIENTE_AUTORIZACION" }
        assertEquals("QUANTITY", lost.read<String>("$.differences[0].kind"))
        assertEquals(0, lost.read<Any>("$.differences[0].pending").long())
        assertEquals("FACTURADA_PARCIAL", c.orderStatus(order))
        assertEquals(
            12_000L,
            c
                .query(
                    "SELECT sum(l.quantity)::bigint AS q FROM supplier_invoice_line l JOIN supplier_invoice i ON i.id = l.invoice_id " +
                        "WHERE l.purchase_order_id = ?::uuid AND i.status = 'CONTABILIZADA'",
                    order,
                ).single()["q"],
            "the order line is posted 12 000, never more",
        )
    }

    @Test
    fun `TC-PAY-003-22 a movement dated in the future refuses today's entry`() {
        val c = company()
        c.opening(c.p1, date = c.today().plusDays(1))
        val refused = c.record(c.body(listOf(c.inventory(c.p1)))).refused(409, "INV_MOVEMENT_BEFORE_LAST")
        assertTrue(refused.read<String>("$.params.product").startsWith("P-"))
        assertEquals(c.today().plusDays(1).toString(), refused.read<String>("$.params.lastDate"))
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty())
        assertTrue(c.query("SELECT id FROM journal_entry").isEmpty())
    }

    @Test
    fun `TC-PAY-003-24 the supplier's balance matches its invoices`() {
        val c = company()
        val suppliers = listOf(c.supplier, c.supplier(), c.supplier())
        val totals = mutableMapOf<UUID, Long>()

        fun check() {
            suppliers.forEach { assertEquals(totals[it] ?: 0, c.balance(it)) }
            assertTrue(c.drift().isEmpty(), "supplier_balance_drift() is empty")
        }
        val ids = mutableListOf<Pair<String, Pair<UUID, Long>>>()
        listOf(suppliers[0] to 10_000L, suppliers[1] to 20_000L, suppliers[2] to 30_000L).forEach { (s, t) ->
            ids += c.recorded(c.body(listOf(c.expense(t)), supplier = s)) to (s to t)
            totals.merge(s, t, Long::plus)
            check()
        }
        val second = signedIn(c.tenant, INV_READ, INV_POST)
        c.accountant.get("/api/v1/me")
        val burst =
            together({ c.record(c.body(listOf(c.expense(40_000)), supplier = suppliers[0])) }, {
                c.record(c.body(listOf(c.expense(50_000)), supplier = suppliers[0]), by = second)
            })
        burst.forEach { it.andExpect(status().isCreated) }
        totals.merge(suppliers[0], 90_000, Long::plus)
        check()
        ids.take(2).forEach { (id, st) ->
            c.voided(id)
            totals.merge(st.first, -st.second, Long::plus)
            check()
        }
        c.recorded(c.body(listOf(c.expense(7_000)), supplier = suppliers[1]))
        totals.merge(suppliers[1], 7_000, Long::plus)
        check()
        assertEquals("42501", c.asApp("UPDATE supplier_balance SET balance = 0"))
        assertEquals(
            "42501",
            c.asApp("INSERT INTO supplier_balance (tenant_id, supplier_id, balance) VALUES ('${c.tenant}', '${c.supplier()}', 1)"),
        )
    }

    @Test
    fun `TC-PAY-003-26 dates and numbers`() {
        // 2027-01-05 at 10:00 in Guatemala.
        clock.setTo(
            LocalDate
                .of(2027, 1, 5)
                .atTime(10, 0)
                .atZone(ZoneId.of("America/Guatemala"))
                .toInstant(),
        )
        val c = company(years = listOf(2026, 2027))
        val late = c.record(c.body(date = LocalDate.of(2026, 12, 31))).created()
        assertTrue(late.read<String>("$.number").startsWith("CMP-2026-"))
        val entry = c.entryOf(late.read("$.id"))
        assertTrue((entry["number"] as String).startsWith("CO-2026-"))
        assertEquals(LocalDate.of(2026, 12, 31), (entry["entry_date"] as java.sql.Date).toLocalDate())
        assertEquals("2027-01-05", late.read<String>("$.stockDate"))
        val noCredit = c.supplier(creditDays = 0)
        val days45 = c.supplier(creditDays = 45)
        val first = c.record(c.body(supplier = noCredit)).created()
        assertEquals("CMP-2027-000001", first.read<String>("$.number"))
        assertEquals("2027-01-05", first.read<String>("$.dueDate"))
        assertEquals("2027-02-19", c.record(c.body(supplier = days45)).created().read<String>("$.dueDate"))
        val future = c.record(c.body(date = LocalDate.of(2027, 1, 6))).invalid("invoiceDate" to "OUT_OF_RANGE")
        assertEquals("2027-01-05", future.read<String>("$.fieldErrors[0].params.max"))
        val early = c.record(c.body(date = LocalDate.of(2025, 12, 31))).invalid("invoiceDate" to "OUT_OF_RANGE")
        assertEquals("2026-01-01", early.read<String>("$.fieldErrors[0].params.min"))
    }

    @Test
    fun `TC-PAY-003-28 the invoice's business line and project reach its entry`() {
        val c = company()
        val line = c.businessLine("21")
        val project = c.project("301")
        c.owner(
            "UPDATE account SET require_business_line = true, require_project = true, version = version + 1 " +
                "WHERE id = '${c.account(Codes.OTHER_EXPENSE)}'",
        )
        val refused = c.record(c.body(listOf(c.expense(1000, Codes.OTHER_EXPENSE)))).refused(422, "JRN_LINE_DIMENSION_REQUIRED")
        assertEquals(1, refused.read<Int>("$.params.line"))
        assertEquals("BUSINESS_LINE", refused.read<String>("$.params.dimension"))
        c
            .record(c.body(listOf(c.expense(1000, Codes.OTHER_EXPENSE)), extra = """"businessLineId":"$line""""))
            .refused(422, "JRN_LINE_DIMENSION_REQUIRED")
            .also { assertEquals("PROJECT", it.read<String>("$.params.dimension")) }
        val created =
            c
                .record(c.body(listOf(c.expense(1000, Codes.OTHER_EXPENSE)), extra = """"businessLineId":"$line","projectId":"$project""""))
                .created()
        assertEquals("21", created.read<String>("$.businessLine.code"))
        assertEquals("301", created.read<String>("$.project.code"))
        val lines = c.entryLines(c.entryOf(created.read("$.id"))["id"])
        assertTrue(lines.all { it["business_line_id"] == line && it["project_id"] == project }, "every line carries both, as the branch")
        val after = auditEvents(c.tenant, "supplier_invoice.record").single().after!!
        assertTrue(after.contains("\"businessLine\": \"21\"") && after.contains("\"project\": \"301\""), after)
    }

    @Test
    fun `TC-PAY-003-29 an inactive business line or project`() {
        val c = company()
        val line = c.businessLine("22", active = false)
        val project = c.project("302", active = false)
        c
            .record(c.body(extra = """"businessLineId":"$line","projectId":"$project""""))
            .invalid("businessLineId" to "REFERENCE_INACTIVE", "projectId" to "REFERENCE_INACTIVE")
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty())
    }

    @Test
    fun `TC-PAY-003-30 another tenant's business line or project`() {
        val a = company()
        val b = company()
        val line = a.businessLine("23")
        val project = a.project("303")
        b.record(b.body(extra = """"projectId":"$project"""")).invalid("projectId" to "REFERENCE_NOT_FOUND")
        b.record(b.body(extra = """"businessLineId":"$line"""")).invalid("businessLineId" to "REFERENCE_NOT_FOUND")
        b.record(b.body(extra = """"businessLineId":"abc"""")).invalid("businessLineId" to "INVALID_FORMAT")
        assertTrue(b.query("SELECT id FROM supplier_invoice").isEmpty())
        assertTrue(TestTenants.query(a.tenant, "SELECT id FROM supplier_invoice").isEmpty())
    }

    @Test
    fun `TC-PAY-003-31 the supplier's own accounts stand beside their role's`() {
        val c = company()
        // A bank account on an account of the IVA credit group (BR-TRE-007 keeps banks out of the subledger groups only), one closed.
        c.bankAccount("112020106", "BI IVA", true)
        c.bankAccount("112020107", "BAC IVA", false)
        // At save (UC-SUP-003, partners): a bank account's ledger account, active or not, is refused. Since 2026-11-24 the own IVA
        // credit account is only the role's, so these are refused as not the role's account as well; the bank clause itself is
        // tested on the customers' sales account (CustomerBankLedgerApiTest), the one own account with siblings a bank may sit by.
        val buyer = signedIn(c.tenant, "supplier.read", "supplier.create")
        listOf("112020106", "112020107").forEachIndexed { index, code ->
            val refused =
                buyer
                    .post(
                        "/api/v1/suppliers",
                        """{"legalName":"Banco al lado","nit":"7710${index}0$index","paymentMethod":"CHEQUE",""" +
                            """"vatCreditAccountId":"${c.account(code)}","isrRegime":"UTILIDADES","vatRegime":"GENERAL_12"}""",
                        key(),
                    ).invalid()
            assertEquals(listOf("vatCreditAccountId" to "REFERENCE_NOT_ALLOWED"), refused.fieldErrors(), code)
        }

        // At posting: suppliers saved before the rule, as the owner role.
        fun refused(
            supplier: UUID,
            field: String,
            code: String,
            vatCredit: Boolean = true,
        ) = c
            .record(c.body(listOf(c.inventory(c.p1)), supplier = supplier, vatCredit = vatCredit))
            .refused(
                422,
                "PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED",
            ).also {
                assertEquals(field, it.read<String>("$.params.field"))
                assertEquals(code, it.read<String>("$.params.account"))
            }
        val expensePayables = c.supplier(payables = Codes.EXPENSE)
        refused(expensePayables, "payablesAccountId", Codes.EXPENSE)
        val bankVat = c.supplier(vat = "112020106", payables = Codes.EXPENSE)
        refused(bankVat, "vatCreditAccountId", "112020106")
        c.role("ISR_WITHHELD", "112020104")
        val otherRole = c.supplier(vat = "112020104")
        refused(otherRole, "vatCreditAccountId", "112020104")
        // Beside the IVA credit role's account, saved before the rule was narrowed (2026-11-24): refused at posting too.
        val siblingVat = c.supplier(vat = Codes.OTHER_VAT)
        refused(siblingVat, "vatCreditAccountId", Codes.OTHER_VAT)
        // An IVA account the invoice does not use is not tested.
        val unusedVat = c.supplier(vat = "112020106")
        c.record(c.body(listOf(c.inventory(c.p1)), supplier = unusedVat, vatCredit = false)).created()
        // No role to be beside.
        val own = c.supplier(payables = Codes.OTHER_PAYABLES)
        c.role("SUPPLIERS", null)
        refused(own, "payablesAccountId", Codes.OTHER_PAYABLES)
        c.role("SUPPLIERS", Codes.SUPPLIERS)
        assertEquals(1, c.query("SELECT id FROM supplier_invoice").size, "only the unused-IVA invoice")
        assertEquals(1, c.counter("CMP"), "no number taken by a refusal")
        c.record(c.body(listOf(c.inventory(c.p1)), supplier = own)).created()
    }

    private companion object {
        val ORDER_ACTIONS = listOf("create", "update", "submit", "review", "approve", "reject", "cancel").map { "purchase_order.$it" }
    }

    /** Runs both at once (each signed in already) and answers both results. */
    private fun together(vararg actions: () -> ResultActions): List<ResultActions> {
        val pool = Executors.newFixedThreadPool(actions.size)
        val start = CountDownLatch(1)
        try {
            val futures =
                actions.map { action ->
                    pool.submit<ResultActions> {
                        start.await()
                        action()
                    }
                }
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}
