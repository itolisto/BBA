package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_OPERATE
import com.bbacore.integrations.sal.CASH_READ
import com.bbacore.integrations.sal.CASH_SESSIONS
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
    }
}
