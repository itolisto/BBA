package com.bbacore.association.api

import java.time.LocalDate
import java.util.UUID

/**
 * What "Por atender" shows of one association line: those the person may act on ([count]) of all that wait ([waiting], null where
 * no bar on a person applies).
 */
data class AssociationPendingCount(
    val count: Long,
    val waiting: Long?,
) {
    /**
     * UC-REP-004's `oldest`: the business date the oldest counted item has waited since, null when nothing is counted. No part of the
     * count's identity, so two counts compare by what they count.
     */
    var oldest: LocalDate? = null
        private set

    fun since(oldest: LocalDate?): AssociationPendingCount = also { it.oldest = oldest }
}

/**
 * UC-REP-004's association lines (T-ASOC S5, BR-REP-008, BR-REP-009), read through this `api` by `reporting`. Declared by `association`,
 * implemented there; every read is in the caller's read-only snapshot, scoped by the tenant in the context, with no lock and no
 * permission check: the caller shows a line only to a holder of its codes (BR-REP-008), and passes [permissions] only for the routes
 * and seats that the codes decide (the Gerencia's limit, BR-ASO-016, and the release's seats, BR-ASO-020). Each count applies the
 * bars the action itself applies to a person.
 */
interface AssociationPendingWork {
    /** The credits `EN_APROBACION`: the open `ASOC_CREDIT` rounds the person may decide, by the route of the limit now in force. */
    fun creditsToDecide(
        userId: UUID,
        permissions: Set<String>,
    ): AssociationPendingCount

    /** The releases `EN_LIBERACION`: the open `ASOC_RELEASE` rounds the person may sign, by a seat they hold and have not signed. */
    fun releasesToSign(
        userId: UUID,
        permissions: Set<String>,
    ): AssociationPendingCount

    /** The loans `AUTORIZADO`: the disbursement orders the person may record (not a signer of the loan's release, BR-ASO-020). */
    fun disbursementsToRecord(userId: UUID): AssociationPendingCount

    /** The lots `ENVIADO` with no cancellation waiting whose last return is clean: no bar on a person, so `waiting` is null. */
    fun lotsToApply(): AssociationPendingCount

    /** The exceptions `PENDIENTE` of loans `VIGENTE`: those the person did not request, of a loan whose route their codes take. */
    fun exceptionsToDecide(
        userId: UUID,
        permissions: Set<String>,
    ): AssociationPendingCount
}
