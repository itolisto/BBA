package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.Connection
import java.util.UUID

/**
 * Slice 11a-1's change to UC-PAY-001..003 (UseCase-PAY.md, "What slice 11a-1 adds"): the invoice's DTE type and the supplier's NIT
 * and name as copied at recording, and the migration `pay_invoice_dte_type_supplier` that types the invoices recorded before. The test
 * cases are UC-REP-001's (UseCase-REP.md), which causes them; the purchases book's own halves of TC-REP-001-09 and TC-REP-001-11 are
 * built with the book (stage 2 of the slice), in `reporting`.
 */
class SupplierInvoiceDteTypeApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun ResultActions.created(): ResultActions = andExpect(status().isCreated)

    @Test
    fun `TC-REP-001-07 the DTE type is required`() {
        val c = company()
        val without = c.body().replace(""""dteType":"FACT",""", "")
        c.record(without).andExpect(status().isBadRequest).also {
            assertEquals("VALIDATION_FAILED", it.read<String>("$.code"))
            assertEquals(listOf("dteType" to "REQUIRED"), it.fieldErrors())
        }
        c.record(c.body(dteType = "NCRE")).andExpect(status().isBadRequest).also {
            assertEquals(listOf("dteType" to "NOT_ALLOWED_VALUE"), it.fieldErrors())
            assertEquals(listOf("FACT", "FCAM", "FPEQ", "NOFEL", "NDEB"), it.read<List<String>>("$.fieldErrors[0].params.allowed"))
        }
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty(), "nothing saved for the refusals")
        assertEquals(null, c.counter("CMP"))

        val created = c.record(c.body(dteType = "FCAM")).created()
        val id = created.read<String>("$.id")
        assertEquals("FCAM", created.read<String>("$.dteType"))
        assertFalse(created.read<Boolean>("$.dteTypeInferred"))
        val read = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals("FCAM", read.read<String>("$.dteType"))
        assertFalse(read.read<Boolean>("$.dteTypeInferred"))
        val listed = c.reader.get(INVOICES).andExpect(status().isOk)
        assertEquals(listOf("FCAM"), listed.read<List<String>>("$.items[*].dteType"))
        assertEquals(listOf(false), listed.read<List<Boolean>>("$.items[*].dteTypeInferred"))
        val event = auditEvents(c.tenant, "supplier_invoice.record").single { it.entityId == UUID.fromString(id) }
        assertTrue(event.after!!.contains(""""dteType": "FCAM""""), event.after)
        assertEquals(
            listOf("FCAM" to false),
            c.query("SELECT dte_type, dte_type_inferred FROM supplier_invoice").map {
                it["dte_type"] to it["dte_type_inferred"]
            },
        )
    }

    @Test
    fun `TC-REP-001-08 an FPEQ claims no IVA credit, recorded by hand`() {
        val c = company() // the company's supplier is GENERAL_12
        c.record(c.body(dteType = "FPEQ", vatCredit = true)).refused(422, "PAY_VAT_CREDIT_NOT_ALLOWED").also {
            assertEquals("FPEQ", it.read<String>("$.params.dteType"))
        }
        assertTrue(c.query("SELECT id FROM supplier_invoice").isEmpty(), "nothing saved for the refusal")
        val created = c.record(c.body(dteType = "FPEQ", vatCredit = false)).created()
        assertEquals("FPEQ", created.read<String>("$.dteType"))
        assertEquals(0L, created.read<Number>("$.vat").toLong())
        assertFalse(created.read<Boolean>("$.vatCredit"))
        // A PEQUENO supplier still answers with its regime first (E6 unchanged).
        val small = c.supplier(vatRegime = "PEQUENO")
        c.record(c.body(supplier = small, dteType = "FPEQ", vatCredit = true)).refused(422, "PAY_VAT_CREDIT_NOT_ALLOWED").also {
            assertEquals("PEQUENO", it.read<String>("$.params.vatRegime"))
        }

        // The invoice's check, as the owner role: an FPEQ that claims credit is refused whoever writes it.
        val credited = c.recorded(c.body(dteType = "FACT"))
        val reversal = c.entryOf(c.recorded(c.body()).also { c.voided(it) })["reversed_by"]
        val error =
            c.ownerError(
                "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, " +
                    "stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, created_by, " +
                    "dte_type, supplier_nit, supplier_name, posted_at, posted_by) " +
                    "SELECT '${UUID.randomUUID()}', tenant_id, 'CMP-${c.today().year}-999998', supplier_id, 'Q9', 'Q9', invoice_date, " +
                    "due_date, stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, '$reversal', " +
                    "created_by, 'FPEQ', supplier_nit, supplier_name, posted_at, created_by FROM supplier_invoice WHERE id = '$credited'",
            )
        assertNotNull(error)
        assertTrue(error!!.contains("supplier_invoice_fpeq_vat_ck"), error)
    }

    @Test
    fun `TC-REP-001-09 the supplier's NIT and name are copied at recording`() {
        val c = company()
        val supplier = c.supplier(debit = Codes.EXPENSE, bankVerified = true)
        val suppliers = signedIn(c.tenant, "supplier.read")
        val before = suppliers.get("/api/v1/suppliers/$supplier").andExpect(status().isOk)
        val nit = before.read<String>("$.nit")
        val name = before.read<String>("$.legalName")
        val id = c.recorded(c.body(supplier = supplier))
        val recorded = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals(nit, recorded.read<String>("$.supplierNit"))
        assertEquals(name, recorded.read<String>("$.supplierName"))

        // UC-SUP-004, then its validation and approval, each by another person.
        val editor = signedIn(c.tenant, "supplier.read", "supplier.update")
        val reviewer = signedIn(c.tenant, "supplier.read", "supplier.review")
        val approver = signedIn(c.tenant, "supplier.read", "supplier.approve")
        val newNit = "${nit}7"
        val changed =
            editor
                .patch(
                    "/api/v1/suppliers/$supplier",
                    """{"legalName":"Otra Razón, S.A.","nit":"$newNit","fiscalVerified":true}""",
                    "\"${before.read<Number>("$.version")}\"",
                ).andExpect(status().isOk)
        val validated =
            reviewer.post("/api/v1/suppliers/$supplier/validate", "", ifMatch(changed.read<Number>("$.version"))).andExpect(status().isOk)
        approver.post("/api/v1/suppliers/$supplier/approve", "", ifMatch(validated.read<Number>("$.version"))).andExpect(status().isOk)
        val now = suppliers.get("/api/v1/suppliers/$supplier").andExpect(status().isOk)
        assertEquals(newNit, now.read<String>("$.nit"))
        assertEquals("Otra Razón, S.A.", now.read<String>("$.legalName"))

        val after = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals(nit, after.read<String>("$.supplierNit"), "the invoice keeps the NIT it was recorded with")
        assertEquals(name, after.read<String>("$.supplierName"))
        assertEquals(newNit, after.read<String>("$.supplier.nit"), "the supplier reference shows the supplier now")

        // The status guard freezes the four columns, each changed inside an otherwise valid void, as the owner role.
        val voider = c.idOf(c.finance)
        listOf(
            "supplier_nit = '1234567'",
            "supplier_name = 'Otro'",
            "dte_type = 'FCAM'",
            "dte_type_inferred = true",
        ).forEach { change ->
            val message =
                c.ownerError(
                    "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$voider', " +
                        "updated_at = now(), updated_by = '$voider', version = version + 1, $change WHERE id = '$id'",
                )
            assertNotNull(message, change)
            assertTrue(message!!.contains("changes only its own columns"), "$change: $message")
        }
    }

    @Test
    fun `TC-REP-001-10 the migration types the invoices recorded before`() {
        val url = PostgresTestContainer.scratchDatabase("bba_rep_001_10_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        PostgresTestContainer.migrate(url, BEFORE)
        val t1 = UUID.randomUUID()
        val t2 = UUID.randomUUID()
        val general = UUID.randomUUID()
        val small = UUID.randomUUID()
        val nowSmall = UUID.randomUUID() // GENERAL_12 when it billed with credit, PEQUENO now
        val other = UUID.randomUUID() // the second company's
        val fcam = UUID.randomUUID()
        val fpeq = UUID.randomUUID()
        val creditNowSmall = UUID.randomUUID()
        val plainSmall = UUID.randomUUID()
        val plainGeneral = UUID.randomUUID()
        val discarded = UUID.randomUUID() // voided, its row discarded and still linking it (UC-INT-006 A1)
        val secondCompany = UUID.randomUUID()
        PostgresTestContainer.superuserConnection(url).use { connection ->
            connection.autoCommit = false
            connection.run("SET LOCAL session_replication_role = replica")
            connection.run("INSERT INTO tenant (id, name) VALUES ('$t1', 'Uno'), ('$t2', 'Dos')")
            connection.supplier(t1, general, 1, "1000001", "General, S.A.", "GENERAL_12")
            connection.supplier(t1, small, 2, "1000002", "Pequeño Uno", "PEQUENO")
            connection.supplier(t1, nowSmall, 3, "1000003", "Ahora Pequeño", "PEQUENO")
            connection.supplier(t2, other, 1, "2000001", "Otra Empresa, S.A.", "GENERAL_12")
            connection.invoice(t1, fcam, 1, general, credit = true)
            connection.invoice(t1, fpeq, 2, small, credit = false)
            connection.invoice(t1, creditNowSmall, 3, nowSmall, credit = true)
            connection.invoice(t1, plainSmall, 4, small, credit = false)
            connection.invoice(t1, plainGeneral, 5, general, credit = false)
            connection.invoice(t1, discarded, 6, general, credit = true, voided = true)
            connection.invoice(t2, secondCompany, 1, other, credit = true)
            connection.row(t1, fcam, 1, "1000001", "FCAM", "REGISTRADA")
            connection.row(t1, fpeq, 2, "1000002", "FPEQ", "REGISTRADA")
            connection.row(t1, discarded, 3, "1000001", "FCAM", "DESCARTADA")
            connection.commit()
        }

        PostgresTestContainer.migrate(url, MIGRATION)

        val typed =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT id, dte_type, dte_type_inferred, supplier_nit, supplier_name FROM supplier_invoice ORDER BY id",
                        ).use { rows ->
                            buildMap {
                                while (rows.next()) {
                                    put(
                                        rows.getObject(1, UUID::class.java),
                                        listOf(rows.getString(2), rows.getBoolean(3), rows.getString(4), rows.getString(5)),
                                    )
                                }
                            }
                        }
                }
            }
        assertEquals(listOf("FCAM", false, "1000001", "General, S.A."), typed[fcam], "the type of the row that records it")
        assertEquals(listOf("FPEQ", false, "1000002", "Pequeño Uno"), typed[fpeq])
        assertEquals(listOf("FACT", true, "1000003", "Ahora Pequeño"), typed[creditNowSmall], "it claimed credit: FACT")
        assertEquals(listOf("FPEQ", true, "1000002", "Pequeño Uno"), typed[plainSmall], "no credit, a PEQUENO supplier")
        assertEquals(listOf("FACT", true, "1000001", "General, S.A."), typed[plainGeneral])
        assertEquals(listOf("FACT", true, "1000001", "General, S.A."), typed[discarded], "a discarded row does not type it")
        assertEquals(listOf("FACT", true, "2000001", "Otra Empresa, S.A."), typed[secondCompany], "every company is reached")
        val nullable =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT column_name, is_nullable FROM information_schema.columns WHERE table_name = 'supplier_invoice' " +
                                "AND column_name IN ('dte_type', 'dte_type_inferred', 'supplier_nit', 'supplier_name') ORDER BY column_name",
                        ).use { rows -> buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2)) } }
                }
            }
        assertEquals(
            listOf("dte_type" to "NO", "dte_type_inferred" to "NO", "supplier_name" to "NO", "supplier_nit" to "NO"),
            nullable,
        )
        // The migration leaves RLS forced and the invoice's triggers enabled.
        val state =
            PostgresTestContainer.superuserConnection(url).use { connection ->
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery(
                            "SELECT c.relname, c.relforcerowsecurity, (SELECT bool_and(t.tgenabled = 'O') FROM pg_trigger t " +
                                "WHERE t.tgrelid = c.oid AND NOT t.tgisinternal) FROM pg_class c " +
                                "WHERE c.relname IN ('dte_import_row', 'supplier', 'supplier_invoice') ORDER BY c.relname",
                        ).use { rows ->
                            buildList { while (rows.next()) add(Triple(rows.getString(1), rows.getBoolean(2), rows.getBoolean(3))) }
                        }
                }
            }
        assertEquals(
            listOf(Triple("dte_import_row", true, true), Triple("supplier", true, true), Triple("supplier_invoice", true, true)),
            state,
        )
    }

    @Test
    fun `TC-REP-001-11 the inferred mark is shown`() {
        val c = company()
        val id = c.recorded()
        // An invoice as the migration leaves one it typed without its DTE: its two triggers lifted for that one statement, as there.
        c.owner(
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg",
            "ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_check_tg",
            "UPDATE supplier_invoice SET dte_type_inferred = true WHERE id = '$id'",
            "ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_check_tg",
            "ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_guard_tg",
        )
        val read = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertTrue(read.read<Boolean>("$.dteTypeInferred"))
        assertEquals("FACT", read.read<String>("$.dteType"))
        assertEquals(listOf(true), c.reader.get(INVOICES).read<List<Boolean>>("$.items[*].dteTypeInferred"))
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.supplier(
        tenant: UUID,
        id: UUID,
        n: Int,
        nit: String,
        name: String,
        vatRegime: String,
    ) = run(
        "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
            "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type) VALUES ('$id', '$tenant', " +
            "'PRV-2026-${"%06d".format(n)}', 'ACTIVO', '${UUID.randomUUID()}', '$name', '$nit', 'UTILIDADES', '$vatRegime', " +
            "'NO_APLICA', 'GASTO', 'GTQ', 'CHEQUE', 'MONETARIA')",
    )

    @Suppress("LongParameterList")
    private fun Connection.invoice(
        tenant: UUID,
        id: UUID,
        n: Int,
        supplier: UUID,
        credit: Boolean,
        voided: Boolean = false,
    ) = run(
        "INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date, stock_date, " +
            "branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, entry_id, created_by, status, void_reason, " +
            "voided_at, voided_by) VALUES ('$id', '$tenant', 'CMP-2026-${"%06d".format(n)}', '$supplier', 'A', '$n', '2026-11-02', " +
            "'2026-12-02', '2026-11-02', '${UUID.randomUUID()}', $credit, 1200, 112000, ${if (credit) 100000 else 112000}, " +
            "${if (credit) 12000 else 0}, 1, '${UUID.randomUUID()}', '${UUID.randomUUID()}', " +
            if (voided) "'ANULADA', 'x', now(), '${UUID.randomUUID()}')" else "'CONTABILIZADA', NULL, NULL, NULL)",
    )

    @Suppress("LongParameterList")
    private fun Connection.row(
        tenant: UUID,
        invoice: UUID,
        position: Int,
        nit: String,
        type: String,
        status: String,
    ) = run(
        "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, issue_date, " +
            "sat_status, currency, total, status, invoice_id, recorded_at, recorded_by, discard_reason, discarded_at, discarded_by) " +
            "VALUES ('${UUID.randomUUID()}', '$tenant', '${UUID.randomUUID()}', $position, '$nit', 'Emisor', '$type', 'A', " +
            "'$position', '2026-11-02', 'VIGENTE', 'GTQ', 112000, '$status', '$invoice', now(), '${UUID.randomUUID()}', " +
            if (status == "DESCARTADA") "'Error', now(), '${UUID.randomUUID()}')" else "NULL, NULL, NULL)",
    )

    private companion object {
        const val INVOICES = "/api/v1/supplier-invoices"

        /** The last migration before `pay_invoice_dte_type_supplier`. */
        const val BEFORE = "20261128120100"

        /** `pay_invoice_dte_type_supplier` itself: the test stops there, so a later migration cannot change what it checks. */
        const val MIGRATION = "20261128140000"
    }
}
