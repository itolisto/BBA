package com.bbacore.ledger.api

import java.util.UUID

/**
 * The kinds of partner a manual entry names (BR-JRN-017) and an account may require (BR-COA-008); `EMPLOYEE`, the employee record
 * of `partners`, since slice 14b stage 4.
 */
enum class PartnerKind { CUSTOMER, SUPPLIER, EMPLOYEE }

/** A partner by kind and id, as the journal stores it (`journal_entry.partner_kind`, `partner_id`). */
data class PartnerRef(
    val kind: PartnerKind,
    val id: UUID,
)

/** What the journal shows of a partner: its code and name (a customer's or a supplier's legal name, an employee's name). */
data class PartnerName(
    val code: String,
    val name: String,
)

/**
 * The company's partners as the journal sees them (slice 12e, UC-JRN-001..003). Implemented by `partners`, which sits above
 * `ledger`, as `AccountHolds` is by `treasury`. It joins the caller's transaction and reads under the request's tenant.
 */
interface PartnerDirectory {
    /**
     * Whether [partner] is a customer, supplier or employee of the company, whatever its status (user 2026-12-07, decision 2), its row locked
     * `FOR SHARE` until the end of the caller's transaction, so the check holds until the entry naming it commits. False when it is
     * not one of the tenant's.
     */
    fun share(partner: PartnerRef): Boolean

    /**
     * The code and name of each of [partners] that [permissions] may read (`customer.read` for a customer, `supplier.read` for a
     * supplier, `employee.read` for an employee; the implementation decides, as `SupplierHolds` does). A partner the caller may not read, or that is not the
     * tenant's, is missing from the answer.
     */
    fun names(
        partners: Collection<PartnerRef>,
        permissions: Set<String>,
    ): Map<PartnerRef, PartnerName>

    /**
     * The customers, suppliers and employees whose code or name contains [text], ignoring case and the Spanish accents, for the
     * kinds [permissions] may read (as [names] decides): the register's search by partner (BR-JRN-024). At most [limit] per kind, by
     * code. A kind the caller may not read is not searched, so a partner's name cannot be probed through the search.
     */
    fun matching(
        text: String,
        permissions: Set<String>,
        limit: Int,
    ): Set<PartnerRef>
}
