package com.bbacore.sales.rec

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalPermissions
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * UC-SAL-025: a customer's statement of account. JSON by default and, asked with `Accept: text/csv`, the same statement as a file
 * (the CSV handler is left out of the OpenAPI document, as the aging's). Served by `sales` beside the aging whose cuts it reads.
 */
@RestController
@Tag(name = "SAL")
internal class CustomerStatementController(
    private val statements: CustomerStatementService,
    private val clock: Clock,
) {
    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getCustomerAccountStatement", summary = "UC-SAL-025: See a customer's statement of account")
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Default the 1st of January of `to`'s year; not before 2026-01-01; needs receipt.read besides sale.read",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Default today in Guatemala; not after it; at most 366 days after `from`",
        schema = Schema(type = "string", format = "date"),
    )
    fun statement(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CustomerStatementResponse {
        val (from, to) = range(request, session)
        return statements.statement(uuid(id), from, to)
    }

    @Hidden
    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun statementCsv(
        @PathVariable id: String,
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (from, to) = range(request, session)
        val customer = uuid(id)
        return statements.csv(customer, from, to, session).toResponse("estado-de-cuenta-cliente-$from-$to.csv")
    }

    /**
     * E2 (BR-SAL-032): `receipt.read` besides `sale.read`, decided before the customer is looked up (so a 403 says nothing about the
     * id); then E3: the range, `from` and `to` dates in order, at most 366 days apart, `to` not after today, `from` not before the
     * first date of the company's documents.
     */
    private fun range(
        request: HttpServletRequest,
        session: CurrentSession,
    ): Pair<LocalDate, LocalDate> {
        if (SalPermissions.RECEIPT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.RECEIPT_READ))
        }
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != FROM && it != TO }
            ?.let { throw invalid(it) }
        val today = BusinessDate.today(clock)
        val to = date(request, TO) ?: today
        val from = date(request, FROM) ?: LocalDate.of(to.year, 1, 1)
        if (to.isAfter(today)) throw invalid(TO)
        if (from.isBefore(MIN_DATE)) throw invalid(FROM)
        if (from.isAfter(to)) throw invalid(FROM)
        if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw invalid(TO)
        return from to to
    }

    private fun date(
        request: HttpServletRequest,
        name: String,
    ): LocalDate? {
        val values = request.parameterMap[name] ?: return null
        if (values.size != 1 || !DATE_FORMAT.matches(values[0])) throw invalid(name)
        return runCatching { LocalDate.parse(values[0]) }.getOrNull() ?: throw invalid(name)
    }

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/customers/{id}/account-statement"
        const val FROM = "from"
        const val TO = "to"

        /** At most 366 days from `from` to `to` (a leap year's whole). */
        const val MAX_DAYS = 366L

        /** The first date of the company's sales and receipts (the first IVA rate on record). */
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
