package com.bbacore.reporting.rep

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-REP-041..043: the budget's reservations (BR-REP-033). Listed by a holder of `budget.read` (all) or of `budget_reservation.create`
 * (their own), made by a holder of `budget_reservation.create`, released by their creator or a holder of `budget.approve`.
 */
@RestController
@Tag(name = "REP")
internal class BudgetReservationController(
    private val reservations: BudgetReservationService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf(CREATED_AT, MONTH, AMOUNT, REFERENCE),
            defaultSort = listOf(SortKey(CREATED_AT, descending = true)),
            filters = setOf(YEAR, MONTH, STATUS, DOCUMENT_TYPE, DOCUMENT_ID),
        )

    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(operationId = "listBudgetReservations", summary = "UC-REP-041: A year's budget reservations")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "The fiscal year; the current one when absent",
        schema = Schema(type = "integer"),
    )
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, description = "1 to 12", schema = Schema(type = "integer"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, description = "PENDIENTE or LIBERADA", schema = Schema(type = "string"))
    @Parameter(
        name = DOCUMENT_TYPE,
        `in` = ParameterIn.QUERY,
        description = "SUPPLIER_INVOICE, EXPENSE_REPORT, PETTY_CASH_VOUCHER or PURCHASE_ORDER",
        schema = Schema(type = "string"),
    )
    @Parameter(name = DOCUMENT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt` (default, descending), `month`, `amount`, `reference`; `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<BudgetReservationResponse> {
        if (RepPermissions.BUDGET_READ !in session.permissions && RepPermissions.BUDGET_RESERVATION_CREATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_READ))
        }
        val list = listSpec.parse(request.parameterMap)

        fun single(name: String): String? =
            list.filter(name).let { values ->
                if (values.size > 1 || values.any { JsonBody.hasControlCharacter(it) }) throw invalid(name)
                values.firstOrNull()
            }
        val year =
            single(YEAR)?.let { text ->
                text.takeIf { YEAR_FORMAT.matches(it) }?.toInt()?.takeIf { it in MIN_YEAR..MAX_YEAR }
                    ?: throw invalid(YEAR)
            }
                ?: BusinessDate.today(clock).year
        val month =
            single(MONTH)?.let { text ->
                text.takeIf { INTEGER.matches(it) }?.toInt()?.takeIf { it in 1..MONTHS }
                    ?: throw invalid(MONTH)
            }
        val status = single(STATUS)?.let { text -> ReservationStatus.entries.firstOrNull { it.name == text } ?: throw invalid(STATUS) }
        val type =
            single(DOCUMENT_TYPE)?.let { text ->
                BudgetDocumentType.entries.firstOrNull { it.name == text } ?: throw invalid(DOCUMENT_TYPE)
            }
        val documentId = single(DOCUMENT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(DOCUMENT_ID) }
        return reservations.list(list, ReservationFilter(year, month, status, type, documentId), session)
    }

    @RequiresPermission(RepPermissions.BUDGET_RESERVATION_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createBudgetReservation",
        summary = "UC-REP-042: Reserve an amount on a budget cell",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The reservation created",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BudgetReservationResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CreateBudgetReservationRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, YEAR, MONTH, CELL, AMOUNT, REFERENCE, DOCUMENT)
        val year = fields.integer(YEAR, MIN_YEAR.toLong(), MAX_YEAR.toLong())
        val month = fields.integer(MONTH, 1, MONTHS.toLong())
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val cellFields = fields.nested(CELL, ACCOUNT_ID, COST_CENTER_ID, BUSINESS_LINE_ID)
        val account = cellFields?.uuid(ACCOUNT_ID)
        val costCenter = cellFields?.optionalUuid(COST_CENTER_ID)
        val businessLine = cellFields?.optionalUuid(BUSINESS_LINE_ID)
        val documentNode = body?.get(DOCUMENT)
        val document =
            if (documentNode == null || documentNode.isNull) {
                null
            } else {
                val parts = fields.nested(DOCUMENT, TYPE, ID)
                val type = parts?.string(TYPE, required = true, maxLength = MAX_TYPE, pattern = TYPE_FORMAT)
                val id = parts?.uuid(ID)
                if (type != null && id != null) BudgetDocumentRef(BudgetDocumentType.valueOf(type), id) else null
            }
        fields.validate()
        val cell = BudgetCell(checkNotNull(account), costCenter, businessLine)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created =
                    reservations.create(
                        checkNotNull(year).toInt(),
                        checkNotNull(month).toInt(),
                        cell,
                        checkNotNull(amount),
                        checkNotNull(reference),
                        document,
                        session,
                    )
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @AuthenticatedOnly
    @PostMapping("$PATH/{id}/release")
    @Operation(
        operationId = "releaseBudgetReservation",
        summary = "UC-REP-043: Release a budget reservation (its creator, or a holder of budget.approve)",
    )
    fun release(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetReservationResponse> {
        val reservationId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val version = IfMatch.parse(ifMatch)
        val released = reservations.release(reservationId, version, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(released.version)).body(released)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/budget-reservations"
        const val YEAR = "year"
        const val MONTH = "month"
        const val STATUS = "status"
        const val DOCUMENT_TYPE = "documentType"
        const val DOCUMENT_ID = "documentId"
        const val CREATED_AT = "createdAt"
        const val AMOUNT = "amount"
        const val REFERENCE = "reference"
        const val CELL = "cell"
        const val DOCUMENT = "document"
        const val TYPE = "type"
        const val ID = "id"
        const val ACCOUNT_ID = "accountId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val MONTHS = 12
        const val MIN_YEAR = 2000
        const val MAX_YEAR = 2999
        const val MAX_AMOUNT = 3_000_000_000_000L
        const val MAX_REFERENCE = 80
        const val MAX_TYPE = 20
        val YEAR_FORMAT = Regex("^[0-9]{4}$")
        val INTEGER = Regex("^[0-9]{1,2}$")
        val TYPE_FORMAT = Regex("^(SUPPLIER_INVOICE|EXPENSE_REPORT|PETTY_CASH_VOUCHER|PURCHASE_ORDER)$")
    }
}
