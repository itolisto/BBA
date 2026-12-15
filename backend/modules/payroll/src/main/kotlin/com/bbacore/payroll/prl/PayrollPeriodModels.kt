package com.bbacore.payroll.prl

import com.bbacore.payroll.api.AttendanceKind
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-021: `Q1` the 1st to the 15th, `Q2` the 16th to the month's end (a `QUINCENAL` file's), `MES` the month (a `MENSUAL` one's). */
internal enum class PayrollPeriodKind { Q1, Q2, MES }

/** BR-PRL-023: a period's attendance and novedades are open, validated (frozen) or reopened with a reason. */
internal enum class NoveltyStatus { ABIERTO, VALIDADO, REABIERTO }

/** BR-PRL-022: an attendance row's mark. */
internal enum class AttendanceStatus { PRESENTE, AUSENCIA }

/** UC-PRL-014: a novelty's kind; days for the first two, hours for the others (thousandths). */
internal enum class NoveltyKind(
    val days: Boolean,
) {
    AUSENCIA_DIAS(true),
    VACACION_DIAS(true),
    HORAS_EXTRA(false),
    HORAS_DOBLES(false),
}

/** The issues of an attendance row (UC-PRL-011 E4, UC-PRL-013 E4; `PRL_ATTENDANCE_ROW_INVALID`'s `rows[].issue`). */
internal enum class RowIssue {
    UNKNOWN_EMPLOYEE,
    UNKNOWN_POST,
    NOT_ASSIGNED,
    OUT_OF_PERIOD,
    HOURS_OUT_OF_RANGE,
    DUPLICATE,
}

/** UC-PRL-010, UC-PRL-047: a period as the lists and its page show it. */
internal data class PayrollPeriodResponse(
    val id: UUID,
    val kind: PayrollPeriodKind,
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val noveltyStatus: NoveltyStatus,
    val validatedBy: UUID?,
    val validatedByName: String?,
    val validatedAt: Instant?,
    val reopenReason: String?,
    val reopenedBy: UUID?,
    val reopenedByName: String?,
    val reopenedAt: Instant?,
    @field:Schema(description = "The caller imported, corrected or recorded something of it, so cannot validate it (BR-PRL-023)")
    val contributed: Boolean,
    val attendanceRows: Long,
    val novelties: Long,
    @field:Schema(
        description =
            "T-PRL P3, UC-PRL-015: for each employee, the days of approved `AUSENCIA_SIN_GOCE` and `SUSPENSION` documents inside the " +
                "period (thousandths) that the run adds to `AUSENCIA_DIAS`; no novelty row is written",
    )
    val documentDays: List<PeriodDocumentDays>,
    val version: Long,
)

/** One employee's approved absence-document days inside a period (BR-PRL-047). */
internal data class PeriodDocumentDays(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val employeeCode: String,
    @field:Schema(description = "Thousandths of a day")
    val days: Long,
    val documents: List<UUID>,
)

internal data class PayrollPeriodListResponse(
    val items: List<PayrollPeriodResponse>,
    val page: PageInfo,
)

/** UC-PRL-047's body. */
internal data class PayrollPeriodRequest(
    val kind: PayrollPeriodKind,
    @field:Schema(description = "`YYYY-MM`, from 2000-01 to December of next year")
    val month: String,
)

/** UC-PRL-011's row, as the browser reads it from the attendance app's file. */
internal data class AttendanceRowRequest(
    val employeeCode: String,
    val customerCode: String,
    val contractReference: String,
    val postNumber: Int,
    val date: LocalDate,
    @field:Schema(description = "`HH:MM`, optional")
    val start: String?,
    @field:Schema(description = "`HH:MM`, optional")
    val end: String?,
    @field:Schema(description = "Thousandths of an hour, 0 to 24 000 (0 for an absence)")
    val hours: Long,
    val kind: AttendanceKind,
    val status: AttendanceStatus,
    @field:Schema(description = "False when absent")
    val restDay: Boolean?,
)

/** UC-PRL-011's body. */
internal data class AttendanceImportRequest(
    val fileName: String,
    @field:Schema(description = "64 lowercase hex characters")
    val fileSha256: String,
    @field:Schema(description = "1 to 2 500 rows (the body at most 1 MB)")
    val rows: List<AttendanceRowRequest>,
)

/** UC-PRL-011's answer: the import and the period's new version. */
internal data class AttendanceImportResponse(
    val id: UUID,
    val periodId: UUID,
    val fileName: String,
    val fileSha256: String,
    val rowCount: Int,
    val periodVersion: Long,
)

/** One `{row, issue}` of `PRL_ATTENDANCE_ROW_INVALID`: the row's index in the request (0 for a correction). */
internal data class RowProblem(
    val row: Int,
    val issue: RowIssue,
)

/** UC-PRL-012: one attendance row with its employee and post; no salary (BR-PRL-019). */
internal data class AttendanceRowItem(
    val id: UUID,
    val fileId: UUID,
    val employeeCode: String,
    val employeeName: String?,
    val contractLineId: UUID,
    val customerCode: String?,
    val contractReference: String?,
    val lineNumber: Int?,
    val postDescription: String?,
    val date: LocalDate,
    val kind: AttendanceKind,
    val status: AttendanceStatus,
    val start: String?,
    val end: String?,
    @field:Schema(description = "Thousandths of an hour")
    val hours: Long,
    val restDay: Boolean,
    val holiday: Boolean,
    val correctedReason: String?,
    val version: Long,
)

/** UC-PRL-014's item. */
internal data class NoveltyItem(
    val kind: NoveltyKind,
    @field:Schema(
        description = "Thousandths of a day (AUSENCIA_DIAS, VACACION_DIAS) or of an hour (HORAS_EXTRA, HORAS_DOBLES); 0 removes it",
    )
    val quantity: Long,
    val reason: String?,
)

/** UC-PRL-012: an employee's novedades of the period. */
internal data class EmployeeNovelties(
    val fileId: UUID,
    val employeeCode: String,
    val employeeName: String?,
    val items: List<NoveltyItem>,
)

/** UC-PRL-012: an employee's totals over the period's rows (thousandths of an hour; absences in rows). */
internal data class AttendanceTotals(
    val fileId: UUID,
    val employeeCode: String,
    val employeeName: String?,
    val shiftHours: Long,
    val reliefHours: Long,
    val absences: Int,
    val holidayHours: Long,
)

/** UC-PRL-012's answer. */
internal data class PayrollPeriodAttendanceResponse(
    val period: PayrollPeriodResponse,
    val rows: List<AttendanceRowItem>,
    val novelties: List<EmployeeNovelties>,
    val totals: List<AttendanceTotals>,
)

/** UC-PRL-013's merge patch, for the OpenAPI document. */
internal data class AttendanceRowPatch(
    val hours: Long?,
    val status: AttendanceStatus?,
    val kind: AttendanceKind?,
    @field:Schema(description = "`HH:MM`; null clears it")
    val start: String?,
    @field:Schema(description = "`HH:MM`; null clears it")
    val end: String?,
    val restDay: Boolean?,
    @field:Schema(description = "1 to 200 characters, required")
    val reason: String,
)

/** UC-PRL-014's body. */
internal data class NoveltiesRequest(
    val items: List<NoveltyItem>,
)

/** UC-PRL-014's answer: the employee's novedades now and the period's new version (also its `ETag`). */
internal data class NoveltiesResponse(
    val fileId: UUID,
    val items: List<NoveltyItem>,
    val periodVersion: Long,
)

/** UC-PRL-016's body. */
internal data class PayrollReopenRequest(
    @field:Schema(description = "1 to 200 characters")
    val reason: String,
)
