package com.bbacore.auth.api

import java.util.UUID

/**
 * The tenants a job walks. A tenant table cannot be listed under forced RLS, so this comes from the platform-level membership list:
 * every tenant with at least one user (db/CLAUDE.md, the housekeeping exception). Ids only. A job then binds each tenant in turn with
 * `TenantTransaction`; requests never need this, they have their own tenant.
 */
interface TenantDirectory {
    fun tenantsWithUsers(): List<UUID>
}
