package com.bbacore.purchasing.pay

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.time.Instant
import java.util.UUID

/** TC-PAY-003-41 (slice 12c stage 3, BR-PAY-021): the migration `pay_waiting_invoice` posts the invoices recorded before at their recording. */
class SupplierInvoicePostedBackfillTest : AbstractApiTest() {
    @Test
    fun `TC-PAY-003-41 the invoices recorded before are posted at their recording`() {
        val url = PostgresTestContainer.scratchDatabase("bba_pay_003_41_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val t1 = UUID.randomUUID()
        val t2 = UUID.randomUUID()
        val s1 = UUID.randomUUID()
        val s2 = UUID.randomUUID()
        val posted = UUID.randomUUID()
        val voided = UUID.randomUUID()
        val other = UUID.randomUUID()
        val recorders = mapOf(posted to UUID.randomUUID(), voided to UUID.randomUUID(), other to UUID.randomUUID())
        val times =
            mapOf(
                posted to Instant.parse("2026-11-02T15:00:00Z"),
                voided to Instant.parse("2026-11-03T16:30:00Z"),
                other to Instant.parse("2026-11-04T17:45:00Z"),
            )
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$t1', 'Uno'), ('$t2', 'Dos')")
            connection.supplier(t1, s1, "1000001")
            connection.supplier(t2, s2, "2000001")
            connection.invoice(t1, posted, 1, s1, recorders.getValue(posted), times.getValue(posted), voided = false)
            connection.invoice(t1, voided, 2, s1, recorders.getValue(voided), times.getValue(voided), voided = true)
            connection.invoice(t2, other, 1, s2, recorders.getValue(other), times.getValue(other), voided = false)
            connection.commit()
        }

        PostgresTestContainer.migrate(url, MIGRATION)

        val rows =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery("SELECT id, status, posted_at, posted_by, created_by FROM supplier_invoice ORDER BY id")
                        .use { rs ->
                            buildMap {
                                while (rs.next()) {
                                    put(
                                        rs.getObject(1, UUID::class.java),
                                        listOf(
                                            rs.getString(2),
                                            rs.getTimestamp(3).toInstant(),
                                            rs.getObject(4, UUID::class.java),
                                            rs.getObject(5, UUID::class.java),
                                        ),
                                    )
                                }
                            }
                        }
                }
            }
        assertEquals(3, rows.size)
        listOf(posted, voided, other).forEach { id ->
            val (status, postedAt, postedBy, createdBy) = rows.getValue(id)
            assertEquals(if (id == voided) "ANULADA" else "CONTABILIZADA", status, "the status is kept")
            assertEquals(times.getValue(id), postedAt, "posted at its recording")
            assertEquals(recorders.getValue(id), postedBy, "posted by its recorder")
            assertEquals(createdBy, postedBy)
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.supplier(
        tenant: UUID,
        id: UUID,
        nit: String,
    ) = run(
        "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
            "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type) VALUES ('$id', '$tenant', " +
            "'PRV-2026-000001', 'ACTIVO', '${UUID.randomUUID()}', 'Proveedor $nit', '$nit', 'UTILIDADES', 'GENERAL_12', " +
            "'NO_APLICA', 'GASTO', 'GTQ', 'CHEQUE', 'MONETARIA')",
    )

    @Suppress("LongParameterList")
    private fun Connection.invoice(
        tenant: UUID,
        id: UUID,
        n: Int,
        supplier: UUID,
        recorder: UUID,
        at: Instant,
        voided: Boolean,
    ) = run(
        "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, stock_date, " +
            "branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, created_by, created_at, " +
            "dte_type, dte_type_inferred, supplier_nit, supplier_name, status, void_reason, voided_at, voided_by) VALUES ('$id', " +
            "'$tenant', 'CMP-2026-${"%06d".format(n)}', '$supplier', 'A', '$n', '2026-11-02', '2026-12-02', '2026-11-02', " +
            "'${UUID.randomUUID()}', true, 1200, 112000, 100000, 12000, 1, '${UUID.randomUUID()}', '$recorder', '$at', 'FACT', " +
            "false, '1000001', 'Proveedor', " +
            if (voided) "'ANULADA', 'x', now(), '${UUID.randomUUID()}')" else "'CONTABILIZADA', NULL, NULL, NULL)",
    )

    private companion object {
        /** The last migration before `pay_waiting_invoice`. */
        const val BEFORE = "20261207210300"

        /** `pay_waiting_invoice` itself: the test stops there, so a later migration cannot change what it checks. */
        const val MIGRATION = "20261207210400"
    }
}
