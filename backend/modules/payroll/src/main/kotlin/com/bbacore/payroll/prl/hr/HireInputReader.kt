package com.bbacore.payroll.prl.hr

import com.bbacore.partners.api.EmployeeBankDetails
import com.bbacore.payroll.prl.FileField
import com.bbacore.payroll.prl.FileFieldReader
import com.bbacore.payroll.prl.FileValues
import com.bbacore.payroll.prl.PaymentMethod
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import tools.jackson.databind.JsonNode

/**
 * UC-PRL-100 and UC-PRL-104's body, read. A draft ([draft]) keeps the typed values in [typed] and nothing else is read; a whole Alta
 * has the file's own fields in [file] (no `employeeCode`: the system gives it), the partner's [cui], the opening [salary], the optional
 * [bonus], the [bank] details (a transfer) and the [employerIgss] number.
 */
internal class HireInput(
    val draft: Boolean,
    val typed: Map<String, Any?>,
    val file: FileValues,
    val cui: String?,
    val salary: Long?,
    val bonus: Long?,
    val bank: EmployeeBankDetails?,
    val employerIgss: String?,
)

internal object HireInputReader {
    private val FILE_FIELDS = FileField.entries.filter { it != FileField.EMPLOYEE_CODE }
    private const val DRAFT = "draft"
    const val CUI = "cui"
    const val SALARY = "monthlySalary"
    const val BONUS = "extraBonus"
    const val BANK_NAME = "bankName"
    const val BANK_TYPE = "bankAccountType"
    const val BANK_NUMBER = "bankAccountNumber"
    const val EMPLOYER_IGSS = "employerIgssNumber"
    private const val MAX_AMOUNT = 100_000_000L
    private const val MAX_DRAFT_TEXT = 500
    private const val MAX_BANK_NAME = 80
    private const val MAX_BANK_NUMBER = 40
    private val CUI_FORMAT = Regex("^[0-9]{13}$")
    private val BANK_TYPES = listOf("MONETARIA", "AHORRO")

    /** Every field of the body (the file's own but `employeeCode`, and the Alta's extras). */
    val ACCEPTED: Array<String> =
        (FILE_FIELDS.map { it.json } + listOf(DRAFT, CUI, SALARY, BONUS, BANK_NAME, BANK_TYPE, BANK_NUMBER, EMPLOYER_IGSS)).toTypedArray()

    /**
     * Reads [body]. [employerRequired] is whether the settings hold no employer IGSS number, so the Alta must carry one;
     * `draft: true` is read as a flag; the caller refuses it on a registered movement.
     */
    fun read(
        body: JsonNode?,
        employerRequired: Boolean,
    ): HireInput {
        val fields = JsonBody.of(body, *ACCEPTED)
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val draftNode = node.get(DRAFT)
        val draft =
            when {
                draftNode == null || draftNode.isNull -> false
                draftNode.isBoolean -> draftNode.booleanValue()
                else -> false.also { extra += FieldError(DRAFT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
            }
        if (draft) return draftOf(node, fields, extra)

        val file = FileFieldReader.read(node, fields, extra, create = true, exclude = setOf(FileField.EMPLOYEE_CODE))
        for (field in listOf(FileField.GIVEN_NAMES, FileField.SURNAMES, FileField.COST_CENTRE, FileField.BUSINESS_LINE)) {
            if (absent(node, field.json)) extra += FieldError(field.json, FieldErrorCode.REQUIRED)
        }
        val cui = fields.string(CUI, required = true, maxLength = 13, trim = true, singleLine = true, pattern = CUI_FORMAT)
        val salary = fields.integer(SALARY, 1, MAX_AMOUNT)
        val bonus = if (absent(node, BONUS)) null else fields.integer(BONUS, 1, MAX_AMOUNT)
        val employer =
            fields.string(
                EMPLOYER_IGSS,
                required = employerRequired,
                maxLength = FileFieldReader.MAX_IGSS,
                pattern = FileFieldReader.IGSS,
            )
        val transfer = (file[FileField.PAYMENT_METHOD] ?: PaymentMethod.TRANSFERENCIA.name) == PaymentMethod.TRANSFERENCIA.name
        var bank: EmployeeBankDetails? = null
        if (transfer) {
            val name = fields.string(BANK_NAME, required = true, maxLength = MAX_BANK_NAME, trim = true, singleLine = true)
            val type = fields.string(BANK_TYPE, required = true, maxLength = FileFieldReader.MAX_CHOICE)
            val number = fields.string(BANK_NUMBER, required = true, maxLength = MAX_BANK_NUMBER, trim = true, singleLine = true)
            if (type != null &&
                type !in BANK_TYPES
            ) {
                extra += FieldError(BANK_TYPE, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to BANK_TYPES))
            }
            if (name != null && type in BANK_TYPES && number != null) bank = EmployeeBankDetails(name, checkNotNull(type), number)
        } else {
            // A cheque needs no bank fields: whatever the body says about them is bounded, not kept.
            fields.string(BANK_NAME, required = false, maxLength = MAX_BANK_NAME, trim = true, singleLine = true)
            fields.string(BANK_NUMBER, required = false, maxLength = MAX_BANK_NUMBER, trim = true, singleLine = true)
        }
        refuse(fields, extra)
        return HireInput(false, emptyMap(), file, cui, salary, bonus, bank, employer)
    }

    /** A draft: the typed scalars, bounded, kept as sent; nothing is checked beyond that (BR-PRL-071). */
    private fun draftOf(
        node: JsonNode,
        fields: JsonBody,
        extra: MutableList<FieldError>,
    ): HireInput {
        val typed = linkedMapOf<String, Any?>()
        for (name in node.propertyNames().sorted()) {
            if (name == DRAFT || name !in ACCEPTED) continue
            val value = node.get(name)
            when {
                value == null || value.isNull -> Unit
                value.isString ->
                    when {
                        JsonBody.hasControlCharacter(value.stringValue()) -> extra += FieldError(name, FieldErrorCode.INVALID_FORMAT)
                        value.stringValue().length > MAX_DRAFT_TEXT ->
                            extra += FieldError(name, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_DRAFT_TEXT))
                        else -> typed[name] = value.stringValue()
                    }
                value.isIntegralNumber && value.canConvertToLong() -> typed[name] = value.longValue()
                value.isBoolean -> typed[name] = value.booleanValue()
                else -> extra += FieldError(name, FieldErrorCode.INVALID_FORMAT)
            }
        }
        refuse(fields, extra)
        return HireInput(true, typed, emptyMap(), null, null, null, null, null)
    }

    private fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun absent(
        node: JsonNode,
        name: String,
    ): Boolean = node.get(name)?.isNull ?: true
}
