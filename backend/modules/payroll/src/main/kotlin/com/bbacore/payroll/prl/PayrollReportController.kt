package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-033, UC-PRL-034, UC-PRL-035, UC-PRL-044: payroll's reports, read-only. The file of the first three is the same `GET` with
 * `Accept: text/csv` (`API_CONVENTIONS.md`, "Exports"), a twin the OpenAPI snapshot hides.
 */
@RestController
@RequestMapping(PayrollReportController.PATH)
@Tag(name = "PRL")
internal class PayrollReportController(
    private val reports: PayrollReportService,
) {
    // ---- UC-PRL-033 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/salary-book", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPayrollSalaryBook", summary = "UC-PRL-033: The salary book of a year, per employee and run")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "integer", minimum = "2000", maximum = "2100"),
    )
    @Parameter(
        name = EMPLOYEE_ID,
        `in` = ParameterIn.QUERY,
        description = "T-PRL P4: one labour file's page, with the employee's DPI",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun salaryBook(request: HttpServletRequest): SalaryBookResponse {
        val query = Query(request, YEAR, EMPLOYEE_ID)
        return reports.salaryBook(query.year(), query.file())
    }

    @Hidden
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/salary-book", produces = [Csv.MEDIA_TYPE_VALUE])
    fun salaryBookCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, YEAR, EMPLOYEE_ID)
        val year = query.year()
        return reports.salaryBookCsv(year, query.file(), session).toResponse("libro-de-salarios-$year.csv")
    }

    // ---- UC-PRL-034 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/igss", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPayrollIgss", summary = "UC-PRL-034: The month's IGSS payroll, per employee")
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "`YYYY-MM`",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
    )
    fun igss(request: HttpServletRequest): IgssReportResponse = reports.igss(month(request))

    @Hidden
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/igss", produces = [Csv.MEDIA_TYPE_VALUE])
    fun igssCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val month = month(request)
        return reports.igssCsv(month, session).toResponse("planilla-igss-$month.csv")
    }

    // ---- UC-PRL-035 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/isr", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPayrollIsr", summary = "UC-PRL-035: The ISR withheld on salaries in a month")
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "`YYYY-MM`",
        schema = Schema(type = "string", pattern = "^[0-9]{4}-(0[1-9]|1[0-2])$"),
    )
    fun isr(request: HttpServletRequest): IsrReportResponse = reports.isr(month(request))

    @Hidden
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/isr", produces = [Csv.MEDIA_TYPE_VALUE])
    fun isrCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val month = month(request)
        return reports.isrCsv(month, session).toResponse("isr-asalariados-$month.csv")
    }

    // ---- UC-PRL-044 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/isr-certificate")
    @Operation(operationId = "getPayrollIsrCertificate", summary = "UC-PRL-044: An employee's yearly ISR certificate")
    @Parameter(
        name = EMPLOYEE_ID,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "A labour file's id",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "integer", minimum = "2000", maximum = "2100"),
    )
    fun certificate(request: HttpServletRequest): IsrCertificateResponse {
        val query = Query(request, EMPLOYEE_ID, YEAR)
        val id = query.one(EMPLOYEE_ID)?.let { JsonBody.parseUuid(it) } ?: throw invalid(EMPLOYEE_ID)
        return reports.certificate(id, query.year())
    }

    // ---- query --------------------------------------------------------------------------------------------------------------

    private fun month(request: HttpServletRequest): YearMonth {
        val query = Query(request, MONTH)
        return query.one(MONTH)?.let { PayrollContributionController.month(it) } ?: throw invalid(MONTH)
    }

    /** The query string: only the parameters the endpoint takes, each once (the use cases' E1). */
    private class Query(
        private val request: HttpServletRequest,
        vararg accepted: String,
    ) {
        init {
            request.parameterMap.keys
                .sorted()
                .firstOrNull { it !in accepted }
                ?.let { throw invalid(it) }
        }

        fun one(name: String): String? {
            val values = request.parameterMap[name] ?: return null
            if (values.size != 1 || values[0].isEmpty() || JsonBody.hasControlCharacter(values[0])) throw invalid(name)
            return values[0]
        }

        /** T-PRL P4: the optional `employeeId` of the salary book, an id or `QUERY_PARAM_INVALID`. */
        fun file(): UUID? = one(EMPLOYEE_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(EMPLOYEE_ID) }

        fun year(): Int {
            val text = one(YEAR) ?: throw invalid(YEAR)
            if (!WHOLE.matches(text)) throw invalid(YEAR)
            return text.toIntOrNull()?.takeIf { it in 2000..2100 } ?: throw invalid(YEAR)
        }
    }

    companion object {
        const val PATH = "/api/v1/payroll/reports"
        private const val YEAR = "year"
        private const val MONTH = "month"
        private const val EMPLOYEE_ID = "employeeId"
        private val WHOLE = Regex("^[0-9]{1,4}$")

        private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
    }
}
