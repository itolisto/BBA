package com.bbacore.treasury.rec

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.tre.BankAccountService
import com.bbacore.treasury.tre.TrePermissions
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// ---- models -----------------------------------------------------------------------------------------------------------------

/** The four groups of the reconciliation (UC-TRE-014), in the order the report lists them. */
internal enum class ReconciliationGroupCode(
    val label: String,
) {
    /** Book debits the bank does not show yet: added to the bank's balance. */
    DEPOSITOS_EN_TRANSITO("Depósitos en tránsito"),

    /** Book credits the bank has not cleared yet: taken from the bank's balance. */
    CHEQUES_EN_CIRCULACION("Cheques en circulación"),

    /** Lines above zero the books lack: taken from the bank's balance. */
    CREDITOS_BANCO_NO_REGISTRADOS("Créditos del banco no registrados"),

    /** Lines below zero the books lack: added to the bank's balance. */
    DEBITOS_BANCO_NO_REGISTRADOS("Débitos del banco no registrados"),
}

@Schema(description = "An outstanding item of the reconciliation: a book item or a statement line")
internal data class ReconciliationItem(
    @field:Schema(allowableValues = ["BOOK", "BANK"]) val kind: String,
    val date: LocalDate,
    @field:Schema(description = "The entry's number for a book item; null for a statement line") val number: String?,
    val reference: String?,
    @field:Schema(description = "The entry's concept, or the line's description") val description: String?,
    @field:Schema(description = "Cents, above zero: the group carries the sign") val amount: Long,
    val entryId: UUID?,
    val lineNo: Int?,
    val statementLineId: UUID?,
)

@Schema(description = "A group of the reconciliation with its items")
internal data class ReconciliationGroup(
    val code: ReconciliationGroupCode,
    @field:Schema(description = "Cents, above zero or 0") val total: Long,
    val items: List<ReconciliationItem>,
)

@Schema(description = "A book item of a match of book items alone, with its sign")
internal data class ReconciliationOffsetItem(
    val date: LocalDate,
    @field:Schema(description = "The entry's number") val number: String,
    val reference: String?,
    @field:Schema(description = "The entry's concept") val description: String?,
    @field:Schema(description = "Signed cents: debit less credit; a match's items add up to zero") val amount: Long,
    val entryId: UUID,
    val lineNo: Int,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val entryStatus: String,
)

@Schema(description = "A live match of book items alone made in the statement (UC-TRE-011 A5): items that offset each other")
internal data class ReconciliationOffsetMatch(
    val matchId: UUID,
    val createdAt: Instant,
    val items: List<ReconciliationOffsetItem>,
)

@Schema(description = "The bank reconciliation of a bank account and month (UC-TRE-014)")
internal data class BankReconciliationReport(
    val bankAccount: StatementBankAccountRef,
    val statementId: UUID,
    val year: Int,
    val month: Int,
    val status: StatementStatus,
    @field:Schema(description = "True for a closed month (its frozen close); false for an open one (a draft, live figures)")
    val final: Boolean,
    @field:Schema(description = "Cents: the bank's final balance; while open, the opening plus the lines, null when the opening is unknown")
    val closingBalance: Long?,
    @field:Schema(description = "Cents: the ledger account's balance at the month end") val bookBalance: Long,
    val groups: List<ReconciliationGroup>,
    @field:Schema(
        description =
            "Partidas compensadas sin línea del banco: the statement's live matches of book items alone (UC-TRE-011 A5), listed " +
                "apart; they are matched, so neither a group nor the difference counts them",
    )
    val offsetMatches: List<ReconciliationOffsetMatch>,
    @field:Schema(
        description =
            "Cents: bank + deposits in transit − cheques − bank credits + bank debits − book balance; 0 once closed, null " +
                "while the bank's balance is unknown",
    )
    val difference: Long?,
    val closedAt: Instant?,
    val closedByName: String?,
)

// ---- service ----------------------------------------------------------------------------------------------------------------

/**
 * UC-TRE-014: the month's reconciliation of a bank account (BR-TRE-012). A `CERRADO` statement answers its last close as frozen
 * (`bank_statement_outstanding` of `close_no = close_count`); an `ABIERTO` one the live figures, a draft. Read in one snapshot
 * (repeatable read), so the book balance and the outstanding items of a draft are one moment of the books.
 */
@Service
internal class ReconciliationReportService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val accountLines: AccountLines,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun report(
        bankAccountId: UUID,
        year: Int,
        month: Int,
    ): BankReconciliationReport = build(bankAccountId, year, month)

    /** A1: the same report as a file; writes `report.export`. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        bankAccountId: UUID,
        year: Int,
        month: Int,
        session: CurrentSession,
    ): Pair<String, Csv> {
        val report = build(bankAccountId, year, month)
        val csv =
            Csv()
                .row("Cuenta bancaria", "${report.bankAccount.name} (${report.bankAccount.bankName})")
                .row("Mes", "%04d-%02d".format(report.year, report.month))
                .row("Saldo según banco", report.closingBalance?.let { Csv.money(it) })
                .row("Saldo según libros", Csv.money(report.bookBalance))
                .row("Estado", if (report.final) "Cerrado" else "Borrador (abierto)")
                .row()
                .row("Grupo", "Fecha", "Número", "Referencia", "Descripción", "Monto")
        report.groups.forEach { group ->
            group.items.forEach { item ->
                csv.row(group.code.label, item.date.toString(), item.number, item.reference, item.description, Csv.money(item.amount))
            }
        }
        // A5 (the user's decision of 2026-11-27): the matches of book items alone, signed, after the four groups.
        report.offsetMatches.forEach { match ->
            match.items.forEach { item ->
                csv.row(OFFSET_LABEL, item.date.toString(), item.number, item.reference, item.description, Csv.money(item.amount))
            }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to REPORT,
                        "format" to "csv",
                        "bankAccountId" to bankAccountId.toString(),
                        "year" to year,
                        "month" to month,
                    ),
            ),
        )
        val slug = slug(report.bankAccount.name)
        return "conciliacion-$slug-${"%04d-%02d".format(report.year, report.month)}.csv" to csv
    }

    private fun build(
        bankAccountId: UUID,
        year: Int,
        month: Int,
    ): BankReconciliationReport {
        val bank = reads.bank(bankAccountId, Lock.NONE) ?: throw notFound() // E3
        val row = reads.statementOf(bankAccountId, year, month, Lock.NONE) ?: throw notFound() // E3
        val items: List<Pair<ReconciliationGroupCode, ReconciliationItem>>
        val closingBalance: Long?
        val bookBalance: Long
        if (row.status == StatementStatus.CERRADO) {
            items = frozenBook(row) + frozenBank(row)
            closingBalance = row.closingBalance
            bookBalance = checkNotNull(row.bookBalance)
        } else {
            val books =
                reads.outstandingBookItems(bank.ledgerAccountId, row.monthEnd).map {
                    book(it.date, it.entryNumber, it.reference, it.concept, it.amount, it.entryId, it.lineNo)
                }
            items = books + reads.outstandingBankLines(row).map { line(it.date, it.reference, it.description, it.amount, it.id) }
            val shape = reads.responses(listOf(row)).single()
            closingBalance = shape.openingBalance?.let { it + shape.linesTotal }
            bookBalance = accountLines.balance(bank.ledgerAccountId, row.monthEnd)
        }
        val groups =
            ReconciliationGroupCode.entries.map { code ->
                val of = items.filter { it.first == code }.map { it.second }
                ReconciliationGroup(code, of.sumOf { it.amount }, of)
            }
        val total = groups.associate { it.code to it.total }

        fun t(code: ReconciliationGroupCode) = total.getValue(code)
        val difference =
            when {
                row.status == StatementStatus.CERRADO -> 0L
                closingBalance == null -> null
                else ->
                    closingBalance + t(ReconciliationGroupCode.DEPOSITOS_EN_TRANSITO) - t(ReconciliationGroupCode.CHEQUES_EN_CIRCULACION) -
                        t(ReconciliationGroupCode.CREDITOS_BANCO_NO_REGISTRADOS) + t(ReconciliationGroupCode.DEBITOS_BANCO_NO_REGISTRADOS) -
                        bookBalance
            }
        return BankReconciliationReport(
            bankAccount = StatementBankAccountRef(bank.id, bank.name, bank.bankName, bank.active),
            statementId = row.id,
            year = row.year,
            month = row.month,
            status = row.status,
            final = row.status == StatementStatus.CERRADO,
            closingBalance = closingBalance,
            bookBalance = bookBalance,
            groups = groups,
            offsetMatches = offsetMatches(row),
            difference = difference,
            closedAt = row.closedAt,
            closedByName = row.closedBy?.let { actors.namesOf(setOf(it))[it] },
        )
    }

    /**
     * UC-TRE-014 (the user's decision of 2026-11-27): the statement's live matches of book items alone (UC-TRE-011 A5), oldest
     * first, each with its items in the books' order. Derived from the matches, for a closed month as for an open one: a match is
     * removed only while its statement is `ABIERTO` (UC-TRE-023), so a `CERRADO` statement's are those of its last close; read on
     * `bank_match_statement_idx` and `bank_match_item_match_uq`.
     */
    private fun offsetMatches(row: StatementRow): List<ReconciliationOffsetMatch> {
        val rows =
            jdbc
                .sql(
                    "SELECT m.id, m.created_at, i.entry_id, i.line_no FROM bank_match m JOIN bank_match_item i " +
                        "ON i.tenant_id = m.tenant_id AND i.match_id = m.id " +
                        "WHERE m.tenant_id = :tenant AND m.statement_id = :id AND m.status = 'ACTIVA' AND m.line_count = 0 " +
                        "ORDER BY m.created_at, m.id, i.entry_date, i.entry_id, i.line_no",
                ).param("tenant", TenantContext.require())
                .param("id", row.id)
                .query { rs, _ ->
                    Triple(
                        rs.getObject("id", UUID::class.java),
                        checkNotNull(rs.getTimestamp("created_at")).toInstant(),
                        BookLineRef(rs.getObject("entry_id", UUID::class.java), rs.getInt("line_no")),
                    )
                }.list()
        if (rows.isEmpty()) return emptyList()
        val books = accountLines.find(rows.map { it.third })
        return rows.groupBy { it.first }.map { (matchId, of) ->
            ReconciliationOffsetMatch(
                matchId = matchId,
                createdAt = of.first().second,
                items =
                    of.map { (_, _, ref) ->
                        val line = checkNotNull(books[ref]) { "a match's item is a journal line (a foreign key)" }
                        ReconciliationOffsetItem(
                            date = line.date,
                            number = line.entryNumber,
                            reference = line.reference,
                            description = line.concept,
                            amount = line.debit - line.credit,
                            entryId = line.entryId,
                            lineNo = line.lineNo,
                            entryStatus = line.entryStatus,
                        )
                    },
            )
        }
    }

    /** The book items the last close froze, in the books' order (date, number, line). */
    private fun frozenBook(row: StatementRow): List<Pair<ReconciliationGroupCode, ReconciliationItem>> =
        jdbc
            .sql(
                "SELECT entry_id, line_no, entry_number, entry_date, reference, concept, amount FROM bank_statement_outstanding " +
                    "WHERE tenant_id = :tenant AND statement_id = :id AND close_no = :closeNo AND kind = 'BOOK' " +
                    "ORDER BY entry_date, entry_number, line_no, id",
            ).param("tenant", TenantContext.require())
            .param("id", row.id)
            .param("closeNo", row.closeCount)
            .query { rs, _ ->
                book(
                    rs.getObject("entry_date", LocalDate::class.java),
                    rs.getString("entry_number"),
                    rs.getString("reference"),
                    rs.getString("concept"),
                    rs.getLong("amount"),
                    rs.getObject("entry_id", UUID::class.java),
                    rs.getInt("line_no"),
                )
            }.list()

    /** The statement lines the last close froze, in the bank's order (date, batch, position). */
    private fun frozenBank(row: StatementRow): List<Pair<ReconciliationGroupCode, ReconciliationItem>> =
        jdbc
            .sql(
                "SELECT o.statement_line_id, o.amount, l.line_date, l.reference, l.description FROM bank_statement_outstanding o " +
                    "JOIN bank_statement_line l ON l.tenant_id = o.tenant_id AND l.id = o.statement_line_id " +
                    "WHERE o.tenant_id = :tenant AND o.statement_id = :id AND o.close_no = :closeNo AND o.kind = 'BANK' " +
                    "ORDER BY l.line_date, l.batch_no, l.position, l.id",
            ).param("tenant", TenantContext.require())
            .param("id", row.id)
            .param("closeNo", row.closeCount)
            .query { rs, _ ->
                line(
                    rs.getObject("line_date", LocalDate::class.java),
                    rs.getString("reference"),
                    rs.getString("description"),
                    rs.getLong("amount"),
                    rs.getObject("statement_line_id", UUID::class.java),
                )
            }.list()

    @Suppress("LongParameterList")
    private fun book(
        date: LocalDate,
        number: String,
        reference: String?,
        concept: String?,
        amount: Long,
        entryId: UUID,
        lineNo: Int,
    ): Pair<ReconciliationGroupCode, ReconciliationItem> =
        (if (amount > 0) ReconciliationGroupCode.DEPOSITOS_EN_TRANSITO else ReconciliationGroupCode.CHEQUES_EN_CIRCULACION) to
            ReconciliationItem(BOOK, date, number, reference, concept, kotlin.math.abs(amount), entryId, lineNo, null)

    private fun line(
        date: LocalDate,
        reference: String?,
        description: String?,
        amount: Long,
        id: UUID,
    ): Pair<ReconciliationGroupCode, ReconciliationItem> =
        (if (amount > 0) ReconciliationGroupCode.CREDITOS_BANCO_NO_REGISTRADOS else ReconciliationGroupCode.DEBITOS_BANCO_NO_REGISTRADOS) to
            ReconciliationItem(BANK, date, null, reference, description, kotlin.math.abs(amount), null, null, id)

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val REPORT = "bank-reconciliation"
        const val BOOK = "BOOK"
        const val BANK = "BANK"
        const val OFFSET_LABEL = "Partidas compensadas sin línea del banco"

        /** The bank account's name for a file name: lower case, without accents, other characters as dashes. */
        fun slug(name: String): String =
            BankAccountService
                .fold(name)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .ifEmpty { "cuenta" }
    }
}

// ---- controller -------------------------------------------------------------------------------------------------------------

/**
 * UC-TRE-014: served by `treasury`, as the sales book is by `sales`. JSON by default; with `Accept: text/csv` the same report as a
 * file (the CSV handler is left out of the OpenAPI document, as the books', ReportController).
 */
@RestController
@Tag(name = "TRE")
internal class ReconciliationReportController(
    private val reports: ReconciliationReportService,
) {
    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getBankReconciliationReport", summary = "UC-TRE-014: Bank reconciliation report of a bank account and month")
    @Parameter(name = BANK_ACCOUNT_ID, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = YEAR, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer"))
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer", minimum = "1", maximum = "12"))
    fun report(request: HttpServletRequest): BankReconciliationReport {
        val (account, year, month) = parse(request)
        return reports.report(account, year, month)
    }

    @Hidden
    @RequiresPermission(TrePermissions.BANK_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun reportCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (account, year, month) = parse(request)
        val (name, csv) = reports.csv(account, year, month, session)
        return csv.toResponse(name)
    }

    /** E2: the three parameters, each once, and nothing else. */
    private fun parse(request: HttpServletRequest): Triple<UUID, Int, Int> {
        val parameters = request.parameterMap
        parameters.keys
            .filterNot { it in PARAMETERS }
            .sorted()
            .firstOrNull()
            ?.let { throw invalid(it) }

        fun single(name: String): String {
            val values = parameters[name]
            if (values == null || values.size != 1) throw invalid(name)
            return values.single()
        }
        val account = JsonBody.parseUuid(single(BANK_ACCOUNT_ID)) ?: throw invalid(BANK_ACCOUNT_ID)
        val year = single(YEAR).takeIf { YEAR_FORMAT.matches(it) }?.toInt() ?: throw invalid(YEAR)
        val month = single(MONTH).takeIf { MONTH_FORMAT.matches(it) }?.toInt()?.takeIf { it in 1..MONTHS } ?: throw invalid(MONTH)
        return Triple(account, year, month)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/reports/bank-reconciliation"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val YEAR = "year"
        const val MONTH = "month"
        const val MONTHS = 12
        val PARAMETERS = setOf(BANK_ACCOUNT_ID, YEAR, MONTH)
        val YEAR_FORMAT = Regex("^\\d{4}$")
        val MONTH_FORMAT = Regex("^\\d{1,2}$")
    }
}
