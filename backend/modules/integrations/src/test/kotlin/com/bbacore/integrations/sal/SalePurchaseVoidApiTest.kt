package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-PAY-004 with the sales of 7b-1: BR-INV-012 as widened by the user on 2026-11-25. */
class SalePurchaseVoidApiTest : SaleTestBase() {
    @Test
    fun `TC-PAY-004-12 a voided sale after the purchase does not block its void, a live one does`() {
        val c = company()
        c.role("SUPPLIERS", "211010101")
        c.role("VAT_CREDIT", "112020101")
        val supplier = supplier(c)
        val buyer = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        val finance = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.void")
        val p = c.product()
        c.opening(p, quantity = 10_000, value = 100_000)

        fun purchase(): String =
            buyer
                .post(
                    "/api/v1/supplier-invoices",
                    """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A1","dteNumber":"D${UUID.randomUUID().toString().take(
                        8,
                    )}",""" +
                        """"invoiceDate":"${c.today()}","branchId":"${c.b1}","vatCredit":false,""" +
                        """"lines":[{"kind":"INVENTARIO","productId":"$p","quantity":2000,"unitPrice":5000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun voidPurchase(id: String) =
            finance.post(
                "/api/v1/supplier-invoices/$id/void",
                """{"reason":"Registrada por error"}""",
                ifMatch(finance.get("/api/v1/supplier-invoices/$id").read<Number>("$.version")),
            )

        val before = c.stockOf(p)
        val a = purchase()
        val sold = c.issued(c.body(listOf(c.line(p, 1_000))))
        c.void(sold).andExpect(status().isOk)
        voidPurchase(a).andExpect(status().isOk)
        assertEquals(before, c.stockOf(p))

        val b = purchase()
        c.issued(c.body(listOf(c.line(p, 1_000))))
        voidPurchase(b).expectError(409, "PAY_STOCK_MOVED")
        // The database refuses it too, whoever writes the exit: the live sale after B blocks the trigger (BR-INV-012 as widened).
        val number = finance.get("/api/v1/supplier-invoices/$b").read<String>("$.number")
        val refused =
            c.ownerError(
                "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                    "document_id, document_number) VALUES ('${c.tenant}', '$p', '${c.b1}', '${c.today()}', 'ANULACION_COMPRA', 2000, " +
                    "'SUPPLIER_INVOICE', '$b', '$number')",
            )
        assertTrue(refused!!.contains("the stock moved since the purchase"), refused)
    }

    @Test
    fun `TC-PAY-004-13 a voided sale that straddles the purchase blocks its void with the code, not a 500`() {
        val c = company()
        c.role("SUPPLIERS", "211010101")
        c.role("VAT_CREDIT", "112020101")
        val supplier = supplier(c)
        val buyer = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        val finance = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.void")
        val p = c.product()
        c.opening(p, quantity = 10_000, value = 100_000)
        // The sale's VENTA comes before the purchase's COMPRA and its ANULACION_VENTA after: the sale is fully undone, yet the stock
        // it returned stands where the purchase's exit would take it out (security review 2026-11-25, L1).
        val sold = c.issued(c.body(listOf(c.line(p, 1_000))))
        val a =
            buyer
                .post(
                    "/api/v1/supplier-invoices",
                    """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A1","dteNumber":"D${UUID.randomUUID().toString().take(
                        8,
                    )}",""" +
                        """"invoiceDate":"${c.today()}","branchId":"${c.b1}","vatCredit":false,""" +
                        """"lines":[{"kind":"INVENTARIO","productId":"$p","quantity":2000,"unitPrice":5000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.void(sold).andExpect(status().isOk)
        val stock = c.stockOf(p)
        finance
            .post(
                "/api/v1/supplier-invoices/$a/void",
                """{"reason":"Registrada por error"}""",
                ifMatch(finance.get("/api/v1/supplier-invoices/$a").read<Number>("$.version")),
            ).expectError(409, "PAY_STOCK_MOVED")
            .also { assertEquals(1, it.read<Number>("$.params.line").toInt()) }
        assertEquals(stock, c.stockOf(p))
        assertEquals("CONTABILIZADA", finance.get("/api/v1/supplier-invoices/$a").read<String>("$.status"))
    }

    @Test
    fun `TC-SAL-041-06 a sale note's returned goods, fully undone, do not block the purchase's void, live ones do`() {
        val c = company()
        c.role("SUPPLIERS", "211010101")
        c.role("VAT_CREDIT", "112020101")
        val supplier = supplier(c)
        val buyer = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        val finance = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.void")
        val n = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        val p = c.product()
        c.opening(p, quantity = 10_000, value = 100_000)
        val before = c.stockOf(p)
        val a =
            buyer
                .post(
                    "/api/v1/supplier-invoices",
                    """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A1","dteNumber":"D${UUID.randomUUID().toString().take(
                        8,
                    )}",""" +
                        """"invoiceDate":"${c.today()}","branchId":"${c.b1}","vatCredit":false,""" +
                        """"lines":[{"kind":"INVENTARIO","productId":"$p","quantity":2000,"unitPrice":5000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")

        fun voidPurchase() =
            finance.post(
                "/api/v1/supplier-invoices/$a/void",
                """{"reason":"Registrada por error"}""",
                ifMatch(finance.get("/api/v1/supplier-invoices/$a").read<Number>("$.version")),
            )
        // A sale after the purchase, and its goods returned by a note: the purchase's stock has moved.
        val sold = c.issued(c.body(listOf(c.line(p, 1_000))))
        val note = n.requested(n.body(sold, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(note)
        voidPurchase().expectError(409, "PAY_STOCK_MOVED")
        // The note cancelled and the sale voided: every movement after the purchase is undone, so its void goes through.
        n.void(note).andExpect(status().isOk)
        c.void(sold, by = n.admin).andExpect(status().isOk)
        voidPurchase().andExpect(status().isOk)
        assertEquals(before, c.stockOf(p))
    }

    /** An active supplier taken through its round, as the owner role (purchasing's fixture, `PayCompany.supplier`). */
    private fun supplier(c: SalesCompany): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('${c.tenant}', '$round', '$kind', " +
                "'${UUID.randomUUID()}', now())"
        c.owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '${c.tenant}', 'SUPPLIER', '$id', 1, now())",
            step("SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, " +
                "vat_regime, isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, " +
                "bank_account_type, credit_limit, credit_days, fiscal_verified, legal_docs_reviewed, due_diligence_done, " +
                "conflict_of_interest_reviewed, created_by, updated_by) VALUES ('$id', '${c.tenant}', 'PRV-2026-000901', " +
                "'PENDIENTE_VALIDACION', '$round', 'Proveedor, S.A.', '7300001', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', " +
                "false, 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', 0, 30, true, true, true, true, " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            step("VALIDATE"),
            "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step("APPROVE"),
            "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        return id
    }
}
