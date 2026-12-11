package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.tax.api.LegalParameters
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** UC-PRL-002: one legal parameter in force on the date asked. */
internal data class LegalParameterItem(
    val key: String,
    val value: Long,
    @field:Schema(allowableValues = ["CENTS", "BP", "THOUSANDTHS"])
    val unit: String,
    val validFrom: LocalDate,
    val validTo: LocalDate?,
    val ruleId: String,
    val citation: String,
    @field:Schema(description = "`PENDIENTE` until the reviewer signs it (still used, flagged), then `FIRMADO`")
    val review: String,
    val reviewedBy: String?,
    val reviewedOn: LocalDate?,
)

internal data class LegalParametersResponse(
    val date: LocalDate,
    val items: List<LegalParameterItem>,
    @field:Schema(description = "The keys payroll needs with no row in force on the date: what a run of that date would refuse")
    val missing: List<String>,
)

/** UC-PRL-002 ("Reglas Guatemala"): the legal parameters in force on a date, read through `tax.api.LegalParameters`. */
@RestController
@Tag(name = "PRL")
internal class LegalParameterController(
    private val parameters: LegalParameters,
    private val clock: Clock,
) {
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/api/v1/payroll/legal-parameters")
    @Operation(operationId = "listLegalParameters", summary = "UC-PRL-002: The legal parameters in force on a date")
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        description = "Today in Guatemala when absent",
        schema = Schema(type = "string", format = "date"),
    )
    @Transactional(readOnly = true)
    fun list(request: HttpServletRequest): LegalParametersResponse {
        val params = request.parameterMap
        params.keys
            .sorted()
            .firstOrNull { it != DATE }
            ?.let { throw invalid(it) }
        val date =
            params[DATE]?.let { values ->
                val text = values.singleOrNull() ?: throw invalid(DATE)
                if (!DATE_FORMAT.matches(text)) throw invalid(DATE)
                runCatching { LocalDate.parse(text) }.getOrNull() ?: throw invalid(DATE)
            } ?: LocalDate.now(clock.withZone(GUATEMALA))
        val rows = parameters.inForce(date)
        val present = rows.map { it.key }.toSet()
        return LegalParametersResponse(
            date = date,
            items =
                rows.map {
                    LegalParameterItem(
                        it.key,
                        it.value,
                        it.unit,
                        it.validFrom,
                        it.validTo,
                        it.ruleId,
                        it.citation,
                        it.review,
                        it.reviewedBy,
                        it.reviewedOn,
                    )
                },
            missing = LegalParameters.PAYROLL_KEYS.filterNot { it in present },
        )
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val DATE = "date"
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
    }
}
