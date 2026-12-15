package com.bbacore.purchasing.pur

import com.bbacore.purchasing.pay.Codes
import com.bbacore.purchasing.pay.FIXED_ASSET
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal const val PATH = "/api/v1/purchase-orders"
internal const val READ = "purchase_order.read"
internal const val CREATE = "purchase_order.create"
internal const val REVIEW = "purchase_order.review"
internal const val APPROVE = "purchase_order.approve"
internal const val UNLIMITED = "purchase_order.approve_unlimited"
internal const val CANCEL = "purchase_order.cancel"
internal val ALL = arrayOf(READ, CREATE, REVIEW, APPROVE, UNLIMITED, CANCEL)

/** Today in Guatemala, by the application's (test) clock. */
internal fun today(clock: Clock): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

/**
 * A company with a region, two branches, a cost centre, an active supplier and two products, all written as the owner role, and
 * its people, each signed in on first use: the buyer (A) and a second buyer, the reviewer (B), the logistics manager (C), the
 * director (D, level 3) and the administrator (every purchase-order permission).
 */
internal class PurchasingCompany(
    private val clock: Clock,
    private val signedIn: (UUID, Array<out String>) -> TestClient,
) {
    val tenant: UUID = TestTenants.create()
    private val region = TestDimensions.region(tenant, "01")
    val b1: UUID = TestDimensions.branch(tenant, region, "0101")
    val b2: UUID = TestDimensions.branch(tenant, region, "0102")
    val cc: UUID = TestDimensions.costCenter(tenant, "11")
    private var codes = 0
    val supplier: UUID = supplier()
    val p1: UUID = product()
    val p2: UUID = product()

    val buyer by lazy { signedIn(tenant, arrayOf(READ, CREATE)) }
    val buyer2 by lazy { signedIn(tenant, arrayOf(READ, CREATE, CANCEL)) }
    val reviewer by lazy { signedIn(tenant, arrayOf(READ, REVIEW, CANCEL)) }
    val manager by lazy { signedIn(tenant, arrayOf(READ, APPROVE, CANCEL)) }
    val director by lazy { signedIn(tenant, arrayOf(READ, APPROVE, UNLIMITED)) }
    val admin by lazy { signedIn(tenant, ALL) }
    val reader by lazy { signedIn(tenant, arrayOf(READ)) }

    fun today(): LocalDate = today(clock)

    fun idOf(client: TestClient): UUID = UUID.fromString(client.get("/api/v1/me").read<String>("$.user.id"))

    // ---- fixtures written as the owner ----------------------------------------------------------------------------------------

    /**
     * A supplier taken to ACTIVO through its round (submitted, validated, approved by three people), as the owner role; with
     * [status] `PENDIENTE_VALIDACION` it stops after the submission.
     */
    fun supplier(status: String = "ACTIVO"): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val n = ++codes
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
            step(round, "SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(n)}', 'PENDIENTE_VALIDACION', '$round', 'Proveedor $n, S.A.', " +
                "'${1000 + n}', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        if (status == "ACTIVO") {
            owner(
                step(round, "VALIDATE"),
                "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step(round, "APPROVE"),
                "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
        }
        return id
    }

    /** An ACTIVO supplier stopped as INACTIVO or BLOQUEADO (UC-SUP-008's effect), as the owner. */
    fun stopSupplier(
        id: UUID,
        status: String,
    ) = owner(
        "UPDATE supplier SET status = '$status', stop_reason = 'Prueba', stopped_at = now(), version = version + 1 WHERE id = '$id'",
    )

    /** An ACTIVO supplier sent back to review by a new round (a sensitive change, BR-SUP-001), as the owner. */
    fun resubmitSupplier(id: UUID) {
        val round = UUID.randomUUID()
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 2, now())",
            step(round, "SUBMIT"),
            "UPDATE supplier SET status = 'PENDIENTE_VALIDACION', current_round_id = '$round', version = version + 1 WHERE id = '$id'",
        )
    }

    /** A product (with its base price tier) as the owner. */
    fun product(kind: String = "PRODUCTO"): UUID {
        val id = UUID.randomUUID()
        val n = ++codes
        owner(
            "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$id', '$tenant', 'P-$n', 'Producto $n', '$kind')",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, 100)",
        )
        return id
    }

    fun setProductActive(
        id: UUID,
        active: Boolean,
    ) = owner("UPDATE product SET active = $active, version = version + 1 WHERE id = '$id'")

    private fun step(
        round: UUID,
        kind: String,
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
        "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"

    /** The statements as the owner in one transaction with the tenant bound. */
    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
    }

    /** The SQLState of [sql] run as the owner in one committed transaction (deferred checks included), or null when it succeeds. */
    fun ownerState(vararg sql: String): String? = runCatching { owner(*sql) }.exceptionOrNull()?.let { (it as SQLException).sqlState }

    fun query(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = TestTenants.query(tenant, sql, *parameters)

    // ---- bodies and actions ----------------------------------------------------------------------------------------------------

    /** The V41 chart, seeded on first use: a GASTO line names an account (BR-PUR-026); [com.bbacore.purchasing.pay.PayCompany] shares it. */
    val chart: Map<String, UUID> by lazy { LedgerSeed.chart(tenant) }

    /**
     * A fixed-asset class written as the owner, as the seed does (BR-AST-001): Equipo de computación on 121010103 by default, so an
     * `ACTIVO_FIJO` line on that account passes BR-AST-007 (the stub `StubFixedAssetIntake` reads the classes).
     */
    fun assetClass(
        code: String = "COMP",
        asset: String = FIXED_ASSET,
        accumulated: String = "121010187",
        expense: String = "612010146",
    ) = owner(
        "INSERT INTO fixed_asset_class (tenant_id, code, name, rate_bp, asset_account_id, accumulated_account_id, expense_account_id) " +
            "VALUES ('$tenant', '$code', 'Clase $code', 3333, '${chart.getValue(asset)}', '${chart.getValue(accumulated)}', " +
            "'${chart.getValue(expense)}')",
    )

    /** An `ACTIVO_FIJO` line of [units] units at [cents] each, on [account] (default: the asset account of [assetClass]'s default). */
    fun asset(
        units: Long = 1,
        cents: Long = 100,
        account: String = FIXED_ASSET,
    ) = """{"kind":"ACTIVO_FIJO","description":"Laptop","accountId":"${chart.getValue(
        account,
    )}","quantity":${units * 1000},"unitPrice":$cents}"""

    /** A GASTO line of one unit at [cents]: its amount is [cents]; [account] is a chart code (default: an ordinary expense). */
    fun expense(
        cents: Long,
        description: String = "Servicio",
        account: String? = Codes.EXPENSE,
    ) = """{"kind":"GASTO","description":"$description",""" +
        (account?.let { """"accountId":"${chart.getValue(it)}",""" } ?: "") +
        """"quantity":1000,"unitPrice":$cents}"""

    fun inventory(
        product: UUID,
        quantity: Long = 1000,
        unitPrice: Long = 1000,
    ) = """{"kind":"INVENTARIO","productId":"$product","quantity":$quantity,"unitPrice":$unitPrice}"""

    /** A draft's body; [extra] is added to the header fields. */
    fun body(
        lines: List<String> = listOf(expense(10_000)),
        orderDate: LocalDate = today(),
        requiredDate: LocalDate = orderDate,
        supplier: UUID = this.supplier,
        branch: UUID = b1,
        quote: String? = "COT-1",
        extra: String = "",
    ): String =
        """{"orderDate":"$orderDate","requiredDate":"$requiredDate","supplierId":"$supplier","branchId":"$branch",""" +
            (quote?.let { """"quoteReference":"$it",""" } ?: "") +
            (if (extra.isEmpty()) "" else "$extra,") +
            """"lines":[${lines.joinToString(",")}]}"""

    fun create(
        body: String = body(),
        by: TestClient = buyer,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(PATH, body, key)

    /** A draft whose total is [total] cents (one GASTO line), created by [by]; its id. */
    fun draft(
        total: Long = 10_000,
        by: TestClient = buyer,
        quote: String? = "COT-1",
        orderDate: LocalDate = today(),
    ): String = create(body(listOf(expense(total)), quote = quote, orderDate = orderDate), by).andExpect(status().isCreated).read("$.id")

    fun version(id: String): Long = admin.get("$PATH/$id").read<Number>("$.version").toLong()

    fun submit(
        id: String,
        by: TestClient = buyer,
    ): ResultActions = by.post("$PATH/$id/submit", null, ifMatch(version(id)))

    fun review(
        id: String,
        by: TestClient = reviewer,
    ): ResultActions = by.post("$PATH/$id/review", null, ifMatch(version(id)))

    fun approve(
        id: String,
        by: TestClient = manager,
    ): ResultActions = by.post("$PATH/$id/approve", null, ifMatch(version(id)))

    fun reject(
        id: String,
        by: TestClient = reviewer,
        reason: String = "Precio alto",
    ): ResultActions = by.post("$PATH/$id/reject", """{"reason":"$reason"}""", ifMatch(version(id)))

    fun cancel(
        id: String,
        by: TestClient = manager,
        reason: String = "No se usará",
    ): ResultActions = by.post("$PATH/$id/cancel", """{"reason":"$reason"}""", ifMatch(version(id)))

    /** A draft of [total] submitted by [by]. */
    fun pending(
        total: Long = 10_000,
        by: TestClient = buyer,
    ): String = draft(total, by).also { submit(it, by).andExpect(status().isOk) }

    /** A two-step (level-3, R3) order submitted by the buyer and reviewed by the reviewer (unless [by] says otherwise). */
    fun reviewed(
        total: Long = 2_500_001,
        submitter: TestClient = buyer,
        by: TestClient = reviewer,
    ): String = pending(total, submitter).also { review(it, by).andExpect(status().isOk) }

    /** A level-1 order approved by its review. */
    fun approved(total: Long = 10_000): String = pending(total).also { review(it).andExpect(status().isOk) }

    fun status(id: String): String = admin.get("$PATH/$id").read("$.status")

    fun roundOf(id: String): Map<String, Any?> =
        query("SELECT id, status, step_count FROM approval_round WHERE subject_id = ?", UUID.fromString(id)).single()

    fun rounds(id: String): Int = query("SELECT id FROM approval_round WHERE subject_id = ?", UUID.fromString(id)).size

    fun steps(id: String): List<String> =
        query(
            "SELECT s.kind FROM approval_step s JOIN approval_round r ON r.id = s.round_id WHERE r.subject_id = ? ORDER BY s.occurred_at, s.id",
            UUID.fromString(id),
        ).map { it["kind"] as String }

    /** The OC counter of [year], or null before the first number. */
    fun lastNumber(year: Int = today().year): Long? =
        query("SELECT last_value FROM number_sequence WHERE type = 'OC' AND year = ?", year).singleOrNull()?.get("last_value") as Long?
}

internal fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

internal fun ifMatch(version: Any) = mapOf("If-Match" to "\"$version\"")

internal fun ResultActions.expectError(
    httpStatus: Int,
    code: String,
): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

internal fun ResultActions.body(): String = andReturn().response.contentAsString

internal fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

internal fun ResultActions.fieldErrors(): List<Pair<String, String>> =
    JsonPath.read<List<Map<String, Any?>>>(body(), "$.fieldErrors").map { it["field"] as String to it["code"] as String }

internal fun Any?.long(): Long? = (this as Number?)?.toLong()
