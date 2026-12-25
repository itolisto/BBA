package com.bbacore.partners.api

import java.util.UUID

/**
 * An upper module that holds what a customer owes the company, which keeps the customer from being stopped (BR-CLI-009; first:
 * `sales`, whose credit sales are the receivables, from the stored counter C-005 with increment 7b-1). `partners` asks every
 * implementation before a customer is made `INACTIVO` or `BLOQUEADO` (UC-CLI-008 E5), with the customer's row locked, and to show
 * the balances on the customer list and page (UC-CLI-001 A3, UC-CLI-002 A3). It joins the caller's transaction and reads under the
 * request's tenant.
 *
 * Who may see a balance is the implementation's to decide: it owns the documents the balance sums, and the permission that reads
 * them. `partners` passes the session's permissions and never names the implementation's codes.
 */
interface CustomerHolds {
    /** What [customerId] owes the company (cents), 0 when nothing. For the stop's check, whatever the session may read. */
    fun balance(customerId: UUID): Long

    /**
     * What each of [customerIds] owes the company (cents; a customer that owes nothing is 0), in one read, or null when
     * [permissions] (the session's) do not show these balances.
     */
    fun balances(
        customerIds: Collection<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>?

    /**
     * What each of [customerIds] owes the company (cents; 0 when nothing), whatever the session may read: the clean-up's check
     * (UC-CLI-014, BR-CLI-015), asked with the customers' rows locked. The default asks [balance] for each; an implementation
     * answers in one read.
     */
    fun owed(customerIds: Collection<UUID>): Map<UUID, Long> = customerIds.associateWith { balance(it) }

    /**
     * What the company owes back to [customerId] (cents; 0 when nothing), for the customer's page (UC-CLI-002, BR-SAL-050), or null when
     * [permissions] do not show it or the holder owes nothing back by nature (the default).
     */
    fun refundsOwed(
        customerId: UUID,
        permissions: Set<String>,
    ): Long? = null

    /** What all the company's customers owe it (cents), or null when [permissions] do not show it. */
    fun total(permissions: Set<String>): Long?
}
