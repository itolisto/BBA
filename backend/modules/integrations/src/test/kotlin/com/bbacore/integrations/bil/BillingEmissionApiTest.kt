package com.bbacore.integrations.bil

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-BIL-010 (slice 21b, BR-BIL-010..012): a reviewed pre-invoice emitted as a credit sale invoice of its contract, each on its own
 * transaction, and its void or the certifier's rejection giving the period back. The simulated certifier is in this module, which is
 * why these tests run here and not in `sales`.
 */
class BillingEmissionApiTest : SaleTestBase() {
    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun emissionDesk(c: SalesCompany = company()) = EmissionDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun sale(
        d: EmissionDesk,
        id: String,
    ) = d.c.query("SELECT * FROM sale WHERE id = ?::uuid", id).single()

    @Test
    fun `TC-BIL-010-02 the sale it makes`() {
        val d = emissionDesk()
        val f = d.Fleet(days = 5)
        val bill = d.reviewed(f)
        val total = d.bill(bill).read<Int>("$.total").toLong()
        val answer =
            d
                .emit(bill)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.results[0].id").value(bill))
                .andExpect(jsonPath("$.results[0].status").value("EMITIDA"))
        val saleId = answer.read<String>("$.results[0].sale.id")
        val number = answer.read<String>("$.results[0].sale.number")
        assertTrue(number.startsWith("VTA-2026-"), number)
        val row = sale(d, saleId)
        assertEquals("CREDITO", row["condition"])
        assertEquals(LocalDate.of(2026, 11, 15), row["sale_date"].toString().let(LocalDate::parse))
        assertEquals(f.contract.id, row["contract_id"])
        assertEquals(total, row["total"])
        assertEquals(total, d.c.balance(f.customers.first()))
        val lines = d.c.query("SELECT * FROM sale_line WHERE sale_id = ?::uuid ORDER BY line_no", saleId)
        assertEquals(1, lines.size)
        assertEquals(f.post.id, lines[0]["contract_line_id"])
        assertEquals(120_000L, lines[0]["quantity"])
        assertEquals(10_257L, lines[0]["unit_price"])
        assertEquals(10_257L, lines[0]["list_price"])
        // The contract's project is the sale's.
        assertEquals(
            d.project,
            d.c
                .query(
                    "SELECT l.project_id FROM journal_entry_line l JOIN sale s ON s.entry_id = l.entry_id " +
                        "WHERE s.id = ?::uuid AND l.project_id IS NOT NULL LIMIT 1",
                    saleId,
                ).first()["project_id"],
        )
        // The pre-invoice names its sale, and the sale's page names the contract and the line.
        val billRow = d.c.query("SELECT status, sale_id FROM billing_bill WHERE id = ?::uuid", bill).single()
        assertEquals("EMITIDA", billRow["status"])
        assertEquals(UUID.fromString(saleId), billRow["sale_id"])
        d.c
            .sale(saleId)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.contract.reference").value("CT-1"))
            .andExpect(jsonPath("$.lines[0].contractLine.number").value(1))
        assertEquals(emptyList<Map<String, Any?>>(), d.c.drift())
        assertEquals(1, auditEvents(d.c.tenant, "billing_bill.emit").size)
        assertEquals(1, auditEvents(d.c.tenant, "sale.issue").size)
    }

    @Test
    fun `TC-BIL-010-03 each on its own`() {
        val c = company()
        val d = emissionDesk(c)
        val fine = c.customer()
        val rateChanged = c.customer()
        val stopped = c.customer()
        val credit = c.customer(limit = 100)
        val emitted = c.customer()
        val f = d.Fleet(listOf(fine, rateChanged, stopped, credit, emitted))
        val ids = f.generate()
        ids.forEach { d.review(it) }
        d.emit(ids[4]).andExpect(status().isOk).andExpect(jsonPath("$.results[0].status").value("EMITIDA"))
        val emittedSale = d.bill(ids[4]).read<String>("$.sale.id")
        d.rate(f.posts[1].id, LocalDate.of(2026, 11, 10), 11_000)
        c.owner(
            "UPDATE customer SET status = 'BLOQUEADO', stop_reason = 'Prueba', stopped_at = now(), stopped_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE id = '$stopped'",
        )
        val answer = d.emit(*ids.toTypedArray()).andExpect(status().isOk)
        assertEquals(
            listOf("EMITIDA", null, null, null, null),
            (0..4).map { answer.read<Any?>("$.results[$it].status")?.toString() ?: null },
        )
        answer.andExpect(jsonPath("$.results[0].sale.number").isNotEmpty)
        answer.andExpect(jsonPath("$.results[1].error.code").value("BIL_RATE_CHANGED"))
        answer.andExpect(jsonPath("$.results[2].error.code").value("BIL_CONTRACT_NOT_BILLABLE"))
        answer.andExpect(jsonPath("$.results[2].error.params.reason").value("CUSTOMER_NOT_ACTIVE"))
        answer.andExpect(jsonPath("$.results[3].error.code").value("SAL_CREDIT_LIMIT_EXCEEDED"))
        answer.andExpect(jsonPath("$.results[4].error.code").value("BIL_STATUS_INVALID"))
        answer.andExpect(jsonPath("$.results[4].error.params.sale").value(emittedSale))
        assertEquals(2L, d.c.query("SELECT count(*) AS n FROM sale WHERE contract_id IS NOT NULL").single()["n"])
        assertEquals(
            listOf("EMITIDA", "REVISADA", "REVISADA", "REVISADA", "EMITIDA"),
            ids.map { d.c.query("SELECT status FROM billing_bill WHERE id = ?::uuid", it).single()["status"] },
        )
    }

    @Test
    fun `TC-BIL-010-04 sent twice`() {
        val d = emissionDesk()
        val bill = d.reviewed(d.Fleet())
        val version = d.version(bill)
        val body = """{"bills":[{"id":"$bill","version":$version}]}"""
        val first = d.emitBody(body).andExpect(status().isOk)
        val saleId = first.read<String>("$.results[0].sale.id")
        d
            .emitBody(body)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.results[0].error.code").value("BIL_STATUS_INVALID"))
            .andExpect(jsonPath("$.results[0].error.params.sale").value(saleId))
        assertEquals(1L, d.c.query("SELECT count(*) AS n FROM sale WHERE contract_id IS NOT NULL").single()["n"])
    }

    @Test
    fun `TC-BIL-010-05 a void frees the period`() {
        val d = emissionDesk()
        // Eight days of 24 h are 192 h of a contracted 180 h: the 12 h above bill only as the extra service.
        val f = d.Fleet(days = 8)
        val extra = d.extra(f.post, "2026-11-04", 12_000)
        val bill = d.reviewed(f)
        // The extra service shares its post's contract line: the sale carries both lines.
        assertEquals(listOf("PUESTO", "ADICIONAL"), d.bill(bill).read<List<String>>("$.lines[*].kind"))
        val saleId = d.emit(bill).andExpect(status().isOk).read<String>("$.results[0].sale.id")
        assertEquals(2L, d.c.query("SELECT count(*) AS n FROM sale_line WHERE sale_id = ?::uuid", saleId).single()["n"])
        runWorkerFor(d.c)
        assertEquals("CERTIFICADO", d.c.felStatus(saleId))
        d.c.void(saleId).andExpect(status().isOk)
        assertEquals("ANULADA", d.c.query("SELECT status FROM billing_bill WHERE id = ?::uuid", bill).single()["status"])
        assertEquals("PENDIENTE", d.c.query("SELECT status FROM billing_extra_service WHERE id = ?::uuid", extra).single()["status"])
        assertEquals(1, auditEvents(d.c.tenant, "billing_bill.annul").size)
        // The period is free: it is generated again, and its new pre-invoice bills the extra service.
        val again = f.billId()
        assertEquals(
            UUID.fromString(again),
            d.c.query("SELECT bill_id FROM billing_extra_service WHERE id = ?::uuid", extra).single()["bill_id"],
        )
    }

    @Test
    fun `TC-SAL-004-36 a collected pre-invoice's sale is voided, its money owed and its period billed again`() {
        val d = emissionDesk()
        val f = d.Fleet(days = 5)
        val bill = d.reviewed(f)
        val saleId = d.emit(bill).andExpect(status().isOk).read<String>("$.results[0].sale.id")
        runWorkerFor(d.c)
        val total = d.c.query("SELECT total FROM sale WHERE id = ?::uuid", saleId).single()["total"] as Long
        val receipts = desk(d.c)
        receipts.recorded(receipts.body(listOf(saleId to total), customer = f.customers.single()))

        d.c.void(saleId).andExpect(status().isOk)

        assertEquals("ANULADA", d.c.query("SELECT status FROM billing_bill WHERE id = ?::uuid", bill).single()["status"])
        assertEquals(
            total,
            d.c
                .query("SELECT amount FROM customer_refund_movement WHERE sale_id = ?::uuid AND kind = 'TRASLADO'", saleId)
                .single()["amount"],
        )
        assertEquals(0L, d.c.balance(f.customers.single()))
        assertEquals(emptyList<Map<String, Any?>>(), d.c.drift())
        // The period is free and is billed again, to the same customer.
        val again = f.billId()
        assertEquals("BORRADOR", d.bill(again).read<String>("$.status"))
    }

    @Test
    fun `TC-BIL-010-10 the worker's rejection annuls the pre-invoice with no person`() {
        val d = emissionDesk()
        val bill = d.reviewed(d.Fleet())
        mode(SimulatedMode.UNREACHABLE)
        val saleId = d.emit(bill).andExpect(status().isOk).read<String>("$.results[0].sale.id")
        assertEquals("PENDIENTE", d.c.felStatus(saleId))
        assertEquals("EMITIDA", d.c.query("SELECT status FROM billing_bill WHERE id = ?::uuid", bill).single()["status"])
        mode(SimulatedMode.REJECT)
        runWorkerFor(d.c)
        assertEquals("ANULADA", d.c.query("SELECT status FROM sale WHERE id = ?::uuid", saleId).single()["status"])
        assertEquals("ANULADA", d.c.query("SELECT status FROM billing_bill WHERE id = ?::uuid", bill).single()["status"])
        assertEquals(emptyList<Map<String, Any?>>(), d.c.drift())
    }

    @Test
    fun `TC-BIL-010-11 an institutional discount rate does not touch a contract sale`() {
        val d = emissionDesk()
        d.c.rates(institucional = 500)
        val f = d.Fleet()
        val bill = d.reviewed(f)
        val total = d.bill(bill).read<Int>("$.total").toLong()
        val saleId =
            d
                .emit(bill)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.results[0].status").value("EMITIDA"))
                .read<String>("$.results[0].sale.id")
        assertEquals(total, sale(d, saleId)["total"])
        assertEquals(0L, sale(d, saleId)["discount"])
    }

    @Test
    fun `TC-BIL-010-06 a rejection by the certifier`() {
        val d = emissionDesk()
        val bill = d.reviewed(d.Fleet())
        mode(SimulatedMode.REJECT)
        val answer = d.emit(bill).andExpect(status().isOk)
        val saleId = answer.read<String>("$.results[0].sale.id")
        assertEquals("ANULADA", d.c.query("SELECT status FROM sale WHERE id = ?::uuid", saleId).single()["status"])
        assertEquals("ANULADA", d.c.query("SELECT status FROM billing_bill WHERE id = ?::uuid", bill).single()["status"])
        answer.andExpect(jsonPath("$.results[0].status").value("ANULADA"))
        assertEquals(emptyList<Map<String, Any?>>(), d.c.drift())
    }

    @Test
    fun `TC-BIL-010-07 permissions, body, tenancy`() {
        val d = emissionDesk()
        val bill = d.reviewed(d.Fleet())
        val reviewer = d.reviewer
        d.emit(bill, by = reviewer).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        val noSale = signedIn(d.c.tenant, "billing.read", "billing.emit")
        d
            .emit(bill, by = noSale)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("sale.create"))
        val many = (1..101).joinToString(",") { """{"id":"${UUID.randomUUID()}","version":1}""" }
        d.emitBody("""{"bills":[$many]}""").andExpect(status().isBadRequest)
        val other = emissionDesk()
        val foreign = other.reviewed(other.Fleet())
        d
            .emitBody("""{"bills":[{"id":"$foreign","version":1}]}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.results[0].error.code").value("RESOURCE_NOT_FOUND"))
        assertEquals(0L, d.c.query("SELECT count(*) AS n FROM sale WHERE contract_id IS NOT NULL").single()["n"])
    }
}
