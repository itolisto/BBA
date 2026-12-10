package com.bbacore.assets.ast

import com.bbacore.assets.ast.FixedAssetService.Companion.ref
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.AccountLines
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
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
import java.time.LocalDate
import java.util.UUID

@Schema(description = "An asset of the book (UC-AST-010)")
internal data class BookAsset(
    val id: UUID,
    val code: String,
    val previousCode: String?,
    val description: String,
    val acquisitionDate: LocalDate,
    @field:Schema(
        allowableValues = ["PENDIENTE", "ACTIVO", "BAJA", "VENDIDO"],
        description =
            "A pending asset (slice 19a stage 2) is on its account already: its invoice posted it; an asset written off or sold " +
                "after the date (slice 19b, slice 19c) was still on it",
    )
    val status: String,
    @field:Schema(description = "Basis points") val rateBp: Int,
    @field:Schema(description = "Cents") val cost: Long,
    @field:Schema(description = "Cents") val accumulated: Long,
    @field:Schema(description = "Cents") val bookValue: Long,
)

@Schema(
    description =
        "A class of the book: its assets, their totals and its two accounts; with report.read also the accounts' ledger balances " +
            "and the differences (BR-AST-012)",
)
internal data class BookClass(
    @field:JsonProperty("class") val assetClass: AssetClassRef,
    val assets: List<BookAsset>,
    val cost: Long,
    val accumulated: Long,
    val bookValue: Long,
    val assetAccount: AstRef,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "Debits less credits at the date; only with report.read") val assetBalance: Long?,
    val accumulatedAccount: AstRef,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "Credits less debits at the date, positive; only with report.read") val accumulatedBalance: Long?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "The book's cost less the asset account's balance; only with report.read") val costDifference: Long?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "The book's accumulated less the accumulated account's balance; only with report.read")
    val accumulatedDifference: Long?,
)

@Schema(description = "The book's grand totals; the ledger's only with report.read")
internal data class BookTotals(
    val cost: Long,
    val accumulated: Long,
    val bookValue: Long,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val assetBalance: Long?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val accumulatedBalance: Long?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val costDifference: Long?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val accumulatedDifference: Long?,
)

@Schema(description = "UC-AST-010: the asset book at a date, against the ledger for who holds report.read")
internal data class FixedAssetBookResponse(
    val date: LocalDate,
    @field:Schema(description = "Whether the ledger's balances and the differences are in the answer (the caller holds report.read)")
    val ledgerShown: Boolean,
    val classes: List<BookClass>,
    val totals: BookTotals,
)

/**
 * UC-AST-010 (BR-AST-012): every class in code order with its assets acquired on or before the date, not `ANULADO` and not written
 * off or sold on or before it (slice 19b: a `BAJA` asset counts until the day before its write-off's entry, which credits its account;
 * slice 19c: a `VENDIDO` one until the day before its disposal entry's date, which is its sale's date unless the sale was recorded late,
 * BR-JRN-018), in code
 * order, and its two accounts' balances at the date through `ledger.api.AccountLines.balance`. One snapshot (repeatable read), as
 * the reconciliation report. The accumulated depreciation is the opening amount; stage 4 adds the live depreciation dated on or
 * before the date.
 */
@Service
internal class FixedAssetBookService(
    private val jdbc: JdbcClient,
    private val lines: AccountLines,
    private val audit: AuditWriter,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun book(
        date: LocalDate,
        session: CurrentSession,
    ): FixedAssetBookResponse = build(date, ledgerShown(session))

    /** A1: the same book as a file, with the ledger's rows only for `report.read`; writes `report.export`. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        date: LocalDate,
        session: CurrentSession,
    ): Pair<String, Csv> {
        val book = build(date, ledgerShown(session))
        val csv =
            Csv()
                .row("Libro de activos fijos")
                .row("Fecha", date.toString())
                .row()
                .row(
                    "Clase",
                    "Código",
                    "Código anterior",
                    "Descripción",
                    "Fecha de adquisición",
                    "Tasa anual (%)",
                    "Costo",
                    "Depreciación acumulada",
                    "Valor en libros",
                )
        book.classes.forEach { k ->
            val name = "${k.assetClass.code} ${k.assetClass.name}"
            k.assets.forEach { a ->
                csv.row(
                    name,
                    a.code,
                    a.previousCode,
                    a.description,
                    a.acquisitionDate.toString(),
                    rate(a.rateBp),
                    Csv.money(a.cost),
                    Csv.money(a.accumulated),
                    Csv.money(a.bookValue),
                )
            }
            csv.row(name, "Subtotal", null, null, null, null, Csv.money(k.cost), Csv.money(k.accumulated), Csv.money(k.bookValue))
            if (book.ledgerShown) {
                val assetBalance = k.assetBalance!!
                val accumulatedBalance = k.accumulatedBalance!!
                csv.row(
                    name,
                    "Según contabilidad",
                    null,
                    "${k.assetAccount.code} / ${k.accumulatedAccount.code}",
                    null,
                    null,
                    Csv.money(assetBalance),
                    Csv.money(accumulatedBalance),
                    Csv.money(assetBalance - accumulatedBalance),
                )
                csv.row(
                    name,
                    "Diferencia",
                    null,
                    null,
                    null,
                    null,
                    Csv.money(k.costDifference!!),
                    Csv.money(k.accumulatedDifference!!),
                    null,
                )
            }
        }
        val t = book.totals
        csv.row("Total", null, null, null, null, null, Csv.money(t.cost), Csv.money(t.accumulated), Csv.money(t.bookValue))
        if (book.ledgerShown) {
            csv.row(
                "Total según contabilidad",
                null,
                null,
                null,
                null,
                null,
                Csv.money(t.assetBalance!!),
                Csv.money(t.accumulatedBalance!!),
                null,
            )
            csv.row(
                "Total diferencia",
                null,
                null,
                null,
                null,
                null,
                Csv.money(t.costDifference!!),
                Csv.money(t.accumulatedDifference!!),
                null,
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to REPORT, "format" to "csv", "date" to date.toString()),
            ),
        )
        return "libro-activos-fijos-$date.csv" to csv
    }

    /** The ledger's side of the book (user 2026-12-07): the class accounts' balances only for who may read the reports. */
    private fun ledgerShown(session: CurrentSession) = AstPermissions.REPORT_READ in session.permissions

    private fun build(
        date: LocalDate,
        ledgerShown: Boolean,
    ): FixedAssetBookResponse {
        val tenant = TenantContext.require()
        val classRows =
            jdbc
                .sql(
                    "SELECT k.id AS k_id, k.code AS k_code, k.name AS k_name, k.rate_bp AS k_rate_bp, " +
                        "aa.id AS aa_id, aa.code AS aa_code, aa.name AS aa_name, ac.id AS ac_id, ac.code AS ac_code, ac.name AS ac_name " +
                        "FROM fixed_asset_class k " +
                        "JOIN account aa ON aa.tenant_id = k.tenant_id AND aa.id = k.asset_account_id " +
                        "JOIN account ac ON ac.tenant_id = k.tenant_id AND ac.id = k.accumulated_account_id " +
                        "WHERE k.tenant_id = :tenant ORDER BY k.code, k.id",
                ).param("tenant", tenant)
                .query { rs, _ ->
                    Triple(
                        AssetClassRef(
                            rs.getObject("k_id", UUID::class.java),
                            rs.getString("k_code"),
                            rs.getString("k_name"),
                            rs.getInt("k_rate_bp"),
                        ),
                        rs.ref("aa"),
                        rs.ref("ac"),
                    )
                }.list()
        val assets =
            jdbc
                .sql(
                    "SELECT a.id, a.class_id, a.code, a.previous_code, a.description, a.acquisition_date, a.status, a.rate_bp, a.cost, " +
                        "${FixedAssetService.ACCUMULATED_AT} AS accumulated FROM fixed_asset a " +
                        "WHERE a.tenant_id = :tenant AND (a.status IN ('PENDIENTE', 'ACTIVO') " +
                        "OR (a.status = 'BAJA' AND a.disposed_on > :date) " +
                        "OR (a.status = 'VENDIDO' AND (SELECT e.entry_date FROM fixed_asset_movement m JOIN journal_entry e " +
                        "ON e.tenant_id = m.tenant_id AND e.id = m.entry_id WHERE m.tenant_id = a.tenant_id " +
                        "AND m.id = a.last_movement_id) > :date)) AND a.acquisition_date <= :date " +
                        "ORDER BY a.class_id, a.code, a.id",
                ).param("tenant", tenant)
                .param("date", date)
                .query { rs, _ ->
                    rs.getObject("class_id", UUID::class.java) to
                        BookAsset(
                            id = rs.getObject("id", UUID::class.java),
                            code = rs.getString("code"),
                            previousCode = rs.getString("previous_code"),
                            description = rs.getString("description"),
                            acquisitionDate = rs.getObject("acquisition_date", LocalDate::class.java),
                            status = rs.getString("status"),
                            rateBp = rs.getInt("rate_bp"),
                            cost = rs.getLong("cost"),
                            accumulated = rs.getLong("accumulated"),
                            bookValue = rs.getLong("cost") - rs.getLong("accumulated"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        val classes =
            classRows.map { (k, assetAccount, accumulatedAccount) ->
                val list = assets[k.id].orEmpty()
                val cost = list.sumOf { it.cost }
                val accumulated = list.sumOf { it.accumulated }
                // Without report.read the ledger is not read at all.
                val assetBalance = if (ledgerShown) lines.balance(assetAccount.id, date) else null
                val accumulatedBalance = if (ledgerShown) -lines.balance(accumulatedAccount.id, date) else null
                BookClass(
                    assetClass = k,
                    assets = list,
                    cost = cost,
                    accumulated = accumulated,
                    bookValue = cost - accumulated,
                    assetAccount = assetAccount,
                    assetBalance = assetBalance,
                    accumulatedAccount = accumulatedAccount,
                    accumulatedBalance = accumulatedBalance,
                    costDifference = assetBalance?.let { cost - it },
                    accumulatedDifference = accumulatedBalance?.let { accumulated - it },
                )
            }
        val totals =
            BookTotals(
                cost = classes.sumOf { it.cost },
                accumulated = classes.sumOf { it.accumulated },
                bookValue = classes.sumOf { it.bookValue },
                assetBalance = if (ledgerShown) classes.sumOf { it.assetBalance!! } else null,
                accumulatedBalance = if (ledgerShown) classes.sumOf { it.accumulatedBalance!! } else null,
                costDifference = if (ledgerShown) classes.sumOf { it.costDifference!! } else null,
                accumulatedDifference = if (ledgerShown) classes.sumOf { it.accumulatedDifference!! } else null,
            )
        return FixedAssetBookResponse(date, ledgerShown, classes, totals)
    }

    /** Basis points as a percent with two decimals and a point, `33.33`. */
    private fun rate(bp: Int) = "%d.%02d".format(bp / 100, bp % 100)

    private companion object {
        const val REPORT = "FIXED_ASSET_BOOK"
    }
}

/** UC-AST-010: JSON by default; with `Accept: text/csv` the same book as a file (the CSV handler left out of the OpenAPI document). */
@RestController
@Tag(name = "AST")
internal class FixedAssetBookController(
    private val books: FixedAssetBookService,
    private val checks: AssetChecks,
) {
    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getFixedAssetBook", summary = "UC-AST-010: Asset book at a date against the ledger")
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        description = "Today in Guatemala when absent",
        schema = Schema(type = "string", format = "date"),
    )
    fun book(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): FixedAssetBookResponse = books.book(date(request), session)

    @Hidden
    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun bookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (name, csv) = books.csv(date(request), session)
        return csv.toResponse(name)
    }

    /** E2: `date` once, `YYYY-MM-DD`, and nothing else. */
    private fun date(request: HttpServletRequest): LocalDate {
        val parameters = request.parameterMap
        parameters.keys
            .filterNot { it == DATE }
            .sorted()
            .firstOrNull()
            ?.let { throw invalid(it) }
        val values = parameters[DATE] ?: return checks.today()
        if (values.size != 1 || !DATE_FORMAT.matches(values[0])) throw invalid(DATE)
        return runCatching { LocalDate.parse(values[0]) }.getOrElse { throw invalid(DATE) }
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/fixed-assets/book"
        const val DATE = "date"
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
