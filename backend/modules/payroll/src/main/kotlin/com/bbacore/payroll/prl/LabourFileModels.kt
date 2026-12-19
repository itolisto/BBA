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

/** BR-PRL-070 (V338 PRL-0): how the month's ISR is set, projected by the system or typed by the operator each month. */
internal enum class IsrMethod { AUTOMATICO, OPERADOR }

/** BR-PRL-070 (V338 PRL-0): whether the employee holds a driving licence; `NO` admits no licence number. */
internal enum class LicenceStatus { SI, NO }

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

    // T-PRL P4 (N-44, BR-PRL-019): the file's own data, V270's folio and the salary book's page; all optional.
    ADDRESS("address", "address", false),
    PHONE("phone", "phone", false),
    DEPARTMENT("department", "department", false),
    SECTION("section", "section", false),
    LICENCE_NUMBER("licenceNumber", "licence_number", false),
    BIRTH_DATE("birthDate", "birth_date", false),
    GENDER("gender", "gender", false),
    NATIONALITY("nationality", "nationality", false),

    // V338 PRL-0 (BR-PRL-070): the contract permissions and the ISR method default when a create omits them (never null), the
    // names are both or neither, the licence status is optional.
    OVERTIME_ALLOWED("overtimeAllowed", "overtime_allowed", true),
    PRODUCTIVITY_ALLOWED("productivityAllowed", "productivity_allowed", true),
    ISR_METHOD("isrMethod", "isr_method", true),
    GIVEN_NAMES("givenNames", "given_names", false),
    SURNAMES("surnames", "surnames", false),
    LICENCE_STATUS("licenceStatus", "licence_status", false),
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

/** BR-PRL-049 (T-PRL P4; BR-PRL-011 before): vacation days in thousandths. */
internal data class VacationBalance(
    @field:Schema(
        description = "The days accrued, 1.25 for each full month of each cycle up to 15 a cycle, plus the approved openings' days",
    )
    val earned: Long,
    @field:Schema(description = "The `VACACION` lines of the closed runs and the `VACACION_DIAS` novedades not yet in one, in thousandths")
    val taken: Long,
    val balance: Long,
)

/** T-PRL P4, UC-PRL-005: the link to the file's benefit accounts (UC-PRL-060) with what waits for a decision. */
internal data class BenefitsLink(
    @field:Schema(description = "UC-PRL-060's endpoint for this file")
    val href: String,
    val pendingOpenings: Long,
    val pendingApplications: Long,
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
    @field:Schema(description = "T-PRL P4: 1 to 200 characters; null while empty")
    val address: String?,
    @field:Schema(description = "T-PRL P4: 1 to 30 characters")
    val phone: String?,
    @field:Schema(description = "T-PRL P4: a text (1 to 80), not a dimension")
    val department: String?,
    @field:Schema(description = "T-PRL P4: a text (1 to 80), not a dimension")
    val section: String?,
    @field:Schema(description = "T-PRL P4: 1 to 30 characters")
    val licenceNumber: String?,
    @field:Schema(description = "T-PRL P4: from 1900-01-01 and before `hireDate`")
    val birthDate: LocalDate?,
    @field:Schema(description = "T-PRL P4: 1 to 20 characters")
    val gender: String?,
    @field:Schema(description = "T-PRL P4: 1 to 60 characters")
    val nationality: String?,
    @field:Schema(description = "V338 PRL-0 (BR-PRL-070): the file may be paid overtime; true for every file that existed before")
    val overtimeAllowed: Boolean,
    @field:Schema(description = "V338 PRL-0 (BR-PRL-070): the file may be paid productivity; true for every file that existed before")
    val productivityAllowed: Boolean,
    @field:Schema(description = "V338 PRL-0 (BR-PRL-070): `AUTOMATICO` (projected by the system) or `OPERADOR` (typed monthly)")
    val isrMethod: IsrMethod,
    @field:Schema(description = "V338 PRL-0: 1 to 120 characters; given with `surnames` or not at all; null on a file opened before")
    val givenNames: String?,
    @field:Schema(description = "V338 PRL-0: 1 to 120 characters; given with `givenNames` or not at all")
    val surnames: String?,
    @field:Schema(description = "V338 PRL-0: `SI` or `NO` (`NO` admits no `licenceNumber`); null while not stated")
    val licenceStatus: LicenceStatus?,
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
    @field:Schema(description = "T-PRL P4, UC-PRL-005: the file's benefit accounts (UC-PRL-060)")
    val benefits: BenefitsLink,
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
    @field:Schema(description = "V338 PRL-0: the name column prefers `surnames, givenNames` when both are set")
    val givenNames: String?,
    val surnames: String?,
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
    val address: String?,
    val phone: String?,
    val department: String?,
    val section: String?,
    val licenceNumber: String?,
    val birthDate: LocalDate?,
    val gender: String?,
    val nationality: String?,
    @field:Schema(description = "V338 PRL-0: false when absent")
    val overtimeAllowed: Boolean?,
    @field:Schema(description = "V338 PRL-0: false when absent")
    val productivityAllowed: Boolean?,
    @field:Schema(description = "V338 PRL-0: `AUTOMATICO` (the default) or `OPERADOR`")
    val isrMethod: IsrMethod?,
    val givenNames: String?,
    @field:Schema(description = "With `givenNames` or not at all")
    val surnames: String?,
    @field:Schema(description = "`SI` or `NO`; `NO` admits no `licenceNumber`")
    val licenceStatus: LicenceStatus?,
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
    val address: String?,
    val phone: String?,
    val department: String?,
    val section: String?,
    val licenceNumber: String?,
    val birthDate: LocalDate?,
    val gender: String?,
    val nationality: String?,
    @field:Schema(description = "V338 PRL-0: never null")
    val overtimeAllowed: Boolean?,
    @field:Schema(description = "V338 PRL-0: never null")
    val productivityAllowed: Boolean?,
    @field:Schema(description = "V338 PRL-0: `AUTOMATICO` or `OPERADOR`")
    val isrMethod: IsrMethod?,
    val givenNames: String?,
    @field:Schema(description = "With `givenNames` or not at all")
    val surnames: String?,
    @field:Schema(description = "`SI` or `NO`; `NO` admits no `licenceNumber`")
    val licenceStatus: LicenceStatus?,
)

/** UC-PRL-009's body. */
internal data class TerminationRequest(
    val terminationDate: LocalDate,
    val reason: String,
)
