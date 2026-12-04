package com.bbacore.platform.api.request

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID

/** A field a merge patch sent: [value] null means the patch clears it. A field the patch did not send is a null [Patched]. */
data class Patched<out T>(
    val value: T?,
)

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
    private val errors: MutableList<FieldError> = mutableListOf(),
    /** The path of this object inside the body, such as `lines[2].`, so an error names where it is. */
    private val prefix: String = "",
) {
    init {
        // At most 20 are named: a body of thousands of unknown fields must not make an answer as big as itself.
        node
            .propertyNames()
            .filterNot { it in accepted }
            .sorted()
            .take(MAX_UNKNOWN_REPORTED)
            .forEach { reject(it, FieldErrorCode.UNKNOWN_FIELD) }
    }

    /** True when the field is in the body, even as `null`. */
    fun has(field: String): Boolean = node.has(field)

    /**
     * A text field. Absent, `null` or empty (after trimming, when [trim]) is `REQUIRED` when [required]; otherwise null. A control
     * character is `INVALID_FORMAT`, except a tab or a line break in a text that may have several lines; a [singleLine] text also
     * refuses those and the C1 controls (U+0080-U+009F), as a database check on such a column does. A text that does not match
     * [pattern] (the whole text) is `INVALID_FORMAT`. A text shorter than [minLength] is `TOO_SHORT` with `min`.
     */
    fun string(
        field: String,
        required: Boolean,
        maxLength: Int,
        trim: Boolean = false,
        singleLine: Boolean = false,
        pattern: Regex? = null,
        minLength: Int = 0,
    ): String? {
        val value = node.get(field)
        if (value == null || value.isNull) return null.also { if (required) reject(field, FieldErrorCode.REQUIRED) }
        if (!value.isString) return null.also { reject(field, FieldErrorCode.INVALID_FORMAT) }
        val text = if (trim) value.stringValue().trim() else value.stringValue()
        return when {
            text.isEmpty() -> null.also { if (required) reject(field, FieldErrorCode.REQUIRED) }
            hasControlCharacter(text) || (singleLine && text.any { Character.isISOControl(it) }) ->
                null.also { reject(field, FieldErrorCode.INVALID_FORMAT) }
            text.length > maxLength -> null.also { reject(field, FieldErrorCode.TOO_LONG, mapOf("max" to maxLength)) }
            text.length < minLength -> null.also { reject(field, FieldErrorCode.TOO_SHORT, mapOf("min" to minLength)) }
            pattern != null && !pattern.matches(text) -> null.also { reject(field, FieldErrorCode.INVALID_FORMAT) }
            else -> text
        }
    }

    /**
     * A required whole number within [min]..[max]. Absent or `null` is `REQUIRED`; a string, a decimal (`2027.5`) or anything
     * else that is not an integer is `INVALID_FORMAT`; outside the range is `OUT_OF_RANGE` with `min` and `max`.
     */
    fun integer(
        field: String,
        min: Long,
        max: Long,
    ): Long? {
        val value = node.get(field)
        return when {
            value == null || value.isNull -> null.also { reject(field, FieldErrorCode.REQUIRED) }
            !value.isIntegralNumber || !value.canConvertToLong() ->
                null.also { reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer")) }
            value.longValue() !in min..max ->
                null.also { reject(field, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to min, "max" to max)) }
            else -> value.longValue()
        }
    }

    /** A required id: absent or `null` is `REQUIRED`, anything that is not a UUID is `INVALID_FORMAT`. */
    fun uuid(field: String): UUID? {
        val value = node.get(field)
        if (value == null || value.isNull) return null.also { reject(field, FieldErrorCode.REQUIRED) }
        val parsed = if (value.isString) parseUuid(value.stringValue()) else null
        if (parsed == null) reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
        return parsed
    }

    /** A required calendar date written `YYYY-MM-DD`: absent or `null` is `REQUIRED`, anything else that does not parse is `INVALID_FORMAT`. */
    fun date(field: String): LocalDate? {
        val value = node.get(field)
        if (value == null || value.isNull) return null.also { reject(field, FieldErrorCode.REQUIRED) }
        val parsed =
            if (value.isString &&
                dateFormat.matches(value.stringValue())
            ) {
                runCatching { LocalDate.parse(value.stringValue()) }.getOrNull()
            } else {
                null
            }
        if (parsed == null) reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "date"))
        return parsed
    }

    /**
     * A required array of objects with between [min] and [max] items: absent or `null` is `REQUIRED`, a value that is not an
     * array, or an item that is not an object, is `INVALID_FORMAT`, more than [max] is `TOO_LONG`. Fewer than [min] items is
     * returned as is for the caller to answer in its own way. Each item comes back as a [JsonBody] that names its errors
     * `field[i].name` and refuses fields outside [accepted]. A list over [max] returns null.
     */
    fun objects(
        field: String,
        max: Int,
        vararg accepted: String,
    ): List<JsonBody>? {
        val value = node.get(field)
        if (value == null || value.isNull) return null.also { reject(field, FieldErrorCode.REQUIRED) }
        if (!value.isArray) return null.also { reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array")) }
        if (value.size() > max) return null.also { reject(field, FieldErrorCode.TOO_LONG, mapOf("max" to max)) }
        return value.mapIndexedNotNull { index, item ->
            if (item.isObject) {
                JsonBody(item, accepted.toSet(), errors, "$prefix$field[$index].")
            } else {
                null.also { reject("$field[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "object")) }
            }
        }
    }

    /**
     * A required object: absent or `null` is `REQUIRED`, anything else that is not an object is `INVALID_FORMAT`. It comes back as a
     * [JsonBody] that names its errors `field.name` and refuses fields outside [accepted].
     */
    fun nested(
        field: String,
        vararg accepted: String,
    ): JsonBody? {
        val value = node.get(field)
        if (value == null || value.isNull) return null.also { reject(field, FieldErrorCode.REQUIRED) }
        if (!value.isObject) return null.also { reject(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "object")) }
        return JsonBody(value, accepted.toSet(), errors, "$prefix$field.")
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

    /**
     * A text of a merge patch: absent is null ("leave it"); sent as `null`, or empty after trimming when [trim], is
     * [Patched] with no value when [nullable] (the column is cleared) and `REQUIRED` otherwise. The text itself is checked as
     * [string] checks it.
     */
    fun patchString(
        field: String,
        nullable: Boolean,
        maxLength: Int,
        trim: Boolean = false,
        singleLine: Boolean = false,
        pattern: Regex? = null,
    ): Patched<String>? {
        val value = node.get(field) ?: return null
        val blank = value.isNull || (value.isString && (if (trim) value.stringValue().trim() else value.stringValue()).isEmpty())
        if (blank) return if (nullable) Patched(null) else null.also { reject(field, FieldErrorCode.REQUIRED) }
        return string(field, required = true, maxLength, trim, singleLine, pattern)?.let { Patched(it) }
    }

    /** An id of a merge patch: absent is null ("leave it"), `null` is [Patched] with no value (cleared), a UUID that value. */
    fun patchUuid(field: String): Patched<UUID>? {
        val value = node.get(field) ?: return null
        if (value.isNull) return Patched(null)
        return optionalUuid(field)?.let { Patched(it) }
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
        errors += FieldError(prefix + field, code, params)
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

        private const val MAX_UNKNOWN_REPORTED = 20

        /**
         * A control character other than tab, line feed and carriage return: PostgreSQL refuses NUL in text, and the others have no
         * place in a business text (security review of 2026-11-18). Used for body fields and for text query parameters.
         */
        fun hasControlCharacter(text: String): Boolean = text.any { it < ' ' && it != '\t' && it != '\n' && it != '\r' || it == '\u007F' }

        private val dateFormat = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        private val uuidFormat = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        /** Strict: `UUID.fromString` alone accepts shortened groups. */
        fun parseUuid(text: String): UUID? = if (uuidFormat.matches(text)) UUID.fromString(text) else null
    }
}
