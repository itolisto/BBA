package com.bbacore.payroll.prl.hr

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.partners.api.RegisterEmployee
import com.bbacore.payroll.prl.FileField
import com.bbacore.payroll.prl.FileOpening
import com.bbacore.payroll.prl.FileStatus
import com.bbacore.payroll.prl.FileValues
import com.bbacore.payroll.prl.LabourFileService
import com.bbacore.payroll.prl.PayChangeService
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PayrollSettingsService
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-100, UC-PRL-104 (the Alta): a hire is recorded in the open fortnight, opening the labour file `ALTA_REGISTRADA` with its
 * `INGRESO` salary and optional `BONO_EXTRA` concept, and the employee record (BR-PRL-071, BR-PRL-072). One transaction under locks taken
 * in one order: the period `FOR SHARE`, the transaction advisory lock `payroll.employee-code:<tenant>`, the partner, the file insert,
 * the salary, the movement, the concept (`backend/CLAUDE.md`, "Lock orders"). A refused request writes nothing.
 */
@Service
internal class HireService(
    private val jdbc: JdbcClient,
    private val employees: Employees,
    private val files: LabourFileService,
    private val settings: PayrollSettingsService,
    private val changes: PayChangeService,
    private val store: MovementStore,
    private val window: MovementWindow,
    private val views: MovementViews,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** What registering an Alta leaves: the new file and its fortnight. */
    private class Opened(
        val fileId: UUID,
        val fortnight: Fortnight,
        val frequency: PayFrequency,
        val hireDate: LocalDate,
        val employerColumn: String?,
    )

    // ---- UC-PRL-100 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun record(
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val input = HireInputReader.read(body, employerRequired = settings.get().employerIgssNumber == null)
        val id = UuidV7.generate(clock.instant())
        if (input.draft) {
            insert(id, mapOf("status" to MovementStatus.BORRADOR.name, "draft_data" to input.typed), session)
            return created(id, "payroll_movement.create", session, draft = true)
        }
        val opened = open(input, exceptMovement = null, session)
        insert(
            id,
            mapOf(
                "status" to MovementStatus.REGISTRADA.name,
                "period_id" to opened.fortnight.periodId,
                "frequency" to opened.frequency.name,
                "payroll_employee_id" to opened.fileId,
                "effective_from" to opened.hireDate,
                "employer_igss_number" to opened.employerColumn,
            ),
            session,
        )
        input.bonus?.let { changes.insertMovementBonus(opened.fileId, id, it, opened.hireDate, session) }
        return created(id, "payroll_movement.create", session, draft = false)
    }

    // ---- UC-PRL-104 ---------------------------------------------------------------------------------------------------------

    /** The `PUT` of an Alta: a draft saved again, a draft completed, or a registered Alta corrected. */
    @Transactional
    fun update(
        id: UUID,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val seen = store.find(id, lock = false)?.takeIf { it.kind == MovementKind.ALTA } ?: throw MovementChecks.notFound()
        MovementChecks.recorder(seen, session)
        MovementChecks.editable(seen)
        MovementChecks.version(seen, expected)
        val input = HireInputReader.read(body, employerRequired = settings.get().employerIgssNumber == null)
        if (input.draft) {
            if (seen.status != MovementStatus.BORRADOR) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("draft", FieldErrorCode.NOT_ALLOWED_VALUE)),
                )
            }
            val row = lockedAgain(seen, expected)
            store.update(row, mapOf("draft_data" to input.typed), session.userId)
            return updated(row.id, "payroll_movement.update", row, session)
        }
        return if (seen.status == MovementStatus.BORRADOR) complete(seen, input, session) else correct(seen, input, session)
    }

    private fun complete(
        seen: MovementRow,
        input: HireInput,
        session: CurrentSession,
    ): MovementRow {
        val opened = open(input, exceptMovement = seen.id, session)
        val row = lockedAgain(seen, seen.version)
        store.update(
            row,
            mapOf(
                "status" to MovementStatus.REGISTRADA.name,
                "period_id" to opened.fortnight.periodId,
                "frequency" to opened.frequency.name,
                "payroll_employee_id" to opened.fileId,
                "effective_from" to opened.hireDate,
                "employer_igss_number" to opened.employerColumn,
                "draft_data" to null,
            ),
            session.userId,
        )
        input.bonus?.let { changes.insertMovementBonus(opened.fileId, row.id, it, opened.hireDate, session) }
        return updated(row.id, "payroll_movement.update", row, session)
    }

    /** BR-PRL-078: a registered Alta corrected; the revision it leaves is kept, then the file, the salary, the bonus and the partner follow. */
    private fun correct(
        seen: MovementRow,
        input: HireInput,
        session: CurrentSession,
    ): MovementRow {
        val fileId = checkNotNull(seen.employeeId)
        window.requireOpen(checkNotNull(seen.periodId), checkNotNull(seen.frequency))
        val current = files.rowOf(fileId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        // A whole body, but what it leaves out of the defaulted fields stays as the file holds it.
        val values = withDefaults(input.file, current.values, null)
        val frequency = PayFrequency.valueOf(values[FileField.FREQUENCY] as String)
        val hire = values[FileField.HIRE_DATE] as LocalDate
        validate(values, input, requireNames = true)
        val fortnight = window.resolve(hire, frequency, null)
        val partner = employees.lock(current.employeeId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val name = nameOf(values)
        val cui = checkNotNull(input.cui)
        val bankChanged = input.bank != null && !sameBank(partner, input.bank)
        if (name != partner.name || cui != partner.cui || bankChanged) {
            MovementChecks.permission(session, MovementViews.EMPLOYEE_UPDATE)
        }
        val employerColumn = employerColumn(input, seen.id)
        val row = checkNotNull(files.lockedRow(fileId))
        (values[FileField.IGSS_NUMBER] as String?)?.let {
            if (files.igssHeldByAnother(it, fileId)) throw taken("igssNumber")
        }
        val salary = checkNotNull(input.salary)
        files.checkMinimum(values, hire, salary)
        val before = views.auditValues(seen)
        val (oldFrom, oldSalary) = files.openingSalary(fileId)

        if (name != partner.name || cui != partner.cui) employees.updateIdentity(partner.id, name, cui, session.userId)
        if (bankChanged) employees.setBank(partner.id, input.bank, session.userId)
        val changed: FileValues =
            FileField.entries
                .filter { it != FileField.EMPLOYEE_CODE && values[it] != row.values[it] }
                .associateWith { values[it] }
        // The file's hire date and the salary row's start move together, a later hire moving the salary first.
        val salaryMoves = hire != oldFrom || salary != oldSalary
        if (hire > oldFrom && salaryMoves) files.correctOpeningSalary(fileId, hire, salary)
        if (changed.isNotEmpty()) files.applyPatch(row, changed, true, session)
        if (hire <= oldFrom && salaryMoves) files.correctOpeningSalary(fileId, hire, salary)

        val locked = lockedAgain(seen, seen.version)
        store.keepRevision(
            locked,
            mapOf(
                "status" to locked.status.name,
                "periodId" to locked.periodId?.toString(),
                "frequency" to locked.frequency?.name,
                "effectiveFrom" to locked.effectiveFrom?.toString(),
                "employerIgssNumber" to locked.employerIgssNumber,
                "values" to before,
            ),
            session.userId,
        )
        if (!changes.updateMovementBonus(locked.id, input.bonus ?: 0, hire)) {
            input.bonus?.let { changes.insertMovementBonus(fileId, locked.id, it, hire, session) }
        }
        store.update(
            locked,
            mapOf(
                "period_id" to fortnight.periodId,
                "frequency" to frequency.name,
                "effective_from" to hire,
                "employer_igss_number" to employerColumn,
                "revision" to locked.revision + 1,
            ),
            session.userId,
        )
        return updated(locked.id, "payroll_movement.update", locked, session, before)
    }

    // ---- the registration both flows share ------------------------------------------------------------------------------------

    /**
     * The checks of an Alta against the database and the fortnight, the partner (registered, or reused and updated) and the file
     * `ALTA_REGISTRADA` with its `INGRESO` row. [exceptMovement] is the draft being completed.
     */
    private fun open(
        input: HireInput,
        exceptMovement: UUID?,
        session: CurrentSession,
    ): Opened {
        val values = withDefaults(input.file, emptyMap(), settings.get().defaultFrequency)
        validate(values, input, requireNames = true)
        val frequency = PayFrequency.valueOf(values[FileField.FREQUENCY] as String)
        val hire = values[FileField.HIRE_DATE] as LocalDate
        val fortnight = window.resolve(hire, frequency, null)
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "payroll.employee-code:" + TenantContext.require())
            .query()
            .singleRow()
        val cui = checkNotNull(input.cui)
        val partner = employees.findByCui(cui)
        MovementChecks.permission(session, if (partner == null) MovementViews.EMPLOYEE_CREATE else MovementViews.EMPLOYEE_UPDATE)
        if (partner != null && partner.status != "ACTIVO") {
            throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to partner.status))
        }
        val employerColumn = employerColumn(input, exceptMovement)
        val name = nameOf(values)
        val partnerId =
            if (partner == null) {
                employees.register(RegisterEmployee(name, cui, input.bank, session.userId)).id
            } else {
                if (partner.name != name) employees.updateIdentity(partner.id, name, cui, session.userId)
                input.bank?.let { if (!sameBank(partner, it)) employees.setBank(partner.id, it, session.userId) }
                partner.id
            }
        val code = nextCode()
        val fileId =
            files.open(
                FileOpening(partnerId, values + (FileField.EMPLOYEE_CODE to code), checkNotNull(input.salary), null),
                FileStatus.ALTA_REGISTRADA,
                session,
            )
        return Opened(fileId, fortnight, frequency, hire, employerColumn)
    }

    /** BR-PRL-072: the company's employer number is the settings' once set; before, every pending Alta proposes the same one. */
    private fun employerColumn(
        input: HireInput,
        exceptMovement: UUID?,
    ): String? {
        val held = settings.get().employerIgssNumber
        val given = input.employerIgss
        if (held != null) {
            if (given != null && given != held) throw mismatch(held)
            return null
        }
        val proposed = checkNotNull(given)
        store.proposedEmployerIgss(exceptMovement)?.let { if (it != proposed) throw mismatch(it) }
        return proposed
    }

    /** The shape of the whole body against the database (BR-PRL-019, BR-PRL-031, BR-PRL-070), every error in one answer. */
    private fun validate(
        values: FileValues,
        input: HireInput,
        requireNames: Boolean,
    ) {
        val errors = files.hireErrors(values, null).toMutableList()
        val given = values[FileField.GIVEN_NAMES] as String?
        val surnames = values[FileField.SURNAMES] as String?
        if (requireNames && given != null && surnames != null && nameOf(values).length > MAX_PARTNER_NAME) {
            errors += FieldError(FileField.SURNAMES.json, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_PARTNER_NAME - given.length - 1))
        }
        if (input.cui == null) errors += FieldError(HireInputReader.CUI, FieldErrorCode.REQUIRED)
        val distinct = errors.distinctBy { it.field to it.code }
        if (distinct.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = distinct)
    }

    /** The company's frequency, a transfer, both contract permissions off and the system's ISR when the body leaves them out (BR-PRL-070). */
    private fun withDefaults(
        file: FileValues,
        current: FileValues,
        defaultFrequency: PayFrequency?,
    ): FileValues {
        val values = file.toMutableMap()
        val fallbacks =
            mapOf(
                FileField.FREQUENCY to (current[FileField.FREQUENCY] ?: defaultFrequency?.name),
                FileField.PAYMENT_METHOD to (current[FileField.PAYMENT_METHOD] ?: "TRANSFERENCIA"),
                FileField.OVERTIME_ALLOWED to (current[FileField.OVERTIME_ALLOWED] ?: false),
                FileField.PRODUCTIVITY_ALLOWED to (current[FileField.PRODUCTIVITY_ALLOWED] ?: false),
                FileField.ISR_METHOD to (current[FileField.ISR_METHOD] ?: "AUTOMATICO"),
            )
        for ((field, fallback) in fallbacks) if (values[field] == null) values[field] = fallback
        return values
    }

    private fun nameOf(values: FileValues): String = "${values[FileField.GIVEN_NAMES]} ${values[FileField.SURNAMES]}"

    private fun sameBank(
        partner: EmployeeRef,
        bank: com.bbacore.partners.api.EmployeeBankDetails,
    ): Boolean =
        partner.bankName == bank.bankName && partner.bankAccountType == bank.accountType && partner.bankAccountNumber == bank.accountNumber

    /** One more than the highest `EM-` and six digits among the company's files (a code such as `EM-D01` is not counted); the lock is held. */
    private fun nextCode(): String {
        val next =
            jdbc
                .sql(
                    "SELECT coalesce(max(CAST(substring(employee_code FROM 4) AS integer)), 0) + 1 FROM payroll_employee " +
                        "WHERE tenant_id = :tenant AND employee_code ~ '^EM-[0-9]{6}$'",
                ).param("tenant", TenantContext.require())
                .query(Int::class.java)
                .single()
        return "EM-%06d".format(next)
    }

    // ---- the movement row ----------------------------------------------------------------------------------------------------

    private fun insert(
        id: UUID,
        extra: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val number = numbers.next(SERIES, LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)).year)
        store.insert(
            mapOf(
                "id" to id,
                "tenant_id" to TenantContext.require(),
                "number" to number,
                "kind" to MovementKind.ALTA.name,
                "revision" to 1,
                "recorded_by" to session.userId,
                "created_at" to now,
                "created_by" to session.userId,
                "updated_at" to now,
                "updated_by" to session.userId,
            ) + extra,
        )
    }

    /** The movement [seen] locked, at the version the caller read (the first read was unlocked, to take the locks in order). */
    private fun lockedAgain(
        seen: MovementRow,
        expected: Long,
    ): MovementRow {
        val row = store.find(seen.id, lock = true) ?: throw MovementChecks.notFound()
        MovementChecks.editable(row)
        MovementChecks.version(row, expected)
        return row
    }

    private fun created(
        id: UUID,
        action: String,
        session: CurrentSession,
        draft: Boolean,
    ): MovementRow {
        val row = checkNotNull(store.find(id, lock = false))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = ENTITY,
                entityId = id,
                after = auditOf(row) + mapOf("draft" to draft),
            ),
        )
        return row
    }

    private fun updated(
        id: UUID,
        action: String,
        before: MovementRow,
        session: CurrentSession,
        beforeValues: Map<String, Any?>? = null,
    ): MovementRow {
        val row = checkNotNull(store.find(id, lock = false))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = ENTITY,
                entityId = id,
                before = auditOf(before, beforeValues == null) + (beforeValues?.let { mapOf("values" to it) } ?: emptyMap()),
                after = auditOf(row),
            ),
        )
        return row
    }

    private fun auditOf(
        row: MovementRow,
        withValues: Boolean = true,
    ): Map<String, Any?> =
        mapOf(
            "number" to row.number,
            "kind" to row.kind.name,
            "status" to row.status.name,
            "revision" to row.revision,
            "effectiveFrom" to row.effectiveFrom?.toString(),
        ) + if (withValues) mapOf("values" to views.auditValues(row)) else emptyMap()

    private fun taken(field: String) = ApiException(PrlErrorCode.PRL_HIRE_IDENTITY_TAKEN, mapOf("field" to field))

    private fun mismatch(expected: String) = ApiException(PrlErrorCode.PRL_EMPLOYER_IGSS_MISMATCH, mapOf("expected" to expected))

    companion object {
        const val SERIES = "MOV"
        const val ENTITY = "payroll_movement"
        private const val MAX_PARTNER_NAME = 200
    }
}
