package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val NOTES = "/api/v1/customer-notes"
internal const val NOTE_CREATE = "customer_note.create"
internal const val NOTE_APPROVE = "customer_note.approve"

/**
 * The customer notes of a [SalesCompany] (UC-SAL-027..033, slice 15c): the people who request, approve and void them, each signed in
 * on first use, and the bodies and actions of the notes.
 */
internal class NoteDesk(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    val desk = ReceiptDesk(c, signedIn)

    /** TESORERIA / CONTADOR: requests and withdraws notes, reads them. */
    val requester by lazy { signedIn(arrayOf(NOTE_CREATE, RECEIPT_READ)) }

    /** FIN_GER: approves, rejects and voids. */
    val approver by lazy { signedIn(arrayOf(NOTE_APPROVE, RECEIPT_READ)) }

    /** A second approver, to void what [approver] approved. */
    val approver2 by lazy { signedIn(arrayOf(NOTE_APPROVE, RECEIPT_READ)) }

    /** An administrator: holds both codes. */
    val admin by lazy { signedIn(arrayOf(NOTE_CREATE, NOTE_APPROVE, RECEIPT_READ)) }

    /** Reads only. */
    val reader by lazy { signedIn(arrayOf(RECEIPT_READ)) }

    /** The expense account the notes credit (a cargo) or debit (an abono). */
    val counter: UUID get() = c.account("613010103")

    fun applications(vararg lines: Triple<String, Boolean, Long>): String =
        lines.joinToString(",", "[", "]") { (id, isNote, amount) ->
            """{"${if (isNote) "customerNoteId" else "saleId"}":"$id","amount":$amount}"""
        }

    /** A note's body. A cargo has no applications; an abono has [applications] (a JSON array). */
    fun body(
        kind: String = "CARGO",
        amount: Long = 30_000,
        customer: UUID = c.credit,
        date: LocalDate = c.today(),
        account: UUID = counter,
        applications: String? = null,
        reason: String = "Gastos de cobranza",
        extra: String = "",
    ): String =
        """{"kind":"$kind","customerId":"$customer","noteDate":"$date","branchId":"${c.b1}","amount":$amount,""" +
            """"counterAccountId":"$account","reason":"$reason"""" + (applications?.let { ""","applications":$it""" } ?: "") +
            (if (extra.isEmpty()) "" else ",$extra") + "}"

    fun request(
        body: String = body(),
        by: TestClient = requester,
        key: Map<String, String> = key(),
    ): ResultActions = by.post(NOTES, body, key)

    fun requested(
        body: String = body(),
        by: TestClient = requester,
    ): String = request(body, by).andExpect(status().isCreated).read("$.id")

    fun note(
        id: String,
        by: TestClient = reader,
    ): ResultActions = by.get("$NOTES/$id")

    fun version(id: String): Long = c.query("SELECT version FROM customer_note WHERE id = ?::uuid", id).single()["version"].long()

    fun status(id: String): String = c.query("SELECT status FROM customer_note WHERE id = ?::uuid", id).single()["status"] as String

    fun approve(
        id: String,
        version: Long = version(id),
        by: TestClient = approver,
    ): ResultActions = by.post("$NOTES/$id/approve", "{}", ifMatch(version))

    fun approved(
        id: String,
        by: TestClient = approver,
    ): ResultActions = approve(id, by = by).andExpect(status().isOk)

    fun reject(
        id: String,
        reason: String = "No procede",
        version: Long = version(id),
        by: TestClient = approver,
    ): ResultActions = by.post("$NOTES/$id/reject", """{"reason":"$reason"}""", ifMatch(version))

    fun withdraw(
        id: String,
        version: Long = version(id),
        by: TestClient = requester,
    ): ResultActions = by.post("$NOTES/$id/withdraw", "{}", ifMatch(version))

    fun void(
        id: String,
        reason: String = "Se cargó al cliente equivocado",
        version: Long = version(id),
        by: TestClient = approver2,
    ): ResultActions = by.post("$NOTES/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    /** The entry a note posted: its row, or null before it posts. */
    fun entry(id: String): Map<String, Any?>? =
        c
            .query(
                "SELECT id, number, type, origin, status, entry_date, document_type, document_purpose, reference, total, reversed_by " +
                    "FROM journal_entry WHERE document_type = 'CUSTOMER_NOTE' AND document_id = ?::uuid AND reversal_of IS NULL",
                id,
            ).singleOrNull()

    /** The lines of a note's entry as (account code, debit, credit). */
    fun lines(id: String): List<Triple<Any?, Long, Long>> =
        c.entryLines(checkNotNull(entry(id))["id"]).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) }

    /** The open balance a document has now (a sale's, or a posted cargo's), as the API shows it. */
    fun cargoBalance(id: String): Long = note(id).read<Number>("$.balance").toLong()

    /** A receipt of [amount] on cargo [noteId] by transfer into the company's bank account. */
    fun receiptOnCargo(
        noteId: String,
        amount: Long,
        customer: UUID = c.credit,
    ): ResultActions =
        desk.record(
            """{"customerId":"$customer","receiptDate":"${c.today()}","form":"TRANSFERENCIA","bankAccountId":"${c.bank}",""" +
                """"reference":"TRF-${(100_000..999_999).random()}","amount":$amount,""" +
                """"applications":[{"customerNoteId":"$noteId","amount":$amount}]}""",
        )
}
