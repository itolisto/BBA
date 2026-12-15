package com.bbacore.payroll.prl

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-019: a labour file is `ACTIVO` until it ends, `BAJA` for good. */
internal enum class FileStatus { ACTIVO, BAJA }

/** BR-PRL-019: a guard paid by the attendance file, or an administrator with a fixed salary. */
internal enum class PayScheme { TURNOS, SALARIO_FIJO }

/** BR-TAX-023: the minimum wage's work centre. */
internal enum class WorkCentre { CE1, CE2 }

/** BR-TAX-023: the minimum wage's activity. */
internal enum class WorkActivity { NO_AGRICOLA, AGRICOLA, EXPORTADORA }

/** BR-PRL-033 (T-PRL P1, R-40): how an employee is paid, read when the run is paid; a transfer by default. */
internal enum class PaymentMethod { TRANSFERENCIA, CHEQUE }

/** BR-PRL-020: the opening's salary, or a later change with its reason. */
internal enum class SalaryKind { INGRESO, CAMBIO }

/**
 * The fields of a labour file a body may send (UC-PRL-003, UC-PRL-006), with their JSON name and column. [required]: a create must
 * send it and a patch may not clear it.
 */
internal enum class FileField(
    val json: String,
    val column: String,
    val required: Boolean,
) {
    EMPLOYEE_CODE("employeeCode", "employee_code", true),
    SCHEME("scheme", "scheme", true),
    FREQUENCY("frequency", "frequency", true),
    POSITION("position", "position", true),
    HIRE_DATE("hireDate", "hire_date", true),
    WORK_CENTRE("workCentre", "work_centre", true),
    ACTIVITY("activity", "activity", true),
    IGSS_NUMBER("igssNumber", "igss_number", false),
    REST_WEEKDAY("restWeekday", "rest_weekday", false),
    BRANCH("branchId", "branch_id", true),
    COST_CENTRE("costCentreId", "cost_centre_id", false),
    BUSINESS_LINE("businessLineId", "business_line_id", false),
    PROJECT("projectId", "project_id", false),
    PAYMENT_METHOD("paymentMethod", "payment_method", true),
}

/** A file's values by field: enums as their names, dates as [LocalDate], ids as [UUID], the weekday as [Int]. */
internal typealias FileValues = Map<FileField, Any?>

/** UC-PRL-003's extra fields beside the file's own. */
internal data class FileOpening(
    val employeeId: UUID,
    val values: FileValues,
    val monthlySalary: Long,
    val salaryFrom: LocalDate?,
)

/** The employee partner a file belongs to, as `partners` answers it. */
internal data class FileEmployee(
    val id: UUID,
    @field:Schema(description = "`EMP-YYYY-NNNNNN`")
    val code: String,
    val name: String,
    @field:Schema(allowableValues = ["ACTIVO", "INACTIVO"])
    val status: String,
)

/** UC-PRL-008: a guard's post from a date, named as the attendance file names it (customer code, contract reference, number). */
internal data class PostAssignmentItem(
    val contractLineId: UUID,
    val customerCode: String?,
    val contractReference: String?,
    val lineNumber: Int?,
    val description: String?,
    val schedule: String?,
    val validFrom: LocalDate,
    @field:Schema(description = "Null while open")
    val validTo: LocalDate?,
)

/** The body of UC-PRL-008. */
internal data class PostAssignmentRequest(
    val contractLineId: UUID,
    val validFrom: LocalDate,
)

internal data class SalaryItem(
    val validFrom: LocalDate,
    @field:Schema(description = "Cents a month")
    val monthlySalary: Long,
    val kind: SalaryKind,
    val reason: String?,
    val setBy: UUID?,
    val setAt: Instant,
    @field:Schema(description = "The approved `SUELDO` pay change that wrote the row (T-PRL P3); null for the opening salary")
    val changeId: UUID?,
)

/** BR-PRL-011: vacation days in thousandths. */
internal data class VacationBalance(
    @field:Schema(description = "15 days per completed year of service, in thousandths")
    val earned: Long,
    @field:Schema(description = "The file's `VACACION_DIAS` novedades, in thousandths (from slice 20c)")
    val taken: Long,
    val balance: Long,
)

/** UC-PRL-005, UC-PRL-006, UC-PRL-009: a labour file whole. */
internal data class LabourFileResponse(
    val id: UUID,
    val employee: FileEmployee,
    val employeeCode: String,
    val scheme: PayScheme,
    val frequency: PayFrequency,
    val position: String,
    val hireDate: LocalDate,
    val terminationDate: LocalDate?,
    val terminationReason: String?,
    val workCentre: WorkCentre,
    val activity: WorkActivity,
    val igssNumber: String?,
    @field:Schema(description = "1 Monday to 7 Sunday; null for a guard")
    val restWeekday: Int?,
    val branchId: UUID,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    @field:Schema(description = "How the employee is paid, read when a run is paid (UC-PRL-026)")
    val paymentMethod: PaymentMethod,
    val status: FileStatus,
    @field:Schema(description = "Cents a month in force today in Guatemala; null while the first salary starts later")
    val salaryInForce: Long?,
    @field:Schema(description = "Newest first")
    val salaries: List<SalaryItem>,
    @field:Schema(description = "Slice 20b, UC-PRL-008: a guard's posts, newest first; at most one open (no `validTo`)")
    val postAssignments: List<PostAssignmentItem>,
    val vacation: VacationBalance,
    @field:Schema(description = "T-PRL P3, UC-PRL-051: the file's one `PENDIENTE` pay change; null when none (the previous value is paid)")
    val pendingChange: PayChangeResponse?,
    @field:Schema(description = "T-PRL P3: the standing concepts and the opt-in in force today; a concept the last change ended is absent")
    val concepts: List<ConceptInForce>,
    @field:Schema(description = "T-PRL P3, UC-PRL-055: the file's loans, newest first")
    val loans: List<LoanResponse>,
    @field:Schema(description = "T-PRL P3, UC-PRL-057: how many staff documents of the file are `PENDIENTE`")
    val pendingDocuments: Long,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** UC-PRL-004: one row of "Expedientes". */
internal data class LabourFileItem(
    val id: UUID,
    val employee: FileEmployee,
    val employeeCode: String,
    val scheme: PayScheme,
    val frequency: PayFrequency,
    val position: String,
    val branchId: UUID,
    val hireDate: LocalDate,
    val terminationDate: LocalDate?,
    val status: FileStatus,
    val salaryInForce: Long?,
    val version: Long,
)

internal data class LabourFileListResponse(
    val items: List<LabourFileItem>,
    val page: PageInfo,
)

/** UC-PRL-003's body, for the OpenAPI document. */
internal data class LabourFileRequest(
    val employeeId: UUID,
    val employeeCode: String,
    val scheme: PayScheme,
    val frequency: PayFrequency?,
    val position: String,
    val hireDate: LocalDate,
    val workCentre: WorkCentre,
    val activity: WorkActivity,
    val igssNumber: String?,
    val restWeekday: Int?,
    val branchId: UUID,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    @field:Schema(description = "`TRANSFERENCIA` (the default) or `CHEQUE`")
    val paymentMethod: PaymentMethod?,
    @field:Schema(description = "Cents a month, 1 to 100 000 000")
    val monthlySalary: Long,
    @field:Schema(description = "On or after `hireDate`; `hireDate` when absent")
    val salaryFrom: LocalDate?,
)

/** UC-PRL-006's merge patch, for the OpenAPI document. */
internal data class LabourFilePatch(
    val employeeCode: String?,
    val scheme: PayScheme?,
    val frequency: PayFrequency?,
    val position: String?,
    val hireDate: LocalDate?,
    val workCentre: WorkCentre?,
    val activity: WorkActivity?,
    val igssNumber: String?,
    val restWeekday: Int?,
    val branchId: UUID?,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    @field:Schema(description = "`TRANSFERENCIA` or `CHEQUE`; never null")
    val paymentMethod: PaymentMethod?,
)

/** UC-PRL-009's body. */
internal data class TerminationRequest(
    val terminationDate: LocalDate,
    val reason: String,
)
