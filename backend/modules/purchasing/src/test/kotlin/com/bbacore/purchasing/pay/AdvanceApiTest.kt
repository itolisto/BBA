package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-027..029, UC-PAY-040: the advances to suppliers and imports, and UC-PAY-008..010 as revised by slice 14c-1: a supplier
 * payment's `ANTICIPO` line pays an advance whole (BR-PAY-045; the migration `pay_advance`).
 */
class AdvanceApiTest : AbstractApiTest() {
    private class Desk(
        val d: PaymentDesk,
    ) {
        val c: PayCompany get() = d.c
        val recorder: TestClient by lazy { d.person(ADV_READ, ADV_CREATE) }
        val canceller: TestClient by lazy { d.person(ADV_READ, ADV_CANCEL) }
        val reader: TestClient by lazy { d.person(ADV_READ) }

        fun body(
            amount: Long = 500_000,
            kind: String = "PROVEEDOR",
            supplier: UUID = c.supplier,
            branch: UUID = c.b1,
            date: LocalDate = c.today(),
            purpose: String = "Anticipo de compra de repuestos",
            extra: String = "",
        ): String =
            """{"kind":"$kind","supplierId":"$supplier","branchId":"$branch","advanceDate":"$date","amount":$amount,""" +
                (if (extra.isEmpty()) "" else "$extra,") + """"purpose":"$purpose"}"""

        fun create(
            body: String = body(),
            by: TestClient = recorder,
        ): ResultActions = by.post(ADVANCES, body, key())

        fun created(body: String = body()): String = create(body).andExpect(status().isCreated).read("$.id")

        fun get(id: String): ResultActions = reader.get("$ADVANCES/$id").andExpect(status().isOk)

        fun version(id: String): Long = get(id).read<Number>("$.version").toLong()

        fun cancel(
            id: String,
            version: Long = version(id),
            reason: String = "El proveedor no entregará",
        ): ResultActions = canceller.post("$ADVANCES/$id/cancel", """{"reason":"$reason"}""", ifMatch(version))

        /** A payment's body with [invoices] as (id, amount) and [advances] as (id, amount) lines, invoices first unless [advancesFirst]. */
        fun payment(
            advances: List<Pair<String, Long>>,
            invoices: List<Pair<String, Long>> = emptyList(),
            supplier: UUID = c.supplier,
            advancesFirst: Boolean = false,
        ): String {
            val invoiceLines = invoices.map { (id, amount) -> """{"invoiceId":"$id","amount":$amount}""" }
            val advanceLines = advances.map { (id, amount) -> """{"kind":"ANTICIPO","advanceId":"$id","amount":$amount}""" }
            val lines = if (advancesFirst) advanceLines + invoiceLines else invoiceLines + advanceLines
            return """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","lines":[${lines.joinToString(",")}]}"""
        }

        fun row(id: String): Map<String, Any?> = c.query("SELECT * FROM advance WHERE id = ?::uuid", id).single()
    }

    private fun desk(advancesRole: Boolean = true): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = Desk(PaymentDesk(PayCompany(clock, signer), signer))
        if (advancesRole) d.c.role("ADVANCES", ADVANCES_ACCOUNT)
        return d
    }

    // ---- UC-PAY-029 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-029-01 record an advance, numbered ANT of its year, pending payment`() {
        val a = desk()
        val c = a.c
        val order = c.approvedOrder(listOf(c.po.expense(20_000)))
        val created =
            a
                .create(a.body(extra = """"purchaseOrderId":"$order""""))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
        val id = created.read<String>("$.id")
        assertTrue(created.read<String>("$.number").matches(Regex("^ANT-${c.today().year}-\\d{6}$")))
        assertEquals("PENDIENTE_PAGO", created.read<String>("$.status"))
        assertEquals("PROVEEDOR", created.read<String>("$.kind"))
        assertEquals(500_000L, created.read<Any>("$.amount").long())
        assertEquals(0L, created.read<Any>("$.balance").long(), "nothing is held until it is paid")
        assertEquals(order, created.read<String>("$.purchaseOrder.id"))
        assertNull(created.read<Any?>("$.account"))
        assertEquals(c.idOf(a.recorder).toString(), created.read<String>("$.recordedBy.id"))
        assertEquals(emptyList<Any>(), created.read<List<Any>>("$.payments"))
        assertEquals("$ADVANCES/$id", created.andReturn().response.getHeader("Location"))
        assertEquals(1L, c.counter("ANT"))
        val audit = c.query("SELECT action, after FROM audit_event WHERE entity_id = ?::uuid", id).single()
        assertEquals("advance.create", audit["action"])
        // An import's advance names no order (UC-PAY-029 A1).
        val imported = a.create(a.body(kind = "IMPORTACION", amount = 1_000)).andExpect(status().isCreated)
        assertEquals("IMPORTACION", imported.read<String>("$.kind"))
    }

    @Test
    fun `TC-PAY-029-02 the body's faults in one answer`() {
        val a = desk()
        val c = a.c

        fun refused(body: String) = a.create(body).refused(400, "VALIDATION_FAILED").fieldErrors()
        assertEquals(
            listOf("kind" to "NOT_ALLOWED_VALUE"),
            refused(a.body(kind = "EMPLEADO")),
            "an employee's advance is slice 14c-2's",
        )
        assertEquals(listOf("currency" to "NOT_ALLOWED_VALUE"), refused(a.body(extra = """"currency":"USD"""")))
        assertEquals(
            listOf("purchaseOrderId" to "NOT_ALLOWED_VALUE"),
            refused(a.body(kind = "IMPORTACION", extra = """"purchaseOrderId":"${UUID.randomUUID()}"""")),
        )
        assertEquals(listOf("advanceDate" to "OUT_OF_RANGE"), refused(a.body(date = c.today().plusDays(1))))
        assertEquals(listOf("amount" to "OUT_OF_RANGE"), refused(a.body(amount = 0)))
        assertEquals(listOf("purpose" to "REQUIRED"), refused(a.body(purpose = " ")))
        assertEquals(
            listOf("supplierId" to "REFERENCE_NOT_FOUND", "branchId" to "REFERENCE_NOT_FOUND"),
            refused(a.body(supplier = UUID.randomUUID(), branch = UUID.randomUUID())),
        )
        val other = c.supplier()
        val order = c.approvedOrder(listOf(c.po.expense(10_000)), supplier = other)
        assertEquals(
            listOf("purchaseOrderId" to "REFERENCE_NOT_ALLOWED"),
            refused(a.body(extra = """"purchaseOrderId":"$order"""")),
            "c-27 a: the order is the supplier's",
        )
        assertEquals(null, c.counter("ANT"), "no number taken")
    }

    @Test
    fun `TC-PAY-029-03 a supplier not active, an order not open, permission`() {
        val a = desk()
        val c = a.c
        val stopped = c.supplier(status = "BLOQUEADO")
        a.create(a.body(supplier = stopped)).refused(422, "PAY_SUPPLIER_NOT_ACTIVE")
        val draft =
            c.po
                .create(c.po.body(listOf(c.po.expense(10_000))))
                .andExpect(status().isCreated)
                .read<String>("$.id")
        a.create(a.body(extra = """"purchaseOrderId":"$draft"""")).refused(409, "PAY_ORDER_NOT_OPEN")
        a.create(a.body(), by = a.reader).refused(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PAY-029-04 the database guards the advance`() {
        val a = desk()
        val c = a.c
        val id = a.created()
        // Inserted PENDIENTE_PAGO only; never PAGADO without a posted payment; no jump to LIQUIDADO; the amount frozen.
        // Each refusal names the clause it came from, so a statement refused for another reason fails the test.
        refusedWith(c.ownerError("UPDATE advance SET amount = amount + 1, version = version + 1 WHERE id = '$id'"), "only the status")
        refusedWith(
            c.ownerError("UPDATE advance SET status = 'LIQUIDADO', version = version + 1 WHERE id = '$id'"),
            "is not a transition",
        )
        refusedWith(
            c.ownerError(
                "UPDATE advance SET status = 'PAGADO', account_id = '${c.account(
                    ADVANCES_ACCOUNT,
                )}', version = version + 1 WHERE id = '$id'",
            ),
            "posted payment pays it",
        )
        // Its first payment puts it on the account the role ADVANCES names, an active posting account with no dimension required.
        refusedWith(
            c.ownerError(
                "UPDATE advance SET status = 'PAGADO', account_id = '${c.account(
                    Codes.SUPPLIERS,
                )}', version = version + 1 WHERE id = '$id'",
            ),
            "the role ADVANCES names",
        )
        // ... and never onto an account that requires a dimension, whatever the application answered first (E16).
        val account = c.account(ADVANCES_ACCOUNT)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '$account'")
        refusedWith(
            c.ownerError("UPDATE advance SET status = 'PAGADO', account_id = '$account', version = version + 1 WHERE id = '$id'"),
            "paid only onto",
        )
        c.owner("UPDATE account SET require_cost_center = false, version = version + 1 WHERE id = '$account'")
        refusedWith(c.ownerError("DELETE FROM advance WHERE id = '$id'"), "never deleted")
        assertEquals("PENDIENTE_PAGO", a.row(id)["status"])
    }

    // ---- UC-PAY-027, UC-PAY-028 ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-027-01 the list, its default order and its filters`() {
        val a = desk()
        val c = a.c
        val older = a.created(a.body(date = c.today().minusDays(2), amount = 100_000))
        val first = a.created(a.body(amount = 200_000, purpose = "Repuestos de bomba"))
        val second = a.created(a.body(amount = 300_000, kind = "IMPORTACION"))
        val paid = a.created(a.body(amount = 400_000))
        a.d.posted(a.payment(listOf(paid to 400_000L)))
        // Default: date, then number, newest first; a tie on the date by number.
        assertEquals(listOf(paid, second, first, older), a.reader.get(ADVANCES).read<List<String>>("$.items[*].id"))
        assertEquals(listOf(older, first, second, paid), a.reader.get(ADVANCES, "sort" to "amount").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(second), a.reader.get(ADVANCES, "kind" to "IMPORTACION").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(paid), a.reader.get(ADVANCES, "open" to "true").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(400_000), a.reader.get(ADVANCES, "status" to "PAGADO").read<List<Int>>("$.items[*].balance"))
        assertEquals(listOf(first), a.reader.get(ADVANCES, "q" to "bomba").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(older),
            a.reader.get(ADVANCES, "to" to c.today().minusDays(1).toString()).read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            4,
            a.reader
                .get(ADVANCES, "supplierId" to c.supplier.toString())
                .read<List<String>>("$.items")
                .size,
        )
        // Another company sees none of them.
        val other = desk()
        assertEquals(emptyList<String>(), other.reader.get(ADVANCES).read<List<String>>("$.items[*].id"))
        other.reader.get("$ADVANCES/$first").refused(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PAY-027-02 invalid parameters and permission`() {
        val a = desk()
        listOf("sort" to "purpose", "kind" to "X", "status" to "PAGADA", "open" to "yes", "from" to "2026-02-30", "supplierId" to "1")
            .forEach { (name, value) ->
                a.reader.get(ADVANCES, name to value).refused(
                    400,
                    if (name ==
                        "sort"
                    ) {
                        "SORT_FIELD_INVALID"
                    } else {
                        "QUERY_PARAM_INVALID"
                    },
                )
            }
        a.d.reader
            .get(ADVANCES)
            .refused(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PAY-028-01 an advance with its payments, balance and account`() {
        val a = desk()
        val c = a.c
        val id = a.created()
        val payment = a.d.posted(a.payment(listOf(id to 500_000L)))
        val seen = a.get(id)
        assertEquals("PAGADO", seen.read<String>("$.status"))
        assertEquals(500_000L, seen.read<Any>("$.balance").long())
        assertEquals(ADVANCES_ACCOUNT, seen.read<String>("$.account.code"))
        assertEquals(listOf(payment), seen.read<List<String>>("$.payments[*].id"))
        assertEquals(listOf("CONTABILIZADO"), seen.read<List<String>>("$.payments[*].status"))
        a.reader.get("$ADVANCES/${UUID.randomUUID()}").refused(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$ADVANCES/$id").refused(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-PAY-040 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-040-01 cancel an advance not yet paid, with its reason`() {
        val a = desk()
        val c = a.c
        val id = a.created()
        a.cancel(id, version = 2).refused(412, "VERSION_CONFLICT")
        val cancelled = a.cancel(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("CANCELADO", cancelled.read<String>("$.status"))
        assertEquals("El proveedor no entregará", cancelled.read<String>("$.cancelReason"))
        assertEquals(c.idOf(a.canceller).toString(), cancelled.read<String>("$.cancelledBy.id"))
        a.cancel(id).refused(409, "PAY_ADVANCE_STATUS_INVALID")
        // A cancelled advance is paid by no payment.
        a.d.prepare(a.payment(listOf(id to 500_000L))).refused(409, "PAY_ADVANCE_STATUS_INVALID")
        assertEquals(
            "advance.cancel",
            c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid ORDER BY occurred_at DESC LIMIT 1", id).single()["action"],
        )
    }

    @Test
    fun `TC-PAY-040-02 no cancel while a payment holds it or once paid, permission`() {
        val a = desk()
        val id = a.created()
        val pending = a.d.prepared(a.payment(listOf(id to 500_000L)))
        a.cancel(id).refused(409, "PAY_ADVANCE_IN_USE").also {
            assertEquals(
                a.d.reader
                    .get("$PAYMENTS/$pending")
                    .read<String>("$.number"),
                it.read<String>("$.params.document"),
            )
        }
        a.d.approved(pending)
        a.cancel(id).refused(409, "PAY_ADVANCE_STATUS_INVALID")
        a.reader.post("$ADVANCES/$id/cancel", """{"reason":"x"}""", ifMatch(1)).refused(403, "AUTH_FORBIDDEN")
        a.canceller.post("$ADVANCES/$id/cancel", """{"reason":""}""", ifMatch(1)).refused(400, "VALIDATION_FAILED")
    }

    // ---- UC-PAY-008..010 as revised -----------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-008-24 a payment's ANTICIPO line, beside an invoice's`() {
        val a = desk()
        val c = a.c
        val invoice = a.d.invoiceOf(300_000)
        val advance = a.created()
        val prepared =
            a.d
                .prepare(
                    a.payment(listOf(advance to 500_000L), invoices = listOf(invoice to 300_000L)),
                ).andExpect(status().isCreated)
        assertEquals(300_000L, prepared.read<Any>("$.total").long(), "the total is what it applies to payables")
        assertEquals(800_000L, prepared.read<Any>("$.bankAmount").long(), "the bank pays the advance too")
        assertEquals(listOf("APLICACION", "ANTICIPO"), prepared.read<List<String>>("$.lines[*].kind"))
        assertEquals(advance, prepared.read<String>("$.lines[1].advance.id"))
        assertNull(prepared.read<Any?>("$.lines[1].invoice"))
        assertEquals(300_000L, a.d.pendingOf(invoice))
        assertEquals("PENDIENTE_PAGO", a.get(advance).read<String>("$.status"))
        // A payment of advances alone.
        val alone = a.created(a.body(amount = 75_000))
        val only = a.d.prepare(a.payment(listOf(alone to 75_000L))).andExpect(status().isCreated)
        assertEquals(0L, only.read<Any>("$.total").long())
        assertEquals(75_000L, only.read<Any>("$.bankAmount").long())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-008-25 an ANTICIPO line's refusals`() {
        val a = desk()
        val c = a.c
        val advance = a.created()

        fun refused(body: String) =
            a.d
                .prepare(body)
                .refused(400, "VALIDATION_FAILED")
                .fieldErrors()
        assertEquals(listOf("lines[0].amount" to "OUT_OF_RANGE"), refused(a.payment(listOf(advance to 400_000L))), "the whole amount")
        assertEquals(listOf("lines[0].advanceId" to "REFERENCE_NOT_FOUND"), refused(a.payment(listOf(UUID.randomUUID().toString() to 1L))))
        assertEquals(
            listOf("lines[0].invoiceId" to "NOT_ALLOWED_VALUE", "lines[0].isrAmount" to "NOT_ALLOWED_VALUE"),
            refused(
                a
                    .payment(listOf(advance to 500_000L))
                    .replace(""""kind":"ANTICIPO",""", """"kind":"ANTICIPO","invoiceId":"${UUID.randomUUID()}","isrAmount":0,"""),
            ),
        )
        assertEquals(
            listOf("lines[0].kind" to "NOT_ALLOWED_VALUE"),
            refused(a.payment(listOf(advance to 500_000L)).replace("ANTICIPO", "FONDO")),
        )
        assertEquals(
            listOf("lines[1].advanceId" to "NOT_UNIQUE"),
            refused(a.payment(listOf(advance to 500_000L, advance to 500_000L))),
        )
        val other = c.supplier()
        val theirs = a.created(a.body(supplier = other))
        a.d.prepare(a.payment(listOf(theirs to 500_000L))).refused(422, "PAY_ADVANCE_NOT_ALLOWED").also {
            assertEquals("SUPPLIER", it.read<String>("$.params.reason"))
        }
        val held = a.d.prepared(a.payment(listOf(advance to 500_000L)))
        a.d.prepare(a.payment(listOf(advance to 500_000L))).refused(409, "PAY_ADVANCE_IN_USE")
        a.d.approved(held)
        a.d.prepare(a.payment(listOf(advance to 500_000L))).refused(409, "PAY_ADVANCE_STATUS_INVALID")
        // A rejected payment frees it.
        val again = a.created()
        val rejected = a.d.prepared(a.payment(listOf(again to 500_000L)))
        a.d.reject(rejected).andExpect(status().isOk)
        a.d.prepare(a.payment(listOf(again to 500_000L))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-009-21 the approval debits the advance's account with its branch and pays it`() {
        val a = desk()
        val c = a.c
        val invoice = a.d.invoiceOf(300_000)
        val advance = a.created(a.body(branch = c.b2))
        val balance = c.balance()
        val id = a.d.posted(a.payment(listOf(advance to 500_000L), invoices = listOf(invoice to 300_000L)))
        val entry = a.d.entryOf(id)
        assertEquals(800_000L, entry["total"])
        val lines = c.entryLines(entry["id"]).map { listOf(it["code"], it["debit"], it["credit"], it["branch_id"]) }
        assertEquals(listOf(Codes.SUPPLIERS, 300_000L, 0L), lines[0].take(3))
        assertEquals(listOf(ADVANCES_ACCOUNT, 500_000L, 0L, c.b2), lines[1])
        assertEquals(listOf(Codes.BANK, 0L, 800_000L, null), lines[2])
        val row = a.row(advance)
        assertEquals("PAGADO", row["status"])
        assertEquals(c.account(ADVANCES_ACCOUNT), row["account_id"])
        assertEquals(balance - 300_000, c.balance(), "only the invoice's part lowers the payables")
        assertTrue(c.drift().isEmpty())
        assertEquals(0L, a.d.balanceOf(invoice))
    }

    @Test
    fun `TC-PAY-009-22 no ADVANCES account, no approval`() {
        val a = desk(advancesRole = false)
        val advance = a.created()
        val id = a.d.prepared(a.payment(listOf(advance to 500_000L)))
        a.d.approve(id).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING").also {
            assertEquals("ADVANCES", it.read<String>("$.params.role"))
        }
        assertEquals("PENDIENTE_PAGO", a.row(advance)["status"])
    }

    @Test
    fun `TC-PAY-009-23 the advance's account must take its debit`() {
        val a = desk()
        val c = a.c
        val advance = a.created()
        val id = a.d.prepared(a.payment(listOf(advance to 500_000L)))
        val account = c.account(ADVANCES_ACCOUNT)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '$account'")
        a.d.approve(id).refused(422, "PAY_ADVANCE_NOT_ALLOWED").also {
            assertEquals("ACCOUNT", it.read<String>("$.params.reason"))
            assertEquals(ADVANCES_ACCOUNT, it.read<String>("$.params.account"))
        }
        assertEquals("PENDIENTE_PAGO", a.row(advance)["status"])
        c.owner("UPDATE account SET require_cost_center = false, version = version + 1 WHERE id = '$account'")
        a.d.approve(id).andExpect(status().isOk)
        assertEquals("PAGADO", a.row(advance)["status"])
    }

    @Test
    fun `TC-PAY-009-24 an advance's line before an invoice with ISR posts and voids in line order`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val invoice = c.recorded(c.body(listOf(c.expense(1_120_000)), supplier = supplier))
        val advance = a.created(a.body(supplier = supplier))
        val id =
            a.d.posted(
                a.payment(listOf(advance to 500_000L), invoices = listOf(invoice to 1_120_000L), supplier = supplier, advancesFirst = true),
            )
        val lines = c.entryLines(a.d.entryOf(id)["id"]).map { listOf(it["code"], it["debit"].long(), it["credit"].long()) }
        assertEquals(
            listOf(
                listOf(ADVANCES_ACCOUNT, 500_000L, 0L),
                listOf(Codes.SUPPLIERS, 1_120_000L, 0L),
                listOf(Codes.ISR_WITHHELD, 0L, 50_000L),
                listOf(Codes.BANK, 0L, 1_570_000L),
            ),
            lines,
        )
        val withholding = c.query("SELECT line_no, amount, status FROM isr_withholding WHERE source_id = ?::uuid", id).single()
        assertEquals(2, (withholding["line_no"] as Number).toInt(), "the invoice is the payment's line 2")
        assertEquals("PAGADO", a.row(advance)["status"])
        a.d.void(id).andExpect(status().isOk)
        assertEquals("PENDIENTE_PAGO", a.row(advance)["status"])
        assertEquals("ANULADA", c.query("SELECT status FROM isr_withholding WHERE source_id = ?::uuid", id).single()["status"])
        assertEquals(1_120_000L, a.d.balanceOf(invoice))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-010-16 a payment's void gives the advance back, its account kept`() {
        val a = desk()
        val c = a.c
        val advance = a.created()
        val first = a.d.posted(a.payment(listOf(advance to 500_000L)))
        a.d.void(first).andExpect(status().isOk)
        val back = a.get(advance)
        assertEquals("PENDIENTE_PAGO", back.read<String>("$.status"))
        assertEquals(0L, back.read<Any>("$.balance").long())
        assertEquals(ADVANCES_ACCOUNT, back.read<String>("$.account.code"), "the account it lives on stays")
        // The role moves; a new payment of the same advance debits the account the advance kept.
        c.role("ADVANCES", Codes.OTHER_VAT)
        val second = a.d.posted(a.payment(listOf(advance to 500_000L)))
        assertEquals(ADVANCES_ACCOUNT, c.entryLines(a.d.entryOf(second)["id"])[0]["code"])
        assertEquals("PAGADO", a.row(advance)["status"])
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-010-17 the database keeps a payment's advance lines and amounts`() {
        val a = desk()
        val c = a.c
        val advance = a.created()
        val id = a.d.prepared(a.payment(listOf(advance to 500_000L)))
        // The bank amount is frozen; an ANTICIPO line withholds nothing and names no invoice.
        assertNotNull(c.ownerError("UPDATE supplier_payment SET bank_amount = 1, version = version + 1 WHERE id = '$id'"))
        // Both name the payment itself and a real invoice, so the check, not a foreign key, refuses them.
        val invoice = a.d.invoiceOf(10_000)
        refusedWith(
            c.ownerError(
                "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, advance_id, amount, isr_suggested, isr_amount) " +
                    "VALUES ('${c.tenant}', '$id', 2, 'ANTICIPO', '$advance', 500000, 1, 1)",
            ),
            "supplier_payment_line_target_ck",
        )
        refusedWith(
            c.ownerError(
                "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, invoice_id, advance_id, amount) " +
                    "VALUES ('${c.tenant}', '$id', 2, 'ANTICIPO', '$invoice', '$advance', 500000)",
            ),
            "supplier_payment_line_target_ck",
        )
        assertEquals(500_000L, d(c, id))
    }

    @Test
    fun `TC-PAY-030-05 a payment of advances alone is no movement of the statement`() {
        val a = desk()
        val c = a.c
        val invoice = a.d.invoiceOf(300_000)
        val alone = a.d.posted(a.payment(listOf(a.created() to 500_000L)))
        val mixed = a.d.posted(a.payment(listOf(a.created(a.body(amount = 1_000)) to 1_000L), invoices = listOf(invoice to 100_000L)))
        val statement =
            a.d
                .person(INV_READ, PAY_READ)
                .get("/api/v1/suppliers/${c.supplier}/account-statement", "from" to c.today().toString(), "to" to c.today().toString())
                .andExpect(status().isOk)
        val ids = statement.read<List<String>>("$.movements[*].documentId")
        assertTrue(mixed in ids, "a payment applying an invoice is a credit of its applied total")
        assertTrue(alone !in ids, "a payment of advances alone applies nothing to the payables")
        assertEquals(listOf(100_000), statement.read<List<Int>>("$.movements[?(@.documentId == '$mixed')].credit"))
    }

    private fun d(
        c: PayCompany,
        payment: String,
    ): Long = c.query("SELECT bank_amount FROM supplier_payment WHERE id = ?::uuid", payment).single()["bank_amount"] as Long

    private companion object {
        const val ADVANCES = "/api/v1/advances"
        const val ADV_READ = "advance.read"
        const val ADV_CREATE = "advance.create"
        const val ADV_CANCEL = "advance.cancel"

        /** V41's 112040105 "Cuentas por Liquidar", the role ADVANCES's in the seed (a-52 a). */
        const val ADVANCES_ACCOUNT = "112040105"
    }

    private fun refusedWith(
        error: String?,
        expected: String,
    ) {
        assertTrue(error != null && expected in error, "refused by '$expected', got: $error")
    }
}
