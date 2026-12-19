package com.bbacore.payroll.prl

import com.bbacore.partners.api.EmployeeBankDetails
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.request.JsonBody
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-077: the five scopes of a file-change request (V338 `assignmentKeys`, ASTRA338 L38599). */
internal enum class FileChangeScope { IDENTIDAD, CONTRATO, PAGO, ORGANIZACION, LIBRO }

/** BR-PRL-078: the statuses of a file-change request; the database's `payroll_file_change_status_ck`. */
internal enum class FileChangeStatus { BORRADOR, PENDIENTE, DEVUELTA, AUTORIZADA, NO_AUTORIZADA, DESCARTADA }

/**
 * A field a file-change request may carry (BR-PRL-077), with its JSON name and scope. [file] is the labour file's field it writes; a
 * field with none belongs to the employee record (`cui`, the bank details) or to the company's settings (the employer's IGSS number).
 */
internal enum class ChangeField(
    val json: String,
    val scope: FileChangeScope,
    val file: FileField?,
) {
    GIVEN_NAMES(FileField.GIVEN_NAMES, FileChangeScope.IDENTIDAD),
    SURNAMES(FileField.SURNAMES, FileChangeScope.IDENTIDAD),
    CUI("cui", FileChangeScope.IDENTIDAD, null),
    BIRTH_DATE(FileField.BIRTH_DATE, FileChangeScope.IDENTIDAD),
    ADDRESS(FileField.ADDRESS, FileChangeScope.IDENTIDAD),
    PHONE(FileField.PHONE, FileChangeScope.IDENTIDAD),
    IGSS_NUMBER(FileField.IGSS_NUMBER, FileChangeScope.IDENTIDAD),
    LICENCE_STATUS(FileField.LICENCE_STATUS, FileChangeScope.IDENTIDAD),
    LICENCE_NUMBER(FileField.LICENCE_NUMBER, FileChangeScope.IDENTIDAD),
    EMPLOYER_IGSS_NUMBER("employerIgssNumber", FileChangeScope.IDENTIDAD, null),

    POSITION(FileField.POSITION, FileChangeScope.CONTRATO),
    OVERTIME_ALLOWED(FileField.OVERTIME_ALLOWED, FileChangeScope.CONTRATO),
    PRODUCTIVITY_ALLOWED(FileField.PRODUCTIVITY_ALLOWED, FileChangeScope.CONTRATO),
    ISR_METHOD(FileField.ISR_METHOD, FileChangeScope.CONTRATO),
    SCHEME(FileField.SCHEME, FileChangeScope.CONTRATO),
    FREQUENCY(FileField.FREQUENCY, FileChangeScope.CONTRATO),
    HIRE_DATE(FileField.HIRE_DATE, FileChangeScope.CONTRATO),
    WORK_CENTRE(FileField.WORK_CENTRE, FileChangeScope.CONTRATO),
    ACTIVITY(FileField.ACTIVITY, FileChangeScope.CONTRATO),
    REST_WEEKDAY(FileField.REST_WEEKDAY, FileChangeScope.CONTRATO),

    PAYMENT_METHOD(FileField.PAYMENT_METHOD, FileChangeScope.PAGO),
    BANK_NAME("bankName", FileChangeScope.PAGO, null),
    BANK_ACCOUNT_TYPE("bankAccountType", FileChangeScope.PAGO, null),
    BANK_ACCOUNT_NUMBER("bankAccountNumber", FileChangeScope.PAGO, null),

    DEPARTMENT(FileField.DEPARTMENT, FileChangeScope.ORGANIZACION),
    SECTION(FileField.SECTION, FileChangeScope.ORGANIZACION),
    BRANCH(FileField.BRANCH, FileChangeScope.ORGANIZACION),
    BUSINESS_LINE(FileField.BUSINESS_LINE, FileChangeScope.ORGANIZACION),
    COST_CENTRE(FileField.COST_CENTRE, FileChangeScope.ORGANIZACION),
    PROJECT(FileField.PROJECT, FileChangeScope.ORGANIZACION),

    NATIONALITY(FileField.NATIONALITY, FileChangeScope.LIBRO),
    GENDER(FileField.GENDER, FileChangeScope.LIBRO),
    ;

    constructor(file: FileField, scope: FileChangeScope) : this(file.json, scope, file)

    val bank: Boolean get() = this == BANK_NAME || this == BANK_ACCOUNT_TYPE || this == BANK_ACCOUNT_NUMBER

    companion object {
        /** The JSON key of the employer's IGSS number: the index `payroll_file_change_employer_igss_uq` tests for it. */
        const val EMPLOYER_IGSS_KEY = "employerIgssNumber"

        fun of(scope: FileChangeScope): List<ChangeField> = entries.filter { it.scope == scope }

        /** BR-PRL-077: the fields whose change waits while a run is past `BORRADOR`: `CONTRATO`'s permissions and ISR method. */
        private val CONTRACT_LOCKED = setOf(OVERTIME_ALLOWED, PRODUCTIVITY_ALLOWED, ISR_METHOD)

        /** BR-PRL-077: whether a change of [fields] in [scope] waits while a live run is past `BORRADOR`. */
        fun runLocked(
            scope: FileChangeScope,
            fields: Collection<ChangeField>,
        ): Boolean =
            when (scope) {
                FileChangeScope.ORGANIZACION, FileChangeScope.LIBRO -> true
                FileChangeScope.CONTRATO -> fields.any { it in CONTRACT_LOCKED }
                else -> false
            }
    }
}

/** The values of a request by field: texts, booleans, [Int], [LocalDate], [UUID], or null (a cleared optional field). */
internal typealias ChangeValues = Map<ChangeField, Any?>

/** UC-PRL-112's body once read. [support] is null when the body gave none. */
internal class FileChangeInput(
    val scope: FileChangeScope,
    val before: ChangeValues,
    val after: ChangeValues,
    val support: String?,
    val draft: Boolean,
)

/** Reads the `before` and `after` objects of UC-PRL-112's body (BR-PRL-077). */
internal object ChangeValuesReader {
    private val CUI = Regex("^[0-9]{13}$")
    private const val MAX_CUI_TEXT = 20
    private const val MAX_BANK_NAME = 80
    private const val MAX_ACCOUNT_NUMBER = 40
    val ACCOUNT_TYPES = listOf("MONETARIA", "AHORRO")

    /**
     * The object [key] of [parent] as values of [scope]'s fields: a field the scope does not take is `UNKNOWN_FIELD` (named
     * `key.field`), and each value is read as UC-PRL-006 and UC-SUP-013 read it. Null with an error when the object is missing.
     */
    fun read(
        parent: JsonBody,
        body: JsonNode,
        key: String,
        scope: FileChangeScope,
        extra: MutableList<FieldError>,
    ): ChangeValues? {
        val fields = ChangeField.of(scope)
        val nested = parent.nested(key, *fields.map { it.json }.toTypedArray()) ?: return null
        val node = body.get(key)
        val prefix = "$key."
        val fileValues = FileFieldReader.read(node, nested, extra, create = false, prefix = prefix)
        val values = mutableMapOf<ChangeField, Any?>()
        for (field in fields) {
            val file = field.file
            when {
                file != null -> if (fileValues.containsKey(file)) values[field] = fileValues[file]
                node.has(field.json) -> values[field] = special(field, nested, node.get(field.json), extra, prefix)
            }
        }
        return values
    }

    private fun special(
        field: ChangeField,
        nested: JsonBody,
        node: JsonNode,
        extra: MutableList<FieldError>,
        prefix: String,
    ): Any? {
        if (node.isNull) {
            if (field == ChangeField.CUI) extra += FieldError(prefix + field.json, FieldErrorCode.REQUIRED)
            return null
        }
        return when (field) {
            ChangeField.CUI ->
                nested.string(field.json, required = true, maxLength = MAX_CUI_TEXT, trim = true, singleLine = true)?.let { text ->
                    text.replace(" ", "").replace("-", "").takeIf { CUI.matches(it) }
                        ?: null.also { extra += FieldError(prefix + field.json, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "cui")) }
                }
            ChangeField.EMPLOYER_IGSS_NUMBER ->
                nested.string(field.json, required = true, maxLength = FileFieldReader.MAX_IGSS, pattern = FileFieldReader.IGSS)
            ChangeField.BANK_NAME -> nested.string(field.json, required = true, maxLength = MAX_BANK_NAME, trim = true, singleLine = true)
            ChangeField.BANK_ACCOUNT_NUMBER ->
                nested.string(field.json, required = true, maxLength = MAX_ACCOUNT_NUMBER, trim = true, singleLine = true)
            ChangeField.BANK_ACCOUNT_TYPE ->
                nested.string(field.json, required = true, maxLength = FileFieldReader.MAX_CHOICE)?.let { text ->
                    text.takeIf { it in ACCOUNT_TYPES }
                        ?: null.also {
                            extra += FieldError(prefix + field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ACCOUNT_TYPES))
                        }
                }
            else -> error("a file field is read by FileFieldReader")
        }
    }

    /** The bank details a set of values holds, or null when all three are null; the caller has checked they come together. */
    fun bankOf(values: ChangeValues): EmployeeBankDetails? {
        val name = values[ChangeField.BANK_NAME] as String? ?: return null
        return EmployeeBankDetails(name, values[ChangeField.BANK_ACCOUNT_TYPE] as String, values[ChangeField.BANK_ACCOUNT_NUMBER] as String)
    }

    /** The JSON a value is stored and shown as. */
    fun json(value: Any?): Any? = if (value is LocalDate || value is UUID) value.toString() else value
}
