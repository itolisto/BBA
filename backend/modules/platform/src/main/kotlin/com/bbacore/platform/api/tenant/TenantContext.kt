package com.bbacore.platform.api.tenant

import java.util.UUID

/**
 * The tenant the current thread works for (ADR-0004).
 *
 * Every transaction that begins while a tenant is set here is bound to it in the database
 * (`set_config('app.tenant_id', ..., true)`, the `SET LOCAL` form), so RLS shows that tenant's rows and no
 * others. A transaction that begins with no tenant set sees no tenant rows at all.
 *
 * Only `platform` sets the value: the session filter for a signed-in request, and [TenantTransaction] for
 * the few flows that run before a session exists. A feature module reads it and never sets it.
 */
object TenantContext {
    private val holder = ThreadLocal<UUID?>()

    fun currentOrNull(): UUID? = holder.get()

    fun require(): UUID = holder.get() ?: error("no tenant is bound to this thread")

    /** Runs [block] with no tenant on the thread and puts the previous value back afterwards. */
    internal fun <T> runWithout(block: () -> T): T {
        val previous = holder.get()
        holder.remove()
        try {
            return block()
        } finally {
            if (previous != null) holder.set(previous)
        }
    }

    /** Runs [block] with [tenantId] as the thread's tenant and puts the previous value back afterwards. */
    internal fun <T> runAs(
        tenantId: UUID,
        block: () -> T,
    ): T {
        val previous = holder.get()
        holder.set(tenantId)
        try {
            return block()
        } finally {
            if (previous == null) holder.remove() else holder.set(previous)
        }
    }
}
