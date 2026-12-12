package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-003 as revised by slice 16b (BR-PAY-009, BR-PAY-010, BR-PUR-016, BR-PUR-022; c-47 b, c-102 a, a-49 a, a-41 a): a supplier
 * from abroad's import document in US dollars, converted at the stored rate of its date and posted to the import cost account; and
 * the void of that rate while a posted invoice converted at it (BR-INT-014, UC-INT-018).
 */
class SupplierInvoiceForeignApiTest : AbstractApiTest() {
    private val http = HttpClient.newHttpClient()

    private val pdfType = "application/pdf"
    private val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    /** The import cost account the tests name for the role `ADVANCES` (the demo's 112040105 is not in the chart the tests load). */
    private val importAccount = Codes.OTHER_VAT

    private fun PayCompany.rate(
        value: String,
        date: LocalDate = today(),
    ) = owner(
        "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source) " +
            "VALUES ('${UUID.randomUUID()}', '$tenant', 'USD', '$date', $value, 'BANGUAT')",
    )

    /** A confirmed support (a pdf) of [supplier] by the accountant: a NOFEL document cites one (BR-PAY-041). */
    private fun PayCompany.support(supplier: UUID): String {
        val declared = """{"file":{"contentType":"$pdfType","size":${pdf.size}}}"""
        val asked = accountant.post("/api/v1/suppliers/$supplier/invoice-supports/uploads", declared).andExpect(status().isCreated)
        val sent =
            http
                .send(
                    HttpRequest
                        .newBuilder(URI.create(asked.read("$.file.url")))
                        .header("Content-Type", pdfType)
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(pdf))
                        .build(),
                    HttpResponse.BodyHandlers.discarding(),
                ).statusCode()
        assertEquals(200, sent)
        return accountant
            .put("/api/v1/invoice-supports/${asked.read<String>("$.uploadId")}/confirm", "")
            .andExpect(status().isOk)
            .read("$.id")
    }

    private fun PayCompany.merchandise(
        usdCents: Long,
        quantity: Long = 1000,
        product: UUID = p1,
    ) = """{"kind":"IMPORTACION","rubro":"MERCADERIA","productId":"$product","description":"Mercadería","quantity":$quantity,""" +
        """"unitPrice":$usdCents}"""

    private fun PayCompany.cost(
        rubro: String,
        usdCents: Long,
    ) = """{"kind":"IMPORTACION","rubro":"$rubro","description":"Costo","quantity":1000,"unitPrice":$usdCents}"""

    private fun PayCompany.foreign(
        lines: List<String>,
        supplier: UUID,
        support: String? = support(supplier),
        date: LocalDate = today(),
        extra: String = "",
        currency: String? = "USD",
        dteType: String = "NOFEL",
    ): String =
        body(
            lines = lines,
            supplier = supplier,
            date = date,
            vatCredit = false,
            dteType = dteType,
            extra =
                listOfNotNull(
                    currency?.let { """"currency":"$it"""" },
                    support?.let { """"supportFileId":"$it"""" },
                    extra.ifEmpty { null },
                ).joinToString(","),
        )

    private fun PayCompany.exporter(): UUID {
        role("SUPPLIERS_FOREIGN", Codes.OTHER_PAYABLES)
        role("ADVANCES", importAccount)
        return supplier(origin = "EXTERIOR")
    }

    @Test
    fun `TC-PAY-003-80 a supplier from abroad's import document posts in quetzales at the stored rate`() {
        val c = company()
        val exporter = c.exporter()
        c.rate("7.65")
        // $100.00 of goods and $25.75 of freight at 7.65: Q765.00 and Q196.9875, rounded once per line to Q196.99.
        val id = c.recorded(c.foreign(listOf(c.merchandise(10_000), c.cost("FLETE_INTERNACIONAL", 2_575)), exporter))
        val invoice = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals("USD", invoice.read<String>("$.currency"))
        assertEquals("7.650000", invoice.read<String>("$.rate"))
        assertEquals(c.today().toString(), invoice.read<String>("$.rateDate"))
        assertEquals(96_199, invoice.read<Number>("$.total").toLong())
        assertEquals(0, invoice.read<Number>("$.vat").toLong())
        assertEquals(listOf(76_500, 19_699), invoice.read<List<Number>>("$.lines[*].amount").map { it.toInt() })
        assertEquals(listOf(10_000, 2_575), invoice.read<List<Number>>("$.lines[*].amountForeign").map { it.toInt() })
        assertEquals(listOf("MERCADERIA", "FLETE_INTERNACIONAL"), invoice.read<List<String>>("$.lines[*].rubro"))
        assertEquals(listOf("USD", "USD"), invoice.read<List<String>>("$.lines[*].currency"))
        // The entry: both lines debited to the import cost account, the supplier from abroad's payables credited; no stock moved.
        val lines = c.entryLines(c.entryOf(id)["id"])
        assertEquals(
            listOf(listOf(importAccount, 76_500L, 0L), listOf(importAccount, 19_699L, 0L), listOf(Codes.OTHER_PAYABLES, 0L, 96_199L)),
            lines.map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        assertEquals(0, c.movements(id).size)
        assertEquals(96_199, c.balance(exporter))
        assertTrue(c.drift().isEmpty())
        // The supplier's NIT column holds its tax id abroad.
        assertTrue((invoice.read<String>("$.supplierNit")).startsWith("EXT"))
        // A voided invoice reverses the entry and the balance.
        c.voided(id)
        assertEquals(0, c.balance(exporter))
        // The rate's own date is the stored one: a Saturday's invoice takes Friday's rate (BR-INT-003, within 7 days).
        val earlier = c.today().minusDays(3)
        c.rate("7.70", earlier.minusDays(2))
        val fallback = c.recorded(c.foreign(listOf(c.cost("SEGURO", 1_000)), exporter, date = earlier))
        c.reader.get("$INVOICES/$fallback").also {
            assertEquals("7.700000", it.read<String>("$.rate"))
            assertEquals(earlier.minusDays(2).toString(), it.read<String>("$.rateDate"))
            assertEquals(7_700, it.read<Number>("$.total").toLong())
        }
    }

    @Test
    fun `TC-PAY-003-81 the refusals of a foreign document`() {
        val c = company()
        val exporter = c.exporter()
        val cost = listOf(c.cost("SEGURO", 1_000))

        // E27: no rate of the date or the 7 days before it.
        c.record(c.foreign(cost, exporter)).refused(422, "PAY_RATE_MISSING")
        c.rate("7.5", c.today().minusDays(30))
        c.record(c.foreign(cost, exporter)).refused(422, "PAY_RATE_MISSING")
        c.rate("7.5")
        // E21 as lifted: only an import document of a supplier from abroad; any other line is still refused.
        c.record(c.foreign(listOf(c.expense(1_000)), exporter, currency = "USD")).refused(422, "PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE")
        c.record(c.foreign(cost, exporter, currency = null)).refused(422, "PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE")
        c.record(c.foreign(cost, exporter, currency = "GTQ")).refused(422, "PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE")
        // c-102 a: US dollars only for a supplier from abroad; a DTE type FEL is not a foreign document's.
        val localUsd =
            c
                .record(c.body(listOf(c.cost("SEGURO", 1_000)), extra = """"currency":"USD""""))
                .andExpect(status().is4xxClientError)
                .fieldErrors()
        assertTrue("currency" to "NOT_ALLOWED_VALUE" in localUsd, "$localUsd")
        assertTrue(
            "dteType" to "NOT_ALLOWED_VALUE" in
                c
                    .record(c.foreign(cost, exporter, dteType = "FACT", support = null))
                    .andExpect(status().isBadRequest)
                    .fieldErrors(),
        )
        // An import line belongs to a US dollar document of a supplier from abroad: a local supplier's costs come with 16c.
        assertTrue(
            "lines" to "NOT_ALLOWED_VALUE" in
                c.record(c.body(listOf(c.cost("SEGURO", 1_000)))).fieldErrors400(),
        )
        // BR-PUR-016: the rubro is required and one of the list; the merchandise names its product, a cost none.
        val noRubro = """{"kind":"IMPORTACION","description":"x","quantity":1000,"unitPrice":100}"""
        assertTrue("lines[0].rubro" to "REQUIRED" in c.record(c.foreign(listOf(noRubro), exporter)).fieldErrors400())
        val badRubro = """{"kind":"IMPORTACION","rubro":"IVA","description":"x","quantity":1000,"unitPrice":100}"""
        assertTrue("lines[0].rubro" to "NOT_ALLOWED_VALUE" in c.record(c.foreign(listOf(badRubro), exporter)).fieldErrors400())
        val goodsNoProduct = """{"kind":"IMPORTACION","rubro":"MERCADERIA","description":"x","quantity":1000,"unitPrice":100}"""
        assertTrue("lines[0].productId" to "REQUIRED" in c.record(c.foreign(listOf(goodsNoProduct), exporter)).fieldErrors400())
        val costWithProduct =
            """{"kind":"IMPORTACION","rubro":"DAI","productId":"${c.p1}","description":"x","quantity":1000,"unitPrice":100}"""
        assertTrue(
            "lines[0].productId" to "NOT_ALLOWED_VALUE" in c.record(c.foreign(listOf(costWithProduct), exporter)).fieldErrors400(),
        )
        // The rubro belongs to an import line alone.
        val expenseWithRubro = """{"kind":"GASTO","rubro":"DAI","description":"x","accountId":"${c.account(
            Codes.EXPENSE,
        )}","quantity":1000,"unitPrice":100}"""
        assertTrue("lines[0].rubro" to "NOT_ALLOWED_VALUE" in c.record(c.body(listOf(expenseWithRubro))).fieldErrors400())
        // E11: the import cost role names no account.
        c.role("ADVANCES", null)
        c.record(c.foreign(cost, exporter)).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING")
        c.role("ADVANCES", importAccount)
        // An import line applies no advance (BR-PUR-016; the liquidation is slice 16c's).
        c
            .record(c.foreign(cost, exporter, extra = """"advanceId":"${UUID.randomUUID()}""""))
            .refused(422, "PAY_ADVANCE_NOT_ALLOWED")
    }

    private fun ResultActions.fieldErrors400() = andExpect(status().isBadRequest).fieldErrors()

    @Test
    fun `TC-PAY-003-82 the rate is voided only while no posted invoice converted at it`() {
        val c = company()
        val exporter = c.exporter()
        c.rate("7.5")
        val id = c.recorded(c.foreign(listOf(c.cost("SEGURO", 1_000)), exporter))
        val rate = c.query("SELECT id, version FROM exchange_rate WHERE tenant_id = ?::uuid", c.tenant.toString()).single()
        val voider = signedIn(c.tenant, "exchange_rate.create")
        val path = "/api/v1/exchange-rates/${rate["id"]}/void"
        val headers = mapOf("If-Match" to "\"${rate["version"]}\"")
        // BR-INT-014: the invoice converted at it, so it is not voided.
        voider.post(path, """{"reason":"Cifra mal digitada"}""", headers).expectError(409, "INT_RATE_IN_USE")
        // The database says the same to any writer.
        val refused =
            c.ownerError(
                "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = gen_random_uuid(), " +
                    "void_reason = 'x y z', version = 2 WHERE id = '${rate["id"]}'",
            )
        assertTrue(refused?.contains("a posted supplier invoice converted at it") == true, "$refused")
        // Once the invoice is voided the rate is free to correct, and the invoice keeps the rate it cited.
        c.voided(id)
        voider.post(path, """{"reason":"Cifra mal digitada"}""", headers).andExpect(status().isOk)
        assertEquals("7.500000", c.reader.get("$INVOICES/$id").read<String>("$.rate"))
        c.record(c.foreign(listOf(c.cost("SEGURO", 1_000)), exporter)).refused(422, "PAY_RATE_MISSING")
    }

    @Test
    fun `TC-PAY-003-83 the database keeps a foreign invoice`() {
        val c = company()
        val exporter = c.exporter()
        c.rate("7.5")
        val id = c.recorded(c.foreign(listOf(c.merchandise(10_000), c.cost("DAI", 500)), exporter))
        val t = c.tenant

        val lineUnguarded = "ALTER TABLE supplier_invoice_line DISABLE TRIGGER supplier_invoice_line_guard_tg"

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val message =
                c.ownerError(
                    *
                        (
                            if (sql.first().startsWith(
                                    "UPDATE supplier_invoice_line",
                                )
                            ) {
                                arrayOf(lineUnguarded)
                            } else {
                                emptyArray<String>()
                            }
                        ) + sql,
                )
            assertTrue(message?.contains(expect) == true, "'$expect' in: $message")
        }
        // The line's amount follows the one rule: a USD line's amount x its rate, rounded once (a-49 a).
        assertEquals(
            listOf(75_000L, 3_750L),
            c.query("SELECT amount FROM supplier_invoice_line WHERE invoice_id = ?::uuid ORDER BY line_no", id).map {
                (it["amount"] as Number).toLong()
            },
        )
        // A USD invoice has its rate, the rate row and its date; a GTQ one has none (the guard's triggers off for the check's sake).
        val unguarded = "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg"
        refused("supplier_invoice_foreign_ck", unguarded, "UPDATE supplier_invoice SET rate = NULL WHERE id = '$id'")
        refused("supplier_invoice_foreign_ck", unguarded, "UPDATE supplier_invoice SET vat_credit = true WHERE id = '$id'")
        // A US dollar invoice is posted or voided: it never waits for an authorisation, so a rate it cites is never left unheld.
        refused("supplier_invoice_foreign_ck", unguarded, "UPDATE supplier_invoice SET status = 'PENDIENTE_AUTORIZACION' WHERE id = '$id'")
        // The line's kind, rubro, currency and product agree with each other.
        refused("supplier_invoice_line_import_ck", "UPDATE supplier_invoice_line SET rubro = NULL WHERE invoice_id = '$id' AND line_no = 2")
        refused(
            "supplier_invoice_line_import_ck",
            "UPDATE supplier_invoice_line SET kind = 'GASTO', rubro = NULL, account_id = '${c.account(Codes.EXPENSE)}' " +
                "WHERE invoice_id = '$id' AND line_no = 2",
        )
        refused(
            "supplier_invoice_line_product_ck",
            "UPDATE supplier_invoice_line SET product_id = NULL WHERE invoice_id = '$id' AND line_no = 1",
        )
        refused(
            "supplier_invoice_line_product_ck",
            "UPDATE supplier_invoice_line SET product_id = '${c.p1}' WHERE invoice_id = '$id' AND line_no = 2",
        )
        refused("supplier_invoice_line_rubro_ck", "UPDATE supplier_invoice_line SET rubro = 'IVA' WHERE invoice_id = '$id' AND line_no = 2")
        refused(
            "supplier_invoice_line_account_ck",
            "UPDATE supplier_invoice_line SET account_id = '${c.account(Codes.EXPENSE)}' WHERE invoice_id = '$id' AND line_no = 2",
        )
        // A USD line without its rate has no quetzal amount.
        refused("not-null constraint", "UPDATE supplier_invoice_line SET rate = NULL WHERE invoice_id = '$id' AND line_no = 2")
        // Each line is in the invoice's currency at its rate (supplier_invoice_lines_agree), whoever writes.
        refused(
            "each line is in the invoice's currency",
            unguarded,
            "UPDATE supplier_invoice SET currency = 'GTQ', rate = NULL, rate_id = NULL, rate_date = NULL WHERE id = '$id'",
            "SELECT supplier_invoice_lines_agree('$t', '$id')",
        )
        // The rate's void is refused by the database while a posted invoice cites it (exchange_rate_foreign_invoice_tg).
        refused(
            "converted at it",
            "UPDATE exchange_rate SET status = 'VOIDED', voided_at = now(), voided_by = gen_random_uuid(), void_reason = 'x y z', " +
                "version = 2 WHERE tenant_id = '$t'",
        )
        // The posting's proof: the import lines are debited whole to the role ADVANCES's account.
        refused(
            "BR-PUR-016",
            "UPDATE system_account SET account_id = '${c.account(Codes.OTHER_EXPENSE)}', version = version + 1 " +
                "WHERE tenant_id = '$t' AND role = 'ADVANCES'",
            "SELECT supplier_invoice_posting_agrees('$t', '$id')",
        )
        assertNull(c.ownerError("SELECT supplier_invoice_posting_agrees('$t', '$id')"))
        assertNull(c.ownerError("SELECT supplier_invoice_lines_agree('$t', '$id')"))
    }
}
