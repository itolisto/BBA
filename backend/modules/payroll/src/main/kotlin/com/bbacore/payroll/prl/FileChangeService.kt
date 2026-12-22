package com.bbacore.payroll.prl

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.audit.api.namedPerson
import com.bbacore.audit.api.namedPersonOrNull
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-112..119 (BR-PRL-077, BR-PRL-078, BR-PRL-079): the file-change requests. A request is proposed by one person and authorised,
 * returned or closed by another in a `PAYROLL_FILE_CHANGE` round of one step; authorising applies the change at once to the file, the
 * employee record (`partners.api.Employees`) and the settings. Plain SQL under locks taken in one order: the request, its round (the
 * engine's step), the file, the employee record, the settings row; the database's guard (`V20261219046000__prl_file_changes`) keeps
 * each status tied to its round again.
 */
@Service
internal class FileChangeService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val audit: AuditWriter,
    private val employees: Employees,
    private val files: LabourFileService,
    private val settings: PayrollSettingsService,
    private val numbers: NumberSequences,
    private val mapper: JsonMapper,
    private val clock: Clock,
    private val actors: ActorDirectory,
) {
    private class Change(
        val id: UUID,
        val number: String,
        val employeeId: UUID,
        val partnerId: UUID,
        val employeeCode: String,
        val scope: FileChangeScope,
        val before: Map<String, Any?>,
        val after: Map<String, Any?>,
        val support: String?,
        val status: FileChangeStatus,
        val roundId: UUID?,
        val revision: Int,
        val decisionNote: String?,
        val proposedBy: UUID,
        val decidedBy: UUID?,
        val decidedAt: java.time.Instant?,
        val version: Long,
        val createdAt: java.time.Instant,
        val createdBy: UUID?,
        val updatedAt: java.time.Instant,
        val updatedBy: UUID?,
    )

    /** What a request changes once checked: the changed fields as they were seen and as asked, and the file's own part of them. */
    private class Plan(
        val before: ChangeValues,
        val after: ChangeValues,
        val file: FileValues,
    )

    // ---- UC-PRL-112 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun propose(
        fileId: UUID,
        input: FileChangeInput,
        session: CurrentSession,
    ): FileChangeResponse {
        val row = files.lockedRow(fileId) ?: throw notFound() // E9
        requireActive(row) // E3
        openOf(fileId, input.scope)?.let { throw open(it) } // E4
        val plan = plan(row, input) // E2, E5, E6
        if (!input.draft) sendChecks(row, input.scope, plan, except = null) // E4, E7, E8
        val id = UuidV7.generate(clock.instant())
        val number = numbers.next(SERIES, LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)).year)
        val roundId = if (input.draft) null else approvals.submit(Subject(SubjectType.PAYROLL_FILE_CHANGE, id), session.userId).id
        val now = clock.instant().toSqlTimestamp()
        try {
            jdbc
                .sql(
                    "INSERT INTO payroll_file_change (id, tenant_id, number, payroll_employee_id, scope, before, after, support, status, " +
                        "round_id, revision, proposed_by, created_at, created_by, updated_at, updated_by) VALUES " +
                        "(:id, :tenant, :number, :file, :scope, CAST(:before AS jsonb), CAST(:after AS jsonb), :support, :status, " +
                        ":round, 1, :user, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("number", number)
                .param("file", fileId)
                .param("scope", input.scope.name)
                .param("before", jsonOf(plan.before))
                .param("after", jsonOf(plan.after))
                .param("support", input.support)
                .param("status", if (input.draft) "BORRADOR" else "PENDIENTE")
                .param("round", roundId)
                .param("user", session.userId)
                .param("now", now)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate, fileId, input.scope)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = if (input.draft) "payroll_file_change.draft" else "payroll_file_change.propose",
                entityType = ENTITY,
                entityId = id,
                after = auditOf(number, row.code, input.scope, plan),
            ),
        )
        return read(id, session)
    }

    // ---- UC-PRL-113 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        input: FileChangeInput,
        session: CurrentSession,
    ): FileChangeResponse {
        val change = lockChange(id) ?: throw notFound() // E6
        requireProposer(change, session) // E1
        if (change.status !in CORRECTABLE) throw statusInvalid(change.status) // E3
        versionCheck(change, expectedVersion) // E4
        if (input.draft && change.status != FileChangeStatus.BORRADOR) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DRAFT, FieldErrorCode.NOT_ALLOWED_VALUE)),
            ) // E2
        }
        val row = checkNotNull(files.lockedRow(change.employeeId)) { "a request's file is never deleted" }
        requireActive(row) // E5
        val plan = plan(row, input) // E2, E5
        val now = clock.instant().toSqlTimestamp()
        if (input.draft) {
            // A1: the draft saved in place, at the same revision.
            updateRow(
                "UPDATE payroll_file_change SET before = CAST(:before AS jsonb), after = CAST(:after AS jsonb), support = :support, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                change,
                session,
                now,
                mapOf("before" to jsonOf(plan.before), "after" to jsonOf(plan.after), "support" to input.support),
            )
            auditUpdate("payroll_file_change.update", change, input.scope, plan, session)
            return read(id, session)
        }
        sendChecks(row, change.scope, plan, except = id) // E5
        keepRevision(change, session, now)
        val round = approvals.submit(Subject(SubjectType.PAYROLL_FILE_CHANGE, id), session.userId)
        try {
            updateRow(
                "UPDATE payroll_file_change SET before = CAST(:before AS jsonb), after = CAST(:after AS jsonb), support = :support, " +
                    "status = 'PENDIENTE', round_id = :round, revision = revision + 1, decision_note = NULL, decided_by = NULL, " +
                    "decided_at = NULL, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                change,
                session,
                now,
                mapOf("before" to jsonOf(plan.before), "after" to jsonOf(plan.after), "support" to input.support, "round" to round.id),
            )
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate, change.employeeId, change.scope)
        }
        auditUpdate("payroll_file_change.send", change, input.scope, plan, session)
        return read(id, session)
    }

    // ---- UC-PRL-114 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): FileChangeResponse {
        val change = lockChange(id) ?: throw notFound() // E3
        requireProposer(change, session) // E1
        if (change.status != FileChangeStatus.BORRADOR) throw statusInvalid(change.status) // E2
        versionCheck(change, expectedVersion) // E3
        updateRow(
            "UPDATE payroll_file_change SET status = 'DESCARTADA', updated_at = :now, updated_by = :user, version = version + 1 " +
                "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            change,
            session,
            clock.instant().toSqlTimestamp(),
            emptyMap(),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_file_change.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to FileChangeStatus.BORRADOR.name),
                after = mapOf("number" to change.number, "status" to FileChangeStatus.DESCARTADA.name),
            ),
        )
        return read(id, session)
    }

    // ---- UC-PRL-117 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        note: String?,
        session: CurrentSession,
    ): FileChangeResponse {
        val change = lockChange(id) ?: throw notFound() // E5
        if (change.status != FileChangeStatus.PENDIENTE) throw statusInvalid(change.status) // E3
        versionCheck(change, expectedVersion) // E5
        // E4: the proposer is barred by the engine, an administrator included.
        approvals.approve(checkNotNull(change.roundId), session.userId)
        val row = checkNotNull(files.lockedRow(change.employeeId)) { "a request's file is never deleted" }
        requireActive(row) // E6
        val ref = checkNotNull(employees.lock(row.employeeId)) { "a file's employee is never deleted" }
        val before = typed(change.before)
        val after = typed(change.after)
        val current = currentOf(row, ref, settings.get().employerIgssNumber)
        val stale = after.keys.filter { !sameValue(it, before[it], current[it]) }
        if (stale.isNotEmpty()) throw staleOf(stale) // E7
        if (ChangeField.runLocked(change.scope, after.keys)) liveRunPast(row)?.let { throw runLocked(it) } // E8
        val fileValues = fileValuesOf(after)
        val errors = validationErrors(row, ref, after, fileValues, current)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        files.checkMinimumFor(row, fileValues) // E9
        apply(row, ref, after, fileValues, change, session)
        val now = clock.instant().toSqlTimestamp()
        updateRow(
            "UPDATE payroll_file_change SET status = 'AUTORIZADA', decided_by = :user, decided_at = :now, decision_note = :note, " +
                "updated_at = :now, updated_by = :user, version = version + 1 " +
                "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            change,
            session,
            now,
            mapOf("note" to note),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_file_change.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to FileChangeStatus.PENDIENTE.name, "values" to maskedAudit(before)),
                after =
                    mapOf(
                        "number" to change.number,
                        "employeeCode" to row.code,
                        "scope" to change.scope.name,
                        "status" to FileChangeStatus.AUTORIZADA.name,
                        "values" to maskedAudit(after),
                    ),
            ),
        )
        return read(id, session)
    }

    // ---- UC-PRL-118, UC-PRL-119 ---------------------------------------------------------------------------------------------

    /** UC-PRL-118 (to [FileChangeStatus.DEVUELTA]) and UC-PRL-119 (to [FileChangeStatus.NO_AUTORIZADA]); [note] is checked. */
    @Transactional
    fun decide(
        id: UUID,
        expectedVersion: Long,
        status: FileChangeStatus,
        note: String,
        session: CurrentSession,
    ): FileChangeResponse {
        require(status == FileChangeStatus.DEVUELTA || status == FileChangeStatus.NO_AUTORIZADA)
        val change = lockChange(id) ?: throw notFound() // E6
        if (change.status != FileChangeStatus.PENDIENTE) throw statusInvalid(change.status) // E4
        versionCheck(change, expectedVersion) // E6
        approvals.reject(checkNotNull(change.roundId), session.userId, note) // E5: the proposer is barred by the engine
        files.lockedRow(change.employeeId)
        updateRow(
            "UPDATE payroll_file_change SET status = '${status.name}', decided_by = :user, decided_at = :now, decision_note = :note, " +
                "updated_at = :now, updated_by = :user, version = version + 1 " +
                "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            change,
            session,
            clock.instant().toSqlTimestamp(),
            mapOf("note" to note),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = if (status == FileChangeStatus.DEVUELTA) "payroll_file_change.return" else "payroll_file_change.close",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to FileChangeStatus.PENDIENTE.name),
                after = mapOf("number" to change.number, "scope" to change.scope.name, "status" to status.name, "note" to note),
            ),
        )
        return read(id, session)
    }

    // ---- UC-PRL-115, UC-PRL-116 ---------------------------------------------------------------------------------------------

    class Filter(
        val statuses: List<String>,
        val scopes: List<String>,
        val employeeId: UUID?,
    )

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: Filter,
        session: CurrentSession,
    ): FileChangeListResponse {
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "c.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.statuses.toTypedArray())
        }
        if (filter.scopes.isNotEmpty()) {
            conditions += "c.scope = ANY(:scopes)"
            params["scopes"] = SqlArrayValue("text", *filter.scopes.toTypedArray())
        }
        filter.employeeId?.let {
            conditions += "c.payroll_employee_id = :employee"
            params["employee"] = it
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "c.id").joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_file_change c WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("$SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> changeOf(rs) }
                .list()
        val page = rows.take(request.size)
        val names = actors.namesOf(page.flatMap { listOfNotNull(it.proposedBy, it.decidedBy) }.toSet())
        return FileChangeListResponse(
            page.map { responseOf(it, session, emptyList(), emptyList(), names) },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): FileChangeResponse = read(id, session)

    /** The scope of the request [id], so a body can be read against it (UC-PRL-113); `RESOURCE_NOT_FOUND` when it is not the company's. */
    @Transactional(readOnly = true)
    fun scopeOf(id: UUID): FileChangeScope =
        jdbc
            .sql("SELECT scope FROM payroll_file_change WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .map { FileChangeScope.valueOf(it) }
            .orElseThrow { notFound() }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "createdAt" -> "c.created_at"
                "number" -> "c.number"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- checks -------------------------------------------------------------------------------------------------------------

    /**
     * BR-PRL-077: the request's changed fields, after the checks of the body against the file: each changed value valid as UC-PRL-003
     * and UC-SUP-013 take it (E2), the seen values still in force (E5) and something to change (E6). Nothing is written.
     */
    private fun plan(
        row: LabourFileService.Row,
        input: FileChangeInput,
    ): Plan {
        val ref = checkNotNull(employees.find(row.employeeId)) { "a file's employee is never deleted" }
        val current = currentOf(row, ref, if (ChangeField.EMPLOYER_IGSS_NUMBER in input.after) settings.get().employerIgssNumber else null)
        val changed = input.after.filter { (field, value) -> current[field] != value }
        val fileValues = fileValuesOf(changed)
        val errors = validationErrors(row, ref, changed, fileValues, current)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        val stale = input.after.keys.filter { !sameValue(it, input.before[it], current[it]) }
        if (stale.isNotEmpty()) throw staleOf(stale) // E5
        if (changed.isEmpty()) throw ApiException(PrlErrorCode.PRL_FILE_CHANGE_NO_CHANGE) // E6
        return Plan(changed.keys.associateWith { input.before[it] }, changed, fileValues)
    }

    /** What a request needs when it is sent, a draft aside: the single employer-number change (E4), the run lock (E7), the minimum (E8). */
    private fun sendChecks(
        row: LabourFileService.Row,
        scope: FileChangeScope,
        plan: Plan,
        except: UUID?,
    ) {
        if (ChangeField.EMPLOYER_IGSS_NUMBER in plan.after) {
            pendingEmployerChange(except)?.let { throw open(it) }
        }
        if (ChangeField.runLocked(scope, plan.after.keys)) liveRunPast(row)?.let { throw runLocked(it) }
        files.checkMinimumFor(row, plan.file)
    }

    /**
     * E2: the errors of [changed] named `after.<field>`: the file's own checks of UC-PRL-003 (shape, dimensions, birth and hire dates,
     * the scheme against a post), the bank details coming together once merged, and the employee's name within its 200 characters.
     */
    private fun validationErrors(
        row: LabourFileService.Row,
        ref: EmployeeRef,
        changed: ChangeValues,
        fileValues: FileValues,
        current: ChangeValues,
    ): List<FieldError> {
        val errors = mutableListOf<FieldError>()
        if (fileValues.isNotEmpty()) {
            try {
                files.checkPatch(row, fileValues, minimum = false)
            } catch (refused: ApiException) {
                if (refused.errorCode != GenericErrorCode.VALIDATION_FAILED) throw refused
                errors += refused.fieldErrors.map { FieldError(AFTER + it.field, it.code, it.params) }
            }
        }
        if (changed.keys.any { it.bank }) {
            val merged = ChangeField.entries.filter { it.bank }.associateWith { if (it in changed) changed[it] else current[it] }
            if (merged.values.any { it == null } && merged.values.any { it != null }) {
                errors +=
                    merged.filterValues { it == null }.keys.map { FieldError(AFTER + it.json, FieldErrorCode.REQUIRED) }
            }
        }
        if (ChangeField.GIVEN_NAMES in changed || ChangeField.SURNAMES in changed) {
            val name = nameOf(row.values + fileValues, ref)
            if (name.length > MAX_EMPLOYEE_NAME) {
                errors += FieldError(AFTER + ChangeField.GIVEN_NAMES.json, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_EMPLOYEE_NAME))
            }
        }
        return errors
    }

    /** The employee record's name: the file's names joined, or the record's own while the file has none. */
    private fun nameOf(
        file: FileValues,
        ref: EmployeeRef,
    ): String {
        val given = file[FileField.GIVEN_NAMES] as String?
        val surnames = file[FileField.SURNAMES] as String?
        return if (given != null && surnames != null) "$given $surnames" else ref.name
    }

    /** A live ordinary or advance run of the file's frequency whose period contains today and is past `BORRADOR`, or null (BR-PRL-077). */
    private fun liveRunPast(row: LabourFileService.Row): UUID? =
        jdbc
            .sql(
                "SELECT r.id FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = :tenant AND r.frequency = :frequency AND r.kind IN ('ORDINARIA', 'ANTICIPO') " +
                    "AND r.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') " +
                    "AND p.start_date <= :today AND p.end_date >= :today ORDER BY r.id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("frequency", row.values[FileField.FREQUENCY] as String)
            .param("today", LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)))
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun openOf(
        fileId: UUID,
        scope: FileChangeScope,
    ): UUID? =
        jdbc
            .sql(
                "SELECT id FROM payroll_file_change WHERE tenant_id = :tenant AND payroll_employee_id = :file AND scope = :scope " +
                    "AND status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA') ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("scope", scope.name)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun pendingEmployerChange(except: UUID?): UUID? =
        jdbc
            .sql(
                "SELECT id FROM payroll_file_change WHERE tenant_id = :tenant AND status = 'PENDIENTE' AND scope = 'IDENTIDAD' " +
                    "AND jsonb_exists(after, '${ChangeField.EMPLOYER_IGSS_KEY}') AND id IS DISTINCT FROM :except ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("except", except)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    // ---- applying -----------------------------------------------------------------------------------------------------------

    /**
     * UC-PRL-117: writes the checked change: the file, the employee record's name and CUI, the bank details (set as the proposer, then
     * verified as the approver when UC-SUP-014 allows it) and the settings' employer number.
     */
    private fun apply(
        row: LabourFileService.Row,
        ref: EmployeeRef,
        after: ChangeValues,
        fileValues: FileValues,
        change: Change,
        session: CurrentSession,
    ) {
        if (fileValues.isNotEmpty()) files.applyPatch(row, fileValues, false, session)
        if (ChangeField.GIVEN_NAMES in after || ChangeField.SURNAMES in after || ChangeField.CUI in after) {
            val name = nameOf(row.values + fileValues, ref)
            val cui = after[ChangeField.CUI] as String? ?: ref.cui
            try {
                employees.updateIdentity(ref.id, name, cui, session.userId)
            } catch (refused: ApiException) {
                // E2: the employee record's own checks (a CUI another employee has) named as the request's fields.
                if (refused.errorCode != GenericErrorCode.VALIDATION_FAILED) throw refused
                val renamed =
                    refused.fieldErrors.map {
                        FieldError(
                            AFTER +
                                if (it.field ==
                                    "name"
                                ) {
                                    "givenNames"
                                } else {
                                    it.field
                                },
                            it.code,
                            it.params,
                        )
                    }
                throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = renamed)
            }
        }
        if (after.keys.any { it.bank }) {
            val merged = ChangeField.entries.filter { it.bank }.associateWith { if (it in after) after[it] else bankValue(ref, it) }
            val details = ChangeValuesReader.bankOf(merged)
            employees.setBank(ref.id, details, change.proposedBy)
            // Verified only when the approved change itself carried the account number (the approver saw the whole new number) and
            // the approver holds `employee.verify`; BR-SUP-023's bars (the employee's own user, who set the details) still apply.
            if (details != null && ChangeField.BANK_ACCOUNT_NUMBER in after) {
                employees.verifyBank(ref.id, session.userId, "employee.verify" in session.permissions)
            }
        }
        if (ChangeField.EMPLOYER_IGSS_NUMBER in after) {
            settings.setEmployerIgss(after[ChangeField.EMPLOYER_IGSS_NUMBER] as String?, session)
        }
    }

    // ---- values -------------------------------------------------------------------------------------------------------------

    /** The values in force of every field of the file change: the file's, the employee record's and the settings' ([employer]). */
    private fun currentOf(
        row: LabourFileService.Row,
        ref: EmployeeRef,
        employer: String?,
    ): ChangeValues =
        ChangeField.entries.associateWith { field ->
            when {
                field.file != null -> row.values[field.file]
                field == ChangeField.CUI -> ref.cui
                field == ChangeField.EMPLOYER_IGSS_NUMBER -> employer
                else -> bankValue(ref, field)
            }
        }

    private fun bankValue(
        ref: EmployeeRef,
        field: ChangeField,
    ): String? =
        when (field) {
            ChangeField.BANK_NAME -> ref.bankName
            ChangeField.BANK_ACCOUNT_TYPE -> ref.bankAccountType
            ChangeField.BANK_ACCOUNT_NUMBER -> ref.bankAccountNumber
            else -> error("not a bank field")
        }

    private fun fileValuesOf(values: ChangeValues): FileValues =
        values.entries.filter { it.key.file != null }.associate { checkNotNull(it.key.file) to it.value }

    /** The typed values of a stored JSON object (dates, ids and the weekday read back from their JSON form). */
    private fun typed(json: Map<String, Any?>): ChangeValues =
        ChangeField.entries.filter { json.containsKey(it.json) }.associateWith { field ->
            val raw = json[field.json]
            when (field.file) {
                null -> raw
                FileField.HIRE_DATE, FileField.BIRTH_DATE -> raw?.let { LocalDate.parse(it as String) }
                FileField.REST_WEEKDAY -> (raw as Number?)?.toInt()
                FileField.BRANCH, FileField.COST_CENTRE, FileField.BUSINESS_LINE, FileField.PROJECT ->
                    raw?.let {
                        UUID.fromString(
                            it as String,
                        )
                    }
                else -> raw
            }
        }

    private fun jsonOf(values: ChangeValues): String =
        mapper.writeValueAsString(values.entries.associate { it.key.json to ChangeValuesReader.json(it.value) })

    // ---- reads --------------------------------------------------------------------------------------------------------------

    private fun read(
        id: UUID,
        session: CurrentSession,
    ): FileChangeResponse {
        val change = find(id, lock = false) ?: throw notFound()
        val revisions =
            jdbc
                .sql(
                    "SELECT revision, snapshot::text AS snapshot, note, recorded_by, recorded_at FROM payroll_request_revision " +
                        "WHERE tenant_id = :tenant AND subject_kind = 'FILE_CHANGE' AND subject_id = :id ORDER BY revision",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    FileChangeRevision(
                        revision = rs.getInt("revision"),
                        snapshot = masked(mapOf(), parse(rs.getString("snapshot")), canSeeBank(session), false),
                        note = rs.getString("note"),
                        recordedBy = rs.getObject("recorded_by", UUID::class.java),
                        recordedAt = rs.instant("recorded_at"),
                    )
                }.list()
        val history = approvals.history(Subject(SubjectType.PAYROLL_FILE_CHANGE, id))
        val names =
            actors.namesOf(
                (history.flatMap { round -> round.steps.map { it.actorId } } + listOfNotNull(change.proposedBy, change.decidedBy)).toSet(),
            )
        val rounds =
            history.map { round ->
                FileChangeRound(
                    id = round.id,
                    number = round.number,
                    status = round.status.name,
                    openedAt = round.openedAt,
                    closedAt = round.closedAt,
                    steps = round.steps.map { FileChangeStep(it.kind.name, namedPerson(it.actorId, names), it.occurredAt, it.reason) },
                )
            }
        return responseOf(change, session, revisions, rounds, names)
    }

    private fun responseOf(
        change: Change,
        session: CurrentSession,
        revisions: List<FileChangeRevision>,
        rounds: List<FileChangeRound>,
        names: Map<UUID, String>,
    ): FileChangeResponse {
        val see = canSeeBank(session)
        // The approver of a PENDIENTE request sees the new number he authorises (and verifies); never the values in force, and never
        // after the decision (security review 2026-12-19).
        val seeAfter = session.permissions.contains(PrlPermissions.CHANGE_APPROVE) && change.status == FileChangeStatus.PENDIENTE
        val bankWritten = change.status == FileChangeStatus.AUTORIZADA && change.after.keys.any { it.startsWith("bank") }
        return FileChangeResponse(
            id = change.id,
            number = change.number,
            employeeId = change.employeeId,
            employeeCode = change.employeeCode,
            scope = change.scope,
            before = masked(change.before, null, see, false),
            after = masked(change.after, null, see, seeAfter),
            support = change.support,
            status = change.status,
            roundId = change.roundId,
            revision = change.revision,
            decisionNote = change.decisionNote,
            proposedBy = change.proposedBy,
            proposer = namedPerson(change.proposedBy, names),
            proposedAt = change.createdAt,
            decidedBy = change.decidedBy,
            decider = namedPersonOrNull(change.decidedBy, names),
            decidedAt = change.decidedAt,
            bankVerified = if (bankWritten) employees.find(change.partnerId)?.bankVerified else null,
            revisions = revisions,
            rounds = rounds,
            version = change.version,
            createdAt = change.createdAt,
            createdBy = change.createdBy,
            updatedAt = change.updatedAt,
            updatedBy = change.updatedBy,
        )
    }

    /** BR-SUP-023: a bank account number whole only to who may see it, `****` and its last four characters to any other reader. */
    private fun canSeeBank(session: CurrentSession): Boolean = session.permissions.any { it in SEE_BANK }

    private fun masked(
        values: Map<String, Any?>,
        snapshot: Map<String, Any?>?,
        see: Boolean,
        seeAfter: Boolean,
    ): Map<String, Any?> {
        val source = snapshot ?: values

        fun mask(map: Map<String, Any?>): Map<String, Any?> =
            map.mapValues { (key, value) ->
                if (key == "bankAccountNumber" && value is String) "****" + value.takeLast(MASK_TAIL) else value
            }
        if (snapshot == null) {
            // `values` is one side's own map (the caller says which side through [seeAfter] and [see]).
            return if (see || seeAfter) source else mask(source)
        }
        return source.mapValues { (key, value) ->
            @Suppress("UNCHECKED_CAST")
            if ((key == "before" || key == "after") && value is Map<*, *> && !see) mask(value as Map<String, Any?>) else value
        }
    }

    /** The audit event's values: the bank account number is always masked (BR-SUP-023). */
    private fun maskedAudit(values: ChangeValues): Map<String, Any?> =
        values.entries.associate { (field, value) ->
            field.json to
                if (field == ChangeField.BANK_ACCOUNT_NUMBER &&
                    value is String
                ) {
                    "****" + value.takeLast(MASK_TAIL)
                } else {
                    ChangeValuesReader.json(value)
                }
        }

    private fun auditOf(
        number: String,
        employeeCode: String,
        scope: FileChangeScope,
        plan: Plan,
    ): Map<String, Any?> =
        mapOf(
            "number" to number,
            "employeeCode" to employeeCode,
            "scope" to scope.name,
            "before" to maskedAudit(plan.before),
            "after" to maskedAudit(plan.after),
        )

    private fun auditUpdate(
        action: String,
        change: Change,
        scope: FileChangeScope,
        plan: Plan,
        session: CurrentSession,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = ENTITY,
                entityId = change.id,
                before = mapOf("status" to change.status.name, "revision" to change.revision),
                after = auditOf(change.number, change.employeeCode, scope, plan),
            ),
        )
    }

    private fun parse(json: String): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return mapper.readValue(json, Map::class.java) as Map<String, Any?>
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Change? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.id = :id" + if (lock) " FOR UPDATE OF c" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> changeOf(rs) }
            .optional()
            .orElse(null)

    private fun lockChange(id: UUID): Change? = find(id, lock = true)

    private fun changeOf(rs: ResultSet): Change =
        Change(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
            partnerId = rs.getObject("partner_id", UUID::class.java),
            employeeCode = rs.getString("employee_code"),
            scope = FileChangeScope.valueOf(rs.getString("scope")),
            before = parse(rs.getString("before_json")),
            after = parse(rs.getString("after_json")),
            support = rs.getString("support"),
            status = FileChangeStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("round_id", UUID::class.java),
            revision = rs.getInt("revision"),
            decisionNote = rs.getString("decision_note"),
            proposedBy = rs.getObject("proposed_by", UUID::class.java),
            decidedBy = rs.getObject("decided_by", UUID::class.java),
            decidedAt = rs.instantOrNull("decided_at"),
            version = rs.getLong("version"),
            createdAt = rs.instant("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.instant("updated_at"),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    // ---- writes -------------------------------------------------------------------------------------------------------------

    /** The conditional update of a locked request; [extra] are the statement's own parameters. */
    private fun updateRow(
        sql: String,
        change: Change,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
        extra: Map<String, Any?>,
    ) {
        val updated =
            jdbc
                .sql(sql)
                .params(
                    extra +
                        mapOf(
                            "user" to session.userId,
                            "now" to now,
                            "tenant" to TenantContext.require(),
                            "id" to change.id,
                            "version" to change.version,
                        ),
                ).update()
        check(updated == 1) { "the request was locked, so the conditional update must find it" }
    }

    /** BR-PRL-078: the revision a send leaves, with the note that returned it, kept before the request moves on. */
    private fun keepRevision(
        change: Change,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val snapshot =
            mapOf(
                "before" to change.before,
                "after" to change.after,
                "support" to change.support,
                "status" to change.status.name,
                "decisionNote" to change.decisionNote,
                "decidedBy" to change.decidedBy?.toString(),
                "decidedAt" to change.decidedAt?.toString(),
                "roundId" to change.roundId?.toString(),
            )
        jdbc
            .sql(
                "INSERT INTO payroll_request_revision (id, tenant_id, subject_kind, subject_id, revision, snapshot, note, recorded_by, " +
                    "recorded_at) VALUES (:id, :tenant, 'FILE_CHANGE', :subject, :revision, CAST(:snapshot AS jsonb), :note, :user, :now)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("subject", change.id)
            .param("revision", change.revision)
            .param("snapshot", mapper.writeValueAsString(snapshot))
            .param("note", change.decisionNote)
            .param("user", session.userId)
            .param("now", now)
            .update()
    }

    // ---- errors -------------------------------------------------------------------------------------------------------------

    private fun requireProposer(
        change: Change,
        session: CurrentSession,
    ) {
        if (change.proposedBy != session.userId) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_PROPOSER"))
        }
    }

    private fun versionCheck(
        change: Change,
        expected: Long,
    ) {
        if (change.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to change.version))
    }

    private fun statusInvalid(status: FileChangeStatus) =
        ApiException(
            PrlErrorCode.PRL_FILE_CHANGE_STATUS_INVALID,
            mapOf(
                "status" to status.name,
            ),
        )

    private fun open(change: UUID) = ApiException(PrlErrorCode.PRL_FILE_CHANGE_OPEN, mapOf("change" to change.toString()))

    private fun runLocked(run: UUID) = ApiException(PrlErrorCode.PRL_FILE_CHANGE_RUN_LOCKED, mapOf("run" to run.toString()))

    /**
     * The stale check's equality. A proposer who may not read the account number in force (it is whole only to `employee.update` /
     * `employee.verify` holders, BR-SUP-023) sends it in its masked form, `****` and the last four characters; that form matches the
     * number in force when its last four characters do. Every other value is compared whole.
     */
    private fun sameValue(
        field: ChangeField,
        before: Any?,
        current: Any?,
    ): Boolean {
        if (before == current) return true
        if (field != ChangeField.BANK_ACCOUNT_NUMBER || before !is String || current !is String) return false
        return before == "****" + current.takeLast(MASK_TAIL)
    }

    private fun staleOf(fields: List<ChangeField>) =
        ApiException(
            PrlErrorCode.PRL_REQUEST_STALE,
            mapOf(
                "fields" to fields.map { it.json }.sorted(),
            ),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun requireActive(row: LabourFileService.Row) {
        if (row.status != FileStatus.ACTIVO) throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to row.status.name))
    }

    /** A race the unique indexes decided: the one open request of the scope, or the one pending employer-number change. */
    private fun duplicateOf(
        duplicate: DuplicateKeyException,
        fileId: UUID,
        scope: FileChangeScope,
    ): ApiException {
        val message = duplicate.mostSpecificCause.message ?: ""
        val other =
            when {
                message.contains(OPEN_UNIQUE) -> openOf(fileId, scope)
                message.contains(EMPLOYER_UNIQUE) -> pendingEmployerChange(null)
                else -> throw duplicate
            }
        return open(checkNotNull(other) { "the index refused a row that is no longer there" })
    }

    companion object {
        private val CORRECTABLE = setOf(FileChangeStatus.BORRADOR, FileChangeStatus.DEVUELTA)
        const val SERIES = "FI"
        const val ENTITY = "payroll_file_change"
        const val AFTER = "after."
        const val DRAFT = "draft"
        private const val MASK_TAIL = 4
        private const val MAX_EMPLOYEE_NAME = 200
        private const val OPEN_UNIQUE = "payroll_file_change_open_uq"
        private const val EMPLOYER_UNIQUE = "payroll_file_change_employer_igss_uq"

        /** BR-SUP-023: who sees a bank account number whole, as the employee API allows; the approver of a pending request also sees its `after`. */
        private val SEE_BANK = setOf("employee.update", "employee.verify")

        private const val SELECT =
            "SELECT c.id, c.number, c.payroll_employee_id, f.employee_code, f.employee_id AS partner_id, c.scope, " +
                "c.before::text AS before_json, " +
                "c.after::text AS after_json, c.support, c.status, c.round_id, c.revision, c.decision_note, c.proposed_by, c.decided_by, " +
                "c.decided_at, c.version, c.created_at, c.created_by, c.updated_at, c.updated_by FROM payroll_file_change c " +
                "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id"
    }
}
