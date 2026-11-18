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

    override fun withZone(zone: ZoneId): Clock = this
}
