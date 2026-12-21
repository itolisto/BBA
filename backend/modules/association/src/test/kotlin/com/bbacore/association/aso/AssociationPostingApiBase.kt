package com.bbacore.association.aso

import com.jayway.jsonpath.JsonPath
import org.springframework.test.web.servlet.ResultActions
import java.time.LocalDate
import java.util.UUID

/**
 * The fixtures of the posting's tests (UC-ASO-080..082, T-ASOC S6 stage 1; BR-ASO-029): the association's default accounts over the test
 * chart, savings records written as the owner (the savings' own tests cover their making), loans that are really `VIGENTE`, lots applied
 * through their endpoints, the people who read, post and void, and the entry of a posted movement read back. Every member and person is
 * invented ("Asociado demo N", `example.test`).
 */
internal abstract class AssociationPostingApiBase : AssociationLotApiBase() {
    protected val postings = "$base/postings"
    protected val read = AsoPermissions.ENTRY_READ
    protected val post = AsoPermissions.ENTRY_POST
    protected val void = AsoPermissions.ENTRY_VOID

    /** The chart's accounts the defaults use (distinct, so a line's account says which part it is). */
    protected fun Org.defaults() {
        exec(
            "INSERT INTO association_account_default (tenant_id, key, account_id) VALUES " +
                "('$tenant', 'SAVINGS_ORDINARY', '${accounts.getValue("21")}'), " +
                "('$tenant', 'SAVINGS_EXTRAORDINARY', '${accounts.getValue("31")}'), " +
                "('$tenant', 'EMPLOYER_CONTRIBUTION', '${accounts.getValue("43")}'), " +
                "('$tenant', 'EMPLOYER_RECEIVABLE', '${accounts.getValue("41102")}'), " +
                "('$tenant', 'INTEREST_INCOME', '${accounts.getValue("42")}')",
        )
    }

    protected fun Org.acc(code: String): String = accounts.getValue(code).toString()

    /** Reads, posts and voids: three people, so the poster is never the voider. */
    protected inner class Desk(
        val org: Org,
    ) {
        val reader = org.person(read)
        val poster = org.person(read, post)
        val poster2 = org.person(read, post)
        val voider = org.person(read, void)
        val admin = org.person(read, post, void)
        val stranger = org.person(AsoPermissions.LOAN_READ)
    }

    private var savings = 0

    /** A savings record written as the owner (UC-ASO-020's own tests cover the endpoint); [kind] `PLANILLA`, `DEPOSITO` or `RETIRO`. */
    protected fun Org.saving(
        member: Member,
        kind: String = "PLANILLA",
        date: LocalDate = today,
        ordinary: Long = 30_000,
        extraordinary: Long = 0,
        employer: Long = if (kind == "PLANILLA") 30_000 else 0,
    ): String {
        val id = UUID.randomUUID().toString()
        val number = "AH-$NUM_YEAR-%06d".format(900_000 + ++savings)
        val channel = if (kind == "PLANILLA") "NULL" else "'CAJA'"
        val salary = if (kind == "PLANILLA") "1000000" else "NULL"
        exec(
            "INSERT INTO association_saving (id, tenant_id, saving_number, member_id, kind, channel, saving_date, month, reference, " +
                "ordinary, extraordinary, employer, salary, created_by) VALUES ('$id', '$tenant', '$number', '${member.id}', '$kind', " +
                "$channel, '$date', '${date.toString().take(MONTH)}', 'Ref', $ordinary, $extraordinary, $employer, $salary, " +
                "'${UUID.randomUUID()}')",
        )
        return id
    }

    protected fun Org.postBody(vararg fields: Pair<String, String>): String =
        fields.joinToString(",", "{", "}") { (name, value) -> "\"$name\":\"$value\"" }

    protected fun Org.postIt(
        by: Person,
        kind: String,
        id: String,
        body: String = "{}",
        key: String = UUID.randomUUID().toString(),
    ): ResultActions = by.client.post("$postings/$kind/$id", body, mapOf("Idempotency-Key" to key))

    protected fun Org.voidIt(
        by: Person,
        kind: String,
        id: String,
        version: Long,
        reason: String = "Cuenta equivocada",
    ): ResultActions = by.client.post("$postings/$kind/$id/void", """{"reason":"$reason"}""", mapOf("If-Match" to "\"$version\""))

    protected fun Org.queue(
        by: Person,
        query: String = "",
    ): ResultActions = by.client.get("$postings$query")

    /** The movement's current row as the queue answers it. */
    protected fun Org.entryOf(
        kind: String,
        id: String,
    ): String? = query("SELECT entry_id::text AS entry FROM ${table(kind)} WHERE id = ?::uuid", id).single()["entry"] as String?

    protected fun table(kind: String) =
        when (kind) {
            "SAVING" -> "association_saving"
            "PAYMENT" -> "association_loan_payment"
            else -> "association_lot"
        }

    protected fun Org.versionOf(
        kind: String,
        id: String,
    ): Long = query("SELECT version FROM ${table(kind)} WHERE id = ?::uuid", id).single()["version"] as Long

    /** The lines of an entry by account code: debit and credit. */
    protected fun Org.linesOf(entry: String): Map<String, Pair<Long, Long>> =
        query(
            "SELECT a.code, l.debit, l.credit FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                "WHERE l.entry_id = ?::uuid ORDER BY l.line_no",
            entry,
        ).associate { (it["code"] as String) to ((it["debit"] as Long) to (it["credit"] as Long)) }

    /** The ledger's balance of an account by code: debits less credits over every line, a reversal included. */
    protected fun Org.balance(code: String): Long =
        query(
            "SELECT coalesce(sum(l.debit - l.credit), 0)::bigint AS balance FROM journal_entry_line l " +
                "WHERE l.tenant_id = '$tenant' AND l.account_id = ?::uuid",
            acc(code),
        ).single()["balance"] as Long

    /** The live (`POSTED`) entries of a document. */
    protected fun Org.liveEntries(
        type: String,
        id: String,
    ): Int =
        query(
            "SELECT 1 FROM journal_entry WHERE tenant_id = '$tenant' AND document_type = '$type' AND document_id = ?::uuid " +
                "AND status = 'POSTED'",
            id,
        ).size

    protected fun <T> ResultActions.at(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    /** A lot of [count] loans applied in full today by the lot's own endpoints; the lot's id, the loans and the total. */
    protected fun Org.appliedLot(count: Int = 2): Triple<String, List<Loan>, Long> {
        val loans = List(count) { live() }
        val id = sent(monthOf(loans[0]))
        val total = returned(id).second
        apply(id, total).ok()
        return Triple(id, loans, total)
    }

    private companion object {
        const val MONTH = 7
    }
}
