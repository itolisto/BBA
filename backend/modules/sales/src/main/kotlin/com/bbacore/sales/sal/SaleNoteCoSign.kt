package com.bbacore.sales.sal

import com.bbacore.auth.api.CoSignPurpose
import com.bbacore.auth.api.CoSignTerms
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Component
import java.util.UUID

/** What a `CREDIT_NOTE` proof binds (BR-AUTH-011, BR-SAL-042); ids as their text, as the database's `co_signature_use` reads them. */
internal object SaleNoteCoSignBounds {
    const val CREDIT_NOTE = "CREDIT_NOTE"
    const val SALE_ID = "saleId"
    const val REFUND_FORM = "refundForm"
    const val TOTAL = "total"

    fun bound(
        saleId: UUID,
        refundForm: SaleNoteRefund,
        total: Long,
    ): Map<String, Any?> = mapOf(SALE_ID to saleId.toString(), REFUND_FORM to refundForm.name, TOTAL to total)
}

/**
 * `CREDIT_NOTE` (BR-SAL-042, UC-AUTH-015, slice 15d stage 4): a credit note of [SaleNoteCoSignBounds.TOTAL] cents on a sale, refunded in
 * the given form, that a supervisor authorises at the till on the cashier's screen. The requester holds `sale_note.create`, the co-signer
 * `sale_note.authorize` and is never the requester (the engine of `auth` refuses it). The note's request builds the same values again
 * from what the server derives, so a proof is good for that credit and no other; the database's guard compares them with the note.
 */
@Component
internal class SaleNoteCoSign(
    private val reads: SaleReads,
) : CoSignPurpose {
    override val code = SaleNoteCoSignBounds.CREDIT_NOTE
    override val requesterPermission = SalPermissions.SALE_NOTE_CREATE
    override val subjectFields = setOf(SaleNoteCoSignBounds.SALE_ID, SaleNoteCoSignBounds.REFUND_FORM, SaleNoteCoSignBounds.TOTAL)

    override fun terms(
        subject: JsonBody,
        session: CurrentSession,
    ): CoSignTerms {
        val saleId = subject.uuid(SaleNoteCoSignBounds.SALE_ID)
        val form = subject.string(SaleNoteCoSignBounds.REFUND_FORM, required = true, maxLength = MAX_ENUM)
        val total = subject.integer(SaleNoteCoSignBounds.TOTAL, 1, SaleService.MAX_TOTAL)
        subject.validate()
        val errors = mutableListOf<FieldError>()
        val refund = SaleNoteRefund.entries.firstOrNull { it.name == form && it != SaleNoteRefund.NINGUNO }
        if (refund == null) errors += FieldError("subject.${SaleNoteCoSignBounds.REFUND_FORM}", FieldErrorCode.NOT_ALLOWED_VALUE)
        val sale = reads.find(checkNotNull(saleId), lock = false)
        if (sale == null) {
            errors += FieldError("subject.${SaleNoteCoSignBounds.SALE_ID}", FieldErrorCode.REFERENCE_NOT_FOUND)
        } else if (checkNotNull(total) > sale.total) {
            errors += FieldError("subject.${SaleNoteCoSignBounds.TOTAL}", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to sale.total))
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return CoSignTerms(
            SalPermissions.SALE_NOTE_AUTHORIZE,
            SaleNoteCoSignBounds.bound(saleId, checkNotNull(refund), checkNotNull(total)),
        )
    }

    private companion object {
        const val MAX_ENUM = 20
    }
}
