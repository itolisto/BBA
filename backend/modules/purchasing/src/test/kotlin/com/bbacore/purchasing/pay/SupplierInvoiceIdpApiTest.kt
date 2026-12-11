package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-PAY-003 as revised by slice 17-rest stage 5 (BR-TAX-030, provisional on a-66; BR-TAX-024): the IDP of a fuel purchase, outside
 * the lines and the IVA base, debited to the account the role FUEL_IDP names; and the database's checks of it
 * (`V20261210130100__pay_invoice_idp`).
 */
class SupplierInvoiceIdpApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private val fuel = "612010129"

    /** The account the tests name for `FUEL_IDP` (the demo's 612010161 is not in the V41 chart the tests load). */
    private val idpAccount = "612010128"

    @Test
    fun `TC-PAY-003-51 an invoice with IDP posts it to the role FUEL_IDP, outside the IVA base`() {
        val c = company()
        c.role("FUEL_IDP", idpAccount)
        // A DTE of Q450.00: Q403.00 of fuel with IVA, Q47.00 of IDP.
        val id =
            c.recorded(c.body(listOf(c.expense(40_300, account = fuel, description = "Diésel")), extra = """"idp":4700"""))
        val invoice = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals(45_000, invoice.read<Number>("$.total").toLong())
        assertEquals(4_700, invoice.read<Number>("$.idp").toLong())
        // The IVA on the lines alone: 40 300 / 1.12 = 35 982.14, rounded once per line.
        assertEquals(35_982, invoice.read<Number>("$.base").toLong())
        assertEquals(4_318, invoice.read<Number>("$.vat").toLong())
        assertEquals(45_000, invoice.read<Number>("$.balance").toLong())
        assertEquals(45_000, c.balance())
        val lines = c.entryLines(c.entryOf(id)["id"])
        assertEquals(
            listOf(
                listOf(1, fuel, 35_982L, 0L),
                listOf(2, idpAccount, 4_700L, 0L),
                listOf(3, Codes.VAT_CREDIT, 4_318L, 0L),
                listOf(4, Codes.SUPPLIERS, 0L, 45_000L),
            ),
            lines.map {
                listOf(
                    (it["line_no"] as Number).toInt(),
                    it["code"],
                    (it["debit"] as Number).toLong(),
                    (it["credit"] as Number).toLong(),
                )
            },
        )
        // The IDP's line carries the invoice's branch, as every line of the entry.
        assertEquals(lines[0]["branch_id"], lines[1]["branch_id"])

        // Without IVA credit the IDP stays apart all the same; a body with no idp records 0.
        val plain = c.recorded(c.body(listOf(c.expense(10_000, account = fuel)), vatCredit = false, extra = """"idp":1000"""))
        c.reader.get("$INVOICES/$plain").andExpect(status().isOk).also {
            assertEquals(11_000, it.read<Number>("$.total").toLong())
            assertEquals(10_000, it.read<Number>("$.base").toLong())
            assertEquals(0, it.read<Number>("$.vat").toLong())
        }
        val none = c.recorded(c.body(extra = """"idp":null"""))
        assertEquals(
            0,
            c.reader
                .get("$INVOICES/$none")
                .read<Number>("$.idp")
                .toLong(),
        )

        // The role's account checked at the posting only: once it names another account, both invoices are still voided.
        c.role("FUEL_IDP", Codes.OTHER_EXPENSE)
        c.voided(id)
        c.voided(plain)
        assertEquals(112_000, c.balance())
    }

    @Test
    fun `TC-PAY-003-52 the IDP's refusals`() {
        val c = company()
        // E11: the role FUEL_IDP names no account.
        assertEquals(
            "FUEL_IDP",
            c
                .record(c.body(listOf(c.expense(40_300, account = fuel)), extra = """"idp":4700"""))
                .refused(422, "PAY_SYSTEM_ACCOUNT_MISSING")
                .read<String>("$.params.role"),
        )
        // No IDP, no role needed.
        c.record(c.body(listOf(c.expense(40_300, account = fuel)), extra = """"idp":0""")).andExpect(status().isCreated)
        // E2: a negative IDP, a decimal, a text.
        listOf("-1" to "OUT_OF_RANGE", "47.5" to "INVALID_FORMAT", "\"4700\"" to "INVALID_FORMAT").forEach { (value, code) ->
            val refused = c.record(c.body(extra = """"idp":$value""")).andExpect(status().isBadRequest)
            assertTrue("idp" to code in refused.fieldErrors(), "$value: ${refused.fieldErrors()}")
        }
        // E3: the role's own account is never an expense line's (BR-PAY-009).
        c.role("FUEL_IDP", idpAccount)
        val refused = c.record(c.body(listOf(c.expense(1_000, account = idpAccount)))).andExpect(status().isBadRequest)
        assertTrue("lines[0].accountId" to "REFERENCE_NOT_ALLOWED" in refused.fieldErrors(), "${refused.fieldErrors()}")
    }

    @Test
    fun `TC-PAY-003-53 the database keeps the IDP out of the lines and on the role's account`() {
        val c = company()
        c.role("FUEL_IDP", idpAccount)
        val id = c.recorded(c.body(listOf(c.expense(40_300, account = fuel)), extra = """"idp":4700"""))
        val t = c.tenant
        // A reversal: an entry no invoice names, for the copies below (the one entry an invoice may name is its own).
        val unclaimed = c.entryOf(c.recorded(c.body(listOf(c.expense(5_600)))).also { c.voided(it) })["reversed_by"] as UUID

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        // The IDP is frozen with the invoice (supplier_invoice_guard), and the total is the lines, the IVA and the IDP.
        refused(
            // The void, the one change a posted invoice takes, with its IDP changed too.
            "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = created_by, idp = 0, " +
                "version = version + 1 WHERE id = '$id'",
            expect = "changes only its own columns",
        )

        // A copy of the invoice whose IDP does not add up: the totals' check; one whose lines carry the IDP: the lines' check.
        fun copy(
            idp: String,
            total: String,
            base: String,
        ): Array<String> {
            val other = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, " +
                    "stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, idp, line_count, entry_id, " +
                    "created_by, dte_type, supplier_nit, supplier_name, posted_at, posted_by) " +
                    "SELECT '$other', tenant_id, 'CMP-' || extract(year FROM invoice_date) || '-9${(10_000..99_999).random()}', " +
                    "supplier_id, dte_series, 'F${other.toString().take(8)}', invoice_date, due_date, stock_date, branch_id, vat_credit, " +
                    "vat_rate_bp, $total, $base, vat_total, $idp, line_count, '$unclaimed', created_by, dte_type, supplier_nit, " +
                    "supplier_name, posted_at, created_by FROM supplier_invoice WHERE id = '$id'",
                "INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, description, account_id, quantity, unit_price, " +
                    "base, vat) SELECT tenant_id, '$other', line_no, kind, description, account_id, quantity, unit_price, base, vat " +
                    "FROM supplier_invoice_line WHERE invoice_id = '$id'",
            )
        }
        refused(*copy(idp = "idp + 1", total = "total", base = "base_total"), expect = "supplier_invoice_totals_ck")
        refused(*copy(idp = "idp + 100", total = "total", base = "base_total - 100"), expect = "its lines' sums")

        // The posting's proof: with the role naming another account, the posted invoice's IDP is no longer on it.
        refused(
            "UPDATE system_account SET account_id = '${c.account(Codes.OTHER_EXPENSE)}', version = version + 1 " +
                "WHERE tenant_id = '$t' AND role = 'FUEL_IDP'",
            "SELECT supplier_invoice_posting_agrees('$t', '$id')",
            expect = "BR-TAX-030",
        )
        // With the role naming no account.
        refused(
            "UPDATE system_account SET account_id = NULL, version = version + 1 WHERE tenant_id = '$t' AND role = 'FUEL_IDP'",
            "SELECT supplier_invoice_posting_agrees('$t', '$id')",
            expect = "BR-TAX-030",
        )
        // As it stands, it agrees.
        assertEquals(null, c.ownerError("SELECT supplier_invoice_posting_agrees('$t', '$id')"))
    }

    /** UC-PAY-012 (slice 12c) with the IDP: a waiting invoice keeps its IDP and posts it once authorised (BR-TAX-030). */
    @Test
    fun `TC-PAY-012-12 a waiting invoice with IDP posts it when authorised`() {
        val c = company()
        c.role("FUEL_IDP", idpAccount)
        val order = c.approvedOrder(listOf(c.po.inventory(c.p1, 12_000, 1000), c.po.expense(15_000)))
        // Six units at Q11.00 against the order's Q10.00: it waits, its IDP stored and nothing posted.
        val id =
            c
                .record(c.body(listOf(c.inventory(c.p1, 6000, 1100, orderLine = 1)), order = order, extra = """"idp":500"""))
                .andExpect(status().isCreated)
                .also { assertEquals("PENDIENTE_AUTORIZACION", it.read<String>("$.status")) }
                .read<String>("$.id")
        assertEquals(7_100L, (c.query("SELECT total FROM supplier_invoice WHERE id = ?::uuid", id).single()["total"] as Number).toLong())
        assertEquals(0L, c.balance())
        val approver = signedIn(c.tenant, INV_READ, "supplier_invoice.approve")
        val posted = approver.post("$INVOICES/$id/authorize", null, ifMatch(1)).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", posted.read<String>("$.status"))
        assertEquals(500, posted.read<Number>("$.idp").toLong())
        assertEquals(7_100, posted.read<Number>("$.total").toLong())
        val base = posted.read<Number>("$.base").toLong()
        val vat = posted.read<Number>("$.vat").toLong()
        assertEquals(6_600L, base + vat, "the lines' amount, without the IDP")
        val lines = c.entryLines(c.entryOf(id)["id"])
        assertEquals(
            listOf(listOf(1L, base, 0L), listOf(2L, 500L, 0L), listOf(3L, vat, 0L), listOf(4L, 0L, 7_100L)),
            lines.map { listOf((it["line_no"] as Number).toLong(), (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        assertEquals(listOf(idpAccount, Codes.VAT_CREDIT, Codes.SUPPLIERS), lines.drop(1).map { it["code"] })
        assertEquals(7_100L, c.balance())
        assertTrue(c.drift().isEmpty())
    }
}
