package com.bbacore.payroll.api

import java.time.LocalDate
import java.util.UUID

/** The kinds of attendance payroll verifies: a guard's own shift at the assigned post, and a relief at any post (BR-PRL-022). */
enum class AttendanceKind {
    TURNO,
    RELEVO,
}

/** The verified hours of one post on one day, of one kind, summed over its guards (thousandths of an hour). */
data class VerifiedHour(
    val contractLineId: UUID,
    val date: LocalDate,
    val kind: AttendanceKind,
    val hours: Long,
)

/**
 * The validated attendance (slice 20c, BR-PRL-023, c-123 a): what payroll pays and billing bills. Declared and implemented by
 * `payroll`; readers `sales` (batch billing and its coverage, UC-BIL-004, UC-BIL-012). Every read is in the caller's transaction and
 * holds the periods it reads `FOR SHARE`, so none of them is reopened (UC-PRL-016) until the caller commits. The caller's
 * transaction is therefore read-write: PostgreSQL refuses a row lock in a `READ ONLY` one (`@Transactional(readOnly = true)`), and
 * the lock also holds back the validation and the writes of an unvalidated period it covers until the caller commits. Lock order:
 * an attendance import takes the period, then the files, then the lines' customers `FOR SHARE`; a caller (slice 21's billing)
 * therefore reads here before it locks a customer, never after, or it deadlocks with an import for that customer.
 */
interface VerifiedHours {
    /**
     * The days of [from]..[to] whose hours are not validated yet: a day no `VALIDADO` period covers, or one a period not `VALIDADO`
     * that holds attendance rows covers (a period with novedades alone, an administrators' month, holds back no day). In date order.
     */
    fun pendingDays(
        from: LocalDate,
        to: LocalDate,
    ): List<LocalDate>

    /**
     * The verified hours of [lineIds] on the days of [from]..[to]: the `PRESENTE` rows of `VALIDADO` periods, by line, day and kind,
     * in that order. A line or day with none is absent.
     */
    fun hours(
        lineIds: Collection<UUID>,
        from: LocalDate,
        to: LocalDate,
    ): List<VerifiedHour>
}

/**
 * Whether an upper module uses the verified hours of a range of days (UC-PRL-016 E4, `PRL_NOVELTIES_IN_USE` with `reason` `BILL`):
 * declared by `payroll`, implemented by `sales` (a live pre-invoice over them, slice 21a). Asked in the reopening's transaction,
 * with the period locked; every implementation is asked, and with none wired nothing holds.
 */
interface AttendanceHolds {
    fun holds(
        from: LocalDate,
        to: LocalDate,
    ): Boolean
}
