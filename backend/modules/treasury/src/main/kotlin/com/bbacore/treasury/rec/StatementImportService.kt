package com.bbacore.treasury.rec

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.tre.TreErrorCode
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A line of UC-TRE-009's body, valid. */
internal class ImportLine(
    val date: LocalDate,
    val description: String?,
    val reference: String?,
    val amount: Long,
    val balance: Long?,
)

/** UC-TRE-009's body, valid. [openingSent] tells an `openingBalance` sent from one not sent. */
internal class ImportCommand(
    val year: Int,
    val month: Int,
    val source: StatementSource,
    val fileName: String?,
    val fileSha256: String?,
    val format: StatementFormatResponse?,
    val openingSent: Boolean,
    val openingBalance: Long?,
    val skipDuplicates: Boolean,
    val lines: List<ImportLine>,
)

/** What an import answers: the statement and whether it was created (`201`) or appended to (`200`). */
internal class ImportOutcome(
    val created: Boolean,
    val statement: BankStatementResponse,
)

/**
 * UC-TRE-009: a month's statement of a bank account, created or appended to, each line once (BR-TRE-009, BR-TRE-010). Lock order
 * ("Entities", "Lock order of 10a"): the bank account (`markUsed`, `FOR NO KEY UPDATE`, on its first movement; `FOR NO KEY UPDATE`
 * too when the import creates the month's statement, since 10a stage 2; else `FOR SHARE`), then the month's statement
 * `FOR NO KEY UPDATE`, or, for a new month, its previous `FOR SHARE` and the new row inserted with `ON CONFLICT DO NOTHING` (two
 * imports creating one month: the second waits for the first on the bank account and then appends to its statement).
 */
@Service
internal class StatementImportService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val bankAccounts: BankAccounts,
    private val audit: AuditWriter,
    private val json: JsonMapper,
    private val clock: Clock,
) {
    @Transactional
    fun import(
        bankAccountId: UUID,
        command: ImportCommand,
        session: CurrentSession,
    ): ImportOutcome {
        val tenant = TenantContext.require()
        val now = clock.instant()
        // Step 4: the bank account. E11 (since stage 2, the user's decision): an inactive account that never had a movement takes no
        // statement. Its first statement marks an active one (BR-TRE-008, markUsed: FOR NO KEY UPDATE). An import that will create
        // the month's statement holds the account FOR NO KEY UPDATE too, so two imports creating the account's first statements of
        // different months serialise and the second reads the first's (E7, E8), never the unique index (stage 1's follow-up); an
        // import that appends holds it FOR SHARE.
        val seen = reads.bank(bankAccountId, Lock.NONE) ?: throw notFound() // E3
        if (!seen.hasMovements && !seen.active) throw inactive()
        val creating = reads.statementOf(bankAccountId, command.year, command.month, Lock.NONE) == null
        val exclusive = creating || !seen.hasMovements
        if (!seen.hasMovements) {
            var marked = bankAccounts.markUsed(bankAccountId, seen.ledgerAccountId, session.userId) ?: throw notFound()
            // Changed since it was read: its ledger account (mark it on the new one, the row now held) or its state.
            if (!marked.hasMovements && marked.active) {
                marked = checkNotNull(bankAccounts.markUsed(bankAccountId, marked.ledgerAccountId, session.userId))
            }
            if (!marked.hasMovements) throw inactive()
        } else {
            reads.bank(bankAccountId, if (exclusive) Lock.NO_KEY_UPDATE else Lock.SHARE)
        }
        val bank = checkNotNull(reads.bank(bankAccountId, Lock.NONE))

        var created = false
        var statement = reads.statementOf(bankAccountId, command.year, command.month, Lock.NO_KEY_UPDATE)
        if (statement == null) {
            // The month's statement was discarded between the look and the lock (UC-TRE-025 A1): the import creates it, so it
            // takes the account as a creating import does (a rare upgrade; a deadlock there answers 503 with Retry-After).
            if (!exclusive) reads.bank(bankAccountId, Lock.NO_KEY_UPDATE)
            val live = reads.statementsOf(bankAccountId, Lock.NONE)
            val first = live.firstOrNull()
            val wanted = command.year * StatementRow.MONTHS + command.month - 1
            val isFirst = first == null
            if (first != null) {
                if (wanted < first.ordinal) {
                    throw ApiException(TreErrorCode.TRE_STATEMENT_BEFORE_FIRST, mapOf("year" to first.year, "month" to first.month)) // E8
                }
                val before = LocalDate.of(command.year, command.month, 1).minusMonths(1)
                // E7: the previous month's statement, held shared so it is not discarded under the new one.
                reads.statementOf(bankAccountId, before.year, before.monthValue, Lock.SHARE)
                    ?: throw ApiException(
                        TreErrorCode.TRE_STATEMENT_PREVIOUS_MISSING,
                        mapOf("year" to before.year, "month" to before.monthValue),
                    )
                // A2: a later month opens at the previous one's close.
                if (command.openingSent) throw field(OPENING_BALANCE, FieldErrorCode.UNKNOWN_FIELD)
            } else if (!command.openingSent || command.openingBalance == null) {
                throw field(OPENING_BALANCE, FieldErrorCode.REQUIRED) // the account's first statement needs the bank's opening
            }
            val id = UuidV7.generate(now)
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance, created_at, " +
                            "created_by, updated_at, updated_by) VALUES (:id, :tenant, :bank, :year, :month, :first, " +
                            ":opening, :now, :user, " +
                            ":now, :user) ON CONFLICT (tenant_id, bank_account_id, year, month) WHERE status <> 'DESCARTADO' DO NOTHING",
                    ).param("id", id)
                    .param("tenant", tenant)
                    .param("bank", bankAccountId)
                    .param("year", command.year)
                    .param("month", command.month)
                    .param("first", isFirst)
                    .param("opening", if (isFirst) command.openingBalance else null)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .update()
            created = inserted == 1
            statement = checkNotNull(reads.statementOf(bankAccountId, command.year, command.month, Lock.NO_KEY_UPDATE))
            if (created) {
                return write(statement, bank, command, session, now, created = true, openingLine = isFirst)
            }
        }
        if (statement.status != StatementStatus.ABIERTO) {
            throw ApiException(TreErrorCode.TRE_STATEMENT_STATUS_INVALID, mapOf("status" to statement.status.name)) // E4
        }
        if (command.openingSent && !statement.isFirst) throw field(OPENING_BALANCE, FieldErrorCode.UNKNOWN_FIELD) // A2
        return write(statement, bank, command, session, now, created = false, openingLine = false)
    }

    /** Steps 4 (the duplicates and the running balances) and 5 (the writes) on the locked statement. */
    @Suppress("LongParameterList", "CyclomaticComplexMethod")
    private fun write(
        statement: StatementRow,
        bank: StatementBank,
        command: ImportCommand,
        session: CurrentSession,
        now: Instant,
        created: Boolean,
        openingLine: Boolean,
    ): ImportOutcome {
        val tenant = TenantContext.require()
        // A2: a corrected opening on the account's first statement, while its opening line is unmatched.
        var replaceOpening = false
        var oldOpening: LineRow? = null
        if (!created && command.openingSent && statement.isFirst) {
            oldOpening =
                jdbc
                    .sql(
                        "SELECT ${StatementReads.LINE_COLUMNS} FROM bank_statement_line WHERE tenant_id = :tenant AND statement_id = :id " +
                            "AND kind = 'SALDO_INICIAL' AND status <> 'DESCARTADA' FOR UPDATE",
                    ).param("tenant", tenant)
                    .param("id", statement.id)
                    .query { rs, _ -> reads.lineRow(rs) }
                    .optional()
                    .orElse(null)
            if (oldOpening?.status == StatementLineStatus.CONCILIADA) throw field(OPENING_BALANCE, FieldErrorCode.NOT_ALLOWED_VALUE)
            replaceOpening = command.openingBalance != statement.openingBalance
        }

        // E5, A3 (BR-TRE-010): each line's key, its occurrence counted among the request's identical lines up to it.
        val occurrences = mutableMapOf<String, Int>()
        val keys =
            command.lines.map { line ->
                val base = "${line.date}|${line.amount}|${normalise(line.reference)}"
                val n = (occurrences[base] ?: 0) + 1
                occurrences[base] = n
                "$base|$n"
            }
        val existing =
            jdbc
                .sql(
                    "SELECT dedupe_key FROM bank_statement_line WHERE tenant_id = :tenant AND bank_account_id = :bank " +
                        "AND dedupe_key = ANY(:keys) AND status <> 'DESCARTADA' ORDER BY dedupe_key",
                ).param("tenant", tenant)
                .param("bank", bank.id)
                .param("keys", SqlArrayValue("text", *keys.toTypedArray()))
                .query(String::class.java)
                .list()
                .toSet()
        val duplicates = keys.indices.filter { keys[it] in existing }
        if (duplicates.isNotEmpty() && !command.skipDuplicates) {
            throw ApiException(TreErrorCode.TRE_STATEMENT_LINE_DUPLICATE, mapOf("indexes" to duplicates, "count" to duplicates.size))
        }
        // E6 (BR-TRE-009): when every line carries a balance, each follows from the one before.
        if (command.lines.all { it.balance != null }) {
            for (index in 1 until command.lines.size) {
                val expected = checkNotNull(command.lines[index - 1].balance) + command.lines[index].amount
                val balance = checkNotNull(command.lines[index].balance)
                if (balance != expected) {
                    throw ApiException(
                        TreErrorCode.TRE_STATEMENT_BALANCE_CHAIN,
                        mapOf("index" to index, "expected" to expected, "balance" to balance),
                    )
                }
            }
        }

        val imported = command.lines.indices.filterNot { it in duplicates }
        val opening = if (openingLine || replaceOpening) command.openingBalance?.takeIf { it != 0L } else null
        val writes = imported.isNotEmpty() || opening != null || replaceOpening
        var batch: Int? = null
        if (writes) {
            batch =
                jdbc
                    .sql("SELECT coalesce(max(batch_no), 0) + 1 FROM bank_statement_line WHERE tenant_id = :tenant AND statement_id = :id")
                    .param("tenant", tenant)
                    .param("id", statement.id)
                    .query(Int::class.java)
                    .single()
        }
        if (replaceOpening) {
            oldOpening?.let {
                jdbc
                    .sql(
                        "UPDATE bank_statement_line SET status = 'DESCARTADA', discard_reason = :reason, discarded_at = :now, " +
                            "discarded_by = :user WHERE tenant_id = :tenant AND id = :id AND status = 'PENDIENTE'",
                    ).param("reason", OPENING_CORRECTED)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", it.id)
                    .update()
            }
        }
        if (!created && writes) {
            val updated =
                jdbc
                    .sql(
                        "UPDATE bank_statement SET opening_balance = :opening, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTO'",
                    ).param("opening", if (replaceOpening) command.openingBalance else statement.openingBalance)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", statement.id)
                    .param("version", statement.version)
                    .update()
            check(updated == 1) { "the statement was locked, so the conditional update must find it" }
        }
        if (opening != null) {
            val id = UuidV7.generate(now)
            insertLine(
                id = id,
                statement = statement,
                kind = StatementLineKind.SALDO_INICIAL,
                batch = checkNotNull(batch),
                position = 0,
                line = ImportLine(statement.monthStart, null, null, opening, null),
                key = "SALDO_INICIAL|${statement.monthStart}|$opening|$id",
                source = SYSTEM,
                session = session,
                now = now,
            )
        }
        imported.forEachIndexed { position, index ->
            insertLine(
                id = UuidV7.generate(now),
                statement = statement,
                kind = StatementLineKind.MOVIMIENTO,
                batch = checkNotNull(batch),
                position = position + 1,
                line = command.lines[index],
                key = keys[index],
                source = command.source.name,
                session = session,
                now = now,
            )
        }
        if (command.source == StatementSource.CSV && command.format != null) {
            jdbc
                .sql(
                    "INSERT INTO bank_statement_format (id, tenant_id, bank_account_id, format, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :bank, CAST(:format AS jsonb), :now, :user) ON CONFLICT (tenant_id, bank_account_id) " +
                        "DO UPDATE SET format = EXCLUDED.format, version = bank_statement_format.version + 1, updated_at = " +
                        "EXCLUDED.updated_at, " +
                        "updated_by = EXCLUDED.updated_by",
                ).param("id", UuidV7.generate(now))
                .param("tenant", tenant)
                .param("bank", bank.id)
                .param("format", formatJson(command.format))
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        }
        val total = imported.sumOf { command.lines[it].amount }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_statement.import",
                entityType = ENTITY,
                entityId = statement.id,
                after =
                    linkedMapOf(
                        "bankAccount" to bank.name,
                        "year" to statement.year,
                        "month" to statement.month,
                        "source" to command.source.name,
                        "fileName" to command.fileName,
                        "fileSha256" to command.fileSha256,
                        "lines" to command.lines.size,
                        "imported" to imported.size,
                        "skipped" to duplicates.size,
                        "total" to total,
                        "batch" to batch,
                        "openingBalance" to if (openingLine || replaceOpening) command.openingBalance else null,
                    ),
            ),
        )
        val fresh = checkNotNull(reads.statement(statement.id, Lock.NONE))
        val response = reads.responses(listOf(fresh)).single()
        return ImportOutcome(created, response.copy(importResult = StatementImportResult(batch, imported.size, duplicates)))
    }

    @Suppress("LongParameterList")
    private fun insertLine(
        id: UUID,
        statement: StatementRow,
        kind: StatementLineKind,
        batch: Int,
        position: Int,
        line: ImportLine,
        key: String,
        source: String,
        session: CurrentSession,
        now: Instant,
    ) {
        jdbc
            .sql(
                "INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, " +
                    "description, reference, amount, balance, dedupe_key, source, created_at, created_by) VALUES (:id, " +
                    ":tenant, :statement, " +
                    ":bank, :kind, :batch, :position, :date, :description, :reference, :amount, :balance, :key, :source, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("statement", statement.id)
            .param("bank", statement.bankAccountId)
            .param("kind", kind.name)
            .param("batch", batch)
            .param("position", position)
            .param("date", line.date)
            .param("description", line.description)
            .param("reference", line.reference)
            .param("amount", line.amount)
            .param("balance", line.balance)
            .param("key", key)
            .param("source", source)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
    }

    /** The mapping as stored: only the members sent (the database checks the keys). */
    private fun formatJson(format: StatementFormatResponse): String =
        json.writeValueAsString(
            linkedMapOf(
                "dateColumn" to format.dateColumn,
                "descriptionColumn" to format.descriptionColumn,
                "referenceColumn" to format.referenceColumn,
                "amountColumn" to format.amountColumn,
                "debitColumn" to format.debitColumn,
                "creditColumn" to format.creditColumn,
                "balanceColumn" to format.balanceColumn,
                "dateFormat" to format.dateFormat,
                "decimalSeparator" to format.decimalSeparator,
                "skipRows" to format.skipRows,
                "headerRow" to format.headerRow,
                "debitPositive" to format.debitPositive,
            ).filterValues { it != null },
        )

    private fun field(
        name: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code)))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun inactive() = ApiException(TreErrorCode.TRE_BANK_ACCOUNT_INACTIVE)

    companion object {
        const val ENTITY = "bank_statement"
        const val OPENING_BALANCE = "openingBalance"
        const val OPENING_CORRECTED = "Saldo inicial corregido"
        const val SYSTEM = "SYSTEM"

        /** BR-TRE-010: upper case, only letters and digits, leading zeros removed; empty when none. */
        fun normalise(reference: String?): String =
            reference
                .orEmpty()
                .uppercase()
                .filter { it in 'A'..'Z' || it in '0'..'9' }
                .trimStart('0')
    }
}
