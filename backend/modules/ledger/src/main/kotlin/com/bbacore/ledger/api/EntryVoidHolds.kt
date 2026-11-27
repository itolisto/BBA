package com.bbacore.ledger.api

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
     */
    fun check(entryIds: Collection<UUID>)
}
