package com.bbacore.integrations.api

import java.util.UUID

/** What the simulated FEL certifier does with the next calls (ADR-0018): a test, or a developer, tells it. */
enum class SimulatedMode {
    /** Certifies, cancels and finds as a certifier would. */
    SUCCEED,

    /** Rejects every certification with [SimulatedCertifier.rejectCode]. */
    REJECT,

    /** Refuses every cancellation with [SimulatedCertifier.refuseCode]. */
    REFUSE_CANCEL,

    /** Every call fails before anything is sent. */
    UNREACHABLE,

    /** The DTE is created (or cancelled), but no answer comes back. */
    TIMEOUT_AFTER_SUCCESS,
}

/**
 * The controls of the simulated FEL certifier (ADR-0018), which exists only with `bba.fel.certifier: simulated` under the
 * development or test profile. Published for the tests of the modules above `integrations` (`reporting`'s sales book) and of
 * `integrations` itself; production has no bean of it.
 */
interface SimulatedCertifier {
    var mode: SimulatedMode
    var rejectCode: String
    var refuseCode: String

    /** How many calls of each kind were made since [reset]. */
    val certifyCount: Int
    val cancelCount: Int
    val findCount: Int

    /**
     * The receiver of the DTE of [reference] as it was last sent to be certified: its identification's kind (`NIT`, `CUI` or `CF`)
     * and the identification (T-AR, BR-CLI-002); null when none was sent since the application started.
     */
    fun receiverOf(reference: UUID): Pair<String, String>?

    /** Back to [SimulatedMode.SUCCEED] and its default codes, the counts at zero; the DTEs it holds are kept. */
    fun reset()
}
