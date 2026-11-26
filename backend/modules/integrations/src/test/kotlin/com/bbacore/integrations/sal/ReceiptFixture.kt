package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val RECEIPTS = "/api/v1/receipts"
internal const val RECEIVABLES = "/api/v1/receivables"
internal const val RECEIPT_READ = "receipt.read"
internal const val RECEIPT_CREATE = "receipt.create"
internal const val RECEIPT_VOID = "receipt.void"

/**
 * The receipts of a [SalesCompany] (UC-SAL-006..010, increment 7b-2): the people who handle the money, each signed in on first use,
 * certified credit sales to collect, and the bodies and actions of the receipts.
 */
internal class ReceiptDesk(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    /** TESORERIA: records receipts, in cash (through its own cash session, 7d) or into a bank account. */
    val treasurer by lazy {
        signedIn(arrayOf(RECEIPT_READ, RECEIPT_CREATE, "bank.read", SALE_READ, "customer.read", "journal.read", CASH_OPERATE, CASH_READ))
    }

    /** CONTADOR: records receipts without `bank.read`, so in cash only (UC-SAL-009 E4), through its own cash session (7d). */
    val contador by lazy { signedIn(arrayOf(RECEIPT_READ, RECEIPT_CREATE, SALE_READ, "customer.read", CASH_OPERATE, CASH_READ)) }

    /** FIN_GER: voids receipts and sales, records none. */
    val finance by lazy { signedIn(arrayOf(RECEIPT_READ, RECEIPT_VOID, SALE_READ, SALE_VOID)) }

    /** AUDITOR: reads the receipts, and the bank accounts (`bank.read`, as the profile), so it may filter by one (UC-SAL-007). */
    val reader by lazy { signedIn(arrayOf(RECEIPT_READ, SALE_READ, "bank.read")) }

    /** A certified credit sale of one service line of [amount] cents (IVA included) to [customer], dated [date]. */
    fun sale(
        amount: Long,
        customer: UUID = c.credit,
        date: LocalDate = c.today(),
        extra: String = "",
    ): String {
        val id = c.issued(c.body(listOf(c.line(c.service, 1000, amount)), customer = customer, date = date, extra = extra))
        check(c.felStatus(id) == "CERTIFICADO") { "the simulated certifier certifies by default" }
        return id
    }

    /** A receipt's body; [extra] is added to the header fields. */
    fun body(
        applications: List<Pair<String, Long>>,
        customer: UUID = c.credit,
        date: LocalDate = c.today(),
        form: String = "EFECTIVO",
        bank: UUID? = null,
        reference: String? = if (form == "EFECTIVO") null else "TRF-${(100_000..999_999).random()}",
        amount: Long = applications.sumOf { it.second },
        extra: String = "",
        // 7d (BR-POS-004): an EFECTIVO receipt names the branch where the cash is received.
        branch: UUID? = if (form == "EFECTIVO") c.b1 else null,
    ): String =
        """{"customerId":"$customer","receiptDate":"$date","form":"$form",""" +
            (bank?.let { """"bankAccountId":"$it",""" } ?: "") +
            (branch?.let { """"branchId":"$it",""" } ?: "") +
            (reference?.let { """"reference":"$it",""" } ?: "") +
            """"amount":$amount,""" + (if (extra.isEmpty()) "" else "$extra,") +
            """"applications":[${applications.joinToString(",") { """{"saleId":"${it.first}","amount":${it.second}}""" }}]}"""

    fun record(
        body: String,
        by: TestClient = treasurer,
        key: Map<String, String> = key(),
    ): ResultActions {
        // 7d: a cash receipt goes through its recorder's open session at the branch it names, opened on first use.
        runCatching {
            val json = JsonPath.parse(body)
            if (json.read<String>("$.form") == "EFECTIVO") UUID.fromString(json.read<String>("$.branchId")) else null
        }.getOrNull()?.let { c.ensureSession(by, it) }
        return by.post(RECEIPTS, body, key)
    }

    /** A recorded receipt's id. */
    fun recorded(body: String): String = record(body).andExpect(status().isCreated).read("$.id")

    fun receipt(id: String): ResultActions = treasurer.get("$RECEIPTS/$id")

    fun version(id: String): Long = receipt(id).read<Number>("$.version").toLong()

    fun void(
        id: String,
        reason: String = "Se aplicó al cliente equivocado",
        version: Long = version(id),
        by: TestClient = finance,
    ): ResultActions = by.post("$RECEIPTS/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    /** A sale's balance as UC-SAL-002 answers it. */
    fun saleBalance(id: String): Long = c.sale(id).read<Number>("$.balance").toLong()

    fun receiptCount(): Long = c.query("SELECT count(*) AS n FROM receipt").single()["n"] as Long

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
}

internal fun ResultActions.httpStatus(): Int = andReturn().response.status

internal fun Any?.long(): Long = (this as Number).toLong()
