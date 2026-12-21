package com.bbacore.association.aso

import com.bbacore.audit.api.AuditSeverity
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.ledger.api.voidByAuthor
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

/** The accounts a poster chose in UC-ASO-081's body: accounts only, each optional. */
internal class PostingAccounts(
    val counterpart: UUID? = null,
    val ordinary: UUID? = null,
    val extraordinary: UUID? = null,
    val employer: UUID? = null,
    val interest: UUID? = null,
)

/** The filters of UC-ASO-080, read and checked by the controller. */
internal class PostingFilter(
    val posted: Boolean,
    val kind: String?,
    val month: String?,
)

/**
 * UC-ASO-080, UC-ASO-081 and UC-ASO-082 (BR-ASO-029, BR-JRN-014, BR-APR-007): the association's subledger movements (a member's savings
 * record, a manual payment, an applied lot) are posted to the ledger as one `DI` each, and voided back to the queue. Plain SQL, the posting
 * model of the disbursement.
 *
 * **Amounts come from the records, accounts from the poster:** each positive part of the record credits the account named (or its
 * default) and the counterpart debits the sum, a negative part (a withdrawal) debits its account and the counterpart credits; a payment's
 * and a lot's capital credits each loan's stored receivable account (the live disbursement's), which the poster cannot change. The
 * database proves it again (`association_posting_agrees`, migration `aso_posting`).
 *
 * Lock order: a saving: the member `FOR NO KEY UPDATE`, then the saving; a payment: the loan, then the payment; a lot: the lot. Then the
 * period (`Postings.checkPeriod`, strict: BR-JRN-018's late posting does not apply), `Postings.post`, the record's conditional update. The
 * void: the same locks, `Postings.checkVoid` (the entry's own month must be open), `Postings.voidFor`, then the record's update.
 */
@Service
internal class AssociationPostingService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val postings: Postings,
    private val accounts: Accounts,
    private val holds: List<AccountHolds>,
    private val clock: Clock,
) {
    /** UC-ASO-080: the movements to post (or posted), by the page's sort, then kind and id. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: PostingFilter,
    ): AssociationPostingListResponse {
        gate.require()
        val tenant = TenantContext.require()
        val params = mutableMapOf<String, Any>("tenant" to tenant)
        val posted = if (filter.posted) "IS NOT NULL" else "IS NULL"
        val month = filter.month
        val from = month?.let { LocalDate.parse("$it-01") }

        fun window(column: String): String {
            if (from == null) return ""
            params["from"] = from
            params["to"] = from.plusMonths(1)
            return " AND $column >= :from AND $column < :to"
        }
        val branches = mutableListOf<String>()
        if (filter.kind == null || filter.kind == SAVING) {
            branches +=
                "SELECT 'SAVING' AS kind, s.id, s.saving_number AS number, s.saving_date AS moved_on, " +
                "abs(s.ordinary) + abs(s.extraordinary) + abs(s.employer) AS total, " +
                "s.posted_at AS posted_at FROM association_saving s " +
                "WHERE s.tenant_id = :tenant AND s.status = 'REGISTRADO' AND s.entry_id $posted" + window("s.saving_date")
        }
        if (filter.kind == null || filter.kind == PAYMENT) {
            branches +=
                "SELECT 'PAYMENT' AS kind, p.id, p.number AS number, p.paid_on AS moved_on, p.amount AS total, p.posted_at AS posted_at " +
                "FROM association_loan_payment p " +
                "WHERE p.tenant_id = :tenant AND p.status = 'REGISTRADO' AND p.kind <> 'LOTE' AND p.entry_id $posted" +
                window("p.paid_on")
        }
        if (filter.kind == null || filter.kind == LOT) {
            branches +=
                "SELECT 'LOT' AS kind, l.id, l.number AS number, r.payroll_entry_date AS moved_on, r.actual_total AS total, " +
                "l.posted_at AS posted_at FROM association_lot l " +
                "JOIN association_lot_return r ON r.tenant_id = l.tenant_id AND r.id = l.applied_return_id " +
                "WHERE l.tenant_id = :tenant AND l.status = 'APLICADO' AND l.entry_id $posted" + window("r.payroll_entry_date")
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "date" -> "q.moved_on"
                        "number" -> "q.number"
                        "total" -> "q.total"
                        "postedAt" -> "q.posted_at"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", q.kind, q.id"
        val keys =
            jdbc
                .sql(
                    "SELECT q.kind, q.id FROM (${branches.joinToString(" UNION ALL ")}) q WHERE q.total > 0 " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rs.getString("kind") to rs.getObject("id", UUID::class.java) }
                .list()
        val defaults = defaults()
        val movements = keys.take(request.size).map { (kind, id) -> read(kind, id, lock = false) }
        val items = view(movements, defaults)
        return AssociationPostingListResponse(items, PageInfo(size = request.size, hasNext = keys.size > request.size))
    }

    /** UC-ASO-081: posts one movement as a `DI`, with the accounts named (or their defaults). */
    @Transactional
    fun post(
        kind: String,
        id: UUID,
        chosen: PostingAccounts,
        session: CurrentSession,
    ): AssociationPostingResponse {
        gate.require()
        val movement = lock(kind, id)
        // E3, E4: what is not posted on its own, or is posted already (the lock makes a second click see the first).
        if (movement.fromLot) throw ApiException(AsoErrorCode.ASO_NOT_POSTABLE, mapOf("reason" to "FROM_LOT"))
        if (!movement.live) throw ApiException(AsoErrorCode.ASO_NOT_POSTABLE, mapOf("reason" to "NOT_LIVE"))
        movement.entryId?.let { entry ->
            throw ApiException(AsoErrorCode.ASO_ALREADY_POSTED, mapOf("entry" to postings.states(listOf(entry))[entry]?.number))
        }
        if (movement.parts.isEmpty()) throw ApiException(AsoErrorCode.ASO_NOT_POSTABLE, mapOf("reason" to "NO_AMOUNT"))
        // E5: the parts are what the record says and add up to its total.
        val sum = movement.parts.sumOf { abs(it.credit) }
        if (sum != movement.total) {
            throw ApiException(AsoErrorCode.ASO_POSTING_PARTS_MISMATCH, mapOf("expected" to movement.total, "actual" to sum))
        }

        // E6, E7, E8: the accounts, from the poster or the defaults, each an active posting account with no dimension of its own.
        val resolved = resolve(movement, defaults(), chosen)
        checkAccounts(resolved)
        val lines = linesOf(movement, resolved)

        // E9: the movement's date must be in an open month (BR-JRN-004); BR-JRN-018's late posting does not apply, so the period is asked
        // strictly: a movement of a closed month stays in the queue.
        val date = checkNotNull(movement.date) { "a live movement has its date" }
        postings.checkPeriod(date)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(movement.documentType, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = date,
                    concept = movement.concept.take(MAX_CONCEPT),
                    reference = movement.reference,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        val now = clock.instant().toSqlTimestamp()
        val moved =
            jdbc
                .sql(
                    "UPDATE ${movement.table} SET entry_id = :entry, posted_by = :by, posted_at = :at, updated_at = :at, " +
                        "updated_by = :by, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND entry_id IS NULL",
                ).param("entry", entry.id)
                .param("by", session.userId)
                .param("at", now)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", movement.version)
                .update()
        check(moved == 1) { "the movement was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_entry.post",
            movement.documentType.name,
            id,
            mapOf(
                "kind" to kind,
                "number" to movement.number,
                "entry" to entry.number,
                "date" to date,
                "total" to movement.total,
            ),
        )
        return view(listOf(read(kind, id, lock = false)), defaults()).single()
    }

    /** UC-ASO-082: voids a posting, by another person than its poster; the movement goes back to the queue. */
    @Transactional
    fun void(
        kind: String,
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationPostingResponse {
        gate.require()
        val movement = lock(kind, id)
        if (movement.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to movement.version))
        }
        // E3: nothing to void.
        val entryId = movement.entryId ?: throw ApiException(AsoErrorCode.ASO_NOT_POSTED)
        // E4, BR-APR-007: whoever posted it does not void it, the administrator holding both permissions included.
        // `refuseVoidByAuthor` compares only: a NULL poster would pass it, so a posting with no poster is refused here (the database's CHECK
        // keeps the three columns together, so it cannot happen).
        val poster = movement.postedBy ?: throw voidByAuthor(movement.documentType)
        refuseVoidByAuthor(movement.documentType, poster, session.userId)
        // E5: a posting whose month has closed is not voided (BR-ASO-029; the ledger would reverse it in the current month, BR-JRN-019):
        // JRN_PERIOD_CLOSED, with the movement staying posted.
        val document = DocumentRef(movement.documentType, id)
        postings.checkVoid(document, keepDate = true)
        postings.voidFor(document, reason, session.userId)
        val now = clock.instant().toSqlTimestamp()
        val cleared =
            jdbc
                .sql(
                    "UPDATE ${movement.table} SET entry_id = NULL, posted_by = NULL, posted_at = NULL, updated_at = :at, " +
                        "updated_by = :by, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND entry_id = :entry",
                ).param("at", now)
                .param("by", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .param("entry", entryId)
                .update()
        check(cleared == 1) { "the movement was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_entry.void",
            movement.documentType.name,
            id,
            mapOf("kind" to kind, "number" to movement.number, "total" to movement.total, "postedBy" to movement.postedBy),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return view(listOf(read(kind, id, lock = false)), defaults()).single()
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** One part of a movement: [credit] cents, above zero for a credit and below for a debit; [fixed] is a loan's stored receivable account. */
    private class Part(
        val role: String,
        val credit: Long,
        val fixed: UUID? = null,
    )

    /** What a record says: its parts, its date and total, and its posting. */
    private class Movement(
        val kind: String,
        val id: UUID,
        val number: String,
        val date: LocalDate?,
        val live: Boolean,
        val fromLot: Boolean,
        val total: Long,
        val parts: List<Part>,
        val payroll: Boolean,
        val entryId: UUID?,
        val postedBy: UUID?,
        val postedAt: Instant?,
        val version: Long,
        val memberId: UUID? = null,
        val memberNumber: String? = null,
        val memberName: String? = null,
        val loanNumber: String? = null,
        val month: String? = null,
    ) {
        val documentType: DocumentType =
            when (kind) {
                SAVING -> DocumentType.ASSOCIATION_SAVING
                PAYMENT -> DocumentType.ASSOCIATION_PAYMENT
                else -> DocumentType.ASSOCIATION_LOT
            }
        val table: String =
            when (kind) {
                SAVING -> "association_saving"
                PAYMENT -> "association_loan_payment"
                else -> "association_lot"
            }
        val reference: String get() = "AS-$number"
        val concept: String
            get() =
                when (kind) {
                    SAVING -> "Ahorro $number · $memberNumber"
                    PAYMENT -> "Pago de préstamo $number · $loanNumber"
                    else -> "Descuentos RR. HH. $number"
                }
    }

    /** The movement locked in the order of its kind: the member then the saving, the loan then the payment, the lot. */
    private fun lock(
        kind: String,
        id: UUID,
    ): Movement {
        val tenant = TenantContext.require()
        when (kind) {
            SAVING -> {
                val member = owner("SELECT member_id FROM association_saving WHERE tenant_id = :tenant AND id = :id", id)
                jdbc
                    .sql("SELECT id FROM association_member WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                    .param("tenant", tenant)
                    .param("id", member)
                    .query(UUID::class.java)
                    .single()
            }
            PAYMENT -> {
                val loan = owner("SELECT loan_id FROM association_loan_payment WHERE tenant_id = :tenant AND id = :id", id)
                store.require(loan, lock = true)
            }
        }
        return read(kind, id, lock = true)
    }

    private fun owner(
        sql: String,
        id: UUID,
    ): UUID =
        jdbc
            .sql(sql)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(UUID::class.java)
            .optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    private fun read(
        kind: String,
        id: UUID,
        lock: Boolean,
    ): Movement =
        when (kind) {
            SAVING -> readSaving(id, lock)
            PAYMENT -> readPayment(id, lock)
            else -> readLot(id, lock)
        }

    private fun readSaving(
        id: UUID,
        lock: Boolean,
    ): Movement =
        jdbc
            .sql(
                "SELECT s.saving_number, s.saving_date, s.status, s.kind, s.ordinary, s.extraordinary, s.employer, s.entry_id, " +
                    "s.posted_by, " +
                    "s.posted_at, s.version, s.member_id, m.member_number, m.name FROM association_saving s " +
                    "JOIN association_member m ON m.tenant_id = s.tenant_id AND m.id = s.member_id " +
                    "WHERE s.tenant_id = :tenant AND s.id = :id" + if (lock) " FOR NO KEY UPDATE OF s" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                val parts =
                    listOf(
                        Part(SAVINGS_ORDINARY, rs.getLong("ordinary")),
                        Part(SAVINGS_EXTRAORDINARY, rs.getLong("extraordinary")),
                        Part(EMPLOYER_CONTRIBUTION, rs.getLong("employer")),
                    ).filter { it.credit != 0L }
                Movement(
                    kind = SAVING,
                    id = id,
                    number = rs.getString("saving_number"),
                    date = rs.getObject("saving_date", LocalDate::class.java),
                    live = rs.getString("status") == "REGISTRADO",
                    fromLot = false,
                    total = parts.sumOf { abs(it.credit) },
                    parts = parts,
                    payroll = rs.getString("kind") == "PLANILLA",
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    postedBy = rs.getObject("posted_by", UUID::class.java),
                    postedAt = rs.instantOrNull("posted_at"),
                    version = rs.getLong("version"),
                    memberId = rs.getObject("member_id", UUID::class.java),
                    memberNumber = rs.getString("member_number"),
                    memberName = rs.getString("name"),
                )
            }.optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    private fun readPayment(
        id: UUID,
        lock: Boolean,
    ): Movement {
        val row =
            jdbc
                .sql(
                    "SELECT p.number, p.paid_on, p.status, p.kind, p.amount, p.interest, p.capital, p.entry_id, p.posted_by, " +
                        "p.posted_at, " +
                        "p.version, l.loan_number, l.member_id, m.member_number, m.name, " +
                        "(SELECT d.receivable_account_id FROM association_disbursement d WHERE d.tenant_id = p.tenant_id " +
                        "AND d.loan_id = p.loan_id AND d.status = 'REGISTRADO') AS receivable " +
                        "FROM association_loan_payment p JOIN association_loan l ON l.tenant_id = p.tenant_id AND l.id = p.loan_id " +
                        "JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id " +
                        "WHERE p.tenant_id = :tenant AND p.id = :id" + if (lock) " FOR NO KEY UPDATE OF p" else "",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    val capital = rs.getLong("capital")
                    val receivable = rs.getObject("receivable", UUID::class.java)
                    val parts =
                        listOf(Part(CAPITAL, capital, receivable), Part(INTEREST, rs.getLong("interest")))
                            .filter { it.credit != 0L }
                    Movement(
                        kind = PAYMENT,
                        id = id,
                        number = rs.getString("number"),
                        date = rs.getObject("paid_on", LocalDate::class.java),
                        live = rs.getString("status") == "REGISTRADO",
                        fromLot = rs.getString("kind") == "LOTE",
                        total = rs.getLong("amount"),
                        parts = parts,
                        payroll = false,
                        entryId = rs.getObject("entry_id", UUID::class.java),
                        postedBy = rs.getObject("posted_by", UUID::class.java),
                        postedAt = rs.instantOrNull("posted_at"),
                        version = rs.getLong("version"),
                        memberId = rs.getObject("member_id", UUID::class.java),
                        memberNumber = rs.getString("member_number"),
                        memberName = rs.getString("name"),
                        loanNumber = rs.getString("loan_number"),
                    )
                }.optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        // A capital with no stored receivable account cannot be posted: the database's agreement refuses it too.
        check(row.parts.none { it.role == CAPITAL && it.fixed == null }) { "a payment's loan has its live disbursement" }
        return row
    }

    private fun readLot(
        id: UUID,
        lock: Boolean,
    ): Movement {
        val head =
            jdbc
                .sql(
                    "SELECT l.number, l.month, l.status, l.entry_id, l.posted_by, l.posted_at, l.version, r.payroll_entry_date, " +
                        "r.actual_total FROM association_lot l " +
                        "LEFT JOIN association_lot_return r ON r.tenant_id = l.tenant_id AND r.id = l.applied_return_id " +
                        "WHERE l.tenant_id = :tenant AND l.id = :id" + if (lock) " FOR NO KEY UPDATE OF l" else "",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    LotHead(
                        rs.getString("number"),
                        rs.getString("month"),
                        rs.getString("status"),
                        rs.getObject("entry_id", UUID::class.java),
                        rs.getObject("posted_by", UUID::class.java),
                        rs.instantOrNull("posted_at"),
                        rs.getLong("version"),
                        rs.getObject("payroll_entry_date", LocalDate::class.java),
                        rs.getLong("actual_total"),
                    )
                }.optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        // The capital per stored receivable account and the interest, from the live `LOTE` payments (a payment whose loan has no live
        // disbursement drops out, and the parts then fall short of the total: ASO_POSTING_PARTS_MISMATCH).
        val capital = mutableListOf<Part>()
        var interest = 0L
        jdbc
            .sql(
                "SELECT d.receivable_account_id AS account, sum(p.capital) AS capital, sum(p.interest) AS interest " +
                    "FROM association_loan_payment p JOIN association_disbursement d ON d.tenant_id = p.tenant_id " +
                    "AND d.loan_id = p.loan_id AND d.status = 'REGISTRADO' " +
                    "WHERE p.tenant_id = :tenant AND p.lot_id = :id AND p.kind = 'LOTE' AND p.status = 'REGISTRADO' " +
                    "GROUP BY d.receivable_account_id ORDER BY d.receivable_account_id",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                val amount = rs.getLong("capital")
                if (amount != 0L) capital += Part(CAPITAL, amount, rs.getObject("account", UUID::class.java))
                interest += rs.getLong("interest")
            }.list()
        val parts = capital + listOfNotNull(Part(INTEREST, interest).takeIf { interest != 0L })
        return Movement(
            kind = LOT,
            id = id,
            number = head.number,
            date = head.date,
            live = head.status == "APLICADO" && head.date != null,
            fromLot = false,
            total = head.total,
            parts = parts,
            payroll = true,
            entryId = head.entryId,
            postedBy = head.postedBy,
            postedAt = head.postedAt,
            version = head.version,
            month = head.month,
        )
    }

    private class LotHead(
        val number: String,
        val month: String,
        val status: String,
        val entryId: UUID?,
        val postedBy: UUID?,
        val postedAt: Instant?,
        val version: Long,
        val date: LocalDate?,
        val total: Long,
    )

    private fun defaults(): Map<String, UUID> =
        jdbc
            .sql("SELECT key, account_id FROM association_account_default WHERE tenant_id = :tenant ORDER BY key")
            .param("tenant", TenantContext.require())
            .query { rs, _ -> rs.getString("key") to rs.getObject("account_id", UUID::class.java) }
            .list()
            .toMap()

    /** A line before its account is checked: [credit] signed as the part is, [field] the body's field that names its account. */
    private class Resolved(
        val role: String,
        val credit: Long,
        val account: UUID?,
        val fixed: Boolean,
        val field: String?,
    )

    /** The parts and the counterpart with the accounts named in [chosen], else the defaults; the counterpart is minus the parts' sum. */
    private fun resolve(
        movement: Movement,
        defaults: Map<String, UUID>,
        chosen: PostingAccounts,
    ): List<Resolved> {
        val lines =
            movement.parts.map { part ->
                if (part.fixed != null) {
                    Resolved(part.role, part.credit, part.fixed, true, null)
                } else {
                    val named =
                        when (part.role) {
                            SAVINGS_ORDINARY -> chosen.ordinary
                            SAVINGS_EXTRAORDINARY -> chosen.extraordinary
                            EMPLOYER_CONTRIBUTION -> chosen.employer
                            else -> chosen.interest
                        }
                    val key = if (part.role == INTEREST) "INTEREST_INCOME" else part.role
                    Resolved(part.role, part.credit, named ?: defaults[key], false, fieldOf(part.role))
                }
            }
        val net = -movement.parts.sumOf { it.credit }
        if (net == 0L) return lines
        val counterpart = chosen.counterpart ?: if (movement.payroll) defaults["EMPLOYER_RECEIVABLE"] else null
        return lines + Resolved(COUNTERPART, net, counterpart, false, COUNTERPART_FIELD)
    }

    /** E6, E7, E8: every line has an account, and each a poster named or defaulted is an active posting account with no dimension of its own. */
    private fun checkAccounts(lines: List<Resolved>) {
        val errors = mutableListOf<FieldError>()
        val found = accounts.find(lines.mapNotNull { it.account }.toSet())
        val receivables = loanReceivables()
        lines.filter { !it.fixed }.forEach { line ->
            val field = checkNotNull(line.field)
            val id = line.account
            if (id == null) {
                errors += FieldError(field, FieldErrorCode.REQUIRED)
                return@forEach
            }
            val account = found[id]
            when {
                account == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                account.status != "ACTIVE" -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
                account.role != "POSTING" -> errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "GROUP"))
                account.requiredDimensions.isNotEmpty() ->
                    errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "DIMENSION_REQUIRED"))
                // BR-ASO-029: no system role names it, it is no subledger's group, no bank account's ledger account (BR-TRE-005's test: those
                // accounts move only by their own documents), and no loan's receivable (it moves only by the loans' own capital lines).
                account.systemRoles.isNotEmpty() ->
                    errors +=
                        FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "SYSTEM_ROLE"))
                account.subledgerGroup -> errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "SUBLEDGER"))
                holds.any { it.holder(HOLD_ROLE, id) != null } ->
                    errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "BANK_ACCOUNT"))
                id in receivables -> errors += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "LOAN_RECEIVABLE"))
            }
        }
        // The counterpart is none of the other lines' accounts, and interest is no loan's receivable (the capital line is exact).
        val counterpart = lines.firstOrNull { it.role == COUNTERPART }
        val others = lines.filter { it.role != COUNTERPART }.mapNotNull { it.account }.toSet()
        if (counterpart?.account != null && counterpart.account in others) {
            errors += FieldError(COUNTERPART_FIELD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "SAME_ACCOUNT"))
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /**
     * The accounts that are some loan's receivable: every disbursement's stored account (voided ones too, a repeat disbursement takes the
     * default again) and the defaults a loan product is disbursed to (`LOAN_*`, BR-ASO-002). No overridable line of a posting may use one.
     */
    private fun loanReceivables(): Set<UUID> {
        val tenant = TenantContext.require()
        return (
            jdbc
                .sql("SELECT DISTINCT receivable_account_id FROM association_disbursement WHERE tenant_id = :tenant")
                .param("tenant", tenant)
                .query(UUID::class.java)
                .list() +
                jdbc
                    .sql("SELECT account_id FROM association_account_default WHERE tenant_id = :tenant AND key LIKE 'LOAN%'")
                    .param("tenant", tenant)
                    .query(UUID::class.java)
                    .list()
        ).filterNotNull().toSet()
    }

    /** The entry's lines: a positive credit credits, a negative one debits its account (a withdrawal's mirrored sides). */
    private fun linesOf(
        movement: Movement,
        lines: List<Resolved>,
    ): List<PostingLine> =
        lines.map { line ->
            PostingLine(
                accountId = checkNotNull(line.account),
                debit = if (line.credit < 0) -line.credit else 0,
                credit = if (line.credit > 0) line.credit else 0,
                description = "${descriptionOf(line.role)} · ${movement.number}".take(MAX_CONCEPT),
            )
        }

    private fun descriptionOf(role: String): String =
        when (role) {
            SAVINGS_ORDINARY -> "Ahorro ordinario"
            SAVINGS_EXTRAORDINARY -> "Ahorro extraordinario"
            EMPLOYER_CONTRIBUTION -> "Aporte patronal"
            CAPITAL -> "Capital"
            INTEREST -> "Intereses"
            else -> "Contrapartida"
        }

    private fun fieldOf(role: String): String =
        when (role) {
            SAVINGS_ORDINARY -> "ordinaryAccountId"
            SAVINGS_EXTRAORDINARY -> "extraordinaryAccountId"
            EMPLOYER_CONTRIBUTION -> "employerAccountId"
            else -> "interestAccountId"
        }

    /** The movements as the queue shows them: the lines proposed while unposted, the entry's own once posted. */
    private fun view(
        movements: List<Movement>,
        defaults: Map<String, UUID>,
    ): List<AssociationPostingResponse> {
        val entries = postings.states(movements.mapNotNull { it.entryId })
        val posted = movements.filter { it.entryId != null }.associate { it.id to postings.lines(checkNotNull(it.entryId)) }
        val proposed = movements.filter { it.entryId == null }.associate { it.id to resolve(it, defaults, PostingAccounts()) }
        val names =
            accounts.find(
                (posted.values.flatten().map { it.accountId } + proposed.values.flatten().mapNotNull { it.account }).toSet(),
            )
        return movements.map { movement ->
            val entry = movement.entryId?.let { entries[it] }
            AssociationPostingResponse(
                kind = movement.kind,
                id = movement.id,
                number = movement.number,
                reference = movement.reference,
                date = checkNotNull(movement.date) { "a listed movement has its date" },
                total = movement.total,
                state = if (movement.entryId == null) "UNPOSTED" else "POSTED",
                memberId = movement.memberId,
                memberNumber = movement.memberNumber,
                memberName = movement.memberName,
                loanNumber = movement.loanNumber,
                month = movement.month,
                version = movement.version,
                entry = entry?.let { AssociationPostingEntry(it.id, it.number, it.date) },
                postedBy = movement.postedBy,
                postedAt = movement.postedAt,
                lines =
                    if (movement.entryId != null) {
                        posted.getValue(movement.id).map { line ->
                            val account = names[line.accountId]
                            AssociationPostingLine(
                                role = null,
                                side = if (line.debit > 0) "DEBIT" else "CREDIT",
                                amount = if (line.debit > 0) line.debit else line.credit,
                                accountId = line.accountId,
                                accountCode = account?.code,
                                accountName = account?.name,
                                fixed = false,
                            )
                        }
                    } else {
                        proposed.getValue(movement.id).map { line -> proposalLine(line, names) }
                    },
            )
        }
    }

    private fun proposalLine(
        line: Resolved,
        names: Map<UUID, AccountRef>,
    ): AssociationPostingLine {
        val account = line.account?.let { names[it] }
        return AssociationPostingLine(
            role = line.role,
            side = if (line.credit < 0) "DEBIT" else "CREDIT",
            amount = abs(line.credit),
            accountId = line.account,
            accountCode = account?.code,
            accountName = account?.name,
            fixed = line.fixed,
        )
    }

    companion object {
        const val SAVING = "SAVING"
        const val PAYMENT = "PAYMENT"
        const val LOT = "LOT"
        val KINDS = listOf(SAVING, PAYMENT, LOT)
        private const val ENTRY_TYPE = "DI"

        /** The role an account is asked of `AccountHolds` with: one outside the subledger roles, as the siblings do (a bank account's account). */
        private const val HOLD_ROLE = "CASH"
        private const val MAX_CONCEPT = 200
        private const val SAVINGS_ORDINARY = "SAVINGS_ORDINARY"
        private const val SAVINGS_EXTRAORDINARY = "SAVINGS_EXTRAORDINARY"
        private const val EMPLOYER_CONTRIBUTION = "EMPLOYER_CONTRIBUTION"
        private const val CAPITAL = "CAPITAL"
        private const val INTEREST = "INTEREST"
        private const val COUNTERPART = "COUNTERPART"
        private const val COUNTERPART_FIELD = "counterpartAccountId"
    }
}
