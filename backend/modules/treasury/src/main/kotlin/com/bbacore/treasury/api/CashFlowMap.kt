package com.bbacore.treasury.api

import java.util.UUID

/** The three activities of the cash-flow statement (BR-TRE-017); the order here is the statement's. */
enum class CashFlowActivity { OPERACION, INVERSION, FINANCIAMIENTO }

/** A rubro of cash flow (UC-TRE-026): where a cash movement is classified, under one activity. */
data class CashFlowRubroRef(
    val id: UUID,
    val code: String,
    val name: String,
    val activity: CashFlowActivity,
    val active: Boolean,
)

/**
 * The chain account, rubro, activity (slice 18e, BR-TRE-017), read by the cash-flow statement (UC-FIN-011) and, later, by Treasury's
 * planning (slice 14g), so the two cannot classify the same cash two ways. In the caller's transaction, for the tenant bound to it.
 */
interface CashFlowMap {
    /** Every rubro of the company, active or not, by activity (operating, investing, financing), then code. */
    fun rubros(): List<CashFlowRubroRef>

    /**
     * The rubro each account classifies under: its own, or its nearest mapped ancestor's. An account with none is absent, and so is
     * every account of the cash (group 111), which takes none whatever an ancestor holds.
     */
    fun effectiveRubros(): Map<UUID, UUID>
}
