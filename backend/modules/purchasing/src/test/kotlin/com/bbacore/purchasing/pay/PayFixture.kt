package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.PurchasingCompany
import com.bbacore.purchasing.pur.body
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.MutableClock
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal const val INVOICES = "/api/v1/supplier-invoices"
internal const val PAYABLES = "/api/v1/payables"
internal const val OPEN_ORDERS = "/api/v1/purchase-orders/open-for-invoice"
internal const val INV_READ = "supplier_invoice.read"
internal const val INV_POST = "supplier_invoice.post"
internal const val INV_VOID = "supplier_invoice.void"
internal const val PAY_READ = "payment.read"

/** The V41 accounts the tests use. */
internal object Codes {
    const val CASH = "111010101"
    const val BANK = "111020101"
    const val OTHER_BANK = "111020102"
    const val CLOSED_BANK = "111020103"
    const val RECEIVABLES = "112010102"
    const val VAT_CREDIT = "112020101"
    const val OTHER_VAT = "112020105"
    const val INVENTORY = "113010201"
    const val SUPPLIERS = "211010101"
    const val ISR_WITHHELD = "211020204"
    const val SUPPLIERS_SIBLING = "211010102"
    const val OTHER_PAYABLES = "211010104"
    const val EXPENSE = "612010109"
    const val OTHER_EXPENSE = "612010110"
    const val GROUP = "6120101"
}

/** Equipo de computación, the asset account of the class [PayCompany.assetClass] writes. */
internal const val FIXED_ASSET = "121010103"

private val dteCounter = AtomicInteger()

/** A DTE number unique to the run. */
internal fun dte(): String = "D${System.nanoTime() % 1_000_000_000}${dteCounter.incrementAndGet()}"

/**
 * A company that records supplier invoices: the purchasing company of 6b (branches, cost centre, an active supplier, two
 * products, its buyers and approvers) with the V41 chart, the year's periods, the system accounts and two bank accounts, all
 * written as the owner role, and the people of UC-PAY, each signed in on first use.
 */
internal class PayCompany(
    private val clock: Clock,
    private val signedIn: (UUID, Array<out String>) -> TestClient,
    roles: Boolean = true,
    // Every year of the last 100 days, so invoices dated back that far post in January too.
    years: List<Int> = (today(clock).minusDays(100).year..today(clock).year).toList(),
) {
    val po = PurchasingCompany(clock, signedIn)
    val tenant: UUID get() = po.tenant
    val b1: UUID get() = po.b1
    val b2: UUID get() = po.b2
    val cc: UUID get() = po.cc
    val accounts: Map<String, UUID> = LedgerSeed.chart(tenant)
    val periods: Map<Int, Map<Int, UUID>> = years.associateWith { LedgerSeed.openYear(tenant, it) }
    private var codes = 100

    init {
        if (roles) {
            role("CASH", Codes.CASH)
            role("BANK", Codes.BANK)
            role("RECEIVABLES", Codes.RECEIVABLES)
            role("VAT_CREDIT", Codes.VAT_CREDIT)
            role("INVENTORY", Codes.INVENTORY)
            role("SUPPLIERS", Codes.SUPPLIERS)
            role("ISR_WITHHELD", Codes.ISR_WITHHELD)
        }
    }

    /** The bank accounts: `111020101` active, `111020102` active, `111020103` inactive. */
    val bank: UUID = bankAccount(Codes.BANK, "BI Monetaria", true)
    val otherBank: UUID = bankAccount(Codes.OTHER_BANK, "BAC Monetaria", true, "BAC")
    val closedBank: UUID = bankAccount(Codes.CLOSED_BANK, "BAC Dólares", false)

    /** The purchasing company's active supplier: GENERAL_12, UTILIDADES, no withholding, 30 credit days, no limit. */
    val supplier: UUID get() = po.supplier
    val p1: UUID get() = po.p1
    val p2: UUID get() = po.p2

    val accountant by lazy { signedIn(tenant, arrayOf(INV_READ, INV_POST)) }
    val finance by lazy { signedIn(tenant, arrayOf(INV_READ, INV_VOID)) }
    val reader by lazy { signedIn(tenant, arrayOf(INV_READ)) }
    val treasurer by lazy { signedIn(tenant, arrayOf(PAY_READ)) }
    val logistics by lazy { signedIn(tenant, arrayOf("supplier.read", "supplier.block")) }

    fun today(): LocalDate = today(clock)

    fun account(code: String): UUID = accounts.getValue(code)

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
            "VALUES ('$tenant', '$code', 'Clase $code', 3333, '${account(asset)}', '${account(accumulated)}', '${account(expense)}')",
    )

    fun role(
        role: String,
        code: String?,
    ) = owner(
        "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', " +
            (code?.let { "'${account(it)}'" } ?: "NULL") +
            ") ON CONFLICT (tenant_id, role) DO UPDATE SET account_id = EXCLUDED.account_id, " +
            "version = system_account.version + 1",
    )

    fun bankAccount(
        ledger: String,
        name: String,
        active: Boolean,
        bankCode: String? = "BI",
    ): UUID {
        val id = UUID.randomUUID()
        owner(
            "INSERT INTO bank_account (id, tenant_id, name, bank_name, bank_code, account_type, account_number, " +
                "ledger_account_id, active) " +
                "VALUES ('$id', '$tenant', '$name', 'Banco', ${bankCode?.let { "'$it'" } ?: "NULL"}, 'MONETARIA', '${++codes}', '${account(
                    ledger,
                )}', $active)",
        )
        return id
    }

    /**
     * A supplier taken to ACTIVO through its round (or left as [status] `PENDIENTE_VALIDACION`), with the terms an invoice reads, as
     * the owner role.
     */
    fun supplier(
        status: String = "ACTIVO",
        vatRegime: String = "GENERAL_12",
        isrRegime: String = "UTILIDADES",
        mode: String = "NO_APLICA",
        paidDirectly: Boolean = false,
        creditLimit: Long = 0,
        creditDays: Int = 30,
        payables: String? = null,
        vat: String? = null,
        debit: String? = null,
        method: String = "CHEQUE",
        bankVerified: Boolean = false,
        beneficiary: String? = null,
        origin: String = "LOCAL",
        fiscalVerified: Boolean = true,
        bankCode: String? = "BI",
    ): UUID {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val n = ++codes

        fun ref(code: String?) = code?.let { "'${account(it)}'" } ?: "NULL"
        owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
            step(round, "SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, origin, country, foreign_tax_id, " +
                "isr_regime, vat_regime, " +
                "isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, bank_account_type, " +
                "credit_limit, " +
                "credit_days, payables_account_id, vat_credit_account_id, debit_account_id, bank_name, bank_code, bank_account_number, " +
                "beneficiary, bank_verified, fiscal_verified, legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed, " +
                "created_by, updated_by) " +
                "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(n)}', 'PENDIENTE_VALIDACION', '$round', 'Proveedor $n, S.A.', " +
                // Slice T-SUP: a supplier from abroad has a foreign tax id and a country instead of a NIT (BR-SUP-022).
                (if (origin == "LOCAL") "'${2000 + n}', 'LOCAL', 'GT', NULL, " else "NULL, 'EXTERIOR', 'US', 'EXT$n', ") +
                "'$isrRegime', '${if (origin == "LOCAL") vatRegime else "NO_APLICA"}', '$mode', $paidDirectly, 'INVENTARIO', 'GTQ', " +
                "'$method', 'MONETARIA', " +
                "$creditLimit, $creditDays, ${ref(
                    payables,
                )}, ${ref(vat)}, ${ref(debit)}, 'Banco Industrial', ${bankCode?.let { "'$it'" } ?: "NULL"}, '000-654321-$n', " +
                "${beneficiary?.let { "'$it'" } ?: "NULL"}, $bankVerified, $fiscalVerified, true, true, true, " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        if (status != "PENDIENTE_VALIDACION") {
            owner(
                step(round, "VALIDATE"),
                "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step(round, "APPROVE"),
                "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
        }
        if (status in setOf("INACTIVO", "BLOQUEADO")) po.stopSupplier(id, status)
        return id
    }

    private fun step(
        round: UUID,
        kind: String,
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
        "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"

    fun product(kind: String = "PRODUCTO"): UUID = po.product(kind)

    fun owner(vararg sql: String) = po.owner(*sql)

    fun ownerState(vararg sql: String): String? = po.ownerState(*sql)

    fun query(
        sql: String,
        vararg parameters: Any?,
    ): List<Map<String, Any?>> = po.query(sql, *parameters)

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

    // ---- bodies --------------------------------------------------------------------------------------------------------------

    fun expense(
        cents: Long,
        account: String = Codes.EXPENSE,
        quantity: Long = 1000,
        description: String = "Servicio",
        orderLine: Int? = null,
        kind: String = "GASTO",
    ) = """{"kind":"$kind",""" + (orderLine?.let { """"orderLineNo":$it,""" } ?: "") +
        """"description":"$description","accountId":"${account(account)}","quantity":$quantity,"unitPrice":$cents}"""

    fun inventory(
        product: UUID,
        quantity: Long = 1000,
        unitPrice: Long = 1120,
        orderLine: Int? = null,
    ) = """{"kind":"INVENTARIO",""" + (orderLine?.let { """"orderLineNo":$it,""" } ?: "") +
        """"productId":"$product","quantity":$quantity,"unitPrice":$unitPrice}"""

    /** A record's body; [extra] is added to the header fields. */
    fun body(
        lines: List<String> = listOf(expense(112_000)),
        supplier: UUID = this.supplier,
        series: String = "A1",
        number: String = dte(),
        date: LocalDate = today(),
        branch: UUID = b1,
        vatCredit: Boolean = true,
        order: String? = null,
        extra: String = "",
        dteType: String = "FACT",
    ): String =
        """{"supplierId":"$supplier","dteType":"$dteType","dteSeries":"$series","dteNumber":"$number","invoiceDate":"$date",""" +
            """"branchId":"$branch","vatCredit":$vatCredit,""" + (order?.let { """"purchaseOrderId":"$it",""" } ?: "") +
            (if (extra.isEmpty()) "" else "$extra,") + """"lines":[${lines.joinToString(",")}]}"""

    fun record(
        body: String = body(),
        by: TestClient = accountant,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(INVOICES, body, key)

    /** A recorded invoice's id. */
    fun recorded(body: String = body()): String = record(body).andExpect(status().isCreated).read("$.id")

    /**
     * An invoice recorded on [date], a day before today: the clock moved to noon of [date] in Guatemala for the record, by a recorder
     * signed in then, and moved back (a record as it happened that day; BR-PAY-007 counts a posted invoice from its invoice date).
     */
    fun recordedOn(
        date: LocalDate,
        body: String,
    ): String {
        val mutable = clock as MutableClock
        val back = mutable.instant()
        mutable.setTo(date.atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())
        try {
            return record(body, by = signedIn(tenant, arrayOf(INV_READ, INV_POST))).andExpect(status().isCreated).read("$.id")
        } finally {
            mutable.setTo(back)
        }
    }

    fun version(id: String): Long = reader.get("$INVOICES/$id").read<Number>("$.version").toLong()

    fun void(
        id: String,
        reason: String = "Registrada por error",
        version: Long = version(id),
        by: TestClient = finance,
    ): ResultActions = by.post("$INVOICES/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    fun voided(id: String) = void(id).andExpect(status().isOk)

    fun balance(supplier: UUID = this.supplier): Long =
        (query("SELECT balance FROM supplier_balance WHERE supplier_id = ?", supplier).singleOrNull()?.get("balance") as Long?) ?: 0

    fun drift(): List<Map<String, Any?>> = query("SELECT * FROM supplier_balance_drift()")

    /** An approved level-1 order of [supplier] with [lines] (the purchase-order bodies of PurchasingCompany). */
    fun approvedOrder(
        lines: List<String>,
        supplier: UUID = this.supplier,
        orderDate: LocalDate = today(),
    ): String {
        val id = po.create(po.body(lines, supplier = supplier, orderDate = orderDate)).andExpect(status().isCreated).read<String>("$.id")
        po.submit(id).andExpect(status().isOk)
        po.review(id).andExpect(status().isOk)
        return id
    }

    fun orderStatus(id: String): String = po.status(id)

    fun orderVersion(id: String): Long = po.version(id)

    fun entryOf(invoice: String): Map<String, Any?> =
        query("SELECT * FROM journal_entry WHERE document_id = ?::uuid AND origin = 'PURCHASING'", invoice).single()

    fun entryLines(entry: Any?): List<Map<String, Any?>> =
        query(
            "SELECT l.line_no, a.code, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id " +
                "FROM journal_entry_line l JOIN account a ON a.id = l.account_id WHERE l.entry_id = ? ORDER BY l.line_no",
            entry,
        )

    fun movements(invoice: String): List<Map<String, Any?>> =
        query(
            "SELECT product_id, branch_id, sequence, movement_date, kind, quantity_in, quantity_out, value_in, value_out, " +
                "document_number " +
                "FROM stock_movement WHERE document_id = ?::uuid ORDER BY sequence",
            invoice,
        )

    fun stockOf(
        product: UUID,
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

    fun businessLine(
        code: String,
        active: Boolean = true,
    ): UUID = TestDimensions.businessLine(tenant, code, active = active)

    fun project(
        code: String,
        active: Boolean = true,
    ): UUID = TestDimensions.project(tenant, code, active = active)

    fun idOf(client: TestClient): UUID = po.idOf(client)

    fun closePeriod(
        year: Int,
        month: Int,
    ) = owner(
        "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', version = version + 1 " +
            "WHERE year = $year AND month = $month",
    )

    /** The message of the failure of [sql] run as the owner in one committed transaction, or null when it succeeds. */
    fun ownerError(vararg sql: String): String? = runCatching { owner(*sql) }.exceptionOrNull()?.message

    /** The single number [sql] answers, run as the application role with the tenant bound (RLS applies), rolled back. */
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

internal fun today(clock: Clock): LocalDate =
    com.bbacore.purchasing.pur
        .today(clock)

internal fun ResultActions.refused(
    httpStatus: Int,
    code: String,
): ResultActions = expectError(httpStatus, code)
