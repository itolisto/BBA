package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-081..083: a fortnight advance's cut, the seal of its load and its recall (BR-PRL-054, BR-PRL-055). */
@RestController
@RequestMapping(PayrollRunController.PATH)
@Tag(name = "PRL")
internal class PayrollAdvanceController(
    private val advances: PayrollAdvanceService,
) {
    // ---- UC-PRL-081 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PutMapping("/{id}/advance-rules")
    @Operation(
        operationId = "setPayrollAdvanceRules",
        summary = "UC-PRL-081: Set the advance of a cut: rates, rules, account, bank, confirmations",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AdvanceRulesRequest::class))])
    fun setRules(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> {
        val runId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields =
            JsonBody.of(body, GENERAL_RATE, RULES, ADVANCE_ACCOUNT, BANK_ACCOUNT, EXCESS_CONFIRMED, ZERO_CONFIRMED, MONTH_CONFIRMED)
        val extra = mutableListOf<FieldError>()
        val rate = fields.integer(GENERAL_RATE, 0, MAX_BP.toLong())
        val items = fields.objects(RULES, MAX_RULES, EMPLOYEE_ID, MODE, RATE_BP, AMOUNT, NOTE)
        val rules =
            items.orEmpty().mapNotNull { item ->
                val employee = item.uuid(EMPLOYEE_ID)
                val modeText = item.string(MODE, required = true, maxLength = MAX_CHOICE)
                val mode = modeText?.let { text -> AdvanceMode.entries.firstOrNull { it.name == text } }
                if (modeText != null && mode == null) {
                    extra +=
                        FieldError(
                            "$RULES.$MODE",
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf("allowed" to AdvanceMode.entries.map { it.name }),
                        )
                }
                val rateBp = if (item.has(RATE_BP)) item.integer(RATE_BP, 0, MAX_BP.toLong())?.toInt() else null
                val amount = if (item.has(AMOUNT)) item.integer(AMOUNT, 1, MAX_AMOUNT) else null
                val note = item.string(NOTE, required = false, maxLength = MAX_NOTE, trim = true, singleLine = true)
                if (employee == null || mode == null) null else AdvanceRuleRequest(employee, mode, rateBp, amount, note)
            }
        val advanceAccount = fields.optionalUuid(ADVANCE_ACCOUNT)
        val bank = fields.optionalUuid(BANK_ACCOUNT)
        val excess = fields.patchBoolean(EXCESS_CONFIRMED) ?: false
        val zero = fields.patchBoolean(ZERO_CONFIRMED) ?: false
        val month = fields.patchBoolean(MONTH_CONFIRMED) ?: false
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E1
        return answer(
            advances.setRules(
                runId,
                version,
                AdvanceRulesRequest(checkNotNull(rate).toInt(), rules, advanceAccount, bank, excess, zero, month),
                session,
            ),
        )
    }

    // ---- UC-PRL-082 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/{id}/load-confirmation")
    @Operation(operationId = "confirmPayrollAdvanceLoad", summary = "UC-PRL-082: Confirm the load of an advance (the operator's seal)")
    fun confirmLoad(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(advances.confirmLoad(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-083 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/{id}/recall")
    @Operation(operationId = "recallPayrollAdvance", summary = "UC-PRL-083: Recall a submitted advance to edit it (its preparer)")
    fun recall(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(advances.recall(uuid(id), IfMatch.parse(ifMatch), session))

    private fun answer(run: PayrollRunResponse): ResponseEntity<PayrollRunResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(run.version)).body(run)

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val GENERAL_RATE = "generalRateBp"
        const val RULES = "rules"
        const val ADVANCE_ACCOUNT = "advanceAccountId"
        const val BANK_ACCOUNT = "bankAccountId"
        const val EXCESS_CONFIRMED = "excessConfirmed"
        const val ZERO_CONFIRMED = "zeroConfirmed"
        const val MONTH_CONFIRMED = "monthConfirmed"
        const val EMPLOYEE_ID = "employeeId"
        const val MODE = "mode"
        const val RATE_BP = "rateBp"
        const val AMOUNT = "amount"
        const val NOTE = "note"
        const val MAX_RULES = 2_000
        const val MAX_BP = 10_000
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_NOTE = 160
        const val MAX_CHOICE = 20
        const val RUN_IF_MATCH = "The run's version as the client read it, quoted: `\"3\"`"
    }
}
