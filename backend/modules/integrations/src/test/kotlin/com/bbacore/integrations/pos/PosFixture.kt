package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_OPERATE
import com.bbacore.integrations.sal.CASH_READ
import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.RECEIPTS
import com.bbacore.integrations.sal.RECEIPT_CREATE
import com.bbacore.integrations.sal.RECEIPT_READ
import com.bbacore.integrations.sal.RECEIPT_VOID
import com.bbacore.integrations.sal.SALE_CREATE
import com.bbacore.integrations.sal.SALE_READ
import com.bbacore.integrations.sal.SALE_VOID
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The profile CAJERO's codes (PERMISSIONS.md, "Seeded profiles", increment 7d). */
internal val CAJERO =
    arrayOf(
        CASH_OPERATE,
        SALE_CREATE,
        SALE_READ,
        "customer.read",
        "product.read",
        "stock.read",
        "account.read",
        "dimension.read",
        RECEIPT_CREATE,
        RECEIPT_READ,
    )

/**
 * The cash sessions of a [SalesCompany] (UC-POS-001..006, increment 7d): the people of the till, each signed in on first use, and
 * the bodies and actions of the sessions. The company's own sessions are not opened for its documents ([SalesCompany.autoSession]
 * is turned off): every session here is opened through the API by the test.
 */
internal class PosDesk(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    init {
        c.autoSession = false
        c.role("CARD_RECEIVABLES", CARD)
        c.role("CASH_IN_TRANSIT", TRANSIT) // slice 14e: a deposit posts to transit (BR-POS-015)
    }

    /** CAJERO: opens, deposits from and closes their own sessions; sells and collects cash through them. */
    val cashier by lazy { signedIn(CAJERO) }

    /** A second CAJERO. */
    val cashier2 by lazy { signedIn(CAJERO) }

    /** CONTADOR: cash.read and cash.operate, sells and collects in cash, reads the journal and may void a manual entry. */
    val accountant by lazy {
        signedIn(
            arrayOf(CASH_READ, CASH_OPERATE, SALE_CREATE, SALE_READ, RECEIPT_CREATE, RECEIPT_READ, "customer.read", "journal.read"),
        )
    }

    /** TESORERIA: cash.read and cash.operate, bank.read, records receipts. */
    val treasurer by lazy {
        signedIn(arrayOf(CASH_READ, CASH_OPERATE, "bank.read", RECEIPT_CREATE, RECEIPT_READ, SALE_READ, "customer.read"))
    }

    /** Slice 14e: a second reconciler (cash.read, bank.read, bank.reconcile) who voids another person's confirmation (UC-POS-022). */
    val voider by lazy { signedIn(arrayOf(CASH_READ, "bank.read", "bank.reconcile")) }

    /** AUDITOR: reads every session (cash.read only). */
    val auditor by lazy { signedIn(arrayOf(CASH_READ, SALE_READ, RECEIPT_READ, "bank.read")) }

    /** FIN_GER: voids sales and receipts, reads every session. */
    val finance by lazy { signedIn(arrayOf(CASH_READ, SALE_READ, SALE_VOID, RECEIPT_READ, RECEIPT_VOID)) }

    /** VENTAS_AUX: cash.operate with sale.create, no receipt.read. */
    val ventas by lazy { signedIn(arrayOf(CASH_OPERATE, SALE_CREATE, SALE_READ, "customer.read")) }

    /** COM_GER: neither cash code. */
    val commercial by lazy { signedIn(arrayOf(SALE_READ, "customer.read")) }

    fun open(
        by: TestClient = cashier,
        branch: UUID = c.b1,
        float: Long? = null,
        key: Map<String, String> = key(),
        terminal: UUID = c.terminalOf(by, branch),
        body: String =
            """{"branchId":"$branch","terminalId":"$terminal"""" + (float?.let { ""","openingFloat":$it""" } ?: "") + "}",
    ): ResultActions = by.post(CASH_SESSIONS, body, key)

    /** An opened session's id. */
    fun opened(
        by: TestClient = cashier,
        branch: UUID = c.b1,
        float: Long = 0,
    ): String = open(by, branch, float).andExpect(status().isCreated).read("$.id")

    fun session(
        id: String,
        by: TestClient = auditor,
    ): ResultActions = by.get("$CASH_SESSIONS/$id")

    fun expected(id: String): Long = session(id).read<Number>("$.expectedCash").toLong()

    fun version(id: String): Long = session(id).read<Number>("$.version").toLong()

    /**
     * A cash sale (CONTADO) of one service line of [amount] cents to the credit customer, received [kind] (CASH or CARD; a card
     * sale with its voucher's reference, BR-POS-011).
     */
    fun sale(
        amount: Long,
        by: TestClient = cashier,
        branch: UUID = c.b1,
        kind: String = "CASH",
        tendered: Long? = null,
        key: Map<String, String> = key(),
    ): ResultActions =
        by.post(
            "/api/v1/sales",
            c.body(
                listOf(c.line(c.service, 1000, amount)),
                customer = c.credit,
                condition = "CONTADO",
                branch = branch,
                // Slice 15b (BR-POS-011): a card sale names its voucher's authorisation.
                extra =
                    """"receivedIn":{"kind":"$kind"${if (kind == "CASH") "" else ""","reference":"VOU-15B""""}}""" +
                        (tendered?.let { ""","cashTendered":$it""" } ?: ""),
            ),
            key,
        )

    /** A sold cash sale's id, certified by the simulated certifier. */
    fun sold(
        amount: Long,
        by: TestClient = cashier,
        branch: UUID = c.b1,
        kind: String = "CASH",
    ): String = sale(amount, by, branch, kind).andExpect(status().isCreated).read("$.id")

    /** A certified credit sale to collect, issued by the accountant (on credit, so no session counts it). */
    fun creditSale(amount: Long): String =
        c.accountant
            .post("/api/v1/sales", c.body(listOf(c.line(c.service, 1000, amount))), key())
            .andExpect(status().isCreated)
            .read("$.id")

    /** A cash receipt's body applying [amount] to [sale], received at [branch]. */
    fun receiptBody(
        sale: String,
        amount: Long,
        branch: UUID? = c.b1,
        form: String = "EFECTIVO",
        extra: String = "",
    ): String =
        """{"customerId":"${c.credit}","receiptDate":"${c.today()}","form":"$form",""" +
            (branch?.let { """"branchId":"$it",""" } ?: "") + (if (extra.isEmpty()) "" else "$extra,") +
            """"amount":$amount,"applications":[{"saleId":"$sale","amount":$amount}]}"""

    fun receipt(
        sale: String,
        amount: Long,
        by: TestClient = cashier,
        branch: UUID? = c.b1,
    ): ResultActions = by.post(RECEIPTS, receiptBody(sale, amount, branch), key())

    /** A recorded cash receipt's id. */
    fun received(
        sale: String,
        amount: Long,
        by: TestClient = cashier,
    ): String = receipt(sale, amount, by).andExpect(status().isCreated).read("$.id")

    fun deposit(
        id: String,
        amount: Long,
        by: TestClient = cashier,
        bank: UUID = c.bank,
        slip: String = "BOL-${(100_000..999_999).random()}",
        key: Map<String, String> = key(),
        body: String = """{"bankAccountId":"$bank","amount":$amount,"slipReference":"$slip"}""",
    ): ResultActions = by.post("$CASH_SESSIONS/$id/deposits", body, key)

    /** A recorded deposit's id: the newest of the session's deposits. */
    fun deposited(
        id: String,
        amount: Long,
        by: TestClient = cashier,
        bank: UUID = c.bank,
    ): String = deposit(id, amount, by, bank).andExpect(status().isCreated).read<List<String>>("$.cashDeposits[*].id").last()

    fun close(
        id: String,
        counted: Long,
        expected: Long = expected(id),
        notes: String? = null,
        by: TestClient = cashier,
        version: Long? = null,
        key: Map<String, String> = key(),
        extra: String = "",
    ): ResultActions =
        by.post(
            "$CASH_SESSIONS/$id/close",
            """{"countedCash":$counted,"expectedCash":$expected""" + (notes?.let { ""","notes":"$it"""" } ?: "") +
                (if (extra.isEmpty()) "" else ",$extra") + "}",
            ifMatch(version ?: version(id)) + key,
        )

    /**
     * Makes the deposit [deposit], recorded through the API in transit (slice 14e), one recorded before 14e, as the owner: its entry's
     * line 1 moved from the transit account to its bank's ledger account (the stored balances moved with it), the deposit
     * `PENDIENTE_CONCILIACION` on that account with `in_transit` false, and its bank marked as having movements (BR-TRE-008). The
     * guards that refuse such a rewrite are disabled for these statements only. For the corrections and reconciliation tests, whose
     * deposits are those of before 14e (BR-POS-009 as revised).
     */
    fun legacy(deposit: String) {
        val t = c.tenant
        c.owner(
            "ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg",
            "ALTER TABLE cash_deposit DISABLE TRIGGER cash_deposit_guard_tg",
            "INSERT INTO account_period_balance (tenant_id, period_id, account_id, debit, credit, line_count) " +
                "SELECT l.tenant_id, l.period_id, b.ledger_account_id, l.debit, 0, 1 FROM cash_deposit d " +
                "JOIN journal_entry_line l ON l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id AND l.line_no = 1 " +
                "JOIN bank_account b ON b.tenant_id = d.tenant_id AND b.id = " +
                "d.bank_account_id WHERE d.tenant_id = '$t' AND d.id = '$deposit' " +
                "ON CONFLICT (tenant_id, period_id, account_id) DO UPDATE SET debit = account_period_balance.debit + EXCLUDED.debit, " +
                "line_count = account_period_balance.line_count + 1",
            "UPDATE account_period_balance p SET debit = p.debit - l.debit, line_count = p.line_count - 1 FROM cash_deposit d " +
                "JOIN journal_entry_line l ON l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id AND l.line_no = 1 " +
                "WHERE d.tenant_id = '$t' AND d.id = '$deposit' AND p.tenant_id = l.tenant_id AND p.period_id = l.period_id " +
                "AND p.account_id = l.account_id",
            "UPDATE journal_entry_line l SET account_id = b.ledger_account_id FROM cash_deposit d JOIN bank_account b " +
                "ON b.tenant_id = d.tenant_id AND b.id = d.bank_account_id WHERE d.tenant_id = '$t' AND d.id = '$deposit' " +
                "AND l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id AND l.line_no = 1",
            "UPDATE cash_deposit d SET in_transit = false, status = 'PENDIENTE_CONCILIACION', debit_account_id = b.ledger_account_id " +
                "FROM bank_account b WHERE b.tenant_id = d.tenant_id AND b.id = " +
                "d.bank_account_id AND d.tenant_id = '$t' AND d.id = '$deposit'",
            "UPDATE bank_account b SET has_movements = true, version = b.version + 1 FROM cash_deposit d " +
                "WHERE b.tenant_id = d.tenant_id AND b.id = d.bank_account_id AND " +
                "d.tenant_id = '$t' AND d.id = '$deposit' AND NOT b.has_movements",
            // The deferred checks run now (the deposit agrees with its rewritten entry), so the triggers can be enabled again.
            "SET CONSTRAINTS ALL IMMEDIATE",
            "ALTER TABLE cash_deposit ENABLE TRIGGER cash_deposit_guard_tg",
            "ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg",
        )
    }

    /** [deposited], then made one of before 14e ([legacy]). */
    fun depositedLegacy(
        id: String,
        amount: Long,
        by: TestClient = cashier,
        bank: UUID = c.bank,
    ): String = deposited(id, amount, by, bank).also { legacy(it) }

    fun depositVersion(
        id: String,
        deposit: String,
    ): Long = session(id).read<List<Number>>("$.cashDeposits[?(@.id=='$deposit')].version").single().toLong()

    fun voidDeposit(
        id: String,
        deposit: String,
        by: TestClient = treasurer,
        reason: String = "Se registró en la cuenta equivocada",
        version: Long = depositVersion(id, deposit),
    ): ResultActions = by.post("$CASH_SESSIONS/$id/deposits/$deposit/void", """{"reason":"$reason"}""", ifMatch(version))

    /** Runs [actions] at once and answers their results, in order. */
    fun concurrently(vararg actions: () -> ResultActions): List<ResultActions> {
        val pool = Executors.newFixedThreadPool(actions.size)
        val start = CountDownLatch(1)
        try {
            val futures =
                actions.map { action ->
                    pool.submit<ResultActions> {
                        start.await()
                        action()
                    }
                }
            start.countDown()
            return futures.map { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        /** "Clientes tarjetas de credito" (V41), the prototype's CXC_CARD (BR-POS-003). */
        const val CARD = "112010103"

        /** A sub-account the tests give the CASH_DIFFERENCE role (the V41 chart has none; the accountant's question a-32). */
        const val DIFFERENCE = "613010102"

        /** "Cuentas por cobrar varias" (V41), the tests' CASH_SHORTAGE_RECEIVABLE (BR-POS-013; the demo's 112040111 is a-32's). */
        const val SHORTAGE = "112040101"

        /**
         * "Banco Internacional ($)" (V41), the tests' CASH_IN_TRANSIT (slice 14e, BR-POS-015): the demo's 111020115 "Depósitos en
         * tránsito" (a-46 a) stays free in the tests, whose bank movements take it as their other side (BR-TRE-005).
         */
        const val TRANSIT = "111020106"

        /** "Ingresos Varios" (V41), the tests' CASH_OVERAGE (BR-POS-013; the demo's 421010105 is a-32's). */
        const val OVERAGE = "421010103"
    }
}

/**
 * The statements that write, as the owner, a close entry of [session] by hand (slice 15b stage 4, BR-POS-013): its counter, the entry
 * of [type] for [amount] dated today, line 1 on the CASH account and line 2 on [line2], each on the side of the difference's sign
 * ([shortage]), with no dimension but the branch [branch]. The caller adds the session's own update naming the answered id.
 */
internal fun SalesCompany.forgedCloseEntry(
    session: String,
    type: String,
    amount: Long,
    line2: String,
    shortage: Boolean,
    branch: UUID = b1,
): Pair<UUID, Array<String>> {
    val entry = UUID.randomUUID()
    val year = today().year
    val (cashDebit, cashCredit) = if (shortage) 0L to amount else amount to 0L
    return entry to
        arrayOf(
            if (counter(type) == null) {
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$tenant', '$type', $year, 1)"
            } else {
                "UPDATE number_sequence SET last_value = last_value + 1 WHERE type = '$type' AND year = $year"
            },
            "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, line_count, " +
                "reference, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose) " +
                "SELECT '$entry', '$tenant', '$type-$year-' || lpad(last_value::text, 6, '0'), '$type', 'SALES', '${today()}', " +
                "(SELECT id FROM accounting_period WHERE year = $year AND month = ${today().monthValue}), 'POSTED', 'GTQ', $amount, 2, " +
                "(SELECT number FROM cash_session WHERE id = '$session'), now(), '$tenant', now(), '$tenant', 'CASH_SESSION', " +
                "'$session', 'MAIN' FROM number_sequence WHERE type = '$type' AND year = $year",
            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id) VALUES " +
                "('$tenant', '$entry', 1, '${account(Codes.CASH)}', $cashDebit, $cashCredit, '$branch'), " +
                "('$tenant', '$entry', 2, '${account(line2)}', $cashCredit, $cashDebit, '$branch')",
        )
}
