package com.bbacore.integrations.fel

import com.bbacore.sales.api.FelCancellation
import com.bbacore.sales.api.FelCertification
import com.bbacore.sales.api.FelDocument
import com.bbacore.sales.api.FelLookup
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.mock.env.MockEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** The simulated certifier's store (user decision 2026-11-25): a restart keeps its DTEs and their cancellations. */
internal class SimulatedFelCertifierStoreTest {
    private val env = MockEnvironment().apply { setActiveProfiles("test") }

    private fun certifier(store: String) = SimulatedFelCertifier(env, Clock.systemUTC(), store)

    private fun document(reference: UUID) =
        FelDocument(
            reference,
            "VTA-2026-000001",
            LocalDate.of(2026, 11, 25),
            "CF",
            "CF",
            "CONSUMIDOR FINAL",
            false,
            "GTQ",
            emptyList(),
            1120,
            120,
        )

    @Test
    fun `a restart keeps each DTE and its cancellation, and numbers go on after the last`(
        @TempDir dir: Path,
    ) {
        val store = dir.resolve("sim/dtes.log").toString()
        val kept = UUID.randomUUID()
        val cancelled = UUID.randomUUID()
        val first = certifier(store)
        val a = (first.certify(document(kept)) as FelCertification.Certified).authorization
        val b = (first.certify(document(cancelled)) as FelCertification.Certified).authorization
        assertThat(first.cancel(cancelled, "error")).isInstanceOf(FelCancellation.Cancelled::class.java)

        val second = certifier(store)
        assertThat(second.find(kept)).isEqualTo(FelLookup.Valid(a))
        assertThat(second.find(cancelled)).isInstanceOf(FelLookup.Cancelled::class.java)
        assertThat((second.find(cancelled) as FelLookup.Cancelled).authorization).isEqualTo(b)
        assertThat(second.cancel(kept, "error")).isInstanceOf(FelCancellation.Cancelled::class.java)
        val c = (second.certify(document(UUID.randomUUID())) as FelCertification.Certified).authorization
        assertThat(c.number.toLong()).isGreaterThan(b.number.toLong())
        // A second certification of a reference read back answers the stored authorisation, writing nothing.
        val lines = Files.readAllLines(Path.of(store)).size
        assertThat((second.certify(document(kept)) as FelCertification.Certified).authorization).isEqualTo(a)
        assertThat(Files.readAllLines(Path.of(store))).hasSize(lines)
    }

    @Test
    fun `without a store nothing is written and a new certifier starts empty`(
        @TempDir dir: Path,
    ) {
        val reference = UUID.randomUUID()
        certifier("").certify(document(reference))
        assertThat(certifier("").find(reference)).isEqualTo(FelLookup.None)
        assertThat(Files.list(dir).count()).isZero()
    }
}
