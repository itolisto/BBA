package com.bbacore.platform.api.request

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * Reads a JSON request body field by field and collects every problem, so one answer lists them all
 * (API_CONVENTIONS.md, sections 4 and 11).
 *
 * A controller takes the body as a `JsonNode` and reads it with this class instead of binding it to a class,
 * because the contract needs three things binding does not give: a field the endpoint does not accept is
 * refused (`UNKNOWN_FIELD`), a merge patch tells "absent" from "null", and no framework message reaches the
 * client.
 */
class JsonBody private constructor(
    private val node: JsonNode,
    accepted: Set<String>,
) {
    private val errors = mutableListOf<FieldError>()

    init {
        node
            .propertyNames()
            .filterNot { it in accepted }
            .sorted()
            .forEach { reject(it, FieldErrorCode.UNKNOWN_FIELD) }
    }

    /** True when the field is in the body, even as `null`. */
    fun has(field: String): Boolean = node.has(field)

    /** A text field. Absent, `null` or empty is `REQUIRED` when [required]; otherwise null. */
    fun string(
        field: String,
        required: Boolean,
        maxLength: Int,
    ): String? {
        val value = node.get(field)
        return when {
            value == null || value.isNull -> null.also { if (required) reject(field, FieldErrorCode.REQUIRED) }
            !value.isString -> null.also { reject(field, FieldErrorCode.INVALID_FORMAT) }
            value.stringValue().isEmpty() -> null.also { if (required) reject(field, FieldErrorCode.REQUIRED) }
            value.stringValue().length > maxLength ->
                null.also { reject(field, FieldErrorCode.TOO_LONG, mapOf("max" to maxLength)) }
            else -> value.stringValue()
        }
    }

    /** An optional id. Absent or `null` is null; anything that is not a UUID is `INVALID_FORMAT`. */
    fun optionalUuid(field: String): UUID? {
        val value = node.get(field)
        if (value == null || value.isNull) return null
        val parsed = if (value.isString) parseUuid(value.stringValue()) else null
        if (parsed == null) reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
        return parsed
    }

    /**
     * A boolean of a merge patch: absent means "leave it" (null). Sent as `null` is `REQUIRED`, because the
     * column cannot be empty; any other type is `INVALID_FORMAT`.
     */
    fun patchBoolean(field: String): Boolean? {
        val value = node.get(field) ?: return null
        return when {
            value.isNull -> null.also { reject(field, FieldErrorCode.REQUIRED) }
            !value.isBoolean -> null.also { reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
            else -> value.booleanValue()
        }
    }

    /** Answers `400 VALIDATION_FAILED` with every collected field error, or does nothing when there is none. */
    fun validate() {
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors.toList())
    }

    private fun reject(
        field: String,
        code: FieldErrorCode,
        params: Map<String, Any?> = emptyMap(),
    ) {
        errors += FieldError(field, code, params)
    }

    companion object {
        /**
         * [body] must be a JSON object; anything else is `400 MALFORMED_REQUEST`. [accepted] are the only
         * fields the endpoint takes.
         */
        fun of(
            body: JsonNode?,
            vararg accepted: String,
        ): JsonBody {
            if (body == null || !body.isObject) throw ApiException(GenericErrorCode.MALFORMED_REQUEST)
            return JsonBody(body, accepted.toSet())
        }

        private val uuidFormat = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        /** Strict: `UUID.fromString` alone accepts shortened groups. */
        fun parseUuid(text: String): UUID? = if (uuidFormat.matches(text)) UUID.fromString(text) else null
    }
}
