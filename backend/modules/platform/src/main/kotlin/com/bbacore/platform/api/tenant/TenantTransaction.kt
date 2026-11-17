package com.bbacore.platform.api.tenant

import java.util.UUID

/**
 * Runs work in a new transaction bound to one tenant, for code that has no session to take the tenant from:
 * sign-in, session renewal, sign-out, and jobs.
 *
 * A request with a session does not need this: its tenant is already set, and a plain `@Transactional` method
 * is bound to it.
 */
interface TenantTransaction {
    /**
     * Always a new transaction (never joins the caller's), so two tenants can be worked on one after the
     * other in the same request, each in its own transaction.
     */
    fun <T> execute(
        tenantId: UUID,
        block: () -> T,
    ): T
}
