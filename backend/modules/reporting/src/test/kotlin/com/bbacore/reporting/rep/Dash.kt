package com.bbacore.reporting.rep

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * The codes the dashboards' gates read, of each seeded profile (`db/seeds/020_demo_profiles.sql`, PERMISSIONS.md, "Seeded profiles"),
 * copied by hand: the backend's tests do not read the seeds' SQL (ADR-0013), and a profile's other codes change no gate.
 */
internal object Profiles {
    val VENTAS_AUX = arrayOf("cash.operate", "customer.read", "sale.create", "sale.read", "stock.read")
    val CAJERO =
        arrayOf(
            "cash.operate",
            "customer.read",
            "receipt.create",
            "receipt.read",
            "sale.create",
            "sale.read",
            "stock.read",
            "stock_adjustment.read",
        )
    val COMPRAS_AUX =
        arrayOf(
            "purchase_order.create",
            "purchase_order.read",
            "stock.read",
            "stock_adjustment.read",
            "stock_transfer.create",
            "stock_transfer.read",
            "supplier.read",
            "supplier_invoice.read",
        )
    val COMPRAS_REV =
        arrayOf(
            "purchase_order.read",
            "purchase_order.review",
            "stock.read",
            "stock_adjustment.approve",
            "stock_adjustment.read",
            "supplier.read",
            "supplier.review",
            "supplier_invoice.read",
        )
    val LOG_GER =
        arrayOf(
            "budget.read",
            "purchase_order.approve",
            "purchase_order.read",
            "stock.read",
            "stock_adjustment.approve",
            "stock_adjustment.read",
            "stock_cost.read",
            "stock_transfer.approve",
            "stock_transfer.create",
            "stock_transfer.read",
            "supplier.approve",
            "supplier.read",
            "supplier_invoice.approve",
            "supplier_invoice.read",
        )
    val CONTADOR =
        arrayOf(
            "customer_refund.read",
            "budget.prepare",
            "budget.read",
            "cash.operate",
            "cash.read",
            "fixed_asset.move",
            "fixed_asset.read",
            "customer.read",
            "dte_import.create",
            "dte_import.read",
            "payment.read",
            "period.read",
            "purchase_order.read",
            "report.read",
            "sale.create",
            "sale.read",
            "stock.read",
            "stock_adjustment.read",
            "stock_cost.read",
            "stock_transfer.read",
            "supplier.read",
            "supplier_invoice.read",
        )
    val TESORERIA =
        arrayOf(
            "customer_refund.read",
            "bank.read",
            "cash.operate",
            "cash.read",
            "customer.read",
            "dte_import.read",
            "payment.read",
            "report.read",
            "sale.read",
            "supplier.read",
            "supplier_invoice.read",
        )
    val FIN_GER =
        arrayOf(
            "customer_refund.approve",
            "customer_refund.read",
            "bank.read",
            "budget.approve",
            "budget.read",
            "cash.read",
            "fixed_asset.move",
            "fixed_asset.read",
            "import_file.approve",
            "import_file.read",
            "payment.approve",
            "payment.read",
            "period.close",
            "period.read",
            "period.reopen",
            "purchase_order.read",
            "report.read",
            "sale.read",
            "sale.void",
            "stock.read",
            "stock_adjustment.approve",
            "stock_adjustment.read",
            "stock_cost.read",
            "stock_transfer.read",
            "supplier_invoice.read",
            "expense_report.approve",
            "advance.read",
            "supplier_regularisation.approve",
        )
    val AUDITOR =
        arrayOf(
            "customer_refund.read",
            "bank.read",
            "budget.read",
            "cash.read",
            "customer.read",
            "dte_import.read",
            "payment.read",
            "period.read",
            "purchase_order.read",
            "report.read",
            "sale.read",
            "stock.read",
            "stock_adjustment.read",
            "stock_cost.read",
            "stock_transfer.read",
            "supplier.read",
            "supplier_invoice.read",
        )
    val ADMIN =
        arrayOf(
            "customer_refund.approve",
            "customer_refund.read",
            "bank.read",
            "billing.read",
            "billing.review",
            "budget.approve",
            "budget.prepare",
            "budget.read",
            "cash.operate",
            "cash.read",
            "fixed_asset.move",
            "fixed_asset.read",
            "customer.approve",
            "customer.read",
            "customer.review",
            "dte_import.create",
            "dte_import.read",
            "import_file.approve",
            "import_file.read",
            "payment.approve",
            "payment.read",
            "payroll.approve",
            "payroll.pay",
            "payroll.read",
            "payroll.review",
            "payroll.validate",
            "payroll_change.approve",
            "period.close",
            "period.read",
            "period.reopen",
            "purchase_order.approve",
            "purchase_order.approve_unlimited",
            "purchase_order.create",
            "purchase_order.read",
            "purchase_order.review",
            "report.read",
            "sale.create",
            "sale.read",
            "sale.void",
            "stock.read",
            "stock_adjustment.approve",
            "stock_adjustment.read",
            "stock_cost.read",
            "stock_transfer.approve",
            "stock_transfer.create",
            "stock_transfer.read",
            "supplier.approve",
            "supplier.read",
            "supplier.review",
            "supplier_invoice.approve",
            "supplier_invoice.read",
            "expense_report.approve",
            "advance.read",
            "supplier_regularisation.approve",
        )
}

internal fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

internal fun ifMatch(version: Any) = mapOf("If-Match" to "\"$version\"")

internal fun ResultActions.json(): String = andExpect(status().isOk).andReturn().response.contentAsString

/**
 * A company for the dashboards' tests (UC-REP-003..006): the V41 chart, 2025 and 2026 opened, a branch in a region, the system
 * accounts a sale, a receipt and a supplier invoice post to, written as the owner role as the other reporting fixtures write them
 * ([Purchases], `fin.SalesBookApiTest`); its documents through their modules' APIs, unless a test says otherwise.
 */
internal class Dash(
    private val signIn: (UUID, Array<out String>) -> TestClient,
    private val today: () -> LocalDate,
    /** When the owner's rounds and steps happen: the application's clock in a test whose endpoints act on them. */
    private val now: () -> java.time.Instant = { java.time.Instant.now() },
) {
    val tenant: UUID = TestTenants.create()
    val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
    private val region: UUID = TestDimensions.region(tenant, "01")
    val branch: UUID = TestDimensions.branch(tenant, region, "0101")
    val branch2: UUID = TestDimensions.branch(tenant, region, "0102")
    val periods: Map<Int, Map<Int, UUID>> = mapOf(2025 to LedgerSeed.openYear(tenant, 2025), 2026 to LedgerSeed.openYear(tenant, 2026))
    private var n = 100

    init {
        listOf(
            "CASH" to CASH,
            "RECEIVABLES" to "112010102",
            "SALES" to "411010201",
            "VAT_DEBIT" to "211020201",
            "COST_OF_SALES" to "511010101",
            "INVENTORY" to INVENTORY,
            "VAT_CREDIT" to "112020101",
            "SUPPLIERS" to SUPPLIERS,
        ).forEach { (role, code) ->
            owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${id(code)}')")
        }
    }

    fun id(code: String): UUID = accounts.getValue(code)

    fun client(vararg codes: String): TestClient = signIn(tenant, codes)

    /** The user id of [client]'s session in this company. */
    fun userId(client: TestClient): UUID = UUID.fromString(JsonPath.read(client.get("/api/v1/me").json(), "$.user.id"))

    fun owner(vararg sql: String) {
        TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
    }

    fun query(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = TestTenants.query(tenant, sql, *parameters)

    // ---- the journal ----------------------------------------------------------------------------------------------

    val poster: TestClient by lazy { client("journal.post", "journal.read") }
    private val voider: TestClient by lazy { client("journal.read", "journal.void") }

    /** Posts [amount] cents from [credit] to [debit] on [date]; the entry's id. */
    fun post(
        date: String,
        debit: String,
        credit: String,
        amount: Long,
        costCenter: UUID? = null,
        businessLine: UUID? = null,
    ): UUID {
        val dimensions =
            (costCenter?.let { ""","costCenterId":"$it"""" } ?: "") + (businessLine?.let { ""","businessLineId":"$it"""" } ?: "")
        val body =
            """{"date":"$date","concept":"Asiento de prueba","reference":null,"lines":[""" +
                """{"accountId":"${id(debit)}","description":null,"debit":$amount,"credit":0$dimensions},""" +
                """{"accountId":"${id(credit)}","description":null,"debit":0,"credit":$amount$dimensions}]}"""
        return UUID.fromString(
            JsonPath.read(poster.post("/api/v1/journal-entries", body, key()).andExpect(status().isCreated).body(), "$.id"),
        )
    }

    fun void(entry: UUID) {
        voider.post("/api/v1/journal-entries/$entry/void", """{"reason":"prueba"}""", ifMatch(1)).andExpect(status().isOk)
    }

    // ---- stock ----------------------------------------------------------------------------------------------------

    /** A product of [kind] with a price tier at [price] cents and a [minimum] in thousandths. */
    fun product(
        kind: String = "PRODUCTO",
        price: Long = 11_200,
        minimum: Long = 0,
    ): UUID {
        val id = UUID.randomUUID()
        val k = ++n
        owner(
            "INSERT INTO product (id, tenant_id, code, name, kind, minimum) VALUES ('$id', '$tenant', 'P-$k', 'Producto $k', '$kind', $minimum)",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, $price)",
        )
        return id
    }

    /** [product] deactivated, as UC-INV-005 does (after its stock: an opening refuses an inactive product). */
    fun deactivate(product: UUID) = owner("UPDATE product SET active = false, version = version + 1 WHERE id = '$product'")

    /** An opening of [quantity] thousandths worth [value] cents of [product] at [branch] on [date]: the stock's trigger books it. */
    fun opening(
        product: UUID,
        quantity: Long,
        value: Long,
        date: LocalDate,
        branch: UUID = this.branch,
    ) = owner(
        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
            "VALUES ('$tenant', '$product', '$branch', '$date', 'APERTURA', $quantity, $value)",
    )

    // ---- sales and receipts ---------------------------------------------------------------------------------------

    val service: UUID by lazy { product("SERVICIO") }
    val seller: TestClient by lazy { client("sale.read", "sale.create") }
    val finance: TestClient by lazy { client("sale.read", "sale.void", "receipt.read", "receipt.void") }
    val treasurer: TestClient by lazy { client("receipt.read", "receipt.create", "bank.read", "sale.read", "customer.read") }

    /** An active credit customer, taken through its approval round as the owner role. */
    val customer: UUID by lazy {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val k = ++n
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '$tenant', " +
                "'CUSTOMER', '$id', 1, '${now()}')",
            step(round, "SUBMIT"),
            "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, customer_type, fiscal_verified, " +
                "credit_enabled, credit_limit, credit_days, vat_exempt, segment, created_by, updated_by) VALUES ('$id', '$tenant', " +
                "'CLI-2026-${"%06d".format(k)}', 'PENDIENTE_VALIDACION', '$round', 'Cliente $k, S.A.', '${5_700_000 + k}', 'EMPRESA', " +
                "true, true, 99999999999, 30, false, 'INSTITUCIONAL', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            step(round, "VALIDATE"),
            "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step(round, "APPROVE"),
            "UPDATE customer SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        id
    }

    /** Slice 12d: a service per price sold, so each sale is at its list price (BR-SAL-023: another price needs a supervisor). */
    private val services = mutableMapOf<Long, UUID>()

    /** A credit sale of one service line of [cents] (IVA included) on [date], at the list price of a service of that price; its id. */
    fun sale(
        cents: Long = 11_200,
        date: LocalDate = today(),
        by: TestClient = seller,
    ): String =
        JsonPath.read(
            by
                .post(
                    "/api/v1/sales",
                    """{"customerId":"$customer","saleDate":"$date","branchId":"$branch","condition":"CREDITO",""" +
                        """"lines":[{"productId":"${services.getOrPut(cents) { product("SERVICIO", cents) }}","quantity":1000,""" +
                        """"unitPrice":$cents}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .body(),
            "$.id",
        )

    fun voidSale(id: String): ResultActions {
        val page = finance.get("/api/v1/sales/$id").json()
        val version = JsonPath.read<Number>(page, "$.version")
        // UC-SAL-004 E23: a void of goods says what happened to them.
        val goods = if (JsonPath.read(page, "$.voidReturnsGoods")) ",\"goodsOutcome\":\"NO_SALIO\"" else ""
        return finance.post("/api/v1/sales/$id/void", """{"reason":"Error de facturación"$goods}""", ifMatch(version) + key())
    }

    /** A bank account on the ledger account [code], active or not, written as the owner role. */
    fun bankAccount(
        code: String,
        active: Boolean = true,
    ): UUID {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                "VALUES ('$id', '$tenant', 'Cuenta ${++n}', 'Banco', 'MONETARIA', '${n}0', '${id(code)}', $active)",
        )
        return id
    }

    val bank: UUID by lazy { bankAccount("111020101") }

    /** A receipt by transfer into [bank] collecting [cents] of sale [sale] on [date]; its id. */
    fun receipt(
        sale: String,
        cents: Long,
        date: LocalDate = today(),
    ): String =
        JsonPath.read(
            treasurer
                .post(
                    "/api/v1/receipts",
                    """{"customerId":"$customer","receiptDate":"$date","form":"TRANSFERENCIA","bankAccountId":"$bank",""" +
                        """"reference":"TRF-${++n}","amount":$cents,"applications":[{"saleId":"$sale","amount":$cents}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .body(),
            "$.id",
        )

    fun voidReceipt(id: String) {
        val version = JsonPath.read<Number>(finance.get("/api/v1/receipts/$id").json(), "$.version")
        finance
            .post(
                "/api/v1/receipts/$id/void",
                """{"reason":"Se aplicó al cliente equivocado"}""",
                ifMatch(version),
            ).andExpect(status().isOk)
    }

    // ---- suppliers and their invoices -----------------------------------------------------------------------------

    val accountant: TestClient by lazy {
        client("supplier_invoice.read", "supplier_invoice.post", "dte_import.create", "dte_import.read", "supplier.read")
    }

    /** An active supplier taken through its approval round as the owner role (as [Purchases]); [status] other than active stops early. */
    fun supplier(nit: String = "${4_000_000 + n + 1}"): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val k = ++n
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, '${now()}')",
            step(round, "SUBMIT"),
            supplierInsert(id, round, k, nit, "PENDIENTE_VALIDACION"),
            step(round, "VALIDATE"),
            "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
            step(round, "APPROVE"),
            "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
        )
        return id
    }

    fun supplierInsert(
        id: UUID,
        round: UUID,
        k: Int,
        nit: String,
        status: String,
    ) = "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
        "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, credit_days, " +
        "debit_account_id, bank_name, bank_account_number, bank_verified, fiscal_verified, legal_docs_reviewed, " +
        "due_diligence_done, conflict_of_interest_reviewed, created_by, updated_by) " +
        "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(k)}', '$status', '$round', 'Proveedor $k, S.A.', '$nit', " +
        "'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', 30, '${id(EXPENSE)}', " +
        "'Banco Industrial', '000-654321-$k', true, true, true, true, true, '${UUID.randomUUID()}', '${UUID.randomUUID()}')"

    fun nextCode(): Int = ++n

    val supplier: UUID by lazy { supplier() }

    fun nitOf(supplier: UUID): String = query("SELECT nit FROM supplier WHERE id = ?", supplier).single()["nit"] as String

    /** A posted supplier invoice of one GASTO line of [cents] dated [date]; its id. */
    fun invoice(
        cents: Long,
        date: LocalDate = today(),
        supplier: UUID = this.supplier,
        series: String = "A",
        number: String = dte(),
        dteType: String = "FACT",
        by: TestClient = accountant,
    ): String =
        JsonPath.read(
            by
                .post(
                    "/api/v1/supplier-invoices",
                    """{"supplierId":"$supplier","dteType":"$dteType","dteSeries":"$series","dteNumber":"$number",""" +
                        """"invoiceDate":"$date",""" +
                        """"branchId":"$branch","vatCredit":true,"lines":[{"kind":"GASTO","description":"Servicio",""" +
                        """"accountId":"${id(EXPENSE)}","quantity":1000,"unitPrice":$cents}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .body(),
            "$.id",
        )

    // ---- received DTEs --------------------------------------------------------------------------------------------

    fun dteRow(
        nit: String,
        series: String,
        number: String,
        date: LocalDate,
        type: String = "FACT",
    ) = """{"issuerNit":"$nit","issuerName":"Emisor","dteType":"$type","series":"$series","number":"$number","authorization":null,""" +
        """"issueDate":"$date","satStatus":"VIGENTE","currency":"GTQ","total":112000,"vat":12000,"idp":null}"""

    /** A batch of [rows] imported by the accountant (UC-INT-002); its id. */
    fun dteBatch(rows: List<String>): String =
        JsonPath.read(
            accountant
                .post(
                    "/api/v1/dte-batches",
                    """{"source":"CSV","fileName":"DTE-${++n}.csv","omittedRows":0,"rows":[${rows.joinToString(",")}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .body(),
            "$.id",
        )

    fun alertCount(batch: String): Int = JsonPath.read(accountant.get("/api/v1/dte-batches/$batch").json(), "$.counts.alert")

    /** Moves batch [batch]'s import to [at] (its user triggers off for that one statement, as the owner). */
    fun importedAt(
        batch: String,
        at: java.time.Instant,
    ) = owner(
        "ALTER TABLE dte_import_batch DISABLE TRIGGER USER",
        "UPDATE dte_import_batch SET created_at = '$at' WHERE id = '$batch'",
        "ALTER TABLE dte_import_batch ENABLE TRIGGER USER",
    )

    // ---- approval rounds written as the owner ---------------------------------------------------------------------

    fun step(
        round: UUID,
        kind: String,
        actor: UUID = UUID.randomUUID(),
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$tenant', '$round', '$kind', '$actor', " +
        "'${now()}')"

    /** An open round of [type] on a new subject, submitted by [submitter], with [more] steps (kind to actor) after it; its id. */
    fun openRound(
        type: String,
        submitter: UUID,
        vararg more: Pair<String, UUID>,
    ): UUID {
        val round = UUID.randomUUID()
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', '$type', '${UUID.randomUUID()}', 1, '${now()}')",
            step(round, "SUBMIT", submitter),
            *more.map { (kind, actor) -> step(round, kind, actor) }.toTypedArray(),
        )
        return round
    }

    /**
     * A cash session of [cashier] counted by [closedBy] and waiting for review, closed on [closeDate] (the owner, triggers off); its
     * id.
     */
    fun sessionInReview(
        cashier: UUID,
        closedBy: UUID,
        closeDate: LocalDate = today(),
    ): UUID {
        val k = ++n
        val id = UUID.randomUUID()
        owner(
            "ALTER TABLE cash_session DISABLE TRIGGER USER",
            "INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, status, " +
                "cash_sales, cash_receipts, card_sales, deposits, expected_cash, counted_cash, difference, close_notes, " +
                "closed_at, closed_by, " +
                "close_date, created_by, updated_by) VALUES ('$id', '$tenant', 'CAJ-${closeDate.year}-${"%06d".format(
                    k,
                )}', " +
                "'$branch', '$cashier', '$closeDate', now(), 0, 'EN_REVISION', 10000, 0, 0, 0, 10000, 0, -10000, 'Faltante', now(), " +
                "'$closedBy', '$closeDate', '$cashier', '$closedBy')",
            "ALTER TABLE cash_session ENABLE TRIGGER USER",
        )
        return id
    }

    companion object {
        const val CASH = "111010101"
        const val SUPPLIERS = "211010101"
        const val CAPITAL = "311010101"
        const val SALES = "411010101"
        const val DISCOUNT = "411010501"
        const val OTHER_INCOME = "421010101"
        const val COST = "511010101"
        const val SALARIES = "612010101"
        const val FINANCIAL = "613010101"
        const val INVENTORY = "113010201"
        const val EXPENSE = "612010109"
        private val counter = AtomicInteger()

        fun dte(): String = "R${System.nanoTime() % 1_000_000_000}${counter.incrementAndGet()}"
    }
}

private fun ResultActions.body(): String = andReturn().response.contentAsString
