package com.bbacore.ledger.api

import java.time.LocalDate
import java.util.UUID

/**
 * An upper module that may refuse the void of an entry (ADR-0016, amendment 2; first: `treasury`, whose closed bank reconciliations
 * hold the entries they matched, BR-TRE-013). The ledger asks every implementation inside every void path, with the ids of the
 * entries about to be voided and after it has locked them: `Postings.voidFor`, `Postings.checkVoid` and the manual void (UC-JRN-004).
 * It joins the caller's transaction and reads under the request's tenant, without taking a lock of its own.
 */
interface EntryVoidHolds {
    /**
     * Refuses the void of [entryIds] by throwing an `ApiException` with the implementation's own code (`TRE_ENTRY_RECONCILED`), or
     * returns when nothing holds them. The void then changes nothing and keeps no number (the transaction rolls back).
     * [reversalDate] is the date of the reversal when it is not the entry's own: a manual void's chosen date (ADR-0021), or since
     * slice 13b a document's void across a closed month, dated today (BR-JRN-019). A closed month before that date keeps the entry
     * as it matched it (BR-TRE-013 as revised, user decisions 2026-12-07 and 2026-12-08, conflicts #13 and #14); null when the
     * reversal takes its entry's own date.
     */
    fun check(
        entryIds: Collection<UUID>,
        reversalDate: LocalDate? = null,
    )
}
