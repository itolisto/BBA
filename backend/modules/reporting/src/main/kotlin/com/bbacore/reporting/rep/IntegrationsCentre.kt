package com.bbacore.reporting.rep

import com.bbacore.integrations.api.DteBatchSummary
import com.bbacore.integrations.api.ReceivedDteAlerts
import com.bbacore.integrations.api.ReceivedDteBatches
import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.ExchangeRates
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelQueue
import com.bbacore.sales.api.FelQueueItem
import com.bbacore.sales.api.FelQueueSort
import com.bbacore.sales.api.FelQueueState
import com.bbacore.treasury.api.AccountStatementStatus
import com.bbacore.treasury.api.StatementStatus
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** How the company's sales reach the FEL certifier: none configured, the simulated one (development and demo), or a real one. */
internal enum class FelConnection { NONE, SIMULATED, CONNECTED }

@Schema(description = "The FEL card: the connection and the queue's three figures; present only for `sale.read`")
internal data class FelCard(
    val connection: FelConnection,
    val pending: Int,
    val cancellationPending: Int,
    @field:Schema(description = "Sales the certifier rejected in the last `rejectedDays` days") val rejected: Int,
    val rejectedDays: Int,
)

@Schema(description = "A batch with received-DTE alerts")
internal data class DteAlertBatch(
    val id: UUID,
    val importedAt: Instant,
    val alerts: Int,
)

@Schema(description = "The received DTEs card; present only for `dte_import.read`")
internal data class DteCard(
    val latestBatches: List<DteBatchSummary>,
    @field:Schema(description = "The newest batches with alerts among the last `alertWindowDays` days, at most 5")
    val alertBatches: List<DteAlertBatch>,
    @field:Schema(description = "Batches with alerts in the window, all of them") val alertBatchCount: Int,
    val alertWindowDays: Int,
)

@Schema(description = "The bank statements card; present only for `bank.read`")
internal data class StatementsCard(
    val accounts: List<AccountStatementStatus>,
)

@Schema(description = "The latest stored rate of the US dollar")
internal data class BanguatRate(
    val rateDate: LocalDate,
    @field:Schema(description = "A decimal string of six places") val rate: String,
    val source: String,
)

@Schema(description = "The Banguat card: the latest rate within the lookup's 7 days; the automatic fetch is slice 16e's")
internal data class BanguatCard(
    @field:Schema(description = "Null when no rate is stored for today or the 7 days before") val latest: BanguatRate?,
    @field:Schema(description = "Null until the Banguat fetch exists (slice 16e): the web shows \"No conectado\"") val lastFetch: Instant?,
)

@Schema(description = "UC-INT-015: one figure set per connection; a card the session may not read is null")
internal data class IntegrationsStatusResponse(
    val fel: FelCard?,
    val dte: DteCard?,
    val statements: StatementsCard?,
    val banguat: BanguatCard,
)

/** One sale of the FEL queue (UC-INT-016). */
internal data class FelQueueRow(
    val saleId: UUID,
    val number: String,
    val saleDate: LocalDate,
    val state: FelQueueState,
    val receiverName: String,
    val total: Long,
    @field:Schema(description = "The outbox row's attempts; null when the sale has no row") val attempts: Int?,
    @field:Schema(description = "`UNREACHABLE`, `TIMEOUT`, `CERTIFIER_ERROR` or `RECORD_FAILED`; else null") val lastError: String?,
    @field:Schema(description = "When the worker tries next; null for a rejected sale") val nextAttemptAt: Instant?,
    @field:Schema(description = "The certifier's code of a rejected sale") val rejectCode: String?,
    @field:Schema(description = "When the sale entered the state: its issue, its void's request or its rejection") val since: Instant,
)

/** UC-INT-015, UC-INT-016 (slice 23c, BR-INT-011): reads only, each from its owner's `api`. */
@Service
internal class IntegrationsCentre(
    private val felQueue: FelQueue,
    private val certifiers: ObjectProvider<FelCertifier>,
    private val simulated: ObjectProvider<SimulatedCertifier>,
    private val batches: ReceivedDteBatches,
    private val dteAlerts: ReceivedDteAlerts,
    private val statements: StatementStatus,
    private val rates: ExchangeRates,
    private val clock: Clock,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun status(session: CurrentSession): IntegrationsStatusResponse {
        val may = session.permissions
        val fel =
            if (SALE_READ in may) {
                val counts = felQueue.counts()
                val connection =
                    when {
                        certifiers.ifAvailable == null -> FelConnection.NONE
                        simulated.ifAvailable != null -> FelConnection.SIMULATED
                        else -> FelConnection.CONNECTED
                    }
                FelCard(connection, counts.pending, counts.cancellationPending, counts.rejected, FelQueue.REJECTED_DAYS.toInt())
            } else {
                null
            }
        val dte =
            if (DTE_IMPORT_READ in may) {
                val window = dteAlerts.byBatch()
                DteCard(
                    latestBatches = batches.latest(LATEST_BATCHES),
                    alertBatches = window.batches.take(ALERT_BATCHES).map { DteAlertBatch(it.batchId, it.importedAt, it.alerts) },
                    alertBatchCount = window.batches.size,
                    alertWindowDays = ReceivedDteAlerts.WINDOW_DAYS.toInt(),
                )
            } else {
                null
            }
        val bank = if (BANK_READ in may) StatementsCard(statements.latestPerActiveAccount()) else null
        val rate =
            rates.on(BusinessDate.today(clock))?.let {
                BanguatRate(it.rateDate, it.rate.setScale(RATE_SCALE).toPlainString(), it.source)
            }
        return IntegrationsStatusResponse(fel, dte, bank, BanguatCard(rate, null))
    }

    @Transactional(readOnly = true)
    fun queue(
        request: ListRequest,
        state: FelQueueState?,
    ): ListResponse<FelQueueRow> {
        val key = request.sort.first()
        val sort = if (key.field == ATTEMPTS) FelQueueSort.ATTEMPTS else FelQueueSort.DATE
        val rows = felQueue.page(state, sort, key.descending, request.size + 1, request.offset)
        return ListResponse(rows.take(request.size).map { it.row() }, PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    private fun FelQueueItem.row() =
        FelQueueRow(saleId, number, saleDate, state, receiverName, total, attempts, lastError, nextAttemptAt, rejectCode, since)

    companion object {
        const val DATE = "date"
        const val ATTEMPTS = "attempts"
        const val SALE_READ = "sale.read"
        const val DTE_IMPORT_READ = "dte_import.read"
        const val BANK_READ = "bank.read"
        private const val LATEST_BATCHES = 5
        private const val ALERT_BATCHES = 5
        private const val RATE_SCALE = 6
    }
}

/** UC-INT-015 and UC-INT-016, tagged `INT` (the use cases' prefix; served here with the other aggregating reads, as the 16a precedent). */
@RestController
@RequestMapping("/api/v1/integrations")
@Tag(name = "INT")
internal class IntegrationsCentreController(
    private val centre: IntegrationsCentre,
) {
    private val spec =
        ListSpec(
            sortable = setOf(IntegrationsCentre.DATE, IntegrationsCentre.ATTEMPTS),
            defaultSort = listOf(SortKey(IntegrationsCentre.DATE, descending = false)),
            filters = setOf(STATE),
        )

    @AuthenticatedOnly
    @GetMapping("/status", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getIntegrationsStatus", summary = "UC-INT-015: The state of each connection")
    fun status(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): IntegrationsStatusResponse {
        RepQuery(request)
        return centre.status(session)
    }

    @RequiresPermission(IntegrationsCentre.SALE_READ)
    @GetMapping("/fel-queue", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "listFelQueue", summary = "UC-INT-016: The FEL queue: sales waiting for the certifier or rejected")
    @Parameter(name = STATE, `in` = ParameterIn.QUERY, schema = Schema(implementation = FelQueueState::class))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`date` (the sale's date, then its number) or `attempts`, with `-` for descending; default `date`",
        schema = Schema(type = "string"),
    )
    fun queue(request: HttpServletRequest): ListResponse<FelQueueRow> {
        val list = spec.parse(request.parameterMap)
        val states = list.filter(STATE)
        if (states.size > 1) throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to STATE))
        val state =
            states.firstOrNull()?.let { text ->
                FelQueueState.entries.firstOrNull { it.name == text }
                    ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to STATE))
            }
        return centre.queue(list, state)
    }

    private companion object {
        const val STATE = "state"
    }
}
