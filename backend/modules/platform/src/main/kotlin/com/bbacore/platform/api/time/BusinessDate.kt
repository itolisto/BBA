package com.bbacore.platform.api.time

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * Business dates are the calendar of Guatemala (UTC-6, no daylight saving), not UTC: at 21:00 local time on 31 December the
 * books are still in that year though the clock already says 1 January (BR-JRN-004, UC-PER-001 A1). Instants stay UTC.
 */
object BusinessDate {
    val ZONE: ZoneId = ZoneId.of("America/Guatemala")

    fun today(clock: Clock): LocalDate = clock.instant().atZone(ZONE).toLocalDate()
}
