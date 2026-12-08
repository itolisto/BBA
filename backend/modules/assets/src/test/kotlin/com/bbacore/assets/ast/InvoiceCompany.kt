package com.bbacore.assets.ast

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * An [AssetCompany] that also records supplier invoices through purchasing's API (slice 19a stage 2): the year 2026 open, the system
 * accounts an invoice posts to, an active supplier (written as the owner, as purchasing's and reporting's fixtures do), a recorder
 * and a voider who is not the recorder (BR-APR-007).
 */
internal class InvoiceCompany(
    signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val c = AssetCompany(signedIn)
    val tenant: UUID get() = c.tenant
    val supplier: UUID = UUID.randomUUID()
    val recorder: TestClient = signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.post"))
    val voider: TestClient = signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.void"))

    init {
        LedgerSeed.openYear(tenant, 2026)
        listOf("VAT_CREDIT" to "112020101", "SUPPLIERS" to "211010101", "INVENTORY" to "113010201").forEach { (role, code) ->
            c.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${c.chart.getValue(code)}')")
        }
        val round = UUID.randomUUID()

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', " +
                "'${UUID.randomUUID()}', now())"
        c.owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$supplier', 1, now())",
            step("SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, credit_days, " +
                "debit_account_id, bank_name, bank_account_number, bank_verified, fiscal_verified, legal_docs_reviewed, " +
                "due_diligence_done, conflict_of_interest_reviewed, created_by, updated_by) " +
                "VALUES ('$supplier', '$tenant', 'PRV-2026-000001', 'PENDIENTE_VALIDACION', '$round', 'Compudata, S.A.', '4000001', " +
                "'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'ACTIVO', 'GTQ', 'CHEQUE', 'MONETARIA', 30, " +
                "'${c.chart.getValue(EXPENSE)}', 'Banco Industrial', '000-654321-1', true, true, true, true, true, " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            step("VALIDATE"),
            "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$supplier'",
            step("APPROVE"),
            "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$supplier'",
        )
    }

    /** An `ACTIVO_FIJO` line on the asset account of [classCode]: [units] whole units at [unitPrice] cents IVA included each. */
    fun assetLine(
        units: Int,
        unitPrice: Long,
        classCode: String = "COMP",
        description: String = "Laptop Lenovo",
    ): String {
        val account = c.chart.getValue(CLASSES.first { it[0] == classCode }[3])
        return """{"kind":"ACTIVO_FIJO","description":"$description","accountId":"$account","quantity":${units * 1000},""" +
            """"unitPrice":$unitPrice}"""
    }

    /** A `GASTO` line of [cents] IVA included. */
    fun expenseLine(cents: Long) =
        """{"kind":"GASTO","description":"Instalación","accountId":"${c.chart.getValue(EXPENSE)}","quantity":1000,"unitPrice":$cents}"""

    fun record(
        lines: List<String>,
        date: LocalDate,
    ): ResultActions =
        recorder.post(
            "/api/v1/supplier-invoices",
            """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A","dteNumber":"${dte()}","invoiceDate":"$date",""" +
                """"branchId":"${c.b1}","vatCredit":true,"lines":[${lines.joinToString(",")}]}""",
            key(),
        )

    /** Records [lines] dated [date] and answers the invoice's id. */
    fun invoice(
        lines: List<String>,
        date: LocalDate,
    ): UUID = UUID.fromString(record(lines, date).andExpect(status().isCreated).read("$.id"))

    fun void(id: UUID): ResultActions {
        val version = voider.get("/api/v1/supplier-invoices/$id").read("$.version")
        return voider.post(
            "/api/v1/supplier-invoices/$id/void",
            """{"reason":"Registrada por error"}""",
            mapOf("If-Match" to "\"$version\""),
        )
    }

    /** The invoice's assets in code order (the order they were created): id, code, status, cost, line number. */
    fun assetsOf(invoice: UUID): List<Map<String, Any?>> =
        TestTenants.query(
            tenant,
            "SELECT id, code, status, cost, invoice_line_no, description, class_id, rate_bp, acquisition_date " +
                "FROM fixed_asset WHERE invoice_id = ? ORDER BY code, id",
            invoice,
        )

    /** The base of line [lineNo] of [invoice], as purchasing stored it. */
    fun lineBase(
        invoice: UUID,
        lineNo: Int,
    ): Long =
        TestTenants
            .query(tenant, "SELECT base FROM supplier_invoice_line WHERE invoice_id = ? AND line_no = ?", invoice, lineNo)
            .single()["base"] as Long

    companion object {
        const val EXPENSE = "612010109"
        private val counter = AtomicInteger()

        fun dte(): String = "F${System.nanoTime() % 1_000_000_000}${counter.incrementAndGet()}"
    }
}
