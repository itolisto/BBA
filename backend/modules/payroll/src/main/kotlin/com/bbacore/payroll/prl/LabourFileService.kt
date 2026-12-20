package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.tax.api.LegalParameters
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-PRL-003..005, UC-PRL-007, UC-PRL-008: the labour files and their dated salaries (BR-PRL-019, BR-PRL-020). Plain SQL under the file's lock
 * `FOR UPDATE` with a conditional update; the database's guards keep each invariant again. The employee partner is read through
 * `partners.api.Employees`, the minimum wage through `tax.api.LegalParameters` (BR-PRL-038).
 */
@Service
internal class LabourFileService(
    private val jdbc: JdbcClient,
    private val employees: Employees,
    private val dimensions: Dimensions,
    private val parameters: LegalParameters,
    private val settings: PayrollSettingsService,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val posts: PostAssignments,
    private val contracts: CustomerContracts,
    private val changes: PayChangeService,
    private val loans: PayLoanService,
    private val documents: StaffDocumentService,
    private val vacationDays: VacationDays,
) {
    internal class Row(
        val id: UUID,
        val employeeId: UUID,
        val values: FileValues,
        val terminationDate: LocalDate?,
        val terminationReason: String?,
        val status: FileStatus,
        val version: Long,
        val createdAt: java.time.Instant,
        val createdBy: UUID?,
        val updatedAt: java.time.Instant,
        val updatedBy: UUID?,
    ) {
        val code: String get() = values[FileField.EMPLOYEE_CODE] as String
        val hireDate: LocalDate get() = values[FileField.HIRE_DATE] as LocalDate
    }

    private fun today(): LocalDate = LocalDate.now(clock.withZone(GUATEMALA))

    // ---- UC-PRL-003 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun create(
        opening: FileOpening,
        session: CurrentSession,
    ): LabourFileResponse = get(open(opening, FileStatus.ACTIVO, session))

    /**
     * UC-PRL-003 (an `ACTIVO` file, the initial load) and UC-PRL-100 (an `ALTA_REGISTRADA` file, [status], BR-PRL-072): the checks, the
     * file, its opening salary and the audit event; the new file's id. A hire answers `PRL_HIRE_IDENTITY_TAKEN` where UC-PRL-003
     * answers the file-exists and not-unique errors.
     */
    internal fun open(
        opening: FileOpening,
        status: FileStatus,
        session: CurrentSession,
    ): UUID {
        val hire = status == FileStatus.ALTA_REGISTRADA
        val values = opening.values.toMutableMap()
        // A2: the company's frequency when the body gives none.
        if (values[FileField.FREQUENCY] == null) values[FileField.FREQUENCY] = settings.get().defaultFrequency.name
        if (values[FileField.PAYMENT_METHOD] == null) values[FileField.PAYMENT_METHOD] = PaymentMethod.TRANSFERENCIA.name // R-40
        // BR-PRL-070: a new file starts with both contract permissions off and the system's ISR projection.
        if (values[FileField.OVERTIME_ALLOWED] == null) values[FileField.OVERTIME_ALLOWED] = false
        if (values[FileField.PRODUCTIVITY_ALLOWED] == null) values[FileField.PRODUCTIVITY_ALLOWED] = false
        if (values[FileField.ISR_METHOD] == null) values[FileField.ISR_METHOD] = IsrMethod.AUTOMATICO.name
        val hireDate = values[FileField.HIRE_DATE] as LocalDate
        val salaryFrom = opening.salaryFrom ?: hireDate // A3
        val errors = mutableListOf<FieldError>()
        // Step 3: the partner shared until the commit, so it is not deactivated under the new file.
        val employee = employees.share(opening.employeeId)
        if (employee == null) errors += FieldError(EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        errors += shapeErrors(values)
        errors += birthErrors(values, null)
        errors += dimensionErrors(values, FileField.entries.filter { it in DIMENSIONS })
        if (salaryFrom < hireDate) errors += FieldError(SALARY_FROM, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to hireDate.toString()))
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        checkNotNull(employee)
        if (employee.status != "ACTIVO") {
            throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to employee.status)) // E3
        }
        if (exists("employee_id = :value AND status <> 'ALTA_RETIRADA'", employee.id, except = null)) {
            throw if (hire) hireTaken(CUI) else fileExists(EMPLOYEE_ID) // E4
        }
        if (exists("employee_code = :value", values[FileField.EMPLOYEE_CODE]!!, except = null)) throw fileExists(CODE)
        (values[FileField.IGSS_NUMBER] as String?)?.let {
            if (exists("igss_number = :value AND status <> 'ALTA_RETIRADA'", it, except = null)) throw igssTaken(hire)
        }
        checkMinimum(values, salaryFrom, opening.monthlySalary) // E5, E6

        val now = clock.instant()
        val id = UuidV7.generate(now)
        val columns = listOf("id", "tenant_id", "employee_id", "status", "created_at", "created_by", "updated_at", "updated_by")
        val params =
            mapOf(
                "id" to id,
                "tenant_id" to TenantContext.require(),
                "employee_id" to employee.id,
                "status" to status.name,
                "created_at" to now.toSqlTimestamp(),
                "created_by" to session.userId,
                "updated_at" to now.toSqlTimestamp(),
                "updated_by" to session.userId,
            ) + FileField.entries.associate { it.column to values[it] }
        val all = columns + FileField.entries.map { it.column }
        try {
            jdbc
                .sql("INSERT INTO payroll_employee (${all.joinToString()}) VALUES (${all.joinToString { ":$it" }})")
                .params(params)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate, hire) // E4: two requests at once, the unique index decides
        }
        insertSalary(id, salaryFrom, opening.monthlySalary, SalaryKind.INGRESO, null, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_employee.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf("employeeId" to employee.id, "employeeName" to employee.name) +
                        FileField.entries.associate { it.json to display(values[it]) } +
                        mapOf("monthlySalary" to opening.monthlySalary, "salaryFrom" to salaryFrom.toString(), "status" to status.name),
            ),
        )
        return id
    }

    // ---- UC-PRL-004 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        q: String?,
    ): LabourFileListResponse {
        val conditions = mutableListOf("f.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        request.filter(STATUS).takeIf { it.isNotEmpty() }?.let {
            conditions += "f.status = ANY(:status)"
            params["status"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(SCHEME).takeIf { it.isNotEmpty() }?.let {
            conditions += "f.scheme = ANY(:scheme)"
            params["scheme"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(FREQUENCY).takeIf { it.isNotEmpty() }?.let {
            conditions += "f.frequency = ANY(:frequency)"
            params["frequency"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(BRANCH_ID).singleOrNull()?.let {
            conditions += "f.branch_id = :branch"
            params["branch"] = UUID.fromString(it)
        }
        if (q != null) {
            // The file's code, or an employee whose name or EMP- code matches (asked of partners; hundreds per company).
            val matching = employees.idsMatching(q)
            conditions += "(translate(lower(f.employee_code), 'áéíóúü', 'aeiouu') LIKE :q ESCAPE '\\' OR f.employee_id = ANY(:matching))"
            params["q"] = like(fold(q))
            params["matching"] = SqlArrayValue("uuid", *matching.toTypedArray())
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "f.id").joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_employee f WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM payroll_employee f WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rowOf(rs) }
                .list()
        val page = rows.take(request.size)
        val names = employees.byIds(page.map { it.employeeId })
        val salaries = salariesInForce(page.map { it.id }, today())
        return LabourFileListResponse(
            items =
                page.map { row ->
                    LabourFileItem(
                        id = row.id,
                        employee = employeeOf(names[row.employeeId], row.employeeId),
                        employeeCode = row.code,
                        givenNames = row.values[FileField.GIVEN_NAMES] as String?,
                        surnames = row.values[FileField.SURNAMES] as String?,
                        scheme = PayScheme.valueOf(row.values[FileField.SCHEME] as String),
                        frequency = PayFrequency.valueOf(row.values[FileField.FREQUENCY] as String),
                        position = row.values[FileField.POSITION] as String,
                        branchId = row.values[FileField.BRANCH] as UUID,
                        hireDate = row.hireDate,
                        terminationDate = row.terminationDate,
                        status = row.status,
                        salaryInForce = salaries[row.id],
                        version = row.version,
                    )
                },
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "employeeCode" -> "f.employee_code"
                "hireDate" -> "f.hire_date"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- UC-PRL-005 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(id: UUID): LabourFileResponse {
        val row = find(id, lock = false) ?: throw notFound()
        return responseOf(row)
    }

    // ---- UC-PRL-112, UC-PRL-117: what a file change reuses (UC-PRL-006, the direct change, is retired) ---------------------------

    /**
     * UC-PRL-112, UC-PRL-117 (V338 HR-3): the file [id] locked `FOR UPDATE` as the change of a request needs it, or null when it is not a
     * file of the company; whoever calls it is in a transaction.
     */
    internal fun lockedRow(id: UUID): Row? = find(id, lock = true)

    /**
     * UC-PRL-112, UC-PRL-117: [changed] (the fields of [row] that differ, none of them `employeeCode`) checked as the retired
     * UC-PRL-006 checked a patch: the shape, the dimensions, the hire date against the salaries and the posts, the scheme against an open post; and, when
     * [minimum] is true, the minimum wage of a new work centre or activity. `VALIDATION_FAILED` carries the file's own field names.
     */
    internal fun checkPatch(
        row: Row,
        changed: FileValues,
        minimum: Boolean,
    ) {
        val merged = row.values + changed
        val errors = shapeErrors(merged, changed.keys).toMutableList()
        errors += birthErrors(merged, changed.keys)
        errors += dimensionErrors(merged, changed.keys.filter { it in DIMENSIONS })
        val salaries = salaries(row.id)
        val first = salaries.minOf { it.validFrom }
        // From 20b the guard's posts too (BR-PRL-022): no hire after the first post's start, no scheme but TURNOS while one is open.
        val assigned = if (FileField.HIRE_DATE in changed || FileField.SCHEME in changed) posts.of(row.id) else emptyList()
        val latestHire = listOfNotNull(first, assigned.minOfOrNull { it.validFrom }).min()
        if (FileField.HIRE_DATE in changed && (merged[FileField.HIRE_DATE] as LocalDate) > latestHire) {
            errors += FieldError(FileField.HIRE_DATE.json, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to latestHire.toString()))
        }
        if (FileField.SCHEME in changed && merged[FileField.SCHEME] != PayScheme.TURNOS.name && assigned.any { it.validTo == null }) {
            errors += FieldError(FileField.SCHEME.json, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        if (minimum) checkMinimumFor(row, changed)
    }

    /**
     * BR-PRL-020 (E5, E6): a new work centre or activity among [changed] against the salary in force today (or the first, while it
     * starts later) of [row]; nothing otherwise.
     */
    internal fun checkMinimumFor(
        row: Row,
        changed: FileValues,
    ) {
        if (FileField.WORK_CENTRE !in changed && FileField.ACTIVITY !in changed) return
        val salaries = salaries(row.id)
        val date = maxOf(today(), salaries.minOf { it.validFrom })
        val salary = salaries.filter { it.validFrom <= date }.maxBy { it.validFrom }
        checkMinimum(row.values + changed, date, salary.monthlySalary)
    }

    /** UC-PRL-117, UC-PRL-104 ([hire]: an Alta's correction): writes [changed] to the locked [row] and the audit event; the checks are [checkPatch]'s. */
    internal fun applyPatch(
        row: Row,
        changed: FileValues,
        hire: Boolean,
        session: CurrentSession,
    ) {
        val sets = changed.keys.map { "${it.column} = :${it.column}" }
        try {
            write(row, sets, changed.mapKeys { it.key.column }, session)
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate, hire)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_employee.update",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("employeeCode" to row.code) + changed.keys.associate { it.json to display(row.values[it]) },
                after = mapOf("employeeCode" to row.code) + changed.entries.associate { (field, value) -> field.json to display(value) },
            ),
        )
    }

    // ---- UC-PRL-009 (retired): what the authorised Baja and Alta of a run write on the file (UC-PRL-022, BR-PRL-071) ---------

    /**
     * The earliest date a Baja may end the file [fileId]: not before the hire, the latest salary row (any kind) or the latest post
     * assignment's start or end, as `payroll_employee_guard` demands (BR-PRL-019, BR-PRL-022). Null when the file is not the company's.
     */
    internal fun terminationFloor(fileId: UUID): LocalDate? =
        jdbc
            .sql(
                "SELECT greatest(f.hire_date, " +
                    "coalesce((SELECT max(s.valid_from) FROM payroll_salary s " +
                    "WHERE s.tenant_id = f.tenant_id AND s.payroll_employee_id = f.id), f.hire_date), " +
                    "coalesce((SELECT max(a.valid_from) FROM payroll_post_assignment a " +
                    "WHERE a.tenant_id = f.tenant_id AND a.payroll_employee_id = f.id), f.hire_date), " +
                    "coalesce((SELECT max(a.valid_to) FROM payroll_post_assignment a " +
                    "WHERE a.tenant_id = f.tenant_id AND a.payroll_employee_id = f.id), f.hire_date)) " +
                    "FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", fileId)
            .query(LocalDate::class.java)
            .optional()
            .orElse(null)

    /**
     * UC-PRL-022: the run's approval authorised a Baja: the locked [row] ends on [date] with [reason] (the movement's reason or
     * "Documento <reference>", BR-PRL-074), its open post assignment ending the same day first. The file's guard demands the authorised
     * Baja of the file, so whoever calls has already written the movement `AUTORIZADA`.
     */
    internal fun endByBaja(
        row: Row,
        date: LocalDate,
        reason: String,
        actor: UUID,
    ) {
        posts.of(row.id).firstOrNull { it.validTo == null }?.let { posts.end(it.id, date, actor) }
        write(
            row,
            listOf("status = :status", "termination_date = :date", "termination_reason = :reason"),
            mapOf("status" to FileStatus.BAJA.name, "date" to date, "reason" to reason),
            actor,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "payroll_employee.terminate",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("employeeCode" to row.code, "status" to row.status.name),
                after =
                    mapOf(
                        "employeeCode" to row.code,
                        "status" to FileStatus.BAJA.name,
                        "terminationDate" to date.toString(),
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
    }

    /**
     * UC-PRL-105, UC-PRL-022: a withdrawn Alta's file keeps no open post (the file is frozen `ALTA_RETIRADA`, and a post may have been
     * given to the registered hire, UC-PRL-008): the open assignment ends on its own first day, so the hire never worked a day.
     */
    internal fun endOpenPostOfWithdrawnHire(
        fileId: UUID,
        actor: UUID,
    ) {
        posts.of(fileId).firstOrNull { it.validTo == null }?.let { posts.end(it.id, it.validFrom, actor) }
    }

    /** UC-PRL-022: the run's approval authorised an Alta: the locked `ALTA_REGISTRADA` [row] becomes `ACTIVO` (BR-PRL-019). */
    internal fun activate(
        row: Row,
        actor: UUID,
    ) {
        write(row, listOf("status = :status"), mapOf("status" to FileStatus.ACTIVO.name), actor)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "payroll_employee.update",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("employeeCode" to row.code, "status" to row.status.name),
                after = mapOf("employeeCode" to row.code, "status" to FileStatus.ACTIVO.name),
            ),
        )
    }

    // ---- UC-PRL-008 ---------------------------------------------------------------------------------------------------------

    /**
     * UC-PRL-008 (BR-PRL-022): an `ACTIVO` (or, V338 HR-1, `ALTA_REGISTRADA`) `TURNOS` file's post from [validFrom], a `PUESTO` line in force with its contract on that
     * date, read under the customer's shared lock (`CustomerContracts.shareLine`); the open assignment ends the day before.
     */
    @Transactional
    fun assignPost(
        id: UUID,
        expectedVersion: Long,
        lineId: UUID,
        validFrom: LocalDate,
        session: CurrentSession,
    ): LabourFileResponse {
        val row = locked(id, expectedVersion) // E3, E5
        if (row.values[FileField.SCHEME] != PayScheme.TURNOS.name) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            CONTRACT_LINE_ID,
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf(
                                "scheme" to row.values[FileField.SCHEME],
                            ),
                        ),
                    ),
            ) // E2
        }
        val existing = posts.of(id)
        val open = existing.firstOrNull { it.validTo == null }
        val latest = existing.maxOfOrNull { it.validFrom }
        val errors =
            listOfNotNull(
                FieldError(VALID_FROM, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to row.hireDate.toString())).takeIf {
                    validFrom <
                        row.hireDate
                },
                latest?.takeIf { validFrom <= it && validFrom >= row.hireDate }?.let {
                    FieldError(VALID_FROM, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to it.plusDays(1).toString()))
                },
            )
        val line = contracts.shareLine(lineId)
        val allErrors = errors + listOfNotNull(FieldError(CONTRACT_LINE_ID, FieldErrorCode.REFERENCE_NOT_FOUND).takeIf { line == null })
        if (allErrors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = allErrors) // E2
        checkNotNull(line)
        if (!postInForce(line, validFrom)) throw ApiException(PrlErrorCode.PRL_POST_NOT_IN_FORCE) // E4
        open?.let { posts.end(it.id, validFrom.minusDays(1), session.userId) }
        posts.insert(id, line.id, validFrom, session.userId)
        write(row, emptyList(), emptyMap(), session)
        val before = open?.let { contracts.line(it.lineId) }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_employee.assign_post",
                entityType = ENTITY,
                entityId = id,
                before =
                    mapOf(
                        "employeeCode" to row.code,
                        "post" to before?.let { postName(it) },
                        "validFrom" to open?.validFrom?.toString(),
                    ),
                after = mapOf("employeeCode" to row.code, "post" to postName(line), "validFrom" to validFrom.toString()),
            ),
        )
        return get(id)
    }

    private fun postInForce(
        line: ContractLineRef,
        date: LocalDate,
    ): Boolean = line.kind == ContractLineRef.PUESTO && line.customerSegment == ContractLineRef.INSTITUCIONAL && line.inForce(date)

    private fun postName(line: ContractLineRef): String = "${line.customerCode}/${line.contractReference}/${line.number}"

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /**
     * BR-PRL-019's cross-field shape: only an administrator has a fixed rest weekday; and the frequency `MENSUAL_ANTICIPO` (BR-PRL-021,
     * T-PRL P2) is for the scheme `SALARIO_FIJO` only, so the scheme `TURNOS` with it is refused on the field that was asked to change
     * (both when both were, the frequency when only it was).
     */
    internal fun shapeErrors(
        values: FileValues,
        changed: Set<FileField>? = null,
    ): List<FieldError> {
        val advanced =
            values[FileField.FREQUENCY] == PayFrequency.MENSUAL_ANTICIPO.name && values[FileField.SCHEME] == PayScheme.TURNOS.name
        val schemeAsked = changed != null && FileField.SCHEME in changed && FileField.FREQUENCY !in changed
        // BR-PRL-070: the names come together; a licence number needs the status SI or none stated.
        val namesAsked = changed == null || FileField.GIVEN_NAMES in changed || FileField.SURNAMES in changed
        val lonelyName = (values[FileField.GIVEN_NAMES] == null) != (values[FileField.SURNAMES] == null)
        val licenceAsked = changed == null || FileField.LICENCE_STATUS in changed || FileField.LICENCE_NUMBER in changed
        return listOfNotNull(
            FieldError(FileField.REST_WEEKDAY.json, FieldErrorCode.NOT_ALLOWED_VALUE)
                .takeIf { values[FileField.SCHEME] == PayScheme.TURNOS.name && values[FileField.REST_WEEKDAY] != null },
            FieldError(
                if (values[FileField.GIVEN_NAMES] == null) FileField.GIVEN_NAMES.json else FileField.SURNAMES.json,
                FieldErrorCode.REQUIRED,
            ).takeIf { namesAsked && lonelyName },
            FieldError(
                if (changed != null && FileField.LICENCE_NUMBER in changed && FileField.LICENCE_STATUS !in changed) {
                    FileField.LICENCE_NUMBER.json
                } else {
                    FileField.LICENCE_STATUS.json
                },
                FieldErrorCode.NOT_ALLOWED_VALUE,
            ).takeIf {
                licenceAsked && values[FileField.LICENCE_STATUS] == LicenceStatus.NO.name && values[FileField.LICENCE_NUMBER] != null
            },
            FieldError(
                if (schemeAsked) FileField.SCHEME.json else FileField.FREQUENCY.json,
                FieldErrorCode.NOT_ALLOWED_VALUE,
            ).takeIf { advanced },
        )
    }

    /**
     * BR-PRL-019 (T-PRL P4): a birth date from 1900-01-01 and before the hire date, `OUT_OF_RANGE` on the field that was asked to change
     * (the hire date when only it changed, the birth date otherwise); every field on a create ([changed] null).
     */
    internal fun birthErrors(
        values: FileValues,
        changed: Set<FileField>?,
    ): List<FieldError> {
        val birth = values[FileField.BIRTH_DATE] as LocalDate? ?: return emptyList()
        val hire = values[FileField.HIRE_DATE] as LocalDate? ?: return emptyList()
        val hireOnly = changed != null && FileField.HIRE_DATE in changed && FileField.BIRTH_DATE !in changed
        return when {
            birth < MIN_BIRTH ->
                listOf(
                    FieldError(
                        FileField.BIRTH_DATE.json,
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf(
                            "min" to MIN_BIRTH.toString(),
                        ),
                    ),
                )
            birth >= hire && hireOnly ->
                listOf(FieldError(FileField.HIRE_DATE.json, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to birth.plusDays(1).toString())))
            birth >= hire ->
                listOf(FieldError(FileField.BIRTH_DATE.json, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to hire.minusDays(1).toString())))
            else -> emptyList()
        }
    }

    /** The dimension values among [fields] that are not active values of the company, read shared until the commit (BR-PRL-031). */
    internal fun dimensionErrors(
        values: FileValues,
        fields: List<FileField>,
    ): List<FieldError> {
        val asked = fields.mapNotNull { field -> (values[field] as UUID?)?.let { DIMENSIONS.getValue(field) to (field to it) } }
        if (asked.isEmpty()) return emptyList()
        val found = dimensions.findAll(asked.groupBy({ it.first }, { it.second.second }), forShare = true)
        return asked.mapNotNull { (kind, pair) ->
            val (field, id) = pair
            val value = found[kind]?.get(id)
            when {
                value == null -> FieldError(field.json, FieldErrorCode.REFERENCE_NOT_FOUND)
                !value.active -> FieldError(field.json, FieldErrorCode.REFERENCE_INACTIVE)
                else -> null
            }
        }
    }

    /** BR-PRL-020, BR-PRL-017, BR-PRL-038: [amount] not below the minimum wage of the file's centre and activity on [date]. */
    internal fun checkMinimum(
        values: FileValues,
        date: LocalDate,
        amount: Long,
    ) {
        val key = LegalParameters.minimumWageKey(values[FileField.WORK_CENTRE] as String, values[FileField.ACTIVITY] as String)
        val minimum =
            parameters.find(key, date)
                ?: throw ApiException(PrlErrorCode.PRL_LEGAL_PARAMETER_MISSING, mapOf("key" to key, "date" to date.toString()))
        if (amount < minimum.value) {
            throw ApiException(PrlErrorCode.PRL_SALARY_BELOW_MINIMUM, mapOf("minimum" to minimum.value, "key" to key))
        }
    }

    internal fun insertSalary(
        fileId: UUID,
        validFrom: LocalDate,
        amount: Long,
        kind: SalaryKind,
        reason: String?,
        session: CurrentSession,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason, created_at, " +
                    "created_by) VALUES (:id, :tenant, :file, :from, :amount, :kind, :reason, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("from", validFrom)
            .param("amount", amount)
            .param("kind", kind.name)
            .param("reason", reason)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
    }

    /**
     * UC-PRL-100, UC-PRL-104: the checks of a hire's file fields that need the database: the shape, the birth date and the dimensions
     * (BR-PRL-019, BR-PRL-031, BR-PRL-070), every field on [changed] null (a whole Alta) or only the ones that changed.
     */
    internal fun hireErrors(
        values: FileValues,
        changed: Set<FileField>?,
    ): List<FieldError> =
        shapeErrors(values, changed) + birthErrors(values, changed) +
            dimensionErrors(values, (changed ?: FileField.entries.toSet()).filter { it in DIMENSIONS })

    /** BR-PRL-072: whether a file other than [except] (a withdrawn Alta's excepted) holds the IGSS affiliation [igss]. */
    internal fun igssHeldByAnother(
        igss: String,
        except: UUID?,
    ): Boolean = exists("igss_number = :value AND status <> 'ALTA_RETIRADA'", igss, except)

    /** UC-PRL-104, UC-PRL-107: the file [id] unlocked, or null when it is not the company's. */
    internal fun rowOf(id: UUID): Row? = find(id, lock = false)

    /** UC-PRL-105: the status of the locked [row] (a withdrawn Alta's file, `ALTA_RETIRADA`), its version going up with it. */
    internal fun changeStatus(
        row: Row,
        status: FileStatus,
        session: CurrentSession,
    ) = write(row, listOf("status = :status"), mapOf("status" to status.name), session)

    /** The same, written by the user [actor] (a held case's withdrawal of an Alta, UC-PRL-022). */
    internal fun changeStatus(
        row: Row,
        status: FileStatus,
        actor: UUID,
    ) = write(row, listOf("status = :status"), mapOf("status" to status.name), actor)

    /**
     * UC-PRL-104: the opening salary of an `ALTA_REGISTRADA` file corrected to [validFrom] and [amount] (the database's guard allows
     * nothing else). The file is locked; whoever calls orders it against the hire date's change (a later hire first moves the salary).
     */
    internal fun correctOpeningSalary(
        fileId: UUID,
        validFrom: LocalDate,
        amount: Long,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_salary SET valid_from = :from, monthly_salary = :amount " +
                        "WHERE tenant_id = :tenant AND payroll_employee_id = :file AND kind = 'INGRESO'",
                ).param("from", validFrom)
                .param("amount", amount)
                .param("tenant", TenantContext.require())
                .param("file", fileId)
                .update()
        check(updated == 1) { "an Alta's file holds one opening salary" }
    }

    /**
     * The monthly salary of [fileId] in force on [date] (the latest start on or before it), or its opening salary when none has
     * started yet (a hire dated after [date]): the bound of a suspension's backed adjustment (BR-PRL-073).
     */
    internal fun salaryInForce(
        fileId: UUID,
        date: LocalDate,
    ): Long = salariesInForce(listOf(fileId), date)[fileId] ?: openingSalary(fileId).second

    /** The opening salary of [fileId]: its date and amount. */
    internal fun openingSalary(fileId: UUID): Pair<LocalDate, Long> =
        jdbc
            .sql(
                "SELECT valid_from, monthly_salary FROM payroll_salary WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                    "AND kind = 'INGRESO'",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ -> rs.getObject("valid_from", LocalDate::class.java) to rs.getLong("monthly_salary") }
            .single()

    private fun write(
        row: Row,
        sets: List<String>,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) = write(row, sets, params, session.userId)

    private fun write(
        row: Row,
        sets: List<String>,
        params: Map<String, Any?>,
        actor: UUID,
    ) {
        val all = sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1")
        val updated =
            jdbc
                .sql("UPDATE payroll_employee SET ${all.joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version")
                .params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to actor,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the file was locked, so the conditional update must find it" }
    }

    private fun locked(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // UC-PRL-008 (V338 HR-1): a guard's post is an operation, not pay, so a registered hire takes one too.
        if (row.status != FileStatus.ACTIVO && row.status != FileStatus.ALTA_REGISTRADA) {
            throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to row.status.name))
        }
        return row
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rowOf(rs) }
            .optional()
            .orElse(null)

    private fun salaries(fileId: UUID): List<SalaryItem> =
        jdbc
            .sql(
                "SELECT s.valid_from, s.monthly_salary, s.kind, s.reason, s.created_by, s.created_at, " +
                    "(SELECT c.id FROM payroll_pay_change c WHERE c.tenant_id = s.tenant_id AND " +
                    "c.payroll_employee_id = s.payroll_employee_id " +
                    "AND c.kind = 'SUELDO' AND c.status = 'APROBADO' AND c.effective_from = s.valid_from) AS change_id " +
                    "FROM payroll_salary s WHERE s.tenant_id = :tenant AND s.payroll_employee_id = :file AND s.kind <> 'CASO' ORDER BY s.valid_from DESC",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ ->
                SalaryItem(
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    monthlySalary = rs.getLong("monthly_salary"),
                    kind = SalaryKind.valueOf(rs.getString("kind")),
                    reason = rs.getString("reason"),
                    setBy = rs.getObject("created_by", UUID::class.java),
                    setAt = rs.instant("created_at"),
                    changeId = rs.getObject("change_id", UUID::class.java),
                )
            }.list()

    /** The salary in force on [date] of each file: the latest start on or before it, read by the file's unique index. */
    private fun salariesInForce(
        fileIds: List<UUID>,
        date: LocalDate,
    ): Map<UUID, Long> {
        if (fileIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT DISTINCT ON (payroll_employee_id) payroll_employee_id, monthly_salary FROM payroll_salary " +
                    "WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:ids) AND valid_from <= :date AND kind <> 'CASO' " +
                    "ORDER BY payroll_employee_id, valid_from DESC",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *fileIds.toTypedArray()))
            .param("date", date)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("monthly_salary") }
            .list()
            .toMap()
    }

    private fun responseOf(row: Row): LabourFileResponse {
        val today = today()
        val salaries = salaries(row.id)
        val employee = employees.find(row.employeeId)
        // BR-PRL-049 (T-PRL P4): 1.25 days per full month of each cycle up to 15, to today or the termination, plus the approved
        // openings' days; taken: the VACACION lines of the closed runs and the VACACION_DIAS novedades not yet in one.
        val until = row.terminationDate?.let { minOf(it, today) } ?: today
        val earned = vacationDays.earned(row.id, row.hireDate, until)
        val taken = vacationDays.taken(row.id, null)
        return LabourFileResponse(
            id = row.id,
            employee = employeeOf(employee, row.employeeId),
            employeeCode = row.code,
            scheme = PayScheme.valueOf(row.values[FileField.SCHEME] as String),
            frequency = PayFrequency.valueOf(row.values[FileField.FREQUENCY] as String),
            position = row.values[FileField.POSITION] as String,
            hireDate = row.hireDate,
            terminationDate = row.terminationDate,
            terminationReason = row.terminationReason,
            workCentre = WorkCentre.valueOf(row.values[FileField.WORK_CENTRE] as String),
            activity = WorkActivity.valueOf(row.values[FileField.ACTIVITY] as String),
            igssNumber = row.values[FileField.IGSS_NUMBER] as String?,
            restWeekday = row.values[FileField.REST_WEEKDAY] as Int?,
            branchId = row.values[FileField.BRANCH] as UUID,
            costCentreId = row.values[FileField.COST_CENTRE] as UUID?,
            businessLineId = row.values[FileField.BUSINESS_LINE] as UUID?,
            projectId = row.values[FileField.PROJECT] as UUID?,
            paymentMethod = PaymentMethod.valueOf(row.values[FileField.PAYMENT_METHOD] as String),
            address = row.values[FileField.ADDRESS] as String?,
            phone = row.values[FileField.PHONE] as String?,
            department = row.values[FileField.DEPARTMENT] as String?,
            section = row.values[FileField.SECTION] as String?,
            licenceNumber = row.values[FileField.LICENCE_NUMBER] as String?,
            birthDate = row.values[FileField.BIRTH_DATE] as LocalDate?,
            gender = row.values[FileField.GENDER] as String?,
            nationality = row.values[FileField.NATIONALITY] as String?,
            overtimeAllowed = row.values[FileField.OVERTIME_ALLOWED] as Boolean,
            productivityAllowed = row.values[FileField.PRODUCTIVITY_ALLOWED] as Boolean,
            isrMethod = IsrMethod.valueOf(row.values[FileField.ISR_METHOD] as String),
            givenNames = row.values[FileField.GIVEN_NAMES] as String?,
            surnames = row.values[FileField.SURNAMES] as String?,
            licenceStatus = (row.values[FileField.LICENCE_STATUS] as String?)?.let { LicenceStatus.valueOf(it) },
            status = row.status,
            salaryInForce = salaries.firstOrNull { it.validFrom <= today }?.monthlySalary,
            salaries = salaries,
            postAssignments = posts.views(posts.of(row.id)),
            vacation = VacationBalance(earned, taken, earned - taken),
            pendingChange = changes.pendingChange(row.id),
            concepts = changes.conceptsInForce(row.id, today),
            loans = loans.ofFile(row.id),
            pendingDocuments = documents.pendingCount(row.id),
            benefits = benefitsLink(row.id),
            version = row.version,
            createdAt = row.createdAt,
            createdBy = row.createdBy,
            updatedAt = row.updatedAt,
            updatedBy = row.updatedBy,
        )
    }

    /** UC-PRL-005 (T-PRL P4): the link to UC-PRL-060 with the file's `PENDIENTE` openings and applications. */
    private fun benefitsLink(fileId: UUID): BenefitsLink {
        val pending =
            jdbc
                .sql(
                    "SELECT (SELECT count(*) FROM payroll_benefit_opening WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                        "AND status = 'PENDIENTE') AS openings, " +
                        "(SELECT count(*) FROM payroll_benefit_application WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                        "AND status = 'PENDIENTE') AS applications",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .query { rs, _ -> rs.getLong("openings") to rs.getLong("applications") }
                .single()
        return BenefitsLink("${LabourFileController.PATH}/$fileId/benefits", pending.first, pending.second)
    }

    private fun employeeOf(
        ref: EmployeeRef?,
        id: UUID,
    ): FileEmployee {
        checkNotNull(ref) { "employee $id: a file's partner is never deleted" }
        return FileEmployee(ref.id, ref.code, ref.name, ref.status)
    }

    private fun rowOf(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            employeeId = rs.getObject("employee_id", UUID::class.java),
            values =
                FileField.entries.associateWith { field ->
                    when (field) {
                        FileField.HIRE_DATE, FileField.BIRTH_DATE -> rs.getObject(field.column, LocalDate::class.java)
                        FileField.REST_WEEKDAY -> rs.getObject(field.column)?.let { (it as Number).toInt() }
                        FileField.OVERTIME_ALLOWED, FileField.PRODUCTIVITY_ALLOWED -> rs.getBoolean(field.column)
                        in DIMENSIONS -> rs.getObject(field.column, UUID::class.java)
                        else -> rs.getString(field.column)
                    }
                },
            terminationDate = rs.getObject("termination_date", LocalDate::class.java),
            terminationReason = rs.getString("termination_reason"),
            status = FileStatus.valueOf(rs.getString("status")),
            version = rs.getLong("version"),
            createdAt = rs.instant("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.instant("updated_at"),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** Whether another file of the company matches [condition] (a constant text; the value is bound). */
    private fun exists(
        condition: String,
        value: Any,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM payroll_employee WHERE tenant_id = :tenant AND $condition AND id IS DISTINCT FROM :except)")
            .param("tenant", TenantContext.require())
            .param("value", value)
            .param("except", except)
            .query(Boolean::class.java)
            .single()

    internal fun duplicateOf(
        duplicate: DuplicateKeyException,
        hire: Boolean,
    ): ApiException {
        val message = duplicate.mostSpecificCause.message ?: ""
        return when {
            message.contains("payroll_employee_employee_uq") -> if (hire) hireTaken(CUI) else fileExists(EMPLOYEE_ID)
            message.contains("payroll_employee_code_uq") -> fileExists(CODE)
            message.contains("payroll_employee_igss_uq") -> igssTaken(hire)
            else -> throw duplicate
        }
    }

    private fun hireTaken(field: String) = ApiException(PrlErrorCode.PRL_HIRE_IDENTITY_TAKEN, mapOf("field" to field))

    /** BR-PRL-072: the IGSS affiliation is unique among the company's files: a hire answers its own error, the others a field error. */
    private fun igssTaken(hire: Boolean): ApiException =
        if (hire) {
            hireTaken(IGSS_NUMBER)
        } else {
            ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(IGSS_NUMBER, FieldErrorCode.NOT_UNIQUE)),
            )
        }

    private fun fileExists(field: String) = ApiException(PrlErrorCode.PRL_EMPLOYEE_FILE_EXISTS, mapOf("field" to field))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun display(value: Any?): Any? =
        when (value) {
            null -> null
            is LocalDate, is UUID -> value.toString()
            else -> value
        }

    companion object {
        const val ENTITY = "payroll_employee"
        const val EMPLOYEE_ID = "employeeId"
        const val CODE = "employeeCode"
        const val CUI = "cui"
        const val IGSS_NUMBER = "igssNumber"
        const val SALARY_FROM = "salaryFrom"
        const val VALID_FROM = "validFrom"
        const val CONTRACT_LINE_ID = "contractLineId"
        const val STATUS = "status"
        const val SCHEME = "scheme"
        const val FREQUENCY = "frequency"
        const val BRANCH_ID = "branchId"
        val MIN_BIRTH: LocalDate = LocalDate.of(1900, 1, 1)
        val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
        val DIMENSIONS =
            mapOf(
                FileField.BRANCH to DimensionKind.BRANCH,
                FileField.COST_CENTRE to DimensionKind.COST_CENTER,
                FileField.BUSINESS_LINE to DimensionKind.BUSINESS_LINE,
                FileField.PROJECT to DimensionKind.PROJECT,
            )
        const val COLUMNS =
            "f.id, f.employee_id, f.employee_code, f.scheme, f.frequency, f.position, f.hire_date, f.termination_date, " +
                "f.termination_reason, f.work_centre, f.activity, f.igss_number, f.rest_weekday, f.branch_id, f.cost_centre_id, " +
                "f.business_line_id, f.project_id, f.payment_method, f.address, f.phone, f.department, f.section, f.licence_number, " +
                "f.birth_date, f.gender, f.nationality, f.overtime_allowed, f.productivity_allowed, f.isr_method, f.given_names, " +
                "f.surnames, f.licence_status, f.status, f.version, f.created_at, f.created_by, f.updated_at, f.updated_by"

        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')

        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
    }
}
