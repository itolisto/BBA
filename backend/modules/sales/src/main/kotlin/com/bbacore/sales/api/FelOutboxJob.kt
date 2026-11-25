package com.bbacore.sales.api

import java.util.UUID

/**
 * The certification worker of `sales` (ADR-0018), which runs on its own every minute. Published for the module that implements the
 * certifier (`integrations`): a certifier's own notice can ask for one company's rows at once, and its tests run the worker by hand
 * with the schedule off.
 */
interface FelOutboxJob {
    /** Attempts [tenant]'s due rows (at most one batch); answers how many were attempted. */
    fun runFor(tenant: UUID): Int

    /** Purges the rows done 90 days ago, in every company; answers how many. */
    fun purge(): Int
}
