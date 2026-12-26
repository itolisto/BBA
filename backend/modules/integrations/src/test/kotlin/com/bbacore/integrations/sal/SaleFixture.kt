package com.bbacore.integrations.sal

import com.bbacore.integrations.fel.SimulatedFelCertifier
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestPerson
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal const val SALES = "/api/v1/sales"

/** UC-SAL-004 E23: what a void of goods says in these tests, after `reason` in its body. */
internal const val NEVER_LEFT = ",\"goodsOutcome\":\"NO_SALIO\""

/** The same for a forged request (BR-SAL-039): `NO_SALIO` when the sale has a product line, else nothing. */
internal const val GOODS_SAID =
    "goods_outcome = (SELECT 'NO_SALIO' FROM sale_line l WHERE l.tenant_id = sale.tenant_id AND l.sale_id = sale.id " +
        "AND l.product_kind = 'PRODUCTO' LIMIT 1), "

/** The base price of [SalesCompany.service], cents. */
internal const val SERVICE_PRICE = 520_000L
internal const val SALE_READ = "sale.read"
internal const val SALE_CREATE = "sale.create"
internal const val SALE_VOID = "sale.void"
internal const val SALE_VOID_TILL = "sale.void_till"
internal const val CASH_SESSIONS = "/api/v1/cash-sessions"
internal const val CASH_OPERATE = "cash.operate"
internal const val CASH_READ = "cash.read"

/** The V41 accounts the sales tests use. */
internal object Codes {
    const val CASH = "111010101"
    const val BANK = "111020101"
    const val OTHER_BANK = "111020102"
    const val CLOSED_BANK = "111020103"
    const val RECEIVABLES = "112010102"
    const val RECEIVABLES_SIBLING = "112010101"
    const val RECEIVABLES_THIRD = "112010104"
    const val SALES = "411010201"
    const val SALES_SIBLING = "411010202"
    const val VAT_DEBIT = "211020201"
    const val SALES_RETURNS = "411010501"

    /** BR-SAL-050: the account these tests name for CUSTOMER_REFUNDS_PAYABLE (V41's last of 2110201; the demo adds 211020114). */
    const val REFUNDS_PAYABLE = "211020110"
    const val VAT_OTHER = "211020206"
    const val COST = "511010101"
    const val INVENTORY = "113010201"
}

internal fun today(clock: Clock): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

internal fun key(value: String = UUID.randomUUID().toString()) = mapOf("Idempotency-Key" to value)

internal fun ifMatch(version: Any) = mapOf("If-Match" to "\"$version\"")

internal fun ResultActions.body(): String = andReturn().response.contentAsString

internal fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

internal fun ResultActions.expectError(
    httpStatus: Int,
    code: String,
): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

/** The field errors of a `VALIDATION_FAILED` answer as `field code` pairs. */
internal fun ResultActions.fieldErrors(): Set<Pair<String, String>> =
    JsonPath
        .read<List<Map<String, Any?>>>(body(), "$.fieldErrors")
        .map { (it["field"] as String) to (it["code"] as String) }
        .toSet()

/**
 * A company that sells (UC-SAL-003): the V41 chart with its sales roles, the periods of every year of the last 100 days, a region with
 * two branches and a cost centre, the consumer final, a goods product with stock at the first branch and a service, two active bank
 * accounts and an inactive one, all written as the owner role; and the people of UC-SAL, each signed in on first use.
 */
internal class SalesCompany(
    private val clock: Clock,
    private val signedIn: (UUID, Array<out String>) -> TestClient,
    roles: Boolean = true,
    years: List<Int> = (today(clock).minusDays(100).year..today(clock).year).toList(),
) {
    val tenant: UUID = TestTenants.create()
    private val region = TestDimensions.region(tenant, "01")
    val b1: UUID = TestDimensions.branch(tenant, region, "0101")
    val b2: UUID = TestDimensions.branch(tenant, region, "0102")
    val cc: UUID = TestDimensions.costCenter(tenant, "11")
    val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
    val periods: Map<Int, Map<Int, UUID>> = years.associateWith { LedgerSeed.openYear(tenant, it) }
    private var codes = 100
    private var terminalNo = 0
    private val terminals = mutableMapOf<Pair<TestClient, UUID>, UUID>()

    init {
        if (roles) {
            role("CASH", Codes.CASH)
            role("RECEIVABLES", Codes.RECEIVABLES)
            role("SALES", Codes.SALES)
            role("VAT_DEBIT", Codes.VAT_DEBIT)
            role("SALES_RETURNS", Codes.SALES_RETURNS)
            role("CUSTOMER_REFUNDS_PAYABLE", Codes.REFUNDS_PAYABLE)
            role("COST_OF_SALES", Codes.COST)
            role("INVENTORY", Codes.INVENTORY)
        }
    }

    val finalConsumer: UUID =
        TestTenants.asOwner(tenant) { connection ->
            connection.prepareStatement("SELECT customer_final_consumer_create(?)").use {
                it.setObject(1, tenant)
                it.executeQuery().use { rows -> rows.next().let { rows.getObject(1, UUID::class.java) } }
            }
        }

    /** Agua pura: a goods product of tier 5 000 (Q50.00) with 200 units (200 000 thousandths) worth Q5,200.00 at the first branch. */
    val goods: UUID = product("PRODUCTO", 5_000).also { opening(it, quantity = 200_000, value = 520_000) }

    /** Servicio de seguridad: a service of tier 520 000 (Q5,200.00). */
    val service: UUID = product("SERVICIO", SERVICE_PRICE)

    /** Slice 12d: the services made by [serviceAt], by their base price. */
    private val pricedServices = mutableMapOf<Long, UUID>()

    /**
     * The service a test sells at [price] (cents) at its list price: [service] at its own 520 000, else a service of that base price,
     * made on first use. Since slice 12d a line off its list price needs a supervisor (BR-SAL-023), which these tests are not about;
     * [line] uses it for [service] at another price, and a test of the co-signature names its proof instead.
     */
    fun serviceAt(price: Long): UUID =
        if (price ==
            SERVICE_PRICE
        ) {
            service
        } else {
            pricedServices.getOrPut(price) { product("SERVICIO", price) }
        }

    /** Slice 12d: a supervisor of the company (BR-SAL-023), who co-signs on the others' screens and never signs in here. */
    val supervisor: TestPerson by lazy { TestUsers.createUser(tenant, "price_override.approve") }

    /** UC-AUTH-015: [by]'s co-signature of [purpose] on [subject] (a JSON object), signed by [supervisor]; its id. */
    fun cosign(
        purpose: String,
        subject: String,
        by: TestClient = accountant,
    ): String =
        by
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"$purpose","subject":$subject,"reason":"Autorizado por la gerencia",""" +
                    """"email":"${supervisor.email}","password":"${TestUsers.PASSWORD}"}""",
            ).andExpect(status().isCreated)
            .read("$.id")

    /** A manual discount's co-signature (`SALE_DISCOUNT`). */
    fun discountProof(
        subtotal: Long,
        discount: Long,
        customer: UUID = credit,
        branch: UUID = b1,
        by: TestClient = accountant,
    ): String =
        cosign(
            "SALE_DISCOUNT",
            """{"branchId":"$branch","customerId":"$customer","subtotal":$subtotal,"discount":$discount}""",
            by,
        )

    /** A line's price co-signature (`PRICE_OVERRIDE`). */
    fun priceProof(
        product: UUID,
        quantity: Long,
        unitPrice: Long,
        customer: UUID = credit,
        branch: UUID = b1,
        by: TestClient = accountant,
    ): String =
        cosign(
            "PRICE_OVERRIDE",
            """{"branchId":"$branch","customerId":"$customer","productId":"$product","quantity":$quantity,"unitPrice":$unitPrice}""",
            by,
        )

    val bank: UUID = bankAccount(Codes.BANK, "BI Monetaria", true)
    val closedBank: UUID = bankAccount(Codes.CLOSED_BANK, "BAC Cerrada", false)

    /** A credit customer: limit Q50,000.00, 30 days, no own accounts. */
    val credit: UUID by lazy { customer() }

    // 7d: the seller (VENTAS_AUX) and the accountant (CONTADOR) hold cash.operate, so their cash sales in Caja go through their own
    // open cash session (BR-POS-004), which issue() opens for them on first use ([ensureSession]).
    val seller by lazy { signedIn(tenant, arrayOf(SALE_READ, SALE_CREATE, "customer.read", "product.read", "stock.read", CASH_OPERATE)) }
    val accountant by lazy {
        signedIn(tenant, arrayOf(SALE_READ, SALE_CREATE, "stock_cost.read", "journal.read", "bank.read", CASH_OPERATE))
    }
    val finance by lazy { signedIn(tenant, arrayOf(SALE_READ, SALE_VOID)) }
    val auditor by lazy { signedIn(tenant, arrayOf(SALE_READ)) }
    val closer by lazy { signedIn(tenant, arrayOf("period.read", "period.close")) }

    fun today(): LocalDate = today(clock)

    fun account(code: String): UUID = accounts.getValue(code)

    fun role(
        role: String,
        code: String?,
    ) = owner(
        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', " +
            (code?.let { "'${account(it)}'" } ?: "NULL") +
            ") ON CONFLICT (tenant_id, role) DO UPDATE SET account_id = EXCLUDED.account_id, version = system_account.version + 1",
    )

    fun product(
        kind: String = "PRODUCTO",
        price: Long = 5_000,
        active: Boolean = true,
    ): UUID {
        val id = UUID.randomUUID()
        val n = ++codes
        owner(
            "INSERT INTO product (id, tenant_id, code, name, kind, active) VALUES ('$id', '$tenant', 'P-$n', 'Producto $n', '$kind', $active)",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, $price)",
        )
        return id
    }

    /** Opening stock of [product] at [branch], dated [date], as the seeds write it (owner). */
    fun opening(
        product: UUID,
        branch: UUID = b1,
        quantity: Long = 10_000,
        value: Long = 100_000,
        date: LocalDate = today().minusMonths(1),
    ) = owner(
        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
            "VALUES ('$tenant', '$product', '$branch', '$date', 'APERTURA', $quantity, $value)",
    )

    fun bankAccount(
        ledger: String,
        name: String,
        active: Boolean,
    ): UUID {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                "VALUES ('$id', '$tenant', '$name', 'Banco', 'MONETARIA', '${++codes}', '${account(ledger)}', $active)",
        )
        return id
    }

    /**
     * A customer taken to ACTIVO through its round (or left as [status]), as the owner role: on credit with [limit] and [days], or on
     * cash with [limit] 0; exempt with its document until [validUntil] when given; its own accounts when named by code.
     */
    fun customer(
        limit: Long = 5_000_000,
        days: Int = 30,
        status: String = "ACTIVO",
        validUntil: LocalDate? = null,
        receivables: String? = null,
        sales: String? = null,
        vat: String? = null,
        name: String? = null,
        associate: Boolean = false,
        cui: String? = null,
        segment: String = if (associate) "SOCIO" else "INSTITUCIONAL",
    ): UUID {
        val id = UUID.randomUUID()
        if (segment == "SOCIO") socios += id
        val round = UUID.randomUUID()
        val n = ++codes
        val credit = limit > 0

        fun ref(code: String?) = code?.let { "'${account(it)}'" } ?: "NULL"
        val exemption = validUntil?.let { "true, 'EXE-$n', '$it'" } ?: "false, NULL, NULL"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
            step(round, "SUBMIT"),
            "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                "fiscal_verified, " +
                "credit_enabled, credit_limit, credit_days, vat_exempt, " +
                "exemption_document, exemption_valid_until, receivables_account_id, " +
                "sales_account_id, vat_debit_account_id, segment, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'CLI-2026-${"%06d".format(n)}', " +
                "'PENDIENTE_VALIDACION', '$round', '${name ?: "Cliente $n, S.A."}', " +
                (if (cui == null) "'${5_600_000 + n}', 'NIT', 'EMPRESA'" else "'$cui', 'CUI', 'PERSONA'") +
                ", true, $credit, $limit, " +
                "${if (credit) days else 0}, $exemption, ${ref(
                    receivables,
                )}, ${ref(sales)}, ${ref(vat)}, '$segment', '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}')",
        )
        if (status != "PENDIENTE_VALIDACION") {
            owner(
                step(round, "VALIDATE"),
                "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step(round, "APPROVE"),
                "UPDATE customer SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
        }
        if (status in setOf("INACTIVO", "BLOQUEADO")) {
            owner(
                "UPDATE customer SET status = '$status', stop_reason = 'Prueba', " +
                    "stopped_at = now(), stopped_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE id = '$id'",
            )
        }
        return id
    }

    private fun step(
        round: UUID,
        kind: String,
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
        "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"

    // ---- bodies and actions ---------------------------------------------------------------------------------------------------------

    /**
     * A line's body. [service] at a [unitPrice] of its own and with no [proof] sells [serviceAt] that price at its list price (slice
     * 12d); [proof] is the line's price co-signature.
     */
    fun line(
        product: UUID = goods,
        quantity: Long = 1000,
        unitPrice: Long? = null,
        description: String? = null,
        proof: String? = null,
    ): String {
        val sold = if (product == service && unitPrice != null && proof == null) serviceAt(unitPrice) else product
        return """{"productId":"$sold","quantity":$quantity""" + (unitPrice?.let { ""","unitPrice":$it""" } ?: "") +
            (description?.let { ""","description":"$it"""" } ?: "") + (proof?.let { ""","priceCosignatureId":"$it"""" } ?: "") + "}"
    }

    /** A sale's body; [extra] is added to the header fields. */
    fun body(
        lines: List<String> = listOf(line()),
        customer: UUID = credit,
        condition: String = "CREDITO",
        date: LocalDate = today(),
        branch: UUID = b1,
        discount: Long? = null,
        extra: String = "",
        discountProof: String? = null,
    ): String =
        """{"customerId":"$customer","saleDate":"$date","branchId":"$branch","condition":"$condition",""" +
            (discount?.let { """"discount":$it,""" } ?: "") + (discountProof?.let { """"discountCosignatureId":"$it",""" } ?: "") +
            (if (extra.isEmpty()) "" else "$extra,") +
            """"lines":[${lines.joinToString(",")}]}"""

    /** A cash body for the consumer final. */
    fun cash(
        lines: List<String> = listOf(line()),
        customer: UUID = finalConsumer,
        extra: String = "",
    ) = body(lines, customer, "CONTADO", extra = extra)

    fun issue(
        body: String = body(),
        by: TestClient = accountant,
        key: Map<String, String> = key(),
    ): ResultActions {
        countedBranch(body)?.let { ensureSession(by, it) }
        return by.post(SALES, body, key)
    }

    // ---- cash sessions (7d) ---------------------------------------------------------------------------------------------------------

    /**
     * Whether [issue] and the receipts' record open the author's cash session on first use. A test of the session gate itself
     * (UseCase-POS.md, TC-POS-003-05) turns it off and opens its sessions through the API.
     */
    var autoSession = true
    private val opened = mutableSetOf<Pair<TestClient, UUID>>()

    /** T-PRICE stage 5 (BR-POS-004): the customers of the segment SOCIO this company made, whose credit sales a session counts. */
    private val socios = mutableSetOf<UUID>()

    /**
     * BR-SAL-024: the company's discount rates, as the owner role (no history row: the setting's history is UC-INV-028's own test).
     * The row is made at version 1 and raised by one on each change.
     */
    fun rates(
        socio: Int = 500,
        empleado: Int = 0,
        institucional: Int = 0,
    ) = owner(
        "INSERT INTO price_setting (id, tenant_id, socio_bp, empleado_bp, institucional_bp, created_by, updated_by) " +
            "VALUES ('${UUID.randomUUID()}', '$tenant', $socio, $empleado, $institucional, " +
            "'${UUID.randomUUID()}', '${UUID.randomUUID()}') " +
            "ON CONFLICT (tenant_id) DO UPDATE SET socio_bp = $socio, empleado_bp = $empleado, institucional_bp = $institucional, " +
            "version = price_setting.version + 1",
    )

    /** UC-POS-003 as [by]: a session at [branch] with [float], on [terminal] (by default the person's own at the branch, slice 15b). */
    fun openSession(
        by: TestClient,
        branch: UUID = b1,
        float: Long = 0,
        key: Map<String, String> = key(),
        terminal: UUID = terminalOf(by, branch),
    ): ResultActions = by.post(CASH_SESSIONS, """{"branchId":"$branch","openingFloat":$float,"terminalId":"$terminal"}""", key)

    /**
     * Slice 15b (BR-POS-010): a new active terminal at [branch], written as the owner; a branch that is not this company's gets an
     * id of no terminal (an opening naming it is refused for the branch first).
     */
    @Synchronized
    fun newTerminal(
        branch: UUID,
        code: String = "T${++terminalNo}",
    ): UUID {
        if (query("SELECT id FROM branch WHERE id = ?", branch).isEmpty()) return UUID.randomUUID()
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, created_by, updated_by) " +
                "VALUES ('$id', '$tenant', '$branch', '$code', 'Caja $code', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        return id
    }

    /** The terminal [by] opens their sessions at [branch] on: one per person and branch, made on first use (a replay sends one body). */
    @Synchronized
    fun terminalOf(
        by: TestClient,
        branch: UUID,
    ): UUID = terminals.getOrPut(by to branch) { newTerminal(branch) }

    /**
     * 7d (BR-POS-004): a cash sale in Caja or by card, and a cash receipt, need the author's open session at the branch. Opened once
     * per author and branch through the API (an answer of POS_SESSION_ALREADY_OPEN is as good) and left open, as a cashier's shift.
     */
    fun ensureSession(
        by: TestClient,
        branch: UUID,
    ) {
        if (!autoSession || !opened.add(by to branch)) return
        val status = openSession(by, branch).andReturn().response.status
        check(status == 201 || status == 409 || status == 403) { "opening a cash session answered $status" }
    }

    /**
     * The branch of a body that a session counts (CONTADO in CASH, CARD or, since slice 15b stage 3, MIXED, and since T-PRICE stage
     * 5 a credit sale to a SOCIO), or
     * null; a body that is not JSON counts nothing.
     */
    private fun countedBranch(body: String): UUID? =
        runCatching {
            val json = JsonPath.parse(body)
            val condition = runCatching { json.read<String>("$.condition") }.getOrNull()
            val kind = runCatching { json.read<String?>("$.receivedIn.kind") }.getOrNull() ?: "CASH"
            val socioCredit =
                condition == "CREDITO" && UUID.fromString(json.read<String>("$.customerId")) in socios
            if (socioCredit || (condition == "CONTADO" && kind in setOf("CASH", "CARD", "MIXED"))) {
                UUID.fromString(json.read<String>("$.branchId"))
            } else {
                null
            }
        }.getOrNull()

    /** The open session of [by] at [branch] as UC-POS-001 answers it (`mine=true&status=ABIERTA`), or null. */
    fun openSessionOf(
        by: TestClient,
        branch: UUID = b1,
    ): Map<String, Any?>? =
        JsonPath
            .read<List<Map<String, Any?>>>(
                by.get(CASH_SESSIONS, "mine" to "true", "status" to "ABIERTA", "branchId" to branch.toString()).body(),
                "$.items",
            ).firstOrNull()

    /** An issued sale's id. */
    fun issued(body: String = body()): String = issue(body).andExpect(status().isCreated).read("$.id")

    fun sale(id: String): ResultActions = accountant.get("$SALES/$id")

    fun version(id: String): Long = sale(id).read<Number>("$.version").toLong()

    fun felStatus(id: String): String = sale(id).read("$.felStatus")

    fun void(
        id: String,
        reason: String = "Se facturó al cliente equivocado",
        version: Long = version(id),
        by: TestClient = finance,
        key: Map<String, String> = key(),
    ): ResultActions = by.post("$SALES/$id/void", """{"reason":"$reason"${goodsSaid(id)}}""", ifMatch(version) + key)

    /**
     * UC-SAL-004 E23: the goods field a void of [id] needs, to follow `reason` in its body: the goods never left, which asks no
     * receipt. Read from the lines, which never change, so a replay sends the same body.
     */
    fun goodsSaid(id: String): String =
        if (query("SELECT 1 AS n FROM sale_line WHERE sale_id::text = ? AND product_kind = 'PRODUCTO' LIMIT 1", id).isEmpty()) {
            ""
        } else {
            NEVER_LEFT
        }

    fun balance(customer: UUID = credit): Long =
        (query("SELECT balance FROM customer_balance WHERE customer_id = ?", customer).singleOrNull()?.get("balance") as Long?) ?: 0

    fun drift(): List<Map<String, Any?>> = query("SELECT * FROM customer_balance_drift()")

    fun entries(sale: String): List<Map<String, Any?>> =
        query(
            "SELECT id, number, type, origin, status, entry_date, document_type, document_purpose, reference, concept, total, " +
                "reversed_by FROM journal_entry WHERE document_id = ?::uuid ORDER BY document_purpose DESC",
            sale,
        )

    fun entryLines(entry: Any?): List<Map<String, Any?>> =
        query(
            "SELECT l.line_no, a.code, l.debit, l.credit, l.branch_id, l.cost_center_id FROM journal_entry_line l JOIN account a " +
                "ON a.id = l.account_id WHERE l.entry_id = ? ORDER BY l.line_no",
            entry,
        )

    fun movements(sale: String): List<Map<String, Any?>> =
        query(
            "SELECT product_id, branch_id, sequence, movement_date, kind, " +
                "quantity_in, quantity_out, value_in, value_out, document_number " +
                "FROM stock_movement WHERE document_id = ?::uuid ORDER BY sequence",
            sale,
        )

    fun outbox(sale: String): List<Map<String, Any?>> =
        query(
            "SELECT action, attempts, last_error, claimed_until, next_attempt_at, done_at FROM sale_fel_outbox WHERE sale_id = ?::uuid " +
                "ORDER BY created_at, action",
            sale,
        )

    fun stockOf(
        product: UUID = goods,
        branch: UUID = b1,
    ): Pair<Long, Long> =
        query("SELECT quantity, value FROM stock_balance WHERE product_id = ? AND branch_id = ?", product, branch)
            .singleOrNull()
            ?.let { (it["quantity"] as Long) to (it["value"] as Long) } ?: (0L to 0L)

    fun counter(
        type: String,
        year: Int = today().year,
    ): Long? =
        query("SELECT last_value FROM number_sequence WHERE type = ? AND year = ?", type, year).singleOrNull()?.get("last_value") as Long?

    fun saleCount(): Long = query("SELECT count(*) AS n FROM sale").single()["n"] as Long

    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
    }

    /** The message of the failure of [sql] run as the owner in one committed transaction, or null when it succeeds. */
    fun ownerError(vararg sql: String): String? = runCatching { owner(*sql) }.exceptionOrNull()?.message

    fun query(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = TestTenants.query(tenant, sql, *parameters)

    fun idOf(client: TestClient): UUID = UUID.fromString(client.get("/api/v1/me").read<String>("$.user.id"))

    fun closePeriod(
        year: Int,
        month: Int,
    ) = owner(
        "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', version = version + 1 " +
            "WHERE year = $year AND month = $month",
    )

    /** The single number [sql] answers, run as the application role with the tenant bound (RLS alone decides), rolled back. */
    fun appCount(sql: String): Long =
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                connection.createStatement().use { st ->
                    st.executeQuery(sql).use {
                        it.next()
                        it.getLong(1)
                    }
                }
            } finally {
                connection.rollback()
            }
        }

    /** The SQLState of [sql] run as the application role with the tenant bound, rolled back; null when it succeeds. */
    fun asApp(sql: String): String? =
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                runCatching {
                    connection.createStatement().use {
                        it.execute(
                            sql,
                        )
                    }
                }.exceptionOrNull()?.let { (it as SQLException).sqlState }
            } finally {
                connection.rollback()
            }
        }
}

/** The simulated certifier's state between tests: back to success, the counts at zero. */
internal fun SimulatedFelCertifier.ready(): SimulatedFelCertifier = also { it.reset() }
