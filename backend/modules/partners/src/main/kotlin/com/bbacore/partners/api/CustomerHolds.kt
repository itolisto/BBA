package com.bbacore.partners.api

import java.util.UUID

/**
 * An upper module that holds what a customer owes the company, which keeps the customer from being stopped (BR-CLI-009; first:
 * `sales`, whose credit sales are the receivables, with increment 7b). `partners` asks every implementation before a customer is
 * made `INACTIVO` or `BLOQUEADO` (UC-CLI-008 E5), with the customer's row locked, and adds their answers; with no implementation
 * the balance is 0. It joins the caller's transaction and reads under the request's tenant.
 */
interface CustomerHolds {
    /** What [customerId] owes the company (cents), 0 when nothing. For the stop's check, whatever the session may read. */
    fun balance(customerId: UUID): Long
}
