package com.bbacore.reporting.fin

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INV-007 with the supplier invoices of UC-PAY-003 and UC-PAY-004: their stock counts at its stock date (BR-INV-011, BR-INV-012). */
class PurchaseBookApiTest : AbstractApiTest() {
    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    @Test
    fun `TC-PAY-003-27 the inventory book counts purchases at their stock date`() {
        val today = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()
        val yesterday = today.minusDays(1)
        val tenant = TestTenants.create()
        val accounts = LedgerSeed.chart(tenant)
        LedgerSeed.openYear(tenant, yesterday.year)
        if (today.year != yesterday.year) LedgerSeed.openYear(tenant, today.year)
        val region = TestDimensions.region(tenant, "01")
        val branch = TestDimensions.branch(tenant, region, "0101")
        val product = UUID.randomUUID()
        val supplier = UUID.randomUUID()
        val round = UUID.randomUUID()

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', " +
                "'${UUID.randomUUID()}', now())"
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { s ->
                listOf("INVENTORY" to "113010201", "VAT_CREDIT" to "112020101", "SUPPLIERS" to "211010101").forEach { (role, code) ->
                    s.execute(
                        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${accounts.getValue(
                            code,
                        )}')",
                    )
                }
                s.execute(
                    "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$product', '$tenant', 'A', 'Producto A', 'PRODUCTO')",
                )
                s.execute(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$product', 0, " +
                        "0)",
                )
                s.execute(
                    "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                        "VALUES ('$tenant', '$product', '$branch', '${today.minusMonths(1)}', 'APERTURA', 10000, 100000)",
                )
                s.execute(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES ('$round', '$tenant', 'SUPPLIER', '$supplier', 1, now())",
                )
                s.execute(step("SUBMIT"))
                s.execute(
                    "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                        "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type) VALUES ('$supplier', " +
                        "'$tenant', " +
                        "'PRV-2026-000001', 'PENDIENTE_VALIDACION', '$round', 'Proveedor, S.A.', '1001', 'UTILIDADES', 'GENERAL_12', " +
                        "'NO_APLICA', " +
                        "'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA')",
                )
                s.execute(step("VALIDATE"))
                s.execute("UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$supplier'")
                s.execute(step("APPROVE"))
                s.execute("UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$supplier'")
            }
        }
        val accountant = signedIn(tenant, "supplier_invoice.read", "supplier_invoice.post")
        val finance = signedIn(tenant, "supplier_invoice.read", "supplier_invoice.void")
        val reader = signedIn(tenant, "report.read")

        fun book(date: LocalDate): Pair<Long, Long> {
            val answer = reader.get("/api/v1/inventory-book", "date" to date.toString()).andExpect(status().isOk)
            assertEquals(answer.read<Number>("$.items[0].value").toLong(), answer.read<Number>("$.totalValue").toLong())
            return answer.read<Number>("$.items[0].quantity").toLong() to answer.read<Number>("$.items[0].value").toLong()
        }
        // 2 000 thousandths at Q22.40 the unit, IVA included: a base of 4 000 cents.
        val created =
            accountant
                .post(
                    "/api/v1/supplier-invoices",
                    """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A","dteNumber":"${UUID.randomUUID().toString().take(
                        8,
                    )}",""" +
                        """"invoiceDate":"$yesterday","branchId":"$branch","vatCredit":true,""" +
                        """"lines":[{"kind":"INVENTARIO","productId":"$product","quantity":2000,"unitPrice":2240}]}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
        assertEquals(10_000L to 100_000L, book(yesterday), "the invoice's date: the stock before it")
        assertEquals(12_000L to 104_000L, book(today), "its stock date, today: the purchase at its base")
        finance
            .post("/api/v1/supplier-invoices/${created.read<String>("$.id")}/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        assertEquals(10_000L to 100_000L, book(yesterday))
        assertEquals(10_000L to 100_000L, book(today), "after the void, the stock before the invoice")
    }
}
