package com.bbacore.integrations.sal

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-SAL-010: voiding a receipt (increment 7b-2). */
class ReceiptVoidApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-010-02 void reverses everything (UC-SAL-001)`() {
        val c = company()
        val d = desk(c)
        val first = d.sale(1_100_000)
        val second = d.sale(550_000)
        val id = d.recorded(d.body(listOf(first to 1_100_000L, second to 300_000L), form = "TRANSFERENCIA", bank = c.bank))
        val before = c.balance()
        val entry = c.entries(id).single()
        val answer = d.void(id, version = 1).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("ANULADO", answer.read<String>("$.status"))
        assertEquals("Se aplicó al cliente equivocado", answer.read<String>("$.voidReason"))
        assertEquals(c.idOf(d.finance).toString(), answer.read<String>("$.voidedBy.id"))
        assertNotNull(answer.read<String>("$.voidedAt"))
        assertEquals("VOIDED", answer.read<String>("$.entry.status"))
        val reversal = answer.read<String>("$.reversal.number")
        assertTrue(reversal.startsWith("RV-"))
        assertEquals(listOf(1_100_000L, 550_000L), answer.read<List<Number>>("$.applications[*].sale.balance").map { it.toLong() })
        // The reversal on the entry's date, its lines the entry's with the sides swapped.
        val reversed = c.query("SELECT id, entry_date FROM journal_entry WHERE number = ?", reversal).single()
        assertEquals(entry["entry_date"].toString(), reversed["entry_date"].toString())
        assertEquals(
            c.entryLines(entry["id"]).map { listOf(it["code"], it["credit"], it["debit"], it["branch_id"]) },
            c.entryLines(reversed["id"]).map { listOf(it["code"], it["debit"], it["credit"], it["branch_id"]) },
        )
        val open = c.accountant.get(SALES, "customerId" to c.credit.toString(), "open" to "true").read<List<String>>("$.items[*].id")
        assertTrue(open.containsAll(listOf(first, second)))
        assertEquals(before + 1_400_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(true, c.query("SELECT has_movements FROM bank_account WHERE id = ?", c.bank).single()["has_movements"])
    }

    @Test
    fun `TC-SAL-010-03 closed period, already voided, two at once`() {
        val c = company()
        val d = desk(c)
        val yesterday = c.today().minusDays(1)
        val sale = d.sale(300_000, date = yesterday)
        val closed = d.recorded(d.body(listOf(sale to 10_000L), date = yesterday))
        val voided = d.recorded(d.body(listOf(sale to 20_000L)))
        val raced = d.recorded(d.body(listOf(sale to 30_000L)))
        d.void(voided).andExpect(status().isOk)
        val second = signedIn(c.tenant, RECEIPT_READ, RECEIPT_VOID)
        val before = c.balance()
        val results = d.concurrently({ d.void(raced, version = 1) }, { d.void(raced, version = 1, by = second) })
        assertEquals(1, results.count { it.httpStatus() == 200 })
        results.single { it.httpStatus() != 200 }.let {
            assertTrue(it.httpStatus() == 409 || it.httpStatus() == 412, it.body())
            if (it.httpStatus() == 409) assertEquals("SAL_RECEIPT_STATUS_INVALID", it.read<String>("$.code"))
        }
        assertEquals(
            1,
            c.query("SELECT count(*) AS n FROM journal_entry WHERE reversal_of = ?", c.entries(raced).single()["id"]).single()["n"].long(),
        )
        assertEquals(before + 30_000, c.balance())
        d.void(voided, version = 2).expectError(409, "SAL_RECEIPT_STATUS_INVALID").also {
            assertEquals("ANULADO", it.read<String>("$.params.status"))
        }
        // Its period closed: refused, no number taken.
        c.closePeriod(yesterday.year, yesterday.monthValue)
        val numbered = c.counter("RV", yesterday.year)
        d.void(closed).expectError(409, "JRN_PERIOD_CLOSED").also {
            assertEquals(yesterday.year, it.read<Number>("$.params.year").toInt())
            assertEquals(yesterday.monthValue, it.read<Number>("$.params.month").toInt())
        }
        assertEquals(numbered, c.counter("RV", yesterday.year))
        assertEquals("CONTABILIZADO", d.receipt(closed).read<String>("$.status"))
    }

    @Test
    fun `TC-SAL-010-04 body and versions`() {
        val c = company()
        val d = desk(c)
        val id = d.recorded(d.body(listOf(d.sale(10_000) to 1_000L)))
        val path = "$RECEIPTS/$id/void"
        listOf(
            "{}" to ("reason" to "REQUIRED"),
            """{"reason":"   "}""" to ("reason" to "REQUIRED"),
            """{"reason":"${"r".repeat(501)}"}""" to ("reason" to "TOO_LONG"),
            """{"reason":"Error","foo":1}""" to ("foo" to "UNKNOWN_FIELD"),
        ).forEach { (body, error) ->
            d.finance
                .post(
                    path,
                    body,
                    ifMatch(1),
                ).expectError(400, "VALIDATION_FAILED")
                .also { assertEquals(setOf(error), it.fieldErrors()) }
        }
        d.finance.post(path, """{"reason":"Error"}""", ifMatch(0)).expectError(412, "VERSION_CONFLICT").also {
            assertEquals(1, it.read<Number>("$.params.current").toInt())
        }
        d.finance.post(path, """{"reason":"Error"}""").expectError(428, "VERSION_REQUIRED")
        assertEquals("CONTABILIZADO", d.receipt(id).read<String>("$.status"))
        assertEquals(1L, d.version(id))
    }

    @Test
    fun `TC-SAL-010-05 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val da = desk(a)
        val id = da.recorded(da.body(listOf(da.sale(10_000) to 1_000L)))
        da.void(id, version = 1, by = desk(b).finance).expectError(404, "RESOURCE_NOT_FOUND")
        listOf(da.treasurer, da.contador).forEach {
            da.void(id, version = 1, by = it).expectError(403, "AUTH_FORBIDDEN").also { answer ->
                assertEquals(RECEIPT_VOID, answer.read<String>("$.params.permission"))
            }
        }
        assertEquals("CONTABILIZADO", da.receipt(id).read<String>("$.status"))
    }

    @Test
    fun `TC-SAL-010-06 a sale collected again since, a customer stopped since (A2, A3)`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(100_000)
        val r1 = d.recorded(d.body(listOf(sale to 60_000L)))
        d.recorded(d.body(listOf(sale to 40_000L)))
        d.void(r1).andExpect(status().isOk)
        assertEquals(60_000L, d.saleBalance(sale))

        val customer = c.customer()
        val only = d.sale(80_000, customer = customer)
        val r3 = d.recorded(d.body(listOf(only to 80_000L), customer = customer))
        val manager = signedIn(c.tenant, "customer.read", "customer.block")

        fun version() = manager.get("/api/v1/customers/$customer").read<Number>("$.version")
        manager
            .post("/api/v1/customers/$customer/stop", """{"status":"INACTIVO","reason":"Cierre"}""", ifMatch(version()))
            .andExpect(status().isOk)
        d.void(r3).andExpect(status().isOk)
        assertEquals("INACTIVO", c.query("SELECT status FROM customer WHERE id = ?", customer).single()["status"])
        assertEquals(80_000L, c.balance(customer))
        manager.post("/api/v1/customers/$customer/reactivate", null, ifMatch(version())).andExpect(status().isOk)
        d.record(d.body(listOf(only to 80_000L), customer = customer)).andExpect(status().isCreated)
        assertEquals(0L, c.balance(customer))
    }

    @Test
    fun `TC-SAL-010-07 audit event`() {
        val c = company()
        val d = desk(c)
        val id = d.recorded(d.body(listOf(d.sale(10_000) to 1_000L)))
        val number = d.receipt(id).read<String>("$.number")
        val entry = c.entries(id).single()
        val entryNumber = entry["number"] as String
        val answer = d.void(id, reason = "Cheque devuelto").andExpect(status().isOk)
        val event = auditEvents(c.tenant, "receipt.void").single()
        assertEquals("INFO", event.severity)
        assertEquals("receipt", event.entityType)
        assertEquals(number, JsonPath.read<String>(event.after, "$.number"))
        assertEquals("Cheque devuelto", JsonPath.read<String>(event.after, "$.reason"))
        assertEquals(answer.read<String>("$.reversal.number"), JsonPath.read<String>(event.after, "$.reversal"))
        assertEquals("ANULADO", JsonPath.read<String>(event.after, "$.status"))
        assertEquals("CONTABILIZADO", JsonPath.read<String>(event.before, "$.status"))
        assertEquals(entryNumber, JsonPath.read<String>(event.before, "$.entry"))
        assertEquals(1, auditEvents(c.tenant, "journal_entry.void").count { it.entityId == entry["id"] })
        assertTrue(auditEvents(c.tenant, "journal_entry.post").any { it.after!!.contains(answer.read<String>("$.reversal.number")) })
    }

    @Test
    fun `TC-SAL-010-08 the journal does not void it alone (UC-JRN-004)`() {
        val c = company()
        val d = desk(c)
        val id = d.recorded(d.body(listOf(d.sale(10_000) to 1_000L)))
        val entry = c.entries(id).single()
        val journal = signedIn(c.tenant, "journal.read", "journal.void")
        val version = journal.get("/api/v1/journal-entries/${entry["id"]}").read<Number>("$.version")
        journal
            .post("/api/v1/journal-entries/${entry["id"]}/void", """{"reason":"Prueba"}""", ifMatch(version))
            .expectError(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .also {
                assertEquals("RECEIPT", it.read<String>("$.params.documentType"))
                assertEquals(id, it.read<String>("$.params.documentId"))
            }
        assertEquals("POSTED", c.entries(id).single()["status"])
        assertEquals("CONTABILIZADO", d.receipt(id).read<String>("$.status"))
    }

    // ---- BR-APR-007: whoever recorded the receipt cannot void it --------------------------------------------------------

    @Test
    fun `TC-SAL-010-09 the recorder cannot void it, another person can`() {
        val c = company()
        val d = desk(c)
        val sale = d.sale(500_000)
        // One person who records and voids (as ADMIN does).
        val both = signedIn(c.tenant, RECEIPT_READ, RECEIPT_CREATE, RECEIPT_VOID, SALE_READ, "customer.read", CASH_OPERATE)
        val id = d.record(d.body(listOf(sale to 200_000L)), by = both).andExpect(status().isCreated).read<String>("$.id")
        val balance = c.balance()
        d
            .void(id, by = both)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("RECEIPT"))
        assertEquals("CONTABILIZADO", d.receipt(id).read<String>("$.status"))
        assertEquals(1L, d.version(id))
        assertEquals("POSTED", c.entries(id).single()["status"])
        assertEquals(300_000L, d.saleBalance(sale))
        assertEquals(balance, c.balance())
        assertEquals(null, c.counter("RV"), "no RV number taken")
        assertTrue(auditEvents(c.tenant, "receipt.void").isEmpty())

        d.void(id).andExpect(status().isOk).also { assertEquals("ANULADO", it.read<String>("$.status")) }
        assertEquals(500_000L, d.saleBalance(sale))
    }
}
