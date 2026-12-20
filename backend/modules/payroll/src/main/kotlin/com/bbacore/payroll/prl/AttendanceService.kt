package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.ContractLineKey
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.api.AttendanceKind
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.tax.api.LegalCalendar
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** UC-PRL-011's row as the controller read it: the shape is checked, the meaning is the service's (E4). */
internal data class ImportRow(
    val employeeCode: String,
    val customerCode: String,
    val contractReference: String,
    val postNumber: Int,
    val date: LocalDate,
    val start: LocalTime?,
    val end: LocalTime?,
    val hours: Long,
    val kind: AttendanceKind,
    val status: AttendanceStatus,
    val restDay: Boolean,
)

/** UC-PRL-013's changes: each null is "leave it", but [start] and [end], which may be cleared ([clearStart], [clearEnd]). */
internal data class RowChanges(
    val hours: Long?,
    val status: AttendanceStatus?,
    val kind: AttendanceKind?,
    val start: LocalTime?,
    val clearStart: Boolean,
    val end: LocalTime?,
    val clearEnd: Boolean,
    val restDay: Boolean?,
    val reason: String,
)

/**
 * UC-PRL-011..014: a period's attendance rows and novedades (BR-PRL-022, BR-PRL-023, BR-PRL-011). Every write locks the period
 * `FOR NO KEY UPDATE` first ([PayrollPeriodService.locked]), adds its writer to the contributors and raises the period's version, then
 * writes; the guards check the period not `VALIDADO` and the writer among its contributors. An import also holds the files it names
 * `FOR SHARE` (their status and posts stay as read); the lines are `partners`' (`CustomerContracts`), the holidays `tax`'s.
 */
@Service
internal class AttendanceService(
    private val jdbc: JdbcClient,
    private val periods: PayrollPeriodService,
    private val employees: Employees,
    private val contracts: CustomerContracts,
    private val calendar: LegalCalendar,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val vacation: VacationDays,
) {
    private class FileRow(
        val id: UUID,
        val employeeId: UUID,
        val code: String,
        val scheme: String,
        val frequency: String,
        val status: String,
        val hireDate: LocalDate,
        val terminationDate: LocalDate?,
    ) {
        /**
         * BR-PRL-022 as built: a guard's file, hired on or before [date] and active (a registered hire's too, V338 HR-1; a withdrawn
         * Alta's never), or ended on or after [date].
         */
        fun takesAttendance(date: LocalDate): Boolean =
            scheme == PayScheme.TURNOS.name &&
                status != "ALTA_RETIRADA" &&
                !date.isBefore(hireDate) &&
                (terminationDate == null || !date.isAfter(terminationDate))
    }

    private class Assignment(
        val fileId: UUID,
        val lineId: UUID,
        val from: LocalDate,
        val to: LocalDate?,
    ) {
        fun covers(date: LocalDate) = !date.isBefore(from) && (to == null || !date.isAfter(to))
    }

    // ---- UC-PRL-011 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun import(
        periodId: UUID,
        fileName: String,
        sha256: String,
        rows: List<ImportRow>,
        session: CurrentSession,
    ): AttendanceImportResponse {
        val period = periods.locked(periodId, null) // E5
        periods.requireWritable(period) // E3
        val files = sharedFiles(rows.map { it.employeeCode }.distinct())
        val lines = contracts.linesByRef(rows.map { ContractLineKey(it.customerCode, it.contractReference, it.postNumber) }.distinct())
        val assignments = assignments(files.values.map { it.id }, period)
        val existing = existingKeys(files.values.map { it.id }, period)
        val problems = mutableListOf<RowProblem>()
        val seen = mutableSetOf<RowKey>()
        val accepted =
            rows.mapIndexed { index, row ->
                val known = files[row.employeeCode]?.takeIf { it.takesAttendance(row.date) }
                // A file of the other frequency is paid in the other kind of period (BR-PRL-021): this one is not its period.
                val file = known?.takeIf { paysIn(it, period) }
                val line =
                    lines[ContractLineKey(row.customerCode, row.contractReference, row.postNumber)]?.takeIf { postInForce(it, row.date) }
                val issues = issuesOf(row, known, file, line, period, assignments)
                if (file != null && line != null) {
                    val key = RowKey(file.id, row.date, line.id, row.kind)
                    if (key in existing || !seen.add(key)) issues += RowIssue.DUPLICATE
                }
                issues.forEach { problems += RowProblem(index, it) }
                Triple(row, file, line)
            }
        if (problems.isNotEmpty()) throw rowsInvalid(problems) // E4
        val version = periods.addContributor(period, session)
        val now = clock.instant()
        val importId = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO attendance_import (id, tenant_id, period_id, file_name, file_sha256, row_count, created_at, created_by) " +
                    "VALUES (:id, :tenant, :period, :name, :sha, :count, :now, :user)",
            ).param("id", importId)
            .param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("name", fileName)
            .param("sha", sha256)
            .param("count", rows.size)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        insertRows(importId, periodId, accepted.map { (row, file, line) -> Triple(row, file!!.id, line!!.id) }, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "attendance_import.create",
                entityType = IMPORT_ENTITY,
                entityId = importId,
                after =
                    mapOf(
                        "periodId" to periodId.toString(),
                        "kind" to period.kind.name,
                        "month" to period.month.toString(),
                        "fileName" to fileName,
                        "fileSha256" to sha256,
                        "rowCount" to rows.size,
                    ),
            ),
        )
        return AttendanceImportResponse(importId, periodId, fileName, sha256, rows.size, version)
    }

    private data class RowKey(
        val fileId: UUID,
        val date: LocalDate,
        val lineId: UUID,
        val kind: AttendanceKind,
    )

    /** E4's checks of one row, but the duplicate (the caller's, once the employee and the post are known). */
    private fun issuesOf(
        row: ImportRow,
        known: FileRow?,
        file: FileRow?,
        line: ContractLineRef?,
        period: PayrollPeriodService.Stored,
        assignments: List<Assignment>,
    ): MutableList<RowIssue> {
        val issues = mutableListOf<RowIssue>()
        if (known == null) issues += RowIssue.UNKNOWN_EMPLOYEE
        if (line == null) issues += RowIssue.UNKNOWN_POST
        if (row.date.isBefore(period.startDate) || row.date.isAfter(period.endDate) || (known != null && file == null)) {
            issues += RowIssue.OUT_OF_PERIOD
        }
        if (file != null &&
            line != null &&
            row.kind == AttendanceKind.TURNO &&
            assignments.none { it.fileId == file.id && it.lineId == line.id && it.covers(row.date) }
        ) {
            issues += RowIssue.NOT_ASSIGNED
        }
        if (row.hours !in 0..MAX_HOURS ||
            (row.status == AttendanceStatus.AUSENCIA && row.hours != 0L)
        ) {
            issues += RowIssue.HOURS_OUT_OF_RANGE
        }
        return issues
    }

    /**
     * BR-PRL-021: a `QUINCENAL` file is paid in `Q1` and `Q2`, a `MENSUAL` one in `MES`; its rows and novedades go there. A
     * `MENSUAL_ANTICIPO` file (T-PRL P2) is paid its advance in `Q1`, which reads no novelty, and the month in `MES`: its rows go to `MES`.
     */
    private fun paysIn(
        file: FileRow,
        period: PayrollPeriodService.Stored,
    ): Boolean = (file.frequency != PayFrequency.QUINCENAL.name) == (period.kind == PayrollPeriodKind.MES)

    private fun postInForce(
        line: ContractLineRef,
        date: LocalDate,
    ): Boolean = line.kind == ContractLineRef.PUESTO && line.customerSegment == ContractLineRef.INSTITUCIONAL && line.inForce(date)

    /** The files of [codes] held `FOR SHARE`, by code: their status, scheme and posts stay as read until the import commits. */
    private fun sharedFiles(codes: List<String>): Map<String, FileRow> =
        jdbc
            .sql(
                "SELECT id, employee_id, employee_code, scheme, frequency, status, hire_date, termination_date FROM payroll_employee " +
                    "WHERE tenant_id = :tenant AND employee_code = ANY(:codes) ORDER BY id FOR SHARE",
            ).param("tenant", TenantContext.require())
            .param("codes", SqlArrayValue("text", *codes.toTypedArray()))
            .query { rs, _ -> fileOf(rs) }
            .list()
            .associateBy { it.code }

    private fun fileOf(rs: ResultSet) =
        FileRow(
            id = rs.getObject("id", UUID::class.java),
            employeeId = rs.getObject("employee_id", UUID::class.java),
            code = rs.getString("employee_code"),
            scheme = rs.getString("scheme"),
            frequency = rs.getString("frequency"),
            status = rs.getString("status"),
            hireDate = rs.getObject("hire_date", LocalDate::class.java),
            terminationDate = rs.getObject("termination_date", LocalDate::class.java),
        )

    private fun assignments(
        fileIds: List<UUID>,
        period: PayrollPeriodService.Stored,
    ): List<Assignment> =
        if (fileIds.isEmpty()) {
            emptyList()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, contract_line_id, valid_from, valid_to FROM payroll_post_assignment " +
                        "WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:files) AND valid_from <= :end " +
                        "AND (valid_to IS NULL OR valid_to >= :start) ORDER BY payroll_employee_id, valid_from",
                ).param("tenant", TenantContext.require())
                .param("files", SqlArrayValue("uuid", *fileIds.toTypedArray()))
                .param("start", period.startDate)
                .param("end", period.endDate)
                .query { rs, _ ->
                    Assignment(
                        fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                        lineId = rs.getObject("contract_line_id", UUID::class.java),
                        from = rs.getObject("valid_from", LocalDate::class.java),
                        to = rs.getObject("valid_to", LocalDate::class.java),
                    )
                }.list()
        }

    /** The keys already recorded for [fileIds] within the period (BR-PRL-022's duplicate; a date outside is `OUT_OF_PERIOD`). */
    private fun existingKeys(
        fileIds: List<UUID>,
        period: PayrollPeriodService.Stored,
    ): Set<RowKey> =
        if (fileIds.isEmpty()) {
            emptySet()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, work_date, contract_line_id, kind FROM attendance_row WHERE tenant_id = :tenant " +
                        "AND payroll_employee_id = ANY(:files) AND work_date BETWEEN :start AND :end " +
                        "ORDER BY payroll_employee_id, work_date, contract_line_id, kind",
                ).param("tenant", TenantContext.require())
                .param("files", SqlArrayValue("uuid", *fileIds.toTypedArray()))
                .param("start", period.startDate)
                .param("end", period.endDate)
                .query { rs, _ ->
                    RowKey(
                        rs.getObject("payroll_employee_id", UUID::class.java),
                        rs.getObject("work_date", LocalDate::class.java),
                        rs.getObject("contract_line_id", UUID::class.java),
                        AttendanceKind.valueOf(rs.getString("kind")),
                    )
                }.list()
                .toSet()
        }

    /**
     * The rows in one statement over arrays (up to 2 500; an absent time travels as an empty text): the holiday flag from
     * `tax.api.LegalCalendar`, never typed.
     */
    private fun insertRows(
        importId: UUID,
        periodId: UUID,
        rows: List<Triple<ImportRow, UUID, UUID>>,
        session: CurrentSession,
    ) {
        val now = clock.instant()
        val ids = rows.indices.map { UuidV7.generate(now) }
        jdbc
            .sql(
                "INSERT INTO attendance_row (id, tenant_id, period_id, import_id, payroll_employee_id, contract_line_id, " +
                    "work_date, kind, status, start_time, end_time, hours, rest_day, holiday, last_changed_by, created_at, " +
                    "created_by, updated_at, updated_by) SELECT r.id, :tenant, :period, :import, r.file, r.line, r.day::date, " +
                    "r.kind, r.status, nullif(r.st, '')::time, nullif(r.en, '')::time, r.hours, r.rest, r.holiday, :user, :now, " +
                    ":user, :now, :user FROM unnest(:ids, :files, :lines, :days, :kinds, :statuses, :starts, :ends, :hours, " +
                    ":rests, :holidays) AS r (id, file, line, day, kind, status, st, en, hours, rest, holiday)",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("import", importId)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .param("files", SqlArrayValue("uuid", *rows.map { it.second }.toTypedArray()))
            .param("lines", SqlArrayValue("uuid", *rows.map { it.third }.toTypedArray()))
            .param("days", SqlArrayValue("text", *rows.map { it.first.date.toString() }.toTypedArray()))
            .param("kinds", SqlArrayValue("text", *rows.map { it.first.kind.name }.toTypedArray()))
            .param("statuses", SqlArrayValue("text", *rows.map { it.first.status.name }.toTypedArray()))
            .param("starts", SqlArrayValue("text", *rows.map { it.first.start?.toString() ?: "" }.toTypedArray()))
            .param("ends", SqlArrayValue("text", *rows.map { it.first.end?.toString() ?: "" }.toTypedArray()))
            .param("hours", SqlArrayValue("int8", *rows.map { it.first.hours }.toTypedArray()))
            .param("rests", SqlArrayValue("bool", *rows.map { it.first.restDay }.toTypedArray()))
            .param("holidays", SqlArrayValue("bool", *rows.map { calendar.isHoliday(it.first.date) }.toTypedArray()))
            .update()
    }

    // ---- UC-PRL-012 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun read(
        periodId: UUID,
        employeeFileId: UUID?,
        lineId: UUID?,
        session: CurrentSession,
    ): PayrollPeriodAttendanceResponse {
        periods.mayRead(session, PrlPermissions.ATTENDANCE, PrlPermissions.VALIDATE) // E1
        val period = periods.stored(periodId, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        val conditions = mutableListOf("r.tenant_id = :tenant", "r.period_id = :period")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require(), "period" to periodId)
        employeeFileId?.let {
            conditions += "r.payroll_employee_id = :file"
            params["file"] = it
        }
        lineId?.let {
            conditions += "r.contract_line_id = :line"
            params["line"] = it
        }
        val stored =
            jdbc
                .sql(
                    "SELECT r.id, r.payroll_employee_id, f.employee_code, f.employee_id, r.contract_line_id, r.work_date, r.kind, " +
                        "r.status, r.start_time, r.end_time, r.hours, r.rest_day, r.holiday, r.corrected_reason, r.version " +
                        "FROM attendance_row r JOIN payroll_employee f ON f.tenant_id = r.tenant_id AND f.id = r.payroll_employee_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY f.employee_code, r.work_date, r.contract_line_id, r.kind, r.id",
                ).params(params)
                .query { rs, _ -> rowOf(rs) }
                .list()
        val novelties = novelties(periodId, employeeFileId)
        val partners = employees.byIds((stored.map { it.employeeId } + novelties.map { it.employeeId }).distinct())
        val lines = contracts.lines(stored.map { it.lineId }.distinct())
        val rows = stored.map { it.item(partners[it.employeeId]?.name, lines[it.lineId]) }
        val totals =
            stored.groupBy { it.fileId }.map { (fileId, own) ->
                val present = own.filter { it.status == AttendanceStatus.PRESENTE }
                AttendanceTotals(
                    fileId = fileId,
                    employeeCode = own.first().code,
                    employeeName = partners[own.first().employeeId]?.name,
                    shiftHours = present.filter { it.kind == AttendanceKind.TURNO }.sumOf { it.hours },
                    reliefHours = present.filter { it.kind == AttendanceKind.RELEVO }.sumOf { it.hours },
                    absences = own.count { it.status == AttendanceStatus.AUSENCIA },
                    holidayHours = present.filter { it.holiday }.sumOf { it.hours },
                )
            }
        return PayrollPeriodAttendanceResponse(
            period = periods.response(period, session),
            rows = rows,
            novelties =
                novelties.groupBy { it.fileId }.map { (fileId, own) ->
                    EmployeeNovelties(fileId, own.first().code, partners[own.first().employeeId]?.name, own.map { it.item })
                },
            totals = totals,
        )
    }

    private inner class StoredRow(
        val id: UUID,
        val fileId: UUID,
        val code: String,
        val employeeId: UUID,
        val lineId: UUID,
        val date: LocalDate,
        val kind: AttendanceKind,
        val status: AttendanceStatus,
        val start: LocalTime?,
        val end: LocalTime?,
        val hours: Long,
        val restDay: Boolean,
        val holiday: Boolean,
        val correctedReason: String?,
        val version: Long,
    ) {
        fun item(
            name: String?,
            line: ContractLineRef?,
        ) = AttendanceRowItem(
            id = id,
            fileId = fileId,
            employeeCode = code,
            employeeName = name,
            contractLineId = lineId,
            customerCode = line?.customerCode,
            contractReference = line?.contractReference,
            lineNumber = line?.number,
            postDescription = line?.description,
            date = date,
            kind = kind,
            status = status,
            start = start?.let(::hhmm),
            end = end?.let(::hhmm),
            hours = hours,
            restDay = restDay,
            holiday = holiday,
            correctedReason = correctedReason,
            version = version,
        )
    }

    private fun rowOf(rs: ResultSet) =
        StoredRow(
            id = rs.getObject("id", UUID::class.java),
            fileId = rs.getObject("payroll_employee_id", UUID::class.java),
            code = rs.getString("employee_code"),
            employeeId = rs.getObject("employee_id", UUID::class.java),
            lineId = rs.getObject("contract_line_id", UUID::class.java),
            date = rs.getObject("work_date", LocalDate::class.java),
            kind = AttendanceKind.valueOf(rs.getString("kind")),
            status = AttendanceStatus.valueOf(rs.getString("status")),
            start = rs.getObject("start_time", LocalTime::class.java),
            end = rs.getObject("end_time", LocalTime::class.java),
            hours = rs.getLong("hours"),
            restDay = rs.getBoolean("rest_day"),
            holiday = rs.getBoolean("holiday"),
            correctedReason = rs.getString("corrected_reason"),
            version = rs.getLong("version"),
        )

    private class StoredNovelty(
        val fileId: UUID,
        val code: String,
        val employeeId: UUID,
        val item: NoveltyItem,
    )

    private fun novelties(
        periodId: UUID,
        fileId: UUID?,
    ): List<StoredNovelty> =
        jdbc
            .sql(
                "SELECT n.payroll_employee_id, f.employee_code, f.employee_id, n.kind, n.quantity, n.reason FROM payroll_novelty n " +
                    "JOIN payroll_employee f ON f.tenant_id = n.tenant_id AND f.id = n.payroll_employee_id " +
                    "WHERE n.tenant_id = :tenant AND n.period_id = :period" +
                    (if (fileId != null) " AND n.payroll_employee_id = :file" else "") +
                    " ORDER BY f.employee_code, n.payroll_employee_id, n.kind",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .apply { if (fileId != null) param("file", fileId) }
            .query { rs, _ ->
                StoredNovelty(
                    fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    employeeId = rs.getObject("employee_id", UUID::class.java),
                    item = NoveltyItem(NoveltyKind.valueOf(rs.getString("kind")), rs.getLong("quantity"), rs.getString("reason")),
                )
            }.list()

    // ---- UC-PRL-013 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun correct(
        periodId: UUID,
        rowId: UUID,
        expectedVersion: Long,
        changes: RowChanges,
        session: CurrentSession,
    ): AttendanceRowItem {
        val period = periods.locked(periodId, null) // E5
        val row =
            jdbc
                .sql(
                    "SELECT r.id, r.payroll_employee_id, f.employee_code, f.employee_id, r.contract_line_id, r.work_date, r.kind, " +
                        "r.status, r.start_time, r.end_time, r.hours, r.rest_day, r.holiday, r.corrected_reason, r.version " +
                        "FROM attendance_row r JOIN payroll_employee f ON f.tenant_id = r.tenant_id AND f.id = r.payroll_employee_id " +
                        "WHERE r.tenant_id = :tenant AND r.period_id = :period AND r.id = :id FOR NO KEY UPDATE OF r",
                ).param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("id", rowId)
                .query { rs, _ -> rowOf(rs) }
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        periods.requireWritable(period) // E3
        val kind = changes.kind ?: row.kind
        val status = changes.status ?: row.status
        val hours = changes.hours ?: row.hours
        // E4: checked again (BR-PRL-022): a TURNO only at the guard's post that day, the hours in range, no duplicate.
        val issues = mutableListOf<RowIssue>()
        if (hours !in 0..MAX_HOURS || (status == AttendanceStatus.AUSENCIA && hours != 0L)) issues += RowIssue.HOURS_OUT_OF_RANGE
        if (kind == AttendanceKind.TURNO &&
            kind != row.kind &&
            assignments(listOf(row.fileId), period).none { it.lineId == row.lineId && it.covers(row.date) }
        ) {
            issues += RowIssue.NOT_ASSIGNED
        }
        if (kind != row.kind && RowKey(row.fileId, row.date, row.lineId, kind) in existingKeys(listOf(row.fileId), period)) {
            issues += RowIssue.DUPLICATE
        }
        if (issues.isNotEmpty()) throw rowsInvalid(issues.map { RowProblem(0, it) })
        periods.addContributor(period, session)
        val start = if (changes.clearStart) null else changes.start ?: row.start
        val end = if (changes.clearEnd) null else changes.end ?: row.end
        val restDay = changes.restDay ?: row.restDay
        val updated =
            jdbc
                .sql(
                    "UPDATE attendance_row SET kind = :kind, status = :status, hours = :hours, start_time = :start::time, " +
                        "end_time = :end::time, rest_day = :rest, corrected_reason = :reason, last_changed_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("kind", kind.name)
                .param("status", status.name)
                .param("hours", hours)
                .param("start", start?.toString())
                .param("end", end?.toString())
                .param("rest", restDay)
                .param("reason", changes.reason)
                .param("user", session.userId)
                .param("now", clock.instant().toSqlTimestamp())
                .param("tenant", TenantContext.require())
                .param("id", rowId)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the row is locked, so its version is the one read" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "attendance_row.update",
                entityType = ROW_ENTITY,
                entityId = rowId,
                before = snapshot(row.code, row.date, row.kind, row.status, row.hours, row.start, row.end, row.restDay, null),
                after = snapshot(row.code, row.date, kind, status, hours, start, end, restDay, changes.reason),
            ),
        )
        val line = contracts.line(row.lineId)
        val name = employees.byIds(listOf(row.employeeId))[row.employeeId]?.name
        return AttendanceRowItem(
            id = rowId,
            fileId = row.fileId,
            employeeCode = row.code,
            employeeName = name,
            contractLineId = row.lineId,
            customerCode = line?.customerCode,
            contractReference = line?.contractReference,
            lineNumber = line?.number,
            postDescription = line?.description,
            date = row.date,
            kind = kind,
            status = status,
            start = start?.let(::hhmm),
            end = end?.let(::hhmm),
            hours = hours,
            restDay = restDay,
            holiday = row.holiday,
            correctedReason = changes.reason,
            version = row.version + 1,
        )
    }

    private fun snapshot(
        code: String,
        date: LocalDate,
        kind: AttendanceKind,
        status: AttendanceStatus,
        hours: Long,
        start: LocalTime?,
        end: LocalTime?,
        restDay: Boolean,
        reason: String?,
    ): Map<String, Any?> =
        mapOf(
            "employeeCode" to code,
            "date" to date.toString(),
            "kind" to kind.name,
            "status" to status.name,
            "hours" to hours,
            "start" to start?.let(::hhmm),
            "end" to end?.let(::hhmm),
            "restDay" to restDay,
        ) + (reason?.let { mapOf("reason" to it) } ?: emptyMap())

    // ---- UC-PRL-014 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun replaceNovelties(
        periodId: UUID,
        fileId: UUID,
        expectedVersion: Long,
        items: List<NoveltyItem>,
        session: CurrentSession,
    ): NoveltiesResponse {
        val period = periods.locked(periodId, expectedVersion) // E4
        periods.requireWritable(period) // E3
        val file =
            jdbc
                .sql(
                    "SELECT id, employee_id, employee_code, scheme, frequency, status, hire_date, termination_date FROM payroll_employee " +
                        "WHERE tenant_id = :tenant AND id = :id FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("id", fileId)
                .query { rs, _ -> fileOf(rs) }
                .optional()
                .orElse(null)
        val errors = mutableListOf<FieldError>()
        when {
            file == null -> errors += FieldError(EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            file.terminationDate?.isBefore(period.startDate) == true || file.hireDate.isAfter(period.endDate) ->
                errors += FieldError(EMPLOYEE_ID, FieldErrorCode.OUT_OF_RANGE)
            !paysIn(file, period) -> errors += FieldError(EMPLOYEE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        val days = ChronoUnit.DAYS.between(period.startDate, period.endDate) + 1
        // BR-PRL-049 (T-PRL P4): the vacation days of the request against what the file has accrued by the period's end, read once.
        val vacationLeft =
            if (file != null && items.any { it.kind == NoveltyKind.VACACION_DIAS && it.quantity > 0 }) {
                vacation.available(file.id, file.hireDate, file.terminationDate, period.endDate, period.id)
            } else {
                null
            }
        items.forEachIndexed { index, item ->
            val max = if (item.kind.days) days * THOUSANDTHS else days * MAX_HOURS
            if (item.quantity !in 0..max) {
                errors += FieldError("items[$index].quantity", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to max))
            } else if (item.kind == NoveltyKind.VACACION_DIAS && vacationLeft != null && item.quantity > vacationLeft) {
                errors +=
                    FieldError(
                        "items[$index].quantity",
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf("maximum" to minOf(max, maxOf(0L, vacationLeft))),
                    )
            }
            if (item.quantity > 0 && item.reason == null) errors += FieldError("items[$index].reason", FieldErrorCode.REQUIRED)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        // E5 (RUN-3, BR-PRL-057): a fixed-salary file's overtime is its monthly entry, never a novelty (0, which clears one, is allowed).
        if (file != null && file.scheme == "SALARIO_FIJO" && items.any { it.kind == NoveltyKind.HORAS_EXTRA && it.quantity > 0 }) {
            throw ApiException(
                PrlErrorCode.PRL_CONCEPT_NOT_ALLOWED,
                mapOf("concept" to PayrollCalculator.HORAS_EXTRA, "employees" to listOf(file.code)),
            )
        }
        val before = novelties(periodId, fileId).map { it.item }
        val version = periods.addContributor(period, session)
        jdbc
            .sql("DELETE FROM payroll_novelty WHERE tenant_id = :tenant AND period_id = :period AND payroll_employee_id = :file")
            .param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("file", fileId)
            .update()
        val now = clock.instant()
        val kept = items.filter { it.quantity > 0 }.sortedBy { it.kind }
        kept.forEach { item ->
            jdbc
                .sql(
                    "INSERT INTO payroll_novelty (id, tenant_id, period_id, payroll_employee_id, kind, quantity, reason, " +
                        "last_changed_by, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :period, :file, " +
                        ":kind, :quantity, :reason, :user, :now, :user, :now, :user)",
                ).param("id", UuidV7.generate(now))
                .param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("file", fileId)
                .param("kind", item.kind.name)
                .param("quantity", item.quantity)
                .param("reason", item.reason)
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_novelty.update",
                entityType = LabourFileService.ENTITY,
                entityId = fileId,
                before = mapOf("employeeCode" to file!!.code, "period" to label(period), "items" to before.map(::itemMap)),
                after = mapOf("employeeCode" to file.code, "period" to label(period), "items" to kept.map(::itemMap)),
            ),
        )
        return NoveltiesResponse(fileId, kept, version)
    }

    private fun itemMap(item: NoveltyItem): Map<String, Any?> =
        mapOf(
            "kind" to item.kind.name,
            "quantity" to item.quantity,
            "reason" to item.reason,
        )

    private fun label(period: PayrollPeriodService.Stored) = "${period.kind.name} ${period.month}"

    private fun rowsInvalid(problems: List<RowProblem>) =
        ApiException(
            PrlErrorCode.PRL_ATTENDANCE_ROW_INVALID,
            mapOf("rows" to problems.map { mapOf("row" to it.row, "issue" to it.issue.name) }),
        )

    companion object {
        const val IMPORT_ENTITY = "attendance_import"
        const val ROW_ENTITY = "attendance_row"
        const val EMPLOYEE_ID = "employeeId"
        const val MAX_HOURS = 24_000L
        private const val THOUSANDTHS = 1_000L

        fun hhmm(time: LocalTime): String = "%02d:%02d".format(time.hour, time.minute)
    }
}
