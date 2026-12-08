package com.bbacore.auth.api

import java.util.UUID

/**
 * Whether another user of the company may still act with a permission now: an active user of the request's tenant whose profile
 * grants the code. For a module that must tell whether a person can still do their part of a record, without a session of theirs
 * (first: `sales`, a cash session whose cashier can no longer close it, BR-POS-008). It joins the caller's transaction and reads
 * under the request's tenant; a user of another tenant, or none, holds nothing.
 */
interface UserGrants {
    fun holds(
        userId: UUID,
        permission: String,
    ): Boolean

    /**
     * Every active user of the bound company whose profile grants [permission], by name then id, with the address their email goes
     * to (since slice 13b: `ledger`'s warnings to close the previous month, BR-PER-010). Read the same way as [holds], and only
     * users who accepted their invitation (UC-AUTH-005's `ACTIVE`: a pending invitee gets no warning).
     */
    fun holders(permission: String): List<GrantHolder>
}

/** A user who holds a permission, and where an email to them goes (the address is the company user's, already normalised). */
data class GrantHolder(
    val userId: UUID,
    val name: String,
    val email: String,
)
