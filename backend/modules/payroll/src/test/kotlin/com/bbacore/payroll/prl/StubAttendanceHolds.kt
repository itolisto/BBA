package com.bbacore.payroll.prl

import com.bbacore.payroll.api.AttendanceHolds
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `payroll`'s tests run without `sales`, which implements `payroll.api.AttendanceHolds` (a live pre-invoice, slice 21a): this stub
 * answers a hold for the companies a test puts in [held] (TC-PRL-016-02), and none for every other.
 */
@Component
internal class StubAttendanceHolds : AttendanceHolds {
    override fun holds(
        from: LocalDate,
        to: LocalDate,
    ): Boolean = TenantContext.require() in held

    companion object {
        val held: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    }
}
