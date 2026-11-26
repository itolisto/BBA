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
}
