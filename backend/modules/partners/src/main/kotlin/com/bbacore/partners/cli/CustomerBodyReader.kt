package com.bbacore.partners.cli

import com.bbacore.partners.common.PartnerText
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode

/**
 * A customer's body as UC-CLI-003 and UC-CLI-004 read it, and each row of a roster batch (UC-CLI-010) with it: moved out of
 * [CustomerController] in T-AR stage 3 so both controllers read a customer's fields one way.
 */
@Component
internal class CustomerBodyReader {
    /**
     * The customer's fields from [body] (UC-CLI-003 E2, UC-CLI-004 E3): their types, limits and codes. On a create every field is
     * read, an absent one taking its default (BR-CLI-003) and `legalName` and `nit` required; on a change only the fields sent,
     * `null` clearing an optional one. The credit terms and the exemption are checked by the service, on the record as stored.
     */
    fun read(
        body: JsonNode?,
        create: Boolean,
    ): CustomerValues {
        val fields = JsonBody.of(body, *CustomerField.entries.map { it.json }.toTypedArray())
        val extra = mutableListOf<FieldError>()
        val values = fields(fields, body, create, CustomerField.entries, extra, prefix = "")
        refuse(fields, extra)
        return values
    }

    /**
     * The [accepted] fields of one object ([fields] over [node]) into values; the extra field errors go to [extra], named with
     * [prefix] (a roster row's `rows[n].`, UC-CLI-010). On a create a field outside [accepted] takes its default and is not
     * required: the caller sets it (the roster's segment and type).
     */
    fun fields(
        fields: JsonBody,
        node: JsonNode?,
        create: Boolean,
        accepted: List<CustomerField>,
        extra: MutableList<FieldError>,
        prefix: String,
    ): CustomerValues {
        val body = node
        val values = mutableMapOf<CustomerField, Any?>()
        // BR-CLI-002 as revised: the kind the NIT is read by. A change that does not send it leaves it to the service, which knows
        // the stored kind; here the text must be one or the other, so a malformed one is refused with the body's other errors.
        val sentKind =
            body
                ?.get(CustomerField.ID_KIND.json)
                ?.takeIf { it.isString }
                ?.stringValue()
                ?.takeIf { it in CustomerField.ID_KIND.allowed }
        val kind = sentKind ?: (CustomerField.ID_KIND.default as String).takeIf { create }
        for (field in CustomerField.entries) {
            if (field !in accepted) {
                if (create) values[field] = field.default
                continue
            }
            if (!fields.has(field.json)) {
                if (create) {
                    if (field.required) extra += FieldError(prefix + field.json, FieldErrorCode.REQUIRED) else values[field] = field.default
                }
                continue
            }
            val value: Any? =
                when (field.kind) {
                    CustomerFieldKind.TEXT ->
                        fields
                            .patchString(field.json, nullable = !field.required, maxLength = field.max, trim = true, singleLine = true)
                            ?.let { Present(it.value) }
                    CustomerFieldKind.EMAIL ->
                        fields
                            .patchString(
                                field.json,
                                nullable = true,
                                maxLength = field.max,
                                trim = true,
                                singleLine = true,
                                pattern = EMAIL,
                            )?.let { Present(it.value) }
                    CustomerFieldKind.NIT ->
                        fields.patchString(field.json, nullable = false, maxLength = field.max, trim = true, singleLine = true)?.let {
                            val text = checkNotNull(it.value)
                            val parsed =
                                when (kind) {
                                    NIT_KIND -> PartnerText.parseNit(text)
                                    CUI_KIND -> PartnerText.parseCui(text)
                                    else -> PartnerText.parseNit(text) ?: PartnerText.parseCui(text)
                                }
                            when {
                                // BR-CLI-002: CF is the consumer final's alone (BR-CLI-007).
                                text.filter { c -> c.isLetterOrDigit() }.uppercase() == FINAL_CONSUMER_NIT ->
                                    null.also { extra += FieldError(prefix + field.json, FieldErrorCode.NOT_ALLOWED_VALUE) }
                                // A NIT: punctuation and leading zeros go; any letter but K, or a K that is not last, is not one. A
                                // CUI: 13 digits, spaces and hyphens apart. The text goes on as sent: the service reads it by the
                                // kind the customer will have.
                                parsed != null -> Present(text)
                                else ->
                                    null.also {
                                        extra +=
                                            FieldError(
                                                prefix + field.json,
                                                FieldErrorCode.INVALID_FORMAT,
                                                mapOf("format" to if (kind == CUI_KIND) "cui" else "nit"),
                                            )
                                    }
                            }
                        }
                    CustomerFieldKind.CODE ->
                        fields.patchString(field.json, nullable = false, maxLength = MAX_CODE)?.let { patched ->
                            // A kept value (the segment ANTERIOR) passes here; the service refuses choosing it (BR-CLI-013).
                            if (patched.value in field.allowed || (field.kept != null && patched.value == field.kept)) {
                                Present(patched.value)
                            } else {
                                null.also {
                                    extra +=
                                        FieldError(prefix + field.json, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to field.allowed))
                                }
                            }
                        }
                    CustomerFieldKind.BOOLEAN -> fields.patchBoolean(field.json)?.let { Present(it) }
                    CustomerFieldKind.MONEY -> fields.integer(field.json, 0, MAX_CREDIT_LIMIT)?.let { Present(it) }
                    CustomerFieldKind.DAYS -> fields.integer(field.json, 0, MAX_CREDIT_DAYS)?.let { Present(it) }
                    // JsonBody's date() refuses null as REQUIRED; a merge patch clears the date with null.
                    CustomerFieldKind.DATE ->
                        if (checkNotNull(body).get(field.json).isNull) Present(null) else fields.date(field.json)?.let { Present(it) }
                    CustomerFieldKind.ACCOUNT, CustomerFieldKind.DIMENSION -> fields.patchUuid(field.json)?.let { Present(it.value) }
                }
            if (value is Present) values[field] = value.value
        }
        return values
    }

    /** One answer with JsonBody's errors and [extra], or nothing when there is none. */
    fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
    }

    /** A value read from the body, which may itself be null (a cleared field). */
    private class Present(
        val value: Any?,
    )

    private companion object {
        const val NIT_KIND = "NIT"
        const val CUI_KIND = "CUI"
        const val MAX_CODE = 40
        const val MAX_CREDIT_LIMIT = 99_999_999_999L
        const val MAX_CREDIT_DAYS = 365L
        const val FINAL_CONSUMER_NIT = "CF"
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
