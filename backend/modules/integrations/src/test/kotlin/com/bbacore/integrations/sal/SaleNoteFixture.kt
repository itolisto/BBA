package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

internal const val SALE_NOTES = "/api/v1/sale-notes"
internal const val SALE_NOTE_CREATE = "sale_note.create"
internal const val SALE_NOTE_AUTHORIZE = "sale_note.authorize"

/**
 * The fiscal notes of a [SalesCompany] (UC-SAL-034..041, slice 15d): the people who request, authorise and cancel them, each signed
 * in on first use, and the bodies and actions of the notes.
 */
internal class SaleNoteDesk(
    val c: SalesCompany,
    private val signedIn: (Array<out String>) -> TestClient,
) {
    val desk = ReceiptDesk(c, signedIn)

    /** Requests and withdraws notes, reads them. */
    val requester by lazy { signedIn(arrayOf(SALE_NOTE_CREATE, "sale.read")) }

    /** Authorises, rejects. */
    val authoriser by lazy { signedIn(arrayOf(SALE_NOTE_AUTHORIZE, "sale.read")) }

    /** A second authoriser. */
    val authoriser2 by lazy { signedIn(arrayOf(SALE_NOTE_AUTHORIZE, "sale.read")) }

    /** Cancels what [authoriser] authorised (`sale.void`, neither the requester nor the authoriser). */
    val voider by lazy { signedIn(arrayOf("sale.void", "sale.read")) }

    /** Both codes. */
    val admin by lazy { signedIn(arrayOf(SALE_NOTE_CREATE, SALE_NOTE_AUTHORIZE, "sale.void", "sale.read")) }

    /** Reads only. */
    val reader by lazy { signedIn(arrayOf("sale.read")) }

    /** A body of credit lines `[saleLineNo to amount]`. */
    fun lines(vararg lines: Pair<Int, Long>): String =
        lines.joinToString(",", "[", "]") { (no, amount) -> """{"saleLineNo":$no,"amount":$amount}""" }

    /** The goods fields of a note's body (V344 N-103, BR-SAL-039); a null one is left out. */
    fun goods(
        outcome: String? = "RECIBIDA",
        reference: String? = "REC-001",
    ): String =
        listOfNotNull(outcome?.let { """"goodsOutcome":"$it"""" }, reference?.let { """"goodsReference":"$it"""" }).joinToString(",")

    /**
     * A credit note's body. Lines that name a quantity take units back, so they say what happened to the goods; an annulment of a
     * sale with goods passes [goods] itself.
     */
    fun body(
        sale: String,
        lines: String? = lines(1 to 50_000L),
        reasonKind: String = "DESCUENTO",
        date: LocalDate = c.today(),
        form: String = "SALDO",
        reason: String = "Descuento pactado",
        extra: String = "",
        goods: String = if (lines?.contains("quantityReturned") == true) goods() else "",
    ): String =
        """{"saleId":"$sale","reasonKind":"$reasonKind","reason":"$reason","noteDate":"$date","refundForm":"$form"""" +
            (lines?.let { ""","lines":$it""" } ?: "") + (if (extra.isEmpty()) "" else ",$extra") +
            (if (goods.isEmpty()) "" else ",$goods") + "}"

    fun request(
        body: String,
        by: TestClient = requester,
        key: Map<String, String> = key(),
    ): ResultActions = by.post("$SALE_NOTES/credit", body, key)

    fun requested(
        body: String,
        by: TestClient = requester,
    ): String = request(body, by).andExpect(status().isCreated).read("$.id")

    /** Slice 15d stage 5 (UC-SAL-037): a debit note's body. */
    fun debitBody(
        sale: String,
        lines: String? = lines(1 to 10_000L),
        reasonKind: String = "ERROR",
        date: LocalDate = c.today(),
        reason: String = "Precio mal facturado",
        extra: String = "",
    ): String =
        """{"saleId":"$sale","reasonKind":"$reasonKind","reason":"$reason","noteDate":"$date"""" +
            (lines?.let { ""","lines":$it""" } ?: "") + (if (extra.isEmpty()) "" else ",$extra") + "}"

    fun requestDebit(
        body: String,
        by: TestClient = requester,
        key: Map<String, String> = key(),
    ): ResultActions = by.post("$SALE_NOTES/debit", body, key)

    fun debitRequested(
        body: String,
        by: TestClient = requester,
    ): String = requestDebit(body, by).andExpect(status().isCreated).read("$.id")

    fun note(
        id: String,
        by: TestClient = reader,
    ): ResultActions = by.get("$SALE_NOTES/$id")

    fun version(id: String): Long = c.query("SELECT version FROM sale_note WHERE id = ?::uuid", id).single()["version"].long()

    fun status(id: String): String = c.query("SELECT status FROM sale_note WHERE id = ?::uuid", id).single()["status"] as String

    fun felStatus(id: String): String? =
        c.query("SELECT fel_status FROM sale_note WHERE id = ?::uuid", id).single()["fel_status"] as String?

    fun authorize(
        id: String,
        version: Long = version(id),
        by: TestClient = authoriser,
    ): ResultActions = by.post("$SALE_NOTES/$id/authorize", "{}", ifMatch(version))

    fun authorized(
        id: String,
        by: TestClient = authoriser,
    ): ResultActions = authorize(id, by = by).andExpect(status().isOk)

    fun reject(
        id: String,
        reason: String = "No procede",
        version: Long = version(id),
        by: TestClient = authoriser,
    ): ResultActions = by.post("$SALE_NOTES/$id/reject", """{"reason":"$reason"}""", ifMatch(version))

    fun withdraw(
        id: String,
        version: Long = version(id),
        by: TestClient = requester,
    ): ResultActions = by.post("$SALE_NOTES/$id/withdraw", "{}", ifMatch(version))

    fun void(
        id: String,
        reason: String = "Se acreditó a la factura equivocada",
        version: Long = version(id),
        by: TestClient = voider,
    ): ResultActions = by.post("$SALE_NOTES/$id/void", """{"reason":"$reason"}""", ifMatch(version))

    /** The entry a note posted (its MAIN, not its reversal), or null before it posts. */
    fun entry(id: String): Map<String, Any?>? =
        c
            .query(
                "SELECT id, number, type, origin, status, entry_date, document_type, document_purpose, reference, total, reversed_by " +
                    "FROM journal_entry WHERE document_type = 'SALE_NOTE' AND document_id = ?::uuid AND reversal_of IS NULL " +
                    "AND document_purpose = 'MAIN'",
                id,
            ).singleOrNull()

    /** The note's cost entry (purpose COST, not its reversal), or null when its returns had no value. */
    fun costEntry(id: String): Map<String, Any?>? =
        c
            .query(
                "SELECT id, number, type, status, total, line_count FROM journal_entry WHERE document_type = 'SALE_NOTE' " +
                    "AND document_id = ?::uuid AND reversal_of IS NULL AND document_purpose = 'COST'",
                id,
            ).singleOrNull()

    /** A body of goods lines `[saleLineNo to quantityReturned]` (thousandths): the server derives each credit. */
    fun goodsLines(vararg lines: Pair<Int, Long>): String =
        lines.joinToString(",", "[", "]") { (no, quantity) -> """{"saleLineNo":$no,"quantityReturned":$quantity}""" }

    /** The note's stock movements as (kind, product, quantity in, quantity out, value in, value out, date). */
    fun movements(id: String): List<Map<String, Any?>> =
        c.query(
            "SELECT kind, product_id, quantity_in, quantity_out, value_in, value_out, movement_date, source_movement_id " +
                "FROM stock_movement WHERE document_type = 'SALE_NOTE' AND document_id = ?::uuid ORDER BY sequence",
            id,
        )

    /** The lines of a note's entry as (account code, debit, credit). */
    fun lines(id: String): List<Triple<Any?, Long, Long>> =
        c.entryLines(checkNotNull(entry(id))["id"]).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) }

    /** A sale of a service line of [amount] (IVA included) to the credit customer, as UC-SAL-003 issues it. */
    fun sale(
        amount: Long = 100_000,
        date: LocalDate = c.today(),
        customer: UUID = c.credit,
    ): String = desk.sale(amount, customer = customer, date = date)

    /** The number of notes per status, to show what a refusal left. */
    fun count(): Long = c.query("SELECT count(*) AS n FROM sale_note").single()["n"].long()
}
