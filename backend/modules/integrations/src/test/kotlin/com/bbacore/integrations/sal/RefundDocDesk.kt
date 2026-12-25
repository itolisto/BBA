package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val REFUNDS = "/api/v1/customer-refunds"
internal const val REFUND_PAYABLES = "/api/v1/customer-refund-payables"
internal const val REFUND_READ = "customer_refund.read"
internal const val REFUND_PREPARE = "customer_refund.prepare"
internal const val REFUND_APPROVE = "customer_refund.approve"
internal const val REFUND_VOID = "customer_refund.void"

/** The refunds to customers of a company (UC-SAL-060..067, T-REF stage 5b): their people and their calls. */
internal class RefundDocDesk(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    /** TESORERIA: prepares and withdraws. */
    val preparer by lazy { signedIn(arrayOf(REFUND_READ, REFUND_PREPARE, "bank.read", SALE_READ)) }

    /** FIN_GER: approves, rejects and voids. */
    val approver by lazy { signedIn(arrayOf(REFUND_READ, REFUND_APPROVE, REFUND_VOID, "bank.read", SALE_READ)) }

    /** CONTADOR: reads without bank.read, and voids. */
    val accountant by lazy { signedIn(arrayOf(REFUND_READ, REFUND_VOID, SALE_READ)) }

    /** ADMIN, as far as these use cases go: every refund code and the cheque's confirmation. */
    val admin by lazy {
        signedIn(
            arrayOf(
                REFUND_READ,
                REFUND_PREPARE,
                REFUND_APPROVE,
                REFUND_VOID,
                "bank.read",
                SALE_READ,
                RECEIPT_READ,
                "receipt.confirm_cheque",
            ),
        )
    }

    /** Who confirms cheques and may also approve: barred from the refunds that count them (V344:Q3h). */
    val confirmer by lazy {
        signedIn(arrayOf(REFUND_READ, REFUND_APPROVE, RECEIPT_READ, "receipt.confirm_cheque", "bank.read", SALE_READ))
    }

    fun body(
        sale: String,
        amount: Long,
        date: LocalDate = c.today(),
        method: String = "TRANSFERENCIA",
        bank: UUID = c.bank,
        reference: String = reference(method),
    ): String =
        """{"saleId":"$sale","amount":$amount,"refundDate":"$date","method":"$method","bankAccountId":"$bank",""" +
            """"reference":"$reference"}"""

    private var references = 0

    fun reference(method: String): String = if (method == "CHEQUE") "${++references + 4_000}" else "TRF-${++references}"

    fun prepare(
        body: String,
        by: TestClient = preparer,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(REFUNDS, body, key)

    /** A refund prepared: answers its id. */
    fun prepared(
        sale: String,
        amount: Long,
        date: LocalDate = c.today(),
        method: String = "TRANSFERENCIA",
        by: TestClient = preparer,
    ): String = prepare(body(sale, amount, date, method), by).andExpect(status().isCreated).read("$.id")

    fun view(
        id: String,
        by: TestClient = approver,
    ): ResultActions = by.get("$REFUNDS/$id")

    fun version(id: String): Long = c.query("SELECT version FROM customer_refund WHERE id = ?::uuid", id).single()["version"].long()

    fun status(id: String): String = c.query("SELECT status FROM customer_refund WHERE id = ?::uuid", id).single()["status"] as String

    fun approve(
        id: String,
        by: TestClient = approver,
        version: Long = version(id),
    ): ResultActions = by.post("$REFUNDS/$id/approve", "{}", ifMatch(version))

    fun approved(
        id: String,
        by: TestClient = approver,
    ): ResultActions = approve(id, by).andExpect(status().isOk)

    fun reject(
        id: String,
        by: TestClient = approver,
        version: Long = version(id),
        reason: String = "No corresponde",
    ): ResultActions = by.post("$REFUNDS/$id/reject", """{"reason":"$reason"}""", ifMatch(version))

    fun withdraw(
        id: String,
        by: TestClient = preparer,
        version: Long = version(id),
    ): ResultActions = by.post("$REFUNDS/$id/withdraw", "{}", ifMatch(version))

    fun void(
        id: String,
        by: TestClient = accountant,
        version: Long = version(id),
        reason: String = "El cheque no se entregó",
    ): ResultActions = by.post("$REFUNDS/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    /** The (account code, debit, credit) lines of the entry of the refund [id] (its MAIN, not its reversal). */
    fun lines(id: String): List<Triple<Any?, Long, Long>> =
        c
            .query(
                "SELECT a.code, l.debit, l.credit FROM customer_refund f " +
                    "JOIN journal_entry_line l ON l.tenant_id = f.tenant_id AND l.entry_id = f.entry_id " +
                    "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id WHERE f.id = ?::uuid ORDER BY l.line_no",
                id,
            ).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) }

    /** The live bank reference claims of the refund [id]. */
    fun claims(id: String): Long =
        c
            .query(
                "SELECT count(*) AS n FROM bank_reference WHERE document_type = 'CUSTOMER_REFUND' AND document_id = ?::uuid " +
                    "AND released_at IS NULL",
                id,
            ).single()["n"]
            .long()

    fun count(): Long = c.query("SELECT count(*) AS n FROM customer_refund").single()["n"].long()
}
