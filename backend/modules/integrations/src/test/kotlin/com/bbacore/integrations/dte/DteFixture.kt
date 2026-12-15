package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal const val BATCHES = "/api/v1/dte-batches"
internal const val READ = "dte_import.read"
internal const val CREATE = "dte_import.create"

/** The codes UC-INT-003 assumes of a reader (PERMISSIONS.md, "INT"). */
internal val ASSUMED = arrayOf("supplier.read", "supplier_invoice.read", "purchase_order.read")

/** The V41 accounts the tests use. */
internal object DteCodes {
    const val VAT_CREDIT = "112020101"
    const val INVENTORY = "113010201"
    const val SUPPLIERS = "211010101"
    const val SUPPLIERS_SIBLING = "211010102"
    const val EXPENSE = "612010109"
    const val OTHER_EXPENSE = "612010110"
    const val GROUP = "6120101"

    /** The account the tests name for the role FUEL_IDP, V41's Impuestos y contribuciones (the demo's 612010161 is not in the V41 chart the tests load; slice 17-rest stage 5). */
    const val FUEL_IDP = "612010128"
}

private val counter = AtomicInteger()

/** A series or a number unique to the run, of letters and digits. */
internal fun unique(prefix: String = "D"): String = "$prefix${System.nanoTime() % 1_000_000_000}${counter.incrementAndGet()}"

/** A NIT unique to the run, in the supplier's form (no leading zero, 2 to 13 characters). */
internal fun uniqueNit(): String = "${7_000_000 + counter.incrementAndGet()}${(System.nanoTime() % 1000).toString().padStart(3, '1')}"

abstract class DteTestBase : AbstractApiTest() {
    internal fun company(): DteCompany = DteCompany(clock) { tenant, permissions -> signedIn(tenant, *permissions) }
}

/**
 * A company that imports SAT's received DTEs (UC-INT-001..006): the V41 chart with the purchasing roles, the periods of every year of
 * the last 100 days, a region with a branch and a cost centre, all written as the owner role; and its people, each signed in on first
 * use: the accountant (the import codes and those they assume, with `supplier_invoice.post`), the auditor (read only), the treasurer
 * (none of them), the finance manager (voids invoices) and the buyers of an order.
 */
internal class DteCompany(
    private val clock: Clock,
    private val signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID = TestTenants.create()
    private val region = TestDimensions.region(tenant, "01")
    val b1: UUID = TestDimensions.branch(tenant, region, "0101")
    val cc: UUID = TestDimensions.costCenter(tenant, "11")
    val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
    private val years = (today().minusDays(100).year..today().year).toList()
    val periods: Map<Int, Map<Int, UUID>> = years.associateWith { LedgerSeed.openYear(tenant, it) }
    private var codes = 0

    init {
        role("SUPPLIERS", DteCodes.SUPPLIERS)
        role("VAT_CREDIT", DteCodes.VAT_CREDIT)
        role("INVENTORY", DteCodes.INVENTORY)
    }

    val accountant by lazy {
        signedIn(tenant, arrayOf(READ, CREATE, *ASSUMED, "supplier_invoice.post", "purchase_order.create"))
    }
    val auditor by lazy { signedIn(tenant, arrayOf(READ, *ASSUMED)) }
    val treasurer by lazy { signedIn(tenant, arrayOf("payment.read", "supplier_invoice.read")) }
    val finance by lazy { signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.void")) }
    val recorder by lazy { signedIn(tenant, arrayOf("supplier_invoice.read", "supplier_invoice.post")) }
    val buyer by lazy { signedIn(tenant, arrayOf("purchase_order.read", "purchase_order.create")) }
    val reviewer by lazy { signedIn(tenant, arrayOf("purchase_order.read", "purchase_order.review")) }

    fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    fun account(code: String): UUID = accounts.getValue(code)

    fun role(
        role: String,
        code: String?,
    ) = owner(
        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', " +
            (code?.let { "'${account(it)}'" } ?: "NULL") +
            ") ON CONFLICT (tenant_id, role) DO UPDATE SET account_id = EXCLUDED.account_id, version = system_account.version + 1",
    )

    /**
     * A supplier of [nit] taken to ACTIVO through its round, or left `PENDIENTE_VALIDACION`, with the terms an invoice reads, as the
     * owner role. Accounts by code; [costCenter] its suggested cost centre.
     */
    fun supplier(
        nit: String = uniqueNit(),
        status: String = "ACTIVO",
        vatRegime: String = "GENERAL_12",
        isrRegime: String = "UTILIDADES",
        mode: String = "NO_APLICA",
        creditLimit: Long = 0,
        debit: String? = DteCodes.EXPENSE,
        payables: String? = null,
        vat: String? = null,
        costCenter: UUID? = null,
        name: String? = null,
    ): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val n = ++codes

        fun ref(code: String?) = code?.let { "'${account(it)}'" } ?: "NULL"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
            step(round, "SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                "isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, bank_account_type, " +
                "credit_limit, credit_days, payables_account_id, vat_credit_account_id, debit_account_id, suggested_cost_center_id, " +
                "fiscal_verified, legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(n)}', 'PENDIENTE_VALIDACION', '$round', " +
                "'${name ?: "Proveedor $n, S.A."}', '$nit', '$isrRegime', '$vatRegime', '$mode', false, 'GASTO', 'GTQ', 'CHEQUE', " +
                "'MONETARIA', $creditLimit, 30, ${ref(payables)}, ${ref(vat)}, ${ref(debit)}, " +
                "${costCenter?.let { "'$it'" } ?: "NULL"}, true, true, true, true, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        if (status != "PENDIENTE_VALIDACION") approve(id, round)
        return id
    }

    /** Takes a `PENDIENTE_VALIDACION` supplier to ACTIVO through its open round (UC-SUP-005, UC-SUP-006), as the owner. */
    fun approve(
        id: UUID,
        round: UUID = query("SELECT current_round_id FROM supplier WHERE id = ?", id).single()["current_round_id"] as UUID,
    ) = owner(
        step(round, "VALIDATE"),
        "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
        step(round, "APPROVE"),
        "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
    )

    private fun step(
        round: UUID,
        kind: String,
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
        "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"

    fun nitOf(supplier: UUID): String = query("SELECT nit FROM supplier WHERE id = ?", supplier).single()["nit"] as String

    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
    }

    /** The message of the failure of [sql] run as the owner in one committed transaction (deferred checks included), or null. */
    fun ownerError(vararg sql: String): String? = runCatching { owner(*sql) }.exceptionOrNull()?.message

    /** The message of the first statement of [sql] refused, run as the owner and rolled back (no deferred check), or null. */
    fun ownerAttempt(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

    fun query(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = TestTenants.query(tenant, sql, *parameters)

    // ---- the import's body ------------------------------------------------------------------------------------------------------

    /** A row of UC-INT-002's body; [extra] is added to its fields. */
    @Suppress("LongParameterList")
    fun row(
        nit: String,
        total: Long = 112_000,
        vat: Long? = 12_000,
        idp: Long? = null,
        series: String = unique("S"),
        number: String = unique("N"),
        authorization: UUID? = null,
        date: LocalDate = today().minusDays(1),
        type: String = "FACT",
        sat: String = "VIGENTE",
        currency: String? = "GTQ",
        name: String = "Emisor de prueba",
        extra: String = "",
    ): String =
        """{"issuerNit":"$nit","issuerName":"$name","dteType":"$type","series":"$series","number":"$number",""" +
            """"authorization":${authorization?.let { "\"$it\"" } ?: "null"},"issueDate":"$date","satStatus":"$sat",""" +
            """"currency":${currency?.let { "\"$it\"" } ?: "null"},"total":$total,"vat":${vat ?: "null"},"idp":${idp ?: "null"}""" +
            (if (extra.isEmpty()) "" else ",$extra") + "}"

    fun file(
        rows: List<String>,
        name: String = "DTE-recibidos.csv",
        omitted: Int = 0,
        sha: String? = null,
    ): String =
        """{"source":"CSV","fileName":"$name",""" + (sha?.let { """"fileSha256":"$it",""" } ?: "") +
            """"omittedRows":$omitted,"rows":[${rows.joinToString(",")}]}"""

    fun import(
        body: String,
        by: TestClient = accountant,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(BATCHES, body, key)

    /** An imported batch's id. */
    fun imported(body: String): String = import(body).andExpect(status().isCreated).read("$.id")

    fun batch(
        id: String,
        by: TestClient = accountant,
        vararg query: Pair<String, String>,
    ): ResultActions = by.get("$BATCHES/$id", *query)

    /** The analysed rows of batch [id] by position, as maps of the row's shape (size 200). */
    fun rows(
        id: String,
        by: TestClient = accountant,
    ): Map<Int, Map<String, Any?>> =
        batch(id, by, "size" to "200", "sort" to "position")
            .andExpect(status().isOk)
            .read<List<Map<String, Any?>>>("$.rows.items")
            .associateBy { (it["position"] as Number).toInt() }

    fun rowId(
        batch: String,
        position: Int,
    ): UUID =
        query("SELECT id FROM dte_import_row WHERE batch_id = ? AND position = ?", UUID.fromString(batch), position)
            .single()["id"] as UUID

    fun rowVersion(row: UUID): Long = (query("SELECT version FROM dte_import_row WHERE id = ?", row).single()["version"] as Number).toLong()

    fun batchVersion(batch: String): Long =
        (query("SELECT version FROM dte_import_batch WHERE id = ?", UUID.fromString(batch)).single()["version"] as Number).toLong()

    fun discard(
        batch: String,
        row: UUID,
        reason: String = "No es compra de la empresa",
        version: Any? = rowVersion(row),
        by: TestClient = accountant,
    ): ResultActions =
        by.post(
            "$BATCHES/$batch/rows/$row/discard",
            """{"reason":"$reason"}""",
            version?.let { ifMatch(it) } ?: emptyMap(),
        )

    // ---- purchasing ---------------------------------------------------------------------------------------------------------

    /** A supplier invoice recorded by hand (UC-PAY-003): one GASTO line of [total] on the expense account. */
    @Suppress("LongParameterList")
    fun invoice(
        supplier: UUID,
        series: String,
        number: String,
        total: Long = 112_000,
        date: LocalDate = today().minusDays(1),
        authorization: UUID? = null,
        vatCredit: Boolean = true,
        order: String? = null,
        lines: String? = null,
        dteType: String = "FACT",
    ): String =
        recorder
            .post(
                "/api/v1/supplier-invoices",
                """{"supplierId":"$supplier","dteType":"$dteType","dteSeries":"$series","dteNumber":"$number","invoiceDate":"$date",""" +
                    """"branchId":"$b1","vatCredit":$vatCredit,""" + (authorization?.let { """"dteAuthorization":"$it",""" } ?: "") +
                    (order?.let { """"purchaseOrderId":"$it",""" } ?: "") + """"lines":[""" +
                    (
                        lines
                            ?: """{"kind":"GASTO","description":"Servicio","accountId":"${account(
                                DteCodes.EXPENSE,
                            )}","quantity":1000,"unitPrice":$total}"""
                    ) + "]}",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    fun voidInvoice(id: String) {
        val version = finance.get("/api/v1/supplier-invoices/$id").read<Number>("$.version")
        finance
            .post("/api/v1/supplier-invoices/$id/void", """{"reason":"Registrada por error"}""", ifMatch(version))
            .andExpect(status().isOk)
    }

    /** Links row [row] to invoice [invoice] as stage 2's record would (UC-INT-004), as the owner role: the deferred check proves it. */
    fun link(
        row: UUID,
        invoice: String,
    ) = owner(
        "UPDATE dte_import_row SET status = 'REGISTRADA', invoice_id = '$invoice', recorded_at = now(), recorded_by = " +
            "'${UUID.randomUUID()}', " +
            "version = version + 1 WHERE id = '$row'",
    )

    /** An approved purchase order of [supplier] (level 1, approved by its review), one GASTO line of [total]; its id. */
    fun approvedOrder(
        supplier: UUID,
        total: Long,
    ): String {
        val id =
            buyer
                .post(
                    "/api/v1/purchase-orders",
                    """{"orderDate":"${today()}","requiredDate":"${today()}","supplierId":"$supplier","branchId":"$b1",""" +
                        """"quoteReference":"COT-1","lines":[{"kind":"GASTO","description":"Servicio",""" +
                        """"accountId":"${account(DteCodes.EXPENSE)}","quantity":1000,"unitPrice":$total}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")

        fun version() = buyer.get("/api/v1/purchase-orders/$id").read<Number>("$.version")
        buyer.post("/api/v1/purchase-orders/$id/submit", null, ifMatch(version())).andExpect(status().isOk)
        reviewer.post("/api/v1/purchase-orders/$id/review", null, ifMatch(version())).andExpect(status().isOk)
        check(buyer.get("/api/v1/purchase-orders/$id").read<String>("$.status") == "APROBADA")
        return id
    }
}
