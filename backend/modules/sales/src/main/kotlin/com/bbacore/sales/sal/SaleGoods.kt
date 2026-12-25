package com.bbacore.sales.sal

import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.request.JsonBody

// V344 N-103 (BR-SAL-039): what happened to the goods that come back, said by a credit note (UC-SAL-036 E11) and by a sale's void
// (UC-SAL-004 E23, V344:N-103b). One reading of the two fields and one rule of when they are required, for both.

internal const val GOODS_OUTCOME = "goodsOutcome"
internal const val GOODS_REFERENCE = "goodsReference"

private const val MIN_GOODS_REFERENCE = 3
private const val MAX_GOODS_REFERENCE = 80
private const val MAX_OUTCOME = 20

/** What the body says; either may be absent. */
internal data class GoodsStatement(
    val outcome: SaleNoteGoodsOutcome?,
    val reference: String?,
)

/**
 * The two fields of a body: the outcome one of its values, the reference one trimmed line of 3 to 80 characters, blank being absent.
 * The database counts characters, not UTF-16 units, so the minimum is checked in characters too.
 */
internal fun goodsStatement(
    fields: JsonBody,
    extra: MutableList<FieldError>,
): GoodsStatement {
    val text = fields.string(GOODS_OUTCOME, required = false, maxLength = MAX_OUTCOME)
    val outcome = SaleNoteGoodsOutcome.entries.firstOrNull { it.name == text }
    if (text != null && outcome == null) extra += FieldError(GOODS_OUTCOME, FieldErrorCode.NOT_ALLOWED_VALUE)
    val reference =
        fields.string(
            GOODS_REFERENCE,
            required = false,
            maxLength = MAX_GOODS_REFERENCE,
            trim = true,
            singleLine = true,
            minLength = MIN_GOODS_REFERENCE,
        )
    if (reference != null && reference.codePointCount(0, reference.length) < MIN_GOODS_REFERENCE) {
        extra += FieldError(GOODS_REFERENCE, FieldErrorCode.TOO_SHORT, mapOf("min" to MIN_GOODS_REFERENCE))
    }
    return GoodsStatement(outcome, reference)
}

/**
 * The faults of [said] for a document that takes [unitsBack] back or not: with units back an outcome is required, and the warehouse's
 * receipt when it received them unless [referenceOptional] (a cash refund at the till; goods that never left may name one,
 * V344:N-103c). With none, neither field is taken.
 */
internal fun goodsErrors(
    said: GoodsStatement,
    unitsBack: Boolean,
    referenceOptional: Boolean,
): List<FieldError> {
    val errors = mutableListOf<FieldError>()
    if (unitsBack) {
        if (said.outcome == null) errors += FieldError(GOODS_OUTCOME, FieldErrorCode.REQUIRED)
        if (said.outcome == SaleNoteGoodsOutcome.RECIBIDA && said.reference == null && !referenceOptional) {
            errors += FieldError(GOODS_REFERENCE, FieldErrorCode.REQUIRED)
        }
    } else {
        if (said.outcome != null) errors += FieldError(GOODS_OUTCOME, FieldErrorCode.NOT_ALLOWED_VALUE)
        if (said.reference != null) errors += FieldError(GOODS_REFERENCE, FieldErrorCode.NOT_ALLOWED_VALUE)
    }
    return errors
}

/** The fields of an audit event's `after`, only those the request said. */
internal fun goodsAudit(
    outcome: SaleNoteGoodsOutcome?,
    reference: String?,
): Map<String, String> =
    listOfNotNull(
        outcome?.let { GOODS_OUTCOME to it.name },
        reference?.let { GOODS_REFERENCE to it },
    ).toMap()
