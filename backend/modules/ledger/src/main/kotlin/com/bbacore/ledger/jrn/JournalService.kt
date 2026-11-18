package com.bbacore.ledger.jrn

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** The filters of the register (UC-JRN-002), already checked by the controller. */
internal data class RegisterFilter(
    val from: LocalDate,
    val to: LocalDate,
    val statuses: List<String>,
    val types: List<String>,
    val accountId: UUID?,
    val text: String?,
)

/**
 * UC-JRN-001..004. Each method is one transaction bound to the session's tenant. The books are written with plain SQL: the
 * database enforces what must always hold (balance, period, append-only lines, one reversal; migration `jrn_journal_entry`),
 * and this class checks the same things first so the answer is a code and not a database error.
 */
@Service
internal class JournalService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val numbers: NumberSequences,
    private val clock: Clock,
) {
    private class AccountRow(
        val id: UUID,
        val code: String,
        val role: String,
        val status: String,
        val dimension: Boolean,
    )

    private class PeriodRow(
        val id: UUID,
        val status: String,
    )

    /**
     * UC-JRN-001. Joins the transaction of the idempotent request that calls it. The step numbers are the use case's.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun post(
        command: PostEntryCommand,
        session: CurrentSession,
    ): EntryResponse {
        // Steps 4 and 5: the amounts of each line, then the number of lines.
        command.lines.forEachIndexed { index, line ->
            if (line.debit > 0 && line.credit > 0) throw ApiException(JrnErrorCode.JRN_LINE_BOTH_SIDES, mapOf("line" to index + 1))
            if (line.debit == 0L && line.credit == 0L) throw ApiException(JrnErrorCode.JRN_LINE_NO_AMOUNT, mapOf("line" to index + 1))
        }
        if (command.lines.size < MIN_LINES) throw ApiException(JrnErrorCode.JRN_TOO_FEW_LINES, mapOf("minimum" to MIN_LINES))

        // Step 6: the accounts, in one query.
        checkAccounts(command.lines)

        // Step 7.
        val debit = command.lines.sumOf { it.debit }
        val credit = command.lines.sumOf { it.credit }
        if (debit != credit) throw ApiException(JrnErrorCode.JRN_ENTRY_UNBALANCED, mapOf("debit" to debit, "credit" to credit))

        // Step 8: the period under a shared lock, the number, the entry and its lines, the audit event.
        val period = lockPeriod(command.date.year, command.date.monthValue)
        val number = numbers.next(TYPE_MANUAL, command.date.year)
        val concept = command.concept ?: command.lines.firstNotNullOfOrNull { it.description }
        val id =
            insertEntry(
                number = number,
                type = TYPE_MANUAL,
                origin = ORIGIN_MANUAL,
                date = command.date,
                periodId = period.id,
                concept = concept,
                total = debit,
                lineCount = command.lines.size,
                reference = null,
                reversalOf = null,
                session = session,
            )
        insertLines(id, command.lines)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "journal_entry.post",
                entityType = "journal_entry",
                entityId = id,
                after = mapOf("number" to number, "date" to command.date.toString(), "total" to debit, "lineCount" to command.lines.size),
            ),
        )
        return read(id)
    }

    /** UC-JRN-002. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: RegisterFilter,
    ): ListResponse<EntrySummaryResponse> {
        val where = StringBuilder("e.tenant_id = :tenant AND e.entry_date BETWEEN :from AND :to")
        val parameters = linkedMapOf<String, Any?>("tenant" to TenantContext.require(), "from" to filter.from, "to" to filter.to)
        if (filter.statuses.isNotEmpty()) where.append(" AND e.status IN (:statuses)").also { parameters["statuses"] = filter.statuses }
        if (filter.types.isNotEmpty()) where.append(" AND e.type IN (:types)").also { parameters["types"] = filter.types }
        filter.accountId?.let {
            where.append(
                " AND EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = e.tenant_id AND l.entry_id = e.id AND l.account_id = :account)",
            )
            parameters["account"] = it
        }
        filter.text?.let {
            where.append(" AND (lower(e.number) LIKE :text ESCAPE '\\' OR lower(e.concept) LIKE :text ESCAPE '\\')")
            parameters["text"] = "%" +
                it
                    .lowercase()
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_") + "%"
        }
        parameters["limit"] = request.size + 1
        parameters["offset"] = request.offset
        var statement = jdbc.sql("$SELECT WHERE $where ORDER BY ${orderBy(request.sort)} LIMIT :limit OFFSET :offset")
        parameters.forEach { (name, value) -> statement = statement.param(name, value) }
        return ListResponse.ofFetched(statement.query { row, _ -> row.toSummary() }.list(), request.size)
    }

    /** UC-JRN-003. Another tenant's id is not found, the same as an id that does not exist (ADR-0004). */
    @Transactional(readOnly = true)
    fun get(id: UUID): EntryResponse = read(id)

    /**
     * UC-JRN-004. Locks, in this order, the period (shared), then the original (exclusive): a close of the period waits for
     * this void, and a second void of the same entry waits here and then finds it voided. The reversal is inserted before the
     * original is marked, because the mark points at it (the database checks that the pair mirrors each other).
     */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): EntryResponse {
        val first = findSummary(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (first.origin == ORIGIN_REVERSAL) throw ApiException(JrnErrorCode.JRN_ENTRY_IS_REVERSAL) // E5
        if (first.status != STATUS_POSTED) throw ApiException(JrnErrorCode.JRN_ENTRY_NOT_POSTED) // E4

        val period = lockPeriod(first.date.year, first.date.monthValue) // E3
        val original = lockEntry(id)
        if (original.status != STATUS_POSTED) throw ApiException(JrnErrorCode.JRN_ENTRY_NOT_POSTED) // E4, a second void got here first
        if (original.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to original.version))

        val number = numbers.next(TYPE_REVERSAL, original.date.year)
        val reversalId =
            insertEntry(
                number = number,
                type = TYPE_REVERSAL,
                origin = ORIGIN_REVERSAL,
                date = original.date,
                periodId = period.id,
                concept = null,
                total = original.total,
                lineCount = original.lineCount,
                reference = original.number,
                reversalOf = id,
                session = session,
            )
        // The same accounts in the same order, debit and credit swapped, descriptions copied.
        jdbc
            .sql(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit) " +
                    "SELECT tenant_id, :reversal, line_no, account_id, description, credit, debit FROM journal_entry_line " +
                    "WHERE tenant_id = :tenant AND entry_id = :original ORDER BY line_no",
            ).param("reversal", reversalId)
            .param("tenant", TenantContext.require())
            .param("original", id)
            .update()
        val marked =
            jdbc
                .sql(
                    "UPDATE journal_entry SET status = 'VOIDED', void_reason = :reason, reversed_by = :reversal, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE id = :id AND tenant_id = :tenant AND version = :version AND status = 'POSTED'",
                ).param("reason", reason)
                .param("reversal", reversalId)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("id", id)
                .param("tenant", TenantContext.require())
                .param("version", original.version)
                .update()
        check(marked == 1) { "the original was locked, so the conditional update must find it" }

        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "journal_entry.void",
                entityType = "journal_entry",
                entityId = id,
                before = mapOf("status" to STATUS_POSTED),
                after = mapOf("status" to "VOIDED", "reason" to reason, "reversal" to number),
            ),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "journal_entry.post",
                entityType = "journal_entry",
                entityId = reversalId,
                after =
                    mapOf(
                        "number" to number,
                        "origin" to ORIGIN_REVERSAL,
                        "total" to original.total,
                        "lineCount" to original.lineCount,
                    ),
            ),
        )
        return read(id)
    }

    // ---- reads ---------------------------------------------------------------------------------------------------

    private fun read(id: UUID): EntryResponse {
        val summary = findSummary(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val lines =
            jdbc
                .sql(
                    "SELECT l.line_no, l.account_id, a.code, a.name, l.description, l.debit, l.credit FROM journal_entry_line l " +
                        "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                        "WHERE l.tenant_id = :tenant AND l.entry_id = :id ORDER BY l.line_no",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { row, _ ->
                    EntryLineResponse(
                        lineNo = row.getInt("line_no"),
                        account =
                            EntryAccountResponse(
                                row.getObject("account_id", UUID::class.java),
                                row.getString("code"),
                                row.getString("name"),
                            ),
                        description = row.getString("description"),
                        debit = row.getLong("debit"),
                        credit = row.getLong("credit"),
                    )
                }.list()
        return summary.withLines(lines)
    }

    private fun findSummary(id: UUID): EntrySummaryResponse? =
        jdbc
            .sql("$SELECT WHERE e.id = :id AND e.tenant_id = :tenant")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toSummary() }
            .optional()
            .orElse(null)

    private fun lockEntry(id: UUID): EntrySummaryResponse =
        jdbc
            .sql("$SELECT WHERE e.id = :id AND e.tenant_id = :tenant FOR NO KEY UPDATE OF e")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toSummary() }
            .single()

    /**
     * The register's `ORDER BY`. Each key is a column the endpoint knows. `date` also orders by number, and the id is always
     * the last key, in the direction of the first one, so pages never repeat or skip a row.
     */
    private fun orderBy(sort: List<SortKey>): String {
        val first = if (sort.first().descending) "DESC" else "ASC"
        val columns =
            sort.map { key ->
                val direction = if (key.descending) "DESC" else "ASC"
                when (key.field) {
                    "date" -> "e.entry_date $direction"
                    "number" -> "e.number $direction"
                    else -> error("not in the whitelist: ${key.field}")
                }
            }
        val numberKey = if (sort.any { it.field == "number" }) emptyList() else listOf("e.number $first")
        return (columns + numberKey + "e.id $first").joinToString(", ")
    }

    // ---- writes --------------------------------------------------------------------------------------------------

    private fun checkAccounts(lines: List<LineCommand>) {
        val rows =
            jdbc
                .sql(
                    "SELECT id, code, role, status, (require_cost_center OR require_business_line OR require_project) AS dimension " +
                        "FROM account WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("ids", lines.map { it.accountId }.distinct())
                .query { row: ResultSet, _ ->
                    AccountRow(
                        row.getObject("id", UUID::class.java),
                        row.getString("code"),
                        row.getString("role"),
                        row.getString("status"),
                        row.getBoolean("dimension"),
                    )
                }.list()
                .associateBy { it.id }
        // E9: unknown, or another tenant's: the same answer.
        val unknown =
            lines.mapIndexedNotNull { index, line ->
                if (line.accountId in rows) null else FieldError("lines[$index].accountId", FieldErrorCode.REFERENCE_NOT_FOUND, emptyMap())
            }
        if (unknown.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = unknown)
        val used = lines.map { rows.getValue(it.accountId) }
        used.firstOrNull { it.role != "POSTING" }?.let {
            throw ApiException(
                JrnErrorCode.JRN_ACCOUNT_NOT_POSTING,
                mapOf("account" to it.code),
            )
        }
        used.firstOrNull { it.status != "ACTIVE" }?.let {
            throw ApiException(
                JrnErrorCode.JRN_ACCOUNT_INACTIVE,
                mapOf("account" to it.code),
            )
        }
        used.firstOrNull { it.dimension }?.let {
            throw ApiException(JrnErrorCode.JRN_ACCOUNT_REQUIRES_DIMENSION, mapOf("account" to it.code))
        }
    }

    /**
     * The period of the date, locked shared until the end of the transaction: a close takes it exclusively and waits for us,
     * so nothing slips into a period that is being closed.
     */
    private fun lockPeriod(
        year: Int,
        month: Int,
    ): PeriodRow {
        val period =
            jdbc
                .sql(
                    "SELECT id, status FROM accounting_period WHERE tenant_id = :tenant AND year = :year AND month = :month FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("year", year)
                .param("month", month)
                .query { row, _ -> PeriodRow(row.getObject("id", UUID::class.java), row.getString("status")) }
                .optional()
                .orElse(null)
        val params = mapOf<String, Any?>("year" to year, "month" to month)
        if (period == null) throw ApiException(JrnErrorCode.JRN_PERIOD_MISSING, params)
        if (period.status != "OPEN") throw ApiException(JrnErrorCode.JRN_PERIOD_CLOSED, params)
        return period
    }

    @Suppress("LongParameterList")
    private fun insertEntry(
        number: String,
        type: String,
        origin: String,
        date: LocalDate,
        periodId: UUID,
        concept: String?,
        total: Long,
        lineCount: Int,
        reference: String?,
        reversalOf: UUID?,
        session: CurrentSession,
    ): UUID {
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, " +
                    "total, line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, :type, :origin, :date, :period, :concept, 'POSTED', 'GTQ', :total, :lines, " +
                    ":reference, :reversalOf, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("type", type)
            .param("origin", origin)
            .param("date", date)
            .param("period", periodId)
            .param("concept", concept)
            .param("total", total)
            .param("lines", lineCount)
            .param("reference", reference)
            .param("reversalOf", reversalOf)
            .param("now", now)
            .param("user", session.userId)
            .update()
        return id
    }

    private fun insertLines(
        entryId: UUID,
        lines: List<LineCommand>,
    ) {
        // One statement for all the lines: at most 500 rows of six values.
        val values =
            lines.indices.joinToString(
                ", ",
            ) { "(:tenant, :entry, ${it + 1}, :account$it, :description$it, :debit$it, :credit$it)" }
        var statement =
            jdbc
                .sql("INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit) VALUES $values")
                .param("tenant", TenantContext.require())
                .param("entry", entryId)
        lines.forEachIndexed { index, line ->
            statement =
                statement
                    .param("account$index", line.accountId)
                    .param("description$index", line.description)
                    .param("debit$index", line.debit)
                    .param("credit$index", line.credit)
        }
        statement.update()
    }

    private fun ResultSet.toSummary() =
        EntrySummaryResponse(
            id = getObject("id", UUID::class.java),
            number = getString("number"),
            type = getString("type"),
            origin = getString("origin"),
            date = getObject("entry_date", LocalDate::class.java),
            periodId = getObject("period_id", UUID::class.java),
            concept = getString("concept"),
            status = getString("status"),
            currency = getString("currency"),
            total = getLong("total"),
            lineCount = getInt("line_count"),
            reference = getString("reference"),
            reversalOf = getObject("reversal_of", UUID::class.java),
            reversedBy = getObject("reversed_by", UUID::class.java),
            voidReason = getString("void_reason"),
            version = getLong("version"),
            createdAt = instant("created_at"),
            createdBy = getObject("created_by", UUID::class.java),
            updatedAt = instant("updated_at"),
            updatedBy = getObject("updated_by", UUID::class.java),
        )

    private companion object {
        const val MIN_LINES = 2
        const val TYPE_MANUAL = "DI"
        const val TYPE_REVERSAL = "AJ"
        const val ORIGIN_MANUAL = "MANUAL"
        const val ORIGIN_REVERSAL = "REVERSAL"
        const val STATUS_POSTED = "POSTED"
        const val SELECT =
            "SELECT e.id, e.number, e.type, e.origin, e.entry_date, e.period_id, e.concept, e.status, e.currency, e.total, " +
                "e.line_count, e.reference, e.reversal_of, e.reversed_by, e.void_reason, e.version, e.created_at, e.created_by, " +
                "e.updated_at, e.updated_by FROM journal_entry e"
    }
}
