package com.bbacore.reporting.rep

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

/**
 * A company that records supplier invoices for the purchases book's tests (UC-REP-001): the V41 chart, 2026's periods, the system
 * accounts an invoice posts to, a branch, a product and an active GENERAL_12 supplier, written as the owner role as
 * `fin.PurchaseBookApiTest` writes them; the invoices themselves recorded and voided through purchasing's API (UC-PAY-003, UC-PAY-004).
 */
internal class Purchases(
    private val signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID = TestTenants.create()
    val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
    private val region: UUID = TestDimensions.region(tenant, "01")
    val branch: UUID = TestDimensions.branch(tenant, region, "0101")
    private var n = 100

    init {
        LedgerSeed.openYear(tenant, YEAR)
        // FUEL_IDP on V41's 612010128 (slice 17-rest stage 5, a-66; the demo's 612010161 is not in the V41 chart the tests load).
        listOf(
            "INVENTORY" to "113010201",
            "VAT_CREDIT" to "112020101",
            "SUPPLIERS" to "211010101",
            "FUEL_IDP" to "612010128",
        ).forEach { (role, code) ->
            owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${accounts.getValue(code)}')")
        }
        // An ACTIVO_FIJO line names a class's asset account (BR-AST-007, slice 19a stage 2): Equipo de computación on FIXED_ASSET.
        owner(
            "INSERT INTO fixed_asset_class (tenant_id, code, name, rate_bp, asset_account_id, accumulated_account_id, " +
                "expense_account_id) VALUES ('$tenant', 'COMP', 'Equipo de computación', 3333, '${accounts.getValue(FIXED_ASSET)}', " +
                "'${accounts.getValue("121010187")}', '${accounts.getValue("612010146")}')",
        )
    }

    val product: UUID =
        UUID.randomUUID().also {
            owner(
                "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$it', '$tenant', 'P-1', 'Producto 1', 'PRODUCTO')",
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$it', 0, 0)",
            )
        }
    val supplier: UUID = supplier()

    val accountant: TestClient by lazy { signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.post")) }
    val finance: TestClient by lazy { signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.void")) }
    val reader: TestClient by lazy { signedIn(tenant, arrayOf("report.read", "supplier_invoice.read")) }

    /** A purchasing user (as `COMPRAS_AUX`): records invoices, no `report.read`. */
    val purchaser: TestClient by lazy { signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.post")) }

    /** An active supplier taken through its approval round, as the owner role (the purchasing tests' fixture). */
    fun supplier(
        name: String = "Proveedor ${n + 1}, S.A.",
        nit: String = "${4_000_000 + n + 1}",
    ): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val k = ++n

        fun step(kind: String) =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', " +
                "'${UUID.randomUUID()}', now())"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
            step("SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, credit_days, " +
                "debit_account_id, bank_name, bank_account_number, bank_verified, fiscal_verified, legal_docs_reviewed, " +
                "due_diligence_done, conflict_of_interest_reviewed, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(k)}', 'PENDIENTE_VALIDACION', '$round', '$name', '$nit', " +
                "'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', 30, '${accounts.getValue(
                    EXPENSE,
                )}', " +
                "'Banco Industrial', '000-654321-$k', true, true, true, true, true, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            step("VALIDATE"),
            "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step("APPROVE"),
            "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        return id
    }

    /** An INVENTARIO line of [cents] IVA included (one unit). */
    fun goods(cents: Long) = """{"kind":"INVENTARIO","productId":"$product","quantity":1000,"unitPrice":$cents}"""

    /** A GASTO line, or another kind on an account, of [cents] IVA included. */
    fun expense(
        cents: Long,
        kind: String = "GASTO",
        account: String = if (kind == "ACTIVO_FIJO") FIXED_ASSET else EXPENSE,
    ) = """{"kind":"$kind","description":"Servicio","accountId":"${accounts.getValue(account)}","quantity":1000,"unitPrice":$cents}"""

    fun record(
        lines: List<String>,
        date: LocalDate,
        vatCredit: Boolean = true,
        dteType: String = "FACT",
        supplier: UUID = this.supplier,
        idp: Long = 0,
        supportFileId: String? = null,
    ): String =
        accountant
            .post(
                "/api/v1/supplier-invoices",
                """{"supplierId":"$supplier","dteType":"$dteType","dteSeries":"A","dteNumber":"${dte()}","invoiceDate":"$date",""" +
                    """"branchId":"$branch","vatCredit":$vatCredit,"idp":$idp,""" +
                    (supportFileId?.let { """"supportFileId":"$it",""" } ?: "") +
                    """"lines":[${lines.joinToString(",")}]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
            .read("$.id")

    /**
     * A non-FEL document's support for [supplier], uploaded and confirmed by the accountant (UC-PAY-035, UC-PAY-036; slice 14b
     * stage 2): a one-page PDF's bytes sent to the store's presigned link. Answers the file id a NOFEL invoice cites.
     */
    fun support(supplier: UUID = this.supplier): String {
        val pdf = "%PDF-1.7\n".toByteArray() + ByteArray(200) { ' '.code.toByte() }
        val asked =
            accountant
                .post(
                    "/api/v1/suppliers/$supplier/invoice-supports/uploads",
                    """{"file":{"contentType":"application/pdf","size":${pdf.size}}}""",
                ).andExpect(status().isCreated)
        val sent =
            HttpClient.newHttpClient().send(
                HttpRequest
                    .newBuilder(URI.create(asked.read<String>("$.file.url")))
                    .header("Content-Type", "application/pdf")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(pdf))
                    .build(),
                HttpResponse.BodyHandlers.discarding(),
            )
        check(sent.statusCode() == 200) { "the store answered ${sent.statusCode()}" }
        return accountant
            .put("/api/v1/invoice-supports/${asked.read<String>("$.uploadId")}/confirm", "")
            .andExpect(status().isOk)
            .read("$.id")
    }

    /** Voids invoice [id] as the finance user, not its recorder (BR-APR-007). */
    fun void(id: String) {
        val version = finance.get("/api/v1/supplier-invoices/$id").read<Number>("$.version")
        finance
            .post("/api/v1/supplier-invoices/$id/void", """{"reason":"Registrada por error"}""", mapOf("If-Match" to "\"$version\""))
            .andExpect(status().isOk)
    }

    /** The stored line bases of invoice [id] by kind. */
    fun bases(id: String): Map<String, Long> =
        TestTenants
            .query(tenant, "SELECT kind, sum(base)::bigint AS base FROM supplier_invoice_line WHERE invoice_id = ?::uuid GROUP BY kind", id)
            .associate { it["kind"] as String to (it["base"] as Long) }

    fun stored(id: String): Map<String, Any?> =
        TestTenants.query(tenant, "SELECT number, vat_total, total FROM supplier_invoice WHERE id = ?::uuid", id).single()

    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
    }

    companion object {
        const val YEAR = 2026
        const val EXPENSE = "612010109"
        const val FIXED_ASSET = "121010103"
        private val counter = AtomicInteger()

        fun dte(): String = "R${System.nanoTime() % 1_000_000_000}${counter.incrementAndGet()}"
    }
}
