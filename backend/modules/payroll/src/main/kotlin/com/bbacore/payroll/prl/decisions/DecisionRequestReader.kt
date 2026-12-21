package com.bbacore.payroll.prl.decisions

import com.bbacore.payroll.prl.DecisionNotes
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * UC-PRL-125, stage 1 (BR-PRL-080, BR-PRL-079): the shape of every item, every error at once as `items[i].<field>`, and then the note of
 * every `DEVOLVER` and `CERRAR`. It reads no row and takes no lock; what depends on the request's row (the salary, stage 3) is the
 * service's.
 */
internal object DecisionRequestReader {
    const val MAX_ITEMS = 100
    const val MAX_SALARY = 100_000_000L
    private const val ITEMS = "items"
    private const val TYPE = "type"
    private const val ID = "id"
    private const val VERSION = "version"
    private const val DECISION = "decision"
    private const val NOTE = "note"
    private const val SALARY = "salary"
    private const val MAX_TEXT = 30

    fun read(body: JsonNode?): List<DecisionItem> {
        val fields = JsonBody.of(body, ITEMS)
        val extra = mutableListOf<FieldError>()
        val objects = fields.objects(ITEMS, MAX_ITEMS, TYPE, ID, VERSION, DECISION, NOTE, SALARY)
        val raw = checkNotNull(body).get(ITEMS)
        if (objects != null && objects.isEmpty()) extra += FieldError(ITEMS, FieldErrorCode.REQUIRED)
        val items = mutableListOf<DecisionItem>()
        val seen = mutableSetOf<Pair<DecisionType, UUID>>()
        // A non-object item is already an error, and the list then no longer matches the array: only an array of objects is read.
        if (objects != null && raw.size() == objects.size) {
            objects.forEachIndexed { index, item ->
                readItem(index, item, raw.get(index), seen, extra)?.let { items += it }
            }
        }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // BR-PRL-079: the controllers of the single use cases check the note, not their services, so the batch checks it here.
        items.firstOrNull { it.choice != DecisionChoice.AUTORIZAR && !DecisionNotes.isValid(checkNotNull(it.note)) }?.let {
            throw ApiException(PrlErrorCode.PRL_DECISION_NOTE_INVALID, DecisionErrors.itemParams(it.index, it.type, it.id))
        }
        return items
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun readItem(
        index: Int,
        item: JsonBody,
        node: JsonNode,
        seen: MutableSet<Pair<DecisionType, UUID>>,
        extra: MutableList<FieldError>,
    ): DecisionItem? {
        val path = "$ITEMS[$index]."
        val typeText = item.string(TYPE, required = true, maxLength = MAX_TEXT, trim = true)
        val type = typeText?.let { text -> DecisionType.entries.firstOrNull { it.name == text } }
        if (typeText != null && type == null) {
            extra += FieldError(path + TYPE, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to DecisionType.entries.map { it.name }))
        }
        val id = item.uuid(ID)
        val version = item.integer(VERSION, 1, Long.MAX_VALUE)
        val choiceText = item.string(DECISION, required = true, maxLength = MAX_TEXT, trim = true)
        val choice = choiceText?.let { text -> DecisionChoice.entries.firstOrNull { it.name == text } }
        if (choiceText != null && choice == null) {
            extra +=
                FieldError(path + DECISION, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to DecisionChoice.entries.map { it.name }))
        }
        if (type == DecisionType.STAFF_DOCUMENT && choice == DecisionChoice.CERRAR) {
            extra +=
                FieldError(
                    path + DECISION,
                    FieldErrorCode.NOT_ALLOWED_VALUE,
                    mapOf("allowed" to listOf(DecisionChoice.AUTORIZAR.name, DecisionChoice.DEVOLVER.name)),
                )
        }
        val noteRequired = choice == DecisionChoice.DEVOLVER || choice == DecisionChoice.CERRAR
        val note = item.string(NOTE, required = noteRequired, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        if (note != null && type == DecisionType.STAFF_DOCUMENT && choice == DecisionChoice.AUTORIZAR) {
            extra += FieldError(path + NOTE, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        val salaryGiven = node.get(SALARY)?.isNull == false
        val takesSalary = choice == DecisionChoice.AUTORIZAR && type == DecisionType.PAY_CHANGE
        var salary: Long? = null
        if (salaryGiven) {
            if (takesSalary) {
                salary = item.integer(SALARY, 1, MAX_SALARY)
            } else if (type != null && choice != null) {
                extra += FieldError(path + SALARY, FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        }
        if (type != null && id != null && !seen.add(type to id)) extra += FieldError(path + ID, FieldErrorCode.NOT_UNIQUE)
        return if (type != null && id != null && version != null && choice != null) {
            DecisionItem(index, type, id, version, choice, note, salary)
        } else {
            null
        }
    }
}

/** The `params` every refusal of an item carries: its place in the request, its type and its id. */
internal object DecisionErrors {
    fun itemParams(
        index: Int,
        type: DecisionType,
        id: UUID,
    ): Map<String, Any?> = mapOf("item" to index, "type" to type.name, "id" to id.toString())
}
