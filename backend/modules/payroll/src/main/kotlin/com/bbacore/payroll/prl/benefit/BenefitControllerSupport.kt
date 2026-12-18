package com.bbacore.payroll.prl.benefit

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID

/** What the two benefit controllers read the same way: ids, query parameters and the decision's reason. */
internal object BenefitControllerSupport {
    const val PATH = "/api/v1/payroll"
    const val IF_MATCH_TEXT = "The record's version as the client read it, quoted: `\"1\"`"
    const val MAX_REASON = 500
    const val MAX_CHOICE = 30
    const val MAX_REFERENCE = 160
    const val MIN_REFERENCE = 3
    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    fun allowed(
        values: List<String>,
        allowed: List<String>,
        param: String,
    ) {
        if (values.any { it !in allowed }) throw invalid(param)
    }

    fun optionalUuid(
        values: List<String>,
        param: String,
    ): UUID? {
        if (values.size > 1) throw invalid(param)
        return values.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(param) }
    }

    fun optionalDate(
        values: List<String>,
        param: String,
    ): LocalDate? {
        if (values.size > 1) throw invalid(param)
        return values.singleOrNull()?.let { text ->
            if (!ISO_DATE.matches(text)) throw invalid(param)
            runCatching { LocalDate.parse(text) }.getOrNull() ?: throw invalid(param)
        }
    }

    /** UC-PRL-063, UC-PRL-070, UC-PRL-072: the body `{reason}`, 1 to 500 characters on one line. */
    fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate()
        return checkNotNull(reason)
    }

    const val REASON = "reason"
}
