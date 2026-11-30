package com.bbacore.integrations.dte

import com.bbacore.integrations.api.DteAlertWindow
import com.bbacore.integrations.api.DteBatchAlerts
import com.bbacore.integrations.api.ReceivedDteAlerts
import com.bbacore.integrations.sal.read
import com.bbacore.platform.api.tenant.TenantTransaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.ZoneId
import java.util.UUID

/**
 * `integrations.api.ReceivedDteAlerts` (slice 11a-2, UseCase-INT.md, "The alerts of every batch"; for UC-REP-004 and UC-REP-006): each
 * batch's count of rows with an alert equals the batch page's `counts.alert` (UC-INT-003), for both kinds of alert and for each kind
 * of candidate row; the batches without one are left out, the newest import comes first, and another company's never appear. Only
 * the batches imported in the last 90 days are read (user, 2026-11-30).
 */
class DteAlertsApiTest : DteTestBase() {
    @Autowired private lateinit var alerts: ReceivedDteAlerts

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun DteCompany.window(): DteAlertWindow = tenantTransaction.execute(tenant) { alerts.byBatch() }

    private fun DteCompany.alerts(): List<DteBatchAlerts> = window().batches

    private fun DteCompany.alertCount(batch: String): Int = batch(batch).andExpect(status().isOk).read("$.counts.alert")

    @Test
    fun `each batch's alerts equal the batch page's count, for every kind of row that can carry one`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(1)

        // A: a row recorded, then found annulled in SAT (REGISTRADA with a live invoice: ANULADA_SAT_REGISTRADA); a row imported
        // annulled while a live invoice records it (PENDIENTE: the same alert); a plain pending row (none); a discarded row (none).
        val live = c.invoice(s, "Z1", "1", date = date)
        val a =
            c.imported(
                c.file(
                    listOf(
                        c.row(nit, series = "Z1", number = "2", date = date),
                        c.row(nit, series = "Z1", number = "1", date = date, sat = "ANULADO"),
                        c.row(nit, date = date),
                        c.row(nit, date = date),
                    ),
                ),
            )
        c.link(c.rowId(a, 1), c.invoice(s, "Z1", "2", date = date))
        c.discard(a, c.rowId(a, 4)).andExpect(status().isOk)
        c.import(c.file(listOf(c.row(nit, series = "Z1", number = "2", date = date, sat = "ANULADO")))).andExpect(status().isCreated)

        // B: no alert at all (a pending row, and a row recorded with its live invoice).
        val b = c.imported(c.file(listOf(c.row(nit, date = date), c.row(nit, series = "Q1", number = "1", date = date))))
        c.link(c.rowId(b, 2), c.invoice(s, "Q1", "1", date = date))

        // C: a duplicate whose live invoice says otherwise than the file (PENDIENTE: DUPLICADA_DIFIERE).
        c.invoice(s, "D3", "3", date = date, dteType = "FCAM")
        val cBatch = c.imported(c.file(listOf(c.row(nit, series = "D3", number = "3", date = date), c.row(nit, date = date))))

        // D: rows recorded whose invoice was voided since (REGISTRADA, analysed again): one recorded again by hand as another DTE type
        // (DUPLICADA_DIFIERE), one left alone (no alert).
        val d =
            c.imported(
                c.file(listOf(c.row(nit, series = "W1", number = "1", date = date), c.row(nit, series = "W2", number = "1", date = date))),
            )
        val w1 = c.invoice(s, "W1", "1", date = date)
        val w2 = c.invoice(s, "W2", "1", date = date)
        c.link(c.rowId(d, 1), w1)
        c.link(c.rowId(d, 2), w2)
        c.voidInvoice(w1)
        c.voidInvoice(w2)
        c.invoice(s, "W1", "1", date = date, dteType = "FCAM")

        // Another company's alerts never appear.
        val other = company()
        val os = other.supplier()
        other.invoice(os, "D3", "3", date = date, dteType = "FCAM")
        other.imported(other.file(listOf(other.row(other.nitOf(os), series = "D3", number = "3", date = date))))

        val pages = listOf(a, b, cBatch, d).associateWith { c.alertCount(it) }
        assertEquals(mapOf(a to 2, b to 0, cBatch to 1, d to 1), pages, "the batch pages' counts")
        val answer = c.alerts()
        assertEquals(listOf(d, cBatch, a).map(UUID::fromString), answer.map { it.batchId }, "newest import first, none without an alert")
        answer.forEach { assertEquals(pages.getValue(it.batchId.toString()), it.alerts, "batch ${it.batchId}") }
        val batchA = c.batch(a).read<Map<String, Any?>>("$")
        answer.single { it.batchId == UUID.fromString(a) }.also {
            assertEquals(batchA["dateFrom"], it.dateFrom.toString())
            assertEquals(batchA["dateTo"], it.dateTo.toString())
        }
        assertEquals(listOf(1), other.alerts().map { it.alerts })

        // The alert clears with its cause: the row of D discarded.
        c.discard(d, c.rowId(d, 1)).andExpect(status().isOk)
        assertEquals(listOf(cBatch, a).map(UUID::fromString), c.alerts().map { it.batchId })
        assertEquals(0, c.alertCount(d))
    }

    /**
     * The window (user, 2026-11-30): a batch imported 91 days ago is not read, one imported 89 days ago is, and one imported 90 days
     * ago is the window's first day. Each batch holds a duplicate that differs from its live invoice (DUPLICADA_DIFIERE). The
     * invoices are recorded now; each batch is imported at its moved clock by a person signed in then.
     */
    @Test
    fun `only the batches imported in the last 90 days are counted`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val today = c.today()
        val ages = listOf(91L, 90L, 89L)
        ages.forEach { days -> c.invoice(s, "V$days", "1", date = today.minusDays(days + 1), dteType = "FCAM") }
        val batches =
            ages.associateWith { days ->
                val day = today.minusDays(days)
                clock.setTo(day.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())
                val importer = signedIn(c.tenant, READ, CREATE, *ASSUMED)
                c
                    .import(c.file(listOf(c.row(nit, series = "V$days", number = "1", date = day.minusDays(1)))), by = importer)
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            }
        clock.reset()

        ages.forEach { assertEquals(1, c.alertCount(batches.getValue(it)), "the batch page of $it days ago shows its alert") }
        val window = c.window()
        assertEquals(today.minusDays(90), window.since)
        assertEquals(
            listOf(89L, 90L).map { UUID.fromString(batches.getValue(it)) },
            window.batches.map { it.batchId },
            "the batches of 89 and 90 days ago, newest first; not the one of 91",
        )
        assertEquals(listOf(1, 1), window.batches.map { it.alerts })
    }
}
