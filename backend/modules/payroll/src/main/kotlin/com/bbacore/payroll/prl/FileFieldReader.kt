package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.request.JsonBody
import tools.jackson.databind.JsonNode

/**
 * The file's fields of a JSON object (UC-PRL-003 E2, and since V338 HR-3 the `after` and `before` of UC-PRL-112): the
 * one place that reads a file field's JSON value into its typed value, so a patch and a request validate alike.
 */
internal object FileFieldReader {
    /**
     * The fields of [body] read by [fields], named with [prefix] in an error. On a create ([create]) every field is read: a required
     * one missing is `REQUIRED` (but the [DEFAULTED] fields: `frequency`, which defaults to the company's, `paymentMethod`, a transfer
     * by default, and V338's contract permissions and ISR method), an optional one absent is null. On a patch only the fields sent;
     * `null` clears an optional one and is `REQUIRED` on a required one. The [exclude]d fields are not read (an Alta's `employeeCode`,
     * which the system gives).
     */
    fun read(
        body: JsonNode,
        fields: JsonBody,
        extra: MutableList<FieldError>,
        create: Boolean,
        prefix: String = "",
        exclude: Set<FileField> = emptySet(),
    ): FileValues {
        val values = mutableMapOf<FileField, Any?>()
        for (field in FileField.entries) {
            if (field in exclude) continue
            val node = body.get(field.json)
            if (node == null || (create && node.isNull)) {
                if (create) {
                    if (field.required && field !in DEFAULTED) {
                        extra += FieldError(prefix + field.json, FieldErrorCode.REQUIRED)
                    } else {
                        values[field] = null
                    }
                }
                continue
            }
            if (node.isNull) {
                if (field.required) extra += FieldError(prefix + field.json, FieldErrorCode.REQUIRED) else values[field] = null
                continue
            }
            val value: Any? =
                when (field) {
                    FileField.EMPLOYEE_CODE ->
                        fields
                            .string(field.json, required = true, maxLength = MAX_CODE, singleLine = true)
                            ?.also {
                                if (it.trim() != it) extra += FieldError(prefix + field.json, FieldErrorCode.INVALID_FORMAT)
                            }?.takeIf { it.trim() == it }
                    FileField.POSITION ->
                        fields.string(
                            field.json,
                            required = true,
                            maxLength = MAX_POSITION,
                            trim = true,
                            singleLine = true,
                        )
                    FileField.IGSS_NUMBER -> fields.string(field.json, required = true, maxLength = MAX_IGSS, pattern = IGSS)
                    FileField.HIRE_DATE -> fields.date(field.json)
                    FileField.REST_WEEKDAY -> fields.integer(field.json, 1, 7)?.toInt()
                    FileField.BRANCH, FileField.COST_CENTRE, FileField.BUSINESS_LINE, FileField.PROJECT -> fields.uuid(field.json)
                    FileField.SCHEME -> choice(fields, field, PayScheme.entries.map { it.name }, extra, prefix)
                    FileField.FREQUENCY -> choice(fields, field, PayFrequency.entries.map { it.name }, extra, prefix)
                    FileField.WORK_CENTRE -> choice(fields, field, WorkCentre.entries.map { it.name }, extra, prefix)
                    FileField.ACTIVITY -> choice(fields, field, WorkActivity.entries.map { it.name }, extra, prefix)
                    FileField.PAYMENT_METHOD -> choice(fields, field, PaymentMethod.entries.map { it.name }, extra, prefix)
                    FileField.ADDRESS -> text(fields, field, MAX_ADDRESS)
                    FileField.PHONE -> text(fields, field, MAX_PHONE)
                    FileField.DEPARTMENT -> text(fields, field, MAX_UNIT)
                    FileField.SECTION -> text(fields, field, MAX_UNIT)
                    FileField.LICENCE_NUMBER -> text(fields, field, MAX_LICENCE)
                    FileField.BIRTH_DATE -> fields.date(field.json)
                    FileField.GENDER -> text(fields, field, MAX_GENDER)
                    FileField.NATIONALITY -> text(fields, field, MAX_NATIONALITY)
                    FileField.OVERTIME_ALLOWED, FileField.PRODUCTIVITY_ALLOWED -> fields.patchBoolean(field.json)
                    FileField.ISR_METHOD -> choice(fields, field, IsrMethod.entries.map { it.name }, extra, prefix)
                    FileField.GIVEN_NAMES, FileField.SURNAMES -> text(fields, field, MAX_NAME)
                    FileField.LICENCE_STATUS -> choice(fields, field, LicenceStatus.entries.map { it.name }, extra, prefix)
                }
            if (value != null) values[field] = value
        }
        return values
    }

    /** T-PRL P4 (N-44): a trimmed one-line text of the file's own data, within its column's length. */
    private fun text(
        fields: JsonBody,
        field: FileField,
        max: Int,
    ): String? = fields.string(field.json, required = true, maxLength = max, trim = true, singleLine = true)

    private fun choice(
        fields: JsonBody,
        field: FileField,
        allowed: List<String>,
        extra: MutableList<FieldError>,
        prefix: String,
    ): String? {
        val text = fields.string(field.json, required = true, maxLength = MAX_CHOICE) ?: return null
        if (text in allowed) return text
        extra += FieldError(prefix + field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed))
        return null
    }

    const val MAX_CODE = 20
    const val MAX_POSITION = 80
    const val MAX_IGSS = 20
    const val MAX_CHOICE = 20
    const val MAX_ADDRESS = 200
    const val MAX_PHONE = 30
    const val MAX_UNIT = 80
    const val MAX_LICENCE = 30
    const val MAX_GENDER = 20
    const val MAX_NATIONALITY = 60
    const val MAX_NAME = 120
    val IGSS = Regex("^[0-9]{1,20}$")

    /** Required on a patch (never cleared), but a create may omit them: the service gives them their default (BR-PRL-070). */
    private val DEFAULTED =
        setOf(
            FileField.FREQUENCY,
            FileField.PAYMENT_METHOD,
            FileField.OVERTIME_ALLOWED,
            FileField.PRODUCTIVITY_ALLOWED,
            FileField.ISR_METHOD,
        )
}
