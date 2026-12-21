package com.bbacore.association.aso

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** UC-ASO-086 (BR-ASO-026): the HR deduction summary of a month. A literal path beside the lot's `{id}`: the literal wins. */
@RestController
@RequestMapping("/api/v1/association/deduction-lots/summary")
@Tag(name = "ASO")
internal class AssociationDeductionSummaryController(
    private val summaries: AssociationDeductionSummaryService,
) {
    @RequiresPermission(AsoPermissions.LOT_READ)
    @GetMapping
    @Operation(
        operationId = "getAssociationDeductionSummary",
        summary = "UC-ASO-086: The HR deduction summary of a month: lot results by member",
    )
    fun summary(
        request: HttpServletRequest,
        @Parameter(description = "`YYYY-MM`, from 2000-01 to 2100-12", required = true)
        @RequestParam(name = MONTH, required = false) month: String?,
    ): DeductionSummaryResponse {
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != MONTH }
            ?.let { throw AsoHttp.invalid(it) }
        val value = month?.trim()
        val error =
            when {
                value.isNullOrEmpty() -> FieldErrorCode.REQUIRED
                !MONTH_FORMAT.matches(value) -> FieldErrorCode.INVALID_FORMAT
                value.take(4).toInt() !in YEARS -> FieldErrorCode.OUT_OF_RANGE
                else -> null
            }
        if (error != null) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(MONTH, error)))
        return summaries.summary(checkNotNull(value))
    }

    private companion object {
        const val MONTH = "month"
        val MONTH_FORMAT = Regex("^[0-9]{4}-(0[1-9]|1[0-2])$")
        val YEARS = 2000..2100
    }
}
