package com.bbacore.ledger.api

import com.bbacore.ledger.jrn.JrnErrorCode
import com.bbacore.platform.api.error.ApiException
import java.util.UUID

/** `params.document` of `JRN_VOID_BY_AUTHOR` for a manual journal entry, which has no [DocumentType]. */
const val MANUAL_JOURNAL_ENTRY = "JOURNAL_ENTRY"

/**
 * BR-APR-007 (the user's decision 2026-11-25, "Refuse for every void"): whoever recorded a document, or posted a manual journal
 * entry, cannot void it, the administrator included. Each module checks it among the local checks of its own void, before anything
 * is written or any outside party is asked, and the document's guard refuses the void again in the database. The code lives in the
 * ledger, the lowest module every void that reverses an entry shares (`treasury` may not depend on `approval`).
 *
 * Throws `JRN_VOID_BY_AUTHOR` (422) with `params.document`, the [DocumentType] name, or [MANUAL_JOURNAL_ENTRY] when [document] is
 * null, when [voider] is [author]; does nothing otherwise.
 */
fun refuseVoidByAuthor(
    document: DocumentType?,
    author: UUID?,
    voider: UUID,
) {
    if (author == voider) throw voidByAuthor(document)
}

/**
 * [refuseVoidByAuthor] for a record that posts no entry of its own and so has no [DocumentType]: `params.document` is [document]
 * (`FIXED_ASSET`, a mistaken opening asset's void, UC-AST-005 A2; the user's decision 2026-12-08).
 */
fun refuseVoidByAuthor(
    document: String,
    author: UUID?,
    voider: UUID,
) {
    if (author == voider) throw ApiException(JrnErrorCode.JRN_VOID_BY_AUTHOR, mapOf("document" to document))
}

/** The refusal of [refuseVoidByAuthor]. */
fun voidByAuthor(document: DocumentType?): ApiException =
    ApiException(JrnErrorCode.JRN_VOID_BY_AUTHOR, mapOf("document" to (document?.name ?: MANUAL_JOURNAL_ENTRY)))
