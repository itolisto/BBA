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
    @field:Schema(description = "Basis points") val rateBp: Int,
    @field:Schema(description = "Cents") val cost: Long,
    @field:Schema(description = "Cents") val accumulated: Long,
    @field:Schema(description = "Cents") val bookValue: Long,
)

@Schema(description = "A class of the book: its assets, their totals, its two accounts' ledger balances and the differences (BR-AST-012)")
internal data class BookClass(
    @field:JsonProperty("class") val assetClass: AssetClassRef,
    val assets: List<BookAsset>,
    val cost: Long,
    val accumulated: Long,
    val bookValue: Long,
    val assetAccount: AstRef,
    @field:Schema(description = "Debits less credits at the date") val assetBalance: Long,
    val accumulatedAccount: AstRef,
    @field:Schema(description = "Credits less debits at the date, positive") val accumulatedBalance: Long,
    @field:Schema(description = "The book's cost less the asset account's balance") val costDifference: Long,
    @field:Schema(description = "The book's accumulated less the accumulated account's balance") val accumulatedDifference: Long,
)

@Schema(description = "The book's grand totals")
internal data class BookTotals(
    val cost: Long,
    val accumulated: Long,
    val bookValue: Long,
    val assetBalance: Long,
    val accumulatedBalance: Long,
    val costDifference: Long,
    val accumulatedDifference: Long,
)

@Schema(description = "UC-AST-010: the asset book at a date against the ledger")
internal data class FixedAssetBookResponse(
    val date: LocalDate,
    val classes: List<BookClass>,
    val totals: BookTotals,
)

/**
 * UC-AST-010 (BR-AST-012): every class in code order with its assets acquired on or before the date and not `ANULADO`, in code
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
    fun book(date: LocalDate): FixedAssetBookResponse = build(date)

    /** A1: the same book as a file; writes `report.export`. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        date: LocalDate,
        session: CurrentSession,
    ): Pair<String, Csv> {
        val book = build(date)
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
            csv.row(
                name,
                "Según contabilidad",
                null,
                "${k.assetAccount.code} / ${k.accumulatedAccount.code}",
                null,
                null,
                Csv.money(k.assetBalance),
                Csv.money(k.accumulatedBalance),
                Csv.money(k.assetBalance - k.accumulatedBalance),
            )
            csv.row(name, "Diferencia", null, null, null, null, Csv.money(k.costDifference), Csv.money(k.accumulatedDifference), null)
        }
        val t = book.totals
        csv.row("Total", null, null, null, null, null, Csv.money(t.cost), Csv.money(t.accumulated), Csv.money(t.bookValue))
        csv.row("Total según contabilidad", null, null, null, null, null, Csv.money(t.assetBalance), Csv.money(t.accumulatedBalance), null)
        csv.row("Total diferencia", null, null, null, null, null, Csv.money(t.costDifference), Csv.money(t.accumulatedDifference), null)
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

    private fun build(date: LocalDate): FixedAssetBookResponse {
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
                    "SELECT a.id, a.class_id, a.code, a.previous_code, a.description, a.acquisition_date, a.rate_bp, a.cost, " +
                        "${FixedAssetService.ACCUMULATED} AS accumulated FROM fixed_asset a " +
                        "WHERE a.tenant_id = :tenant AND a.status = 'ACTIVO' AND a.acquisition_date <= :date ORDER BY a.class_id, a.code, a.id",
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
                val assetBalance = lines.balance(assetAccount.id, date)
                val accumulatedBalance = -lines.balance(accumulatedAccount.id, date)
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
                    costDifference = cost - assetBalance,
                    accumulatedDifference = accumulated - accumulatedBalance,
                )
            }
        val totals =
            BookTotals(
                cost = classes.sumOf { it.cost },
                accumulated = classes.sumOf { it.accumulated },
                bookValue = classes.sumOf { it.bookValue },
                assetBalance = classes.sumOf { it.assetBalance },
                accumulatedBalance = classes.sumOf { it.accumulatedBalance },
                costDifference = classes.sumOf { it.costDifference },
                accumulatedDifference = classes.sumOf { it.accumulatedDifference },
            )
        return FixedAssetBookResponse(date, classes, totals)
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
    fun book(request: HttpServletRequest): FixedAssetBookResponse = books.book(date(request))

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
