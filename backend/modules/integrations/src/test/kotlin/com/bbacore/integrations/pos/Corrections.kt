package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_OPERATE
import com.bbacore.integrations.sal.CASH_READ
import com.bbacore.integrations.sal.CASH_SESSIONS
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * The corrections of a closed session's deposits (UC-POS-010, UC-POS-011, increment 10a-2) over a [PosDesk]: a session the cashier
 * opens, sells in, deposits from and closes balanced; the treasurer corrects; the accountant voids. With [difference] the
 * CASH_DIFFERENCE role names an account; [other] is a second active bank account in GTQ.
 */
internal class Corrections(
    val till: PosDesk,
    private val signedIn: (Array<out String>) -> TestClient,
    difference: Boolean = true,
) {
    val c: SalesCompany = till.c

    init {
        if (difference) c.role("CASH_DIFFERENCE", PosDesk.DIFFERENCE)
    }

    /** Another bank account of the company, active, in GTQ (BAC). */
    val other: UUID by lazy { c.bankAccount(Codes.OTHER_BANK, "BAC Monetaria", true) }

    /** TESORERIA with bank.reconcile: corrects from a statement line too (UC-POS-010 A1), imports, matches and closes statements. */
    val reconciler by lazy {
        signedIn(arrayOf(CASH_READ, CASH_OPERATE, "bank.read", "bank.reconcile", "bank_movement.create", "journal.read"))
    }

    /** Approves a statement's reopening (bank.approve). */
    val approver by lazy { signedIn(arrayOf("bank.read", "bank.approve", "bank_movement.void")) }

    /** A session of the cashier, a cash sale of [amount] and its deposit of [amount] into [bank], closed balanced: (session, deposit). */
    fun closedWithDeposit(
        amount: Long = 100_000,
        bank: UUID = c.bank,
        by: TestClient = till.cashier,
        sold: Long = amount,
    ): Pair<String, String> {
        val session = till.opened(by)
        till.sold(sold, by = by)
        // A deposit of before slice 14e: one in transit is confirmed, never corrected (BR-POS-009 as revised).
        val deposit = till.depositedLegacy(session, amount, by = by, bank = bank)
        // Counted as expected: what was sold less the deposit stays in the safe (toDeposit, UC-POS-004 A3).
        till.close(session, counted = sold - amount, by = by).andExpect(status().isOk)
        return session to deposit
    }

    fun correct(
        session: String,
        deposit: String,
        body: String,
        by: TestClient = till.treasurer,
        key: Map<String, String> = key(),
    ): ResultActions = by.post("$CASH_SESSIONS/$session/deposits/$deposit/corrections", body, key)

    /** A shortage, an overage or another account's body. */
    fun body(
        kind: String,
        amount: Long? = null,
        target: UUID? = null,
        line: UUID? = null,
        date: LocalDate? = null,
        reason: String = "El banco acreditó otro monto",
        extra: String = "",
    ): String =
        """{"kind":"$kind","reason":"$reason"""" + (amount?.let { ""","amount":$it""" } ?: "") +
            (target?.let { ""","targetBankAccountId":"$it"""" } ?: "") + (line?.let { ""","statementLineId":"$it"""" } ?: "") +
            (date?.let { ""","date":"$it"""" } ?: "") + (if (extra.isEmpty()) "" else ",$extra") + "}"

    /** A recorded correction's id: the newest of the deposit's corrections. */
    fun corrected(
        session: String,
        deposit: String,
        body: String,
        by: TestClient = till.treasurer,
    ): String =
        correct(session, deposit, body, by)
            .andExpect(status().isCreated)
            .read<List<String>>(
                depositPath(deposit) + ".corrections[0].id",
            ).single()

    fun depositPath(deposit: String) = "$.cashDeposits[?(@.id=='$deposit')]"

    /** The deposit as the session's page shows it to [by]. */
    fun deposit(
        session: String,
        deposit: String,
        by: TestClient = till.auditor,
    ): Map<String, Any?> = till.session(session, by).read<List<Map<String, Any?>>>(depositPath(deposit)).single()

    fun credited(
        session: String,
        deposit: String,
    ): Long = (deposit(session, deposit)["credited"] as Number).toLong()

    @Suppress("UNCHECKED_CAST")
    fun corrections(
        session: String,
        deposit: String,
        by: TestClient = till.auditor,
    ): List<Map<String, Any?>> = deposit(session, deposit, by)["corrections"] as List<Map<String, Any?>>

    fun correctionVersion(
        session: String,
        deposit: String,
        correction: String,
    ): Long = (corrections(session, deposit).single { it["id"] == correction }["version"] as Number).toLong()

    fun voidCorrection(
        session: String,
        deposit: String,
        correction: String,
        by: TestClient = till.accountant,
        reason: String = "Registrada por error",
        version: Long? = null,
    ): ResultActions =
        by.post(
            "$CASH_SESSIONS/$session/deposits/$deposit/corrections/$correction/void",
            """{"reason":"$reason"}""",
            ifMatch(version ?: correctionVersion(session, deposit, correction)),
        )

    /** The entry of a correction (or of any document) of [type]. */
    fun entryOf(
        type: String,
        id: Any,
    ): Map<String, Any?> =
        c
            .query(
                "SELECT id, number, type, origin, entry_date, status, reference, document_type, document_purpose FROM journal_entry " +
                    "WHERE document_type = ? AND document_id = ?::uuid AND document_purpose = 'MAIN'",
                type,
                id.toString(),
            ).single()

    /** The lines of an entry: (account code, debit, credit, branch, cost centre). */
    fun linesOf(entry: Any): List<List<Any?>> =
        c
            .query(
                "SELECT a.code, l.debit, l.credit, l.branch_id, l.cost_center_id FROM journal_entry_line l JOIN account a " +
                    "ON a.tenant_id = l.tenant_id AND a.id = l.account_id WHERE l.entry_id = ?::uuid ORDER BY l.line_no",
                entry.toString(),
            ).map {
                listOf(
                    it["code"],
                    (it["debit"] as Number).toLong(),
                    (it["credit"] as Number).toLong(),
                    it["branch_id"],
                    it["cost_center_id"],
                )
            }

    // ---- statements (UC-TRE-009, UC-TRE-011) -------------------------------------------------------------------------------------

    /** November's statement of [bank], the account's first (opening 0), with [lines] (date, amount); answers its id. */
    fun statement(
        lines: List<Pair<LocalDate, Long>>,
        bank: UUID = c.bank,
        month: Int = 11,
        opening: Long? = 0,
    ): UUID {
        val body =
            """{"year":2026,"month":$month,"source":"MANUAL",""" + (opening?.let { """"openingBalance":$it,""" } ?: "") +
                """"lines":[${lines.joinToString(",") { (d, a) -> """{"date":"$d","amount":$a}""" }}]}"""
        val result = reconciler.post("/api/v1/bank-accounts/$bank/statements", body, key())
        check(result.andReturn().response.status in setOf(200, 201)) { result.body() }
        return UUID.fromString(result.read("$.id"))
    }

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
        (c.query("SELECT version FROM bank_statement WHERE id = ?", statement).single()["version"] as Number).toLong()

    fun match(
        statement: UUID,
        lines: List<UUID>,
        items: List<Pair<Any, Int>>,
    ): ResultActions =
        reconciler.post(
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
        reconciler.deleteWith("/api/v1/bank-statements/$statement/matches/$match", """{"reason":"Error de conciliación"}""", ifMatch(1))

    fun close(
        statement: UUID,
        closing: Long,
    ): ResultActions =
        reconciler.post("/api/v1/bank-statements/$statement/close", """{"closingBalance":$closing}""", ifMatch(statementVersion(statement)))

    /** A deposit (a bank movement) recorded from [line], above zero, of [statement] (UC-TRE-012). */
    fun movementFromLine(
        statement: UUID,
        line: UUID,
    ): ResultActions =
        reconciler.post(
            "/api/v1/bank-statements/$statement/lines/$line/movement",
            """{"kind":"DEPOSITO","concept":"Depósito","bankReference":"DEP-L","counterpartAccountId":"${c.account("111020115")}"}""",
            key(),
        )

    /** The claim of [line] that is live, as (document type, document id), or null. */
    fun liveClaim(line: UUID): Pair<String, UUID>? =
        c
            .query(
                "SELECT document_type, document_id FROM bank_statement_line_claim WHERE statement_line_id = ? AND status = 'ACTIVA'",
                line,
            ).singleOrNull()
            ?.let { it["document_type"] as String to it["document_id"] as UUID }
}
