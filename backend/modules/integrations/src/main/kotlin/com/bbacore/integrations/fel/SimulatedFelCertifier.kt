package com.bbacore.integrations.fel

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.sales.api.FelAuthorization
import com.bbacore.sales.api.FelCancellation
import com.bbacore.sales.api.FelCertification
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelDocument
import com.bbacore.sales.api.FelLookup
import com.bbacore.sales.api.FelTimeoutException
import com.bbacore.sales.api.FelUnreachableException
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.stereotype.Component
import java.time.Clock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The simulated FEL certifier (ADR-0018, BR-INT-006): `sales.api.FelCertifier` with no outside service, active only with the setting
 * `bba.fel.certifier: simulated`, and only in the development and test profiles: the application does not start when it is set
 * under `prod` (or under no profile of those two). It keeps its DTEs in memory by the issuer's reference (the sale's id), so
 * `find` answers what it holds, one DTE per reference whatever the retries. Tests set [mode] and read the call counts.
 */
@Component
@ConditionalOnProperty(prefix = "bba.fel", name = ["certifier"], havingValue = "simulated")
internal class SimulatedFelCertifier(
    environment: Environment,
    private val clock: Clock,
) : FelCertifier,
    SimulatedCertifier {
    init {
        // Production fails closed: never a simulated certifier there, whatever the setting says.
        check(!environment.acceptsProfiles(Profiles.of("prod")) && environment.acceptsProfiles(Profiles.of("dev | test"))) {
            "bba.fel.certifier=simulated runs only under the dev or test profile, never under prod (BR-INT-006)"
        }
    }

    private class Held(
        val authorization: FelAuthorization,
        @Volatile var cancelledAt: java.time.Instant? = null,
    )

    private val held = ConcurrentHashMap<UUID, Held>()
    private val sequence = AtomicLong(1_000_000_000)

    @Volatile
    override var mode: SimulatedMode = SimulatedMode.SUCCEED

    @Volatile
    override var rejectCode: String = "2.1.4"

    @Volatile
    override var refuseCode: String = "5.3"

    val certifyCalls = AtomicInteger()
    val cancelCalls = AtomicInteger()
    val findCalls = AtomicInteger()

    override val certifyCount: Int get() = certifyCalls.get()
    override val cancelCount: Int get() = cancelCalls.get()
    override val findCount: Int get() = findCalls.get()

    /** The certifier back to its defaults, its DTEs kept (they belong to sales already committed). */
    override fun reset() {
        mode = SimulatedMode.SUCCEED
        rejectCode = "2.1.4"
        refuseCode = "5.3"
        certifyCalls.set(0)
        cancelCalls.set(0)
        findCalls.set(0)
    }

    override fun certify(document: FelDocument): FelCertification {
        certifyCalls.incrementAndGet()
        return when (mode) {
            SimulatedMode.UNREACHABLE -> throw FelUnreachableException("simulated: connection refused")
            SimulatedMode.REJECT -> FelCertification.Rejected(rejectCode)
            SimulatedMode.TIMEOUT_AFTER_SUCCESS -> {
                issue(document.reference)
                throw FelTimeoutException("simulated: no answer after the DTE was created")
            }
            else -> FelCertification.Certified(issue(document.reference).authorization)
        }
    }

    override fun cancel(
        reference: UUID,
        reason: String,
    ): FelCancellation {
        cancelCalls.incrementAndGet()
        return when (mode) {
            SimulatedMode.UNREACHABLE -> throw FelUnreachableException("simulated: connection refused")
            SimulatedMode.REFUSE_CANCEL -> FelCancellation.Refused(refuseCode)
            else -> {
                val dte = held[reference] ?: return FelCancellation.Refused("NO_DTE")
                val at = dte.cancelledAt ?: clock.instant().also { dte.cancelledAt = it }
                if (mode == SimulatedMode.TIMEOUT_AFTER_SUCCESS) throw FelTimeoutException("simulated: no answer after the cancellation")
                FelCancellation.Cancelled(at)
            }
        }
    }

    override fun find(reference: UUID): FelLookup {
        findCalls.incrementAndGet()
        if (mode == SimulatedMode.UNREACHABLE) throw FelUnreachableException("simulated: connection refused")
        val dte = held[reference] ?: return FelLookup.None
        return dte.cancelledAt?.let { FelLookup.Cancelled(dte.authorization, it) } ?: FelLookup.Valid(dte.authorization)
    }

    /** One DTE per reference: a second certification of the same sale answers the first's authorisation. */
    private fun issue(reference: UUID): Held =
        held.computeIfAbsent(reference) {
            FelAuthorization(
                uuid = UUID.randomUUID(),
                series = "SIM" + reference.toString().take(4).uppercase(),
                number = sequence.incrementAndGet().toString(),
                certifiedAt = clock.instant(),
            ).let { Held(it) }
        }
}
