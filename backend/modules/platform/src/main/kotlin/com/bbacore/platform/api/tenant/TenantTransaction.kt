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

    /**
     * One transaction that works for several tenants in turn, for a change of one person that must reach each of their
     * companies at once or not at all (UC-AUTH-012 and UC-AUTH-013: a new password and the end of every session). It begins
     * with no tenant bound, so it sees only platform-level tables; each [TenantSteps.within] binds one tenant for its step
     * (`set_config(..., true)` again, the `SET LOCAL` form) and unbinds it afterwards. Always a new transaction.
     *
     * A step writes through `JdbcClient` only: JPA flushes late, possibly under the next tenant's binding, so each step
     * flushes before it unbinds, and nothing should rely on that. A failing step fails the whole transaction: the block must
     * not catch it and go on.
     */
    fun <T> executeAcross(block: (TenantSteps) -> T): T
}

/** The steps of [TenantTransaction.executeAcross]. */
interface TenantSteps {
    fun <R> within(
        tenantId: UUID,
        step: () -> R,
    ): R
}
