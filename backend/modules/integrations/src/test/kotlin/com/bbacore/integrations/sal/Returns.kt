package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val RECEIPT_RETURN = "receipt.return"

/**
 * The returned cheques of a [SalesCompany] (UC-SAL-011, UC-SAL-012, increment 10a-2): cheque receipts into the company's bank account,
 * their returns and the voids of those, by people signed in on first use (a fresh [Returns] after the clock moves far). The receipts'
 * own desk ([desk]) records the receipts of the other forms and voids receipts.
 */
internal class Returns(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    val desk = ReceiptDesk(c, signedIn)

    /** TESORERIA: records cheque receipts and their returns, from a statement line too (bank.reconcile), and the bank's movements. */
    val treasurer by lazy {
        signedIn(
            arrayOf(
                RECEIPT_READ,
                RECEIPT_CREATE,
                RECEIPT_RETURN,
                "bank.read",
                "bank.reconcile",
                "bank_movement.create",
                SALE_READ,
                "customer.read",
                "journal.read",
                CASH_OPERATE,
                CASH_READ,
            ),
        )
    }

    /** FIN_GER: returns a cheque without a line (bank.read, no bank.reconcile); voids receipts, returns and sales. */
    val finance by lazy {
        signedIn(
            arrayOf(RECEIPT_READ, RECEIPT_VOID, RECEIPT_RETURN, SALE_READ, SALE_VOID, "bank.read", "customer.read"),
        )
    }

    /** A second FIN_GER, to void what [finance] returned. */
    val finance2 by lazy { signedIn(arrayOf(RECEIPT_READ, RECEIPT_VOID, RECEIPT_RETURN, SALE_READ, SALE_VOID, "bank.read")) }

    /** CONTADOR: reads receipts without bank.read; neither returns nor voids them. */
    val accountant by lazy { signedIn(arrayOf(RECEIPT_READ, RECEIPT_CREATE, SALE_READ, "customer.read", CASH_OPERATE, CASH_READ)) }

    /** ADMIN, as far as these use cases go: records, returns and voids. */
    val admin by lazy {
        signedIn(
            arrayOf(
                RECEIPT_READ,
                RECEIPT_CREATE,
                RECEIPT_RETURN,
                RECEIPT_VOID,
                SALE_READ,
                SALE_VOID,
                "bank.read",
                "bank.reconcile",
                "customer.read",
            ),
        )
    }

    /** A certified credit sale of [amount] cents to [customer], dated [date] (by default today). */
    fun sale(
        amount: Long,
        customer: UUID = c.credit,
        date: LocalDate = c.today(),
        extra: String = "",
    ): String = desk.sale(amount, customer, date, extra)

    /** A cheque receipt into the company's bank account of [applications], recorded by [by]; answers its id. */
    fun cheque(
        applications: List<Pair<String, Long>>,
        customer: UUID = c.credit,
        date: LocalDate = c.today(),
        by: TestClient = treasurer,
        cheque: String = "CHQ-${(100_000..999_999).random()}",
    ): String =
        desk
            .record(desk.body(applications, customer = customer, date = date, form = "CHEQUE", bank = c.bank, reference = cheque), by = by)
            .andExpect(status().isCreated)
            .read("$.id")

    fun body(
        reason: String = "El banco devolvió el cheque por fondos insuficientes",
        line: UUID? = null,
        date: LocalDate? = null,
        extra: String = "",
    ): String =
        """{"reason":"$reason"""" + (line?.let { ""","statementLineId":"$it"""" } ?: "") + (date?.let { ""","date":"$it"""" } ?: "") +
            (if (extra.isEmpty()) "" else ",$extra") + "}"

    /** UC-SAL-011 as [by]: the return of receipt [id], at the receipt's stored version unless [version] says otherwise. */
    fun returnOf(
        id: String,
        body: String = body(),
        version: Long? = version(id),
        key: Map<String, String> = key(),
        by: TestClient = treasurer,
    ): ResultActions = by.post("$RECEIPTS/$id/return", body, (version?.let { ifMatch(it) } ?: emptyMap()) + key)

    /** A return recorded: answers the receipt's answer. */
    fun returned(
        id: String,
        body: String = body(),
        by: TestClient = treasurer,
    ): ResultActions = returnOf(id, body, by = by).andExpect(status().isOk)

    /** UC-SAL-012 as [by]. */
    fun voidReturn(
        id: String,
        reason: String = "El banco reversó la devolución",
        version: Long? = version(id),
        by: TestClient = finance,
    ): ResultActions = by.post("$RECEIPTS/$id/return/void", """{"reason":"$reason"}""", version?.let { ifMatch(it) } ?: emptyMap())

    /** The receipt's stored version. */
    fun version(id: String): Long = c.query("SELECT version FROM receipt WHERE id = ?::uuid", id).single()["version"].long()

    fun status(id: String): String = c.query("SELECT status FROM receipt WHERE id = ?::uuid", id).single()["status"] as String

    /** The returns of receipt [id], oldest first, as stored. */
    fun returnsOf(id: String): List<Map<String, Any?>> =
        c.query(
            "SELECT id, status, return_date, amount, credit_account_id, statement_line_id, entry_id, created_by, voided_by " +
                "FROM receipt_return WHERE receipt_id = ?::uuid ORDER BY created_at, id",
            id,
        )

    fun returnCount(): Long = c.query("SELECT count(*) AS n FROM receipt_return").single()["n"].long()

    /** The entry of the document [id] of [type], as stored. */
    fun entryOf(
        type: String,
        id: Any,
    ): Map<String, Any?> =
        c
            .query(
                "SELECT id, number, type, origin, entry_date, status, reference, concept, total, document_type, document_id, " +
                    "document_purpose, reversed_by FROM journal_entry WHERE document_type = ? AND document_id = ?::uuid AND " +
                    "document_purpose = 'MAIN'",
                type,
                id.toString(),
            ).single()

    /** The lines of an entry: (account id, debit, credit, branch, cost centre, business line, project), in line order. */
    fun linesOf(entry: Any): List<List<Any?>> =
        c
            .query(
                "SELECT account_id, debit, credit, branch_id, cost_center_id, business_line_id, project_id FROM journal_entry_line " +
                    "WHERE entry_id = ?::uuid ORDER BY line_no",
                entry.toString(),
            ).map {
                listOf(
                    it["account_id"],
                    it["debit"].long(),
                    it["credit"].long(),
                    it["branch_id"],
                    it["cost_center_id"],
                    it["business_line_id"],
                    it["project_id"],
                )
            }

    /** A sale's balance as UC-SAL-002 answers it to [by]. */
    fun saleBalance(
        sale: String,
        by: TestClient = treasurer,
    ): Long = by.get("$SALES/$sale").read<Number>("$.balance").toLong()

    /** The receipts the sales of [customer] still hold, through UC-SAL-001's `open` filter. */
    fun openSales(
        customer: UUID = c.credit,
        by: TestClient = treasurer,
    ): List<String> = by.get(SALES, "customerId" to customer.toString(), "open" to "true").read("$.items[*].id")

    /** The `EG` counter of [year]. */
    fun egCounter(year: Int = c.today().year): Long? = c.counter("EG", year)

    // ---- statements (UC-TRE-009, UC-TRE-011, UC-TRE-012, UC-TRE-013), as the treasurer ------------------------------------------

    /** The statement of [month] of 2026 of [bank] with [lines] (date, amount); the account's first opens with [opening]. */
    fun statement(
        lines: List<Pair<LocalDate, Long>>,
        bank: UUID = c.bank,
        month: Int = 11,
        opening: Long? = 0,
    ): UUID {
        val body =
            """{"year":2026,"month":$month,"source":"MANUAL",""" + (opening?.let { """"openingBalance":$it,""" } ?: "") +
                """"lines":[${lines.joinToString(",") { (d, a) -> """{"date":"$d","amount":$a}""" }}]}"""
        val result = treasurer.post("/api/v1/bank-accounts/$bank/statements", body, key())
        check(result.andReturn().response.status in setOf(200, 201)) { result.body() }
        return UUID.fromString(result.read("$.id"))
    }

    /** The first line of [statement] of [amount] not discarded. */
    fun lineId(
        statement: UUID,
        amount: Long,
    ): UUID =
        c
            .query(
                "SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = ? AND status <> 'DESCARTADA' ORDER BY id LIMIT 1",
                statement,
                amount,
            ).single()["id"] as UUID

    fun statementVersion(statement: UUID): Long =
        c.query("SELECT version FROM bank_statement WHERE id = ?", statement).single()["version"].long()

    fun match(
        statement: UUID,
        lines: List<UUID>,
        items: List<Pair<Any, Int>>,
    ): ResultActions =
        treasurer.post(
            "/api/v1/bank-statements/$statement/matches",
            """{"lineIds":[${lines.joinToString(",") { "\"$it\"" }}],"items":[${items.joinToString(",") {
                """{"entryId":"${it.first}","lineNo":${it.second}}"""
            }}]}""",
            key(),
        )

    fun matchOf(line: UUID): UUID? = c.query("SELECT match_id FROM bank_statement_line WHERE id = ?", line).single()["match_id"] as UUID?

    fun unmatch(
        statement: UUID,
        match: UUID,
    ): ResultActions =
        treasurer.deleteWith("/api/v1/bank-statements/$statement/matches/$match", """{"reason":"Error de conciliación"}""", ifMatch(1))

    fun close(
        statement: UUID,
        closing: Long,
        version: Long = statementVersion(statement),
    ): ResultActions = treasurer.post("/api/v1/bank-statements/$statement/close", """{"closingBalance":$closing}""", ifMatch(version))

    /** A bank movement recorded from [line] of [statement] (UC-TRE-012): a bank debit note below zero, a deposit above it. */
    fun movementFrom(
        statement: UUID,
        line: UUID,
        debit: Boolean = true,
    ): ResultActions =
        treasurer.post(
            "/api/v1/bank-statements/$statement/lines/$line/movement",
            if (debit) {
                """{"kind":"NOTA_DEBITO_BANCARIA","concept":"Cargo del banco","bankReference":"ND-L","counterpartAccountId":"${c.account(
                    "613010103",
                )}"}"""
            } else {
                """{"kind":"DEPOSITO","concept":"Depósito","bankReference":"DEP-L","counterpartAccountId":"${c.account("111020115")}"}"""
            },
            key(),
        )

    /** A deposit (a bank movement) of [amount] into the company's bank account dated [date]: a book item of its statement. */
    fun bookItem(
        amount: Long,
        date: LocalDate,
    ): Any {
        val body =
            """{"kind":"DEPOSITO","bankAccountId":"${c.bank}","date":"$date","amount":$amount,""" +
                """"bankReference":"M-$amount","concept":"Movimiento","counterpartAccountId":"${c.account("111020115")}"}"""
        val id = treasurer.post("/api/v1/bank-movements", body, key()).andExpect(status().isCreated).read<String>("$.id")
        return entryOf("BANK_MOVEMENT", id)["id"]!!
    }

    /** The live claim of [line], as (document type, document id), or null. */
    fun liveClaim(line: UUID): Pair<String, UUID>? =
        c
            .query(
                "SELECT document_type, document_id FROM bank_statement_line_claim WHERE statement_line_id = ? AND status = 'ACTIVA'",
                line,
            ).singleOrNull()
            ?.let { it["document_type"] as String to it["document_id"] as UUID }

    /** UC-TRE-014's report of [month] of 2026 of the company's bank account. */
    fun report(month: Int): ResultActions =
        treasurer.get("/api/v1/reports/bank-reconciliation", "bankAccountId" to c.bank.toString(), "year" to "2026", "month" to "$month")
}
