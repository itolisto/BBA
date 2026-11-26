package com.bbacore.testsupport

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The application's clock in tests. It runs with real time until a test moves it forward, which is how the
 * lock and session limits are tested without waiting. [AbstractApiTest] puts it back after every test.
 */
class MutableClock : Clock() {
    @Volatile
    private var offset: Duration = Duration.ZERO

    fun advance(duration: Duration) {
        offset = offset.plus(duration)
    }

    /** Moves the clock to [instant], whatever the real time is. */
    fun setTo(instant: Instant) {
        offset = Duration.between(Instant.now(), instant)
    }

    fun reset() {
        offset = Duration.ZERO
    }

    override fun instant(): Instant = Instant.now().plus(offset)

    override fun getZone(): ZoneId = ZoneOffset.UTC

    /**
     * The same moving instant seen in [zone], as `Clock.withZone` promises: `LocalDate.now(clock.withZone(GUATEMALA))` must give
     * Guatemala's date, not UTC's (until 2026-11-25 this answered itself, so the stock transfers of a test dated their movements by
     * UTC and TC-SAL-004-09 failed between 18:00 and midnight in Guatemala).
     */
    override fun withZone(zone: ZoneId): Clock = Zoned(this, zone)

    private class Zoned(
        private val base: MutableClock,
        private val zone: ZoneId,
    ) : Clock() {
        override fun instant(): Instant = base.instant()

        override fun getZone(): ZoneId = zone

        override fun withZone(zone: ZoneId): Clock = Zoned(base, zone)
    }
}
