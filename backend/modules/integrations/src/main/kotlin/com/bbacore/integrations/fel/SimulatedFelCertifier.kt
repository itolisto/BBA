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
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The simulated FEL certifier (ADR-0018, BR-INT-006): `sales.api.FelCertifier` with no outside service, active only with the setting
 * `bba.fel.certifier: simulated`, and only in the development and test profiles: the application does not start when it is set
 * under `prod` (or under no profile of those two). It keeps its DTEs in memory by the issuer's reference (the sale's id), so
 * `find` answers what it holds, one DTE per reference whatever the retries. Tests set [mode] and read the call counts.
 *
 * With `bba.fel.simulated.store` set (the development profile only; tests leave it unset and start empty), it also appends each
 * certification and cancellation to that file and reads it back at start, so a restart keeps the DTEs as a real certifier would
 * (user decision 2026-11-25). Append-only, one line per event, because the e2e stack runs the same profile and may write the
 * same file: two processes appending never lose each other's lines, where rewriting the whole file would.
 */
@Component
@ConditionalOnProperty(prefix = "bba.fel", name = ["certifier"], havingValue = "simulated")
internal class SimulatedFelCertifier(
    environment: Environment,
    private val clock: Clock,
    @Value("\${bba.fel.simulated.store:}") store: String,
) : FelCertifier,
    SimulatedCertifier {
    /** BR-INT-013: the simulated certifier needs no issuer and no establishment on the DTE. */
    override val real: Boolean get() = false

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
    private val receivers = ConcurrentHashMap<UUID, Pair<String, String>>()
    private val sequence = AtomicLong(1_000_000_000)
    private val log = LoggerFactory.getLogger(SimulatedFelCertifier::class.java)
    private val file: Path? = store.takeIf { it.isNotBlank() }?.let { Path.of(it).toAbsolutePath() }

    init {
        file?.let(::load)
    }

    /** Replays the store: `C ref uuid series number certifiedAt` for a DTE, `X ref cancelledAt` for its cancellation. */
    private fun load(path: Path) {
        if (!Files.exists(path)) return
        Files.readAllLines(path).forEach { line ->
            val f = line.split('\t')
            try {
                when (f.firstOrNull()) {
                    "C" -> {
                        val reference = UUID.fromString(f[1])
                        held.putIfAbsent(
                            reference,
                            Held(FelAuthorization(UUID.fromString(f[2]), f[3], f[4], Instant.parse(f[5]))),
                        )
                        f[4].toLongOrNull()?.let { n -> sequence.accumulateAndGet(n) { a, b -> maxOf(a, b) } }
                    }
                    "X" -> held[UUID.fromString(f[1])]?.let { if (it.cancelledAt == null) it.cancelledAt = Instant.parse(f[2]) }
                }
            } catch (failure: RuntimeException) {
                log.warn("simulated FEL store: line skipped ({})", failure.javaClass.simpleName)
            }
        }
        log.info("simulated FEL store: {} DTEs read from {}", held.size, path)
    }

    private fun append(vararg fields: String) {
        val path = file ?: return
        synchronized(this) {
            Files.createDirectories(path.parent)
            Files.writeString(
                path,
                fields.joinToString("\t") + "\n",
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND,
            )
        }
    }

    @Volatile
    override var mode: SimulatedMode = SimulatedMode.SUCCEED

    @Volatile
    override var rejectCode: String = "2.1.4"

    @Volatile
    override var refuseCode: String = "5.3"

    /**
     * Tests only: run at the start of each call with its name (`certify`, `cancel`, `find`), to change the outbox between the steps of
     * one attempt (a claim taken by another holder, a clock past the claim). Cleared by [reset].
     */
    @Volatile
    var onCall: ((String) -> Unit)? = null

    val certifyCalls = AtomicInteger()
    val cancelCalls = AtomicInteger()
    val findCalls = AtomicInteger()

    override val certifyCount: Int get() = certifyCalls.get()
    override val cancelCount: Int get() = cancelCalls.get()
    override val findCount: Int get() = findCalls.get()

    override fun receiverOf(reference: UUID): Pair<String, String>? = receivers[reference]

    /** The certifier back to its defaults, its DTEs kept (they belong to sales already committed). */
    override fun reset() {
        mode = SimulatedMode.SUCCEED
        rejectCode = "2.1.4"
        refuseCode = "5.3"
        certifyCalls.set(0)
        cancelCalls.set(0)
        findCalls.set(0)
        onCall = null
    }

    override fun certify(document: FelDocument): FelCertification {
        certifyCalls.incrementAndGet()
        receivers[document.reference] = document.receiverIdKind to document.receiverNit
        onCall?.invoke("certify")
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
        onCall?.invoke("cancel")
        return when (mode) {
            SimulatedMode.UNREACHABLE -> throw FelUnreachableException("simulated: connection refused")
            SimulatedMode.REFUSE_CANCEL -> FelCancellation.Refused(refuseCode)
            else -> {
                val dte = held[reference] ?: return FelCancellation.Refused("NO_DTE")
                val at =
                    dte.cancelledAt ?: clock.instant().also {
                        dte.cancelledAt = it
                        append("X", reference.toString(), it.toString())
                    }
                if (mode == SimulatedMode.TIMEOUT_AFTER_SUCCESS) throw FelTimeoutException("simulated: no answer after the cancellation")
                FelCancellation.Cancelled(at)
            }
        }
    }

    override fun find(reference: UUID): FelLookup {
        findCalls.incrementAndGet()
        onCall?.invoke("find")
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
            ).also { a ->
                append("C", reference.toString(), a.uuid.toString(), a.series, a.number, a.certifiedAt.toString())
            }.let { Held(it) }
        }
}
