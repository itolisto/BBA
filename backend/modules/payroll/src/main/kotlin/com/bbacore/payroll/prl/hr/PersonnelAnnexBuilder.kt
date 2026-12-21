package com.bbacore.payroll.prl.hr

import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.RunKind
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** An annex as built now: the object, its stored text, the tree its fingerprint is made from, and the fingerprint. */
internal class BuiltAnnex(
    val body: PersonnelAnnexBody,
    val text: String,
    val tree: JsonNode,
    val fingerprint: String,
)

/**
 * UC-PRL-126: builds a run's personnel annex from the live data: the run and its period, the control's snapshot (declarations,
 * movements that take effect, roster), the labour files, the salaries and concepts in force on the period's end, and the approved pay
 * changes of the period. `freeze` (the submission) stores what it builds; `requireUnchanged` (the review and the approval) builds it
 * again and compares the fingerprints. It takes no lock: it runs inside the run's transaction, after the run's lock.
 */
@Component
internal class PersonnelAnnexBuilder(
    private val store: PersonnelAnnexStore,
    private val reader: PersonnelControlReader,
    private val employees: Employees,
    private val mapper: JsonMapper,
) {
    fun build(runId: UUID): BuiltAnnex = build(store.run(runId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND))

    fun build(run: AnnexRun): BuiltAnnex {
        val snapshot = reader.snapshot(run.periodId, run.frequency)
        val period = snapshot.period
        val windowStart = period.windowStart(run.frequency)
        val facts = store.movementFacts(snapshot.movements.map { it.id })
        val events = store.fileEvents(run.frequency, windowStart, period.end)
        val files = store.fileFacts(snapshot.movements.map { it.employeeId } + events.map { it.employeeId }, period.end)
        val names = employees.byIds(files.values.map { it.partnerId }).mapValues { it.value.name }
        val outReason = snapshot.roster.excluded.associate { it.payrollEmployeeId to it.reason }

        fun record(
            origin: PersonnelAnnexOrigin,
            kind: MovementKind,
            movement: ListedMovement?,
            employeeId: UUID,
            from: String,
            to: String?,
        ): PersonnelAnnexRecord {
            val file = checkNotNull(files[employeeId]) { "the labour file $employeeId of an annex record exists" }
            val extra = movement?.let { facts[it.id] }
            return PersonnelAnnexRecord(
                origin = origin,
                kind = kind,
                movementId = movement?.id,
                number = movement?.number,
                employeeId = employeeId,
                code = file.code,
                givenNames = file.givenNames,
                surnames = file.surnames,
                name = names[file.partnerId],
                from = from,
                to = to,
                position = file.position,
                salary = file.salary,
                extraBonus = file.extraBonus,
                overtimeAllowed = file.overtimeAllowed,
                productivityAllowed = file.productivityAllowed,
                adjustment = if (kind == MovementKind.SUSPENSION) extra?.adjustment else null,
                recordedBy = extra?.recordedBy,
                revision = movement?.revision,
                outOfPay = employeeId in outReason,
                outReason = outReason[employeeId],
            )
        }

        val records =
            (
                snapshot.movements.map {
                    record(
                        PersonnelAnnexOrigin.MOVEMENT,
                        it.kind,
                        it,
                        it.employeeId,
                        it.effectiveFrom.toString(),
                        it.effectiveTo?.toString(),
                    )
                } +
                    events.map { record(PersonnelAnnexOrigin.FILE, it.kind, null, it.employeeId, it.date.toString(), null) }
            ).sortedWith(
                compareBy<PersonnelAnnexRecord>(
                    { it.kind.ordinal },
                    { it.code },
                    { it.origin.name },
                    { (it.movementId ?: it.employeeId).toString() },
                ),
            )
        val declarations =
            MovementKind.entries.map {
                val latest = snapshot.latest[it]
                PersonnelAnnexDeclaration(it, latest?.answer, latest?.declaredBy, latest?.declaredAt)
            }
        val runKind: RunKind = run.kind
        val body =
            PersonnelAnnexBody(
                periodId = period.id,
                periodStart = period.start.toString(),
                periodEnd = period.end.toString(),
                frequency = run.frequency,
                runKind = runKind,
                declarations = declarations,
                records = records,
                payChanges = store.payChanges(run.frequency, period.start, period.end),
            )
        val text = mapper.writeValueAsString(body)
        val tree = mapper.readTree(text)
        return BuiltAnnex(body, text, tree, PersonnelAnnexLines.fingerprint(tree))
    }
}
