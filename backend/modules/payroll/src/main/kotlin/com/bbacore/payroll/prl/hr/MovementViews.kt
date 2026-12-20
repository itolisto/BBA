package com.bbacore.payroll.prl.hr

import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.FileField
import com.bbacore.payroll.prl.LabourFileService
import com.bbacore.payroll.prl.PayChangeService
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Component

/**
 * UC-PRL-100 to UC-PRL-107: a movement row as the API shows it. A draft's values are the ones typed; a registered Alta's are read from
 * its file, its employee record, its opening salary and its bonus, so a correction shows what the file holds now; a Baja's are its
 * three typed fields. The bank account number is whole only for a holder of `employee.update` or `employee.verify` (BR-SUP-023).
 */
@Component
internal class MovementViews(
    private val files: LabourFileService,
    private val employees: Employees,
    private val changes: PayChangeService,
    private val store: MovementStore,
) {
    /** The values of [row] as a caller who may see the account number ([seeBank]) or not reads them. */
    fun valuesOf(
        row: MovementRow,
        seeBank: Boolean,
    ): Map<String, Any?> {
        val values: Map<String, Any?> =
            when {
                row.draft != null -> row.draft
                row.kind == MovementKind.BAJA ->
                    mapOf("terminationDate" to row.effectiveFrom?.toString(), "reference" to row.reference, "reason" to row.reason)
                row.kind == MovementKind.ALTA -> altaValues(row)
                row.kind == MovementKind.SUSPENSION ->
                    mapOf(
                        "dateFrom" to row.effectiveFrom?.toString(),
                        "dateTo" to row.effectiveTo?.toString(),
                        "reference" to row.reference,
                        "salaryAdjustment" to row.salaryAdjustment,
                        "proofName" to row.proof?.name,
                    )
                else -> emptyMap()
            }
        return if (seeBank) values else values + maskedNumber(values)
    }

    private fun altaValues(row: MovementRow): Map<String, Any?> {
        val file = files.rowOf(checkNotNull(row.employeeId))!!
        val partner = employees.find(file.employeeId)
        val (_, salary) = files.openingSalary(file.id)
        val values = linkedMapOf<String, Any?>()
        for (field in FileField.entries) {
            if (field == FileField.EMPLOYEE_CODE) continue
            values[field.json] = file.values[field]?.let { if (it is java.time.LocalDate) it.toString() else it }
        }
        values["cui"] = partner?.cui
        values["monthlySalary"] = salary
        values["extraBonus"] = changes.movementBonus(row.id)
        values["bankName"] = partner?.bankName
        values["bankAccountType"] = partner?.bankAccountType
        values["bankAccountNumber"] = partner?.bankAccountNumber
        return values
    }

    private fun maskedNumber(values: Map<String, Any?>): Map<String, Any?> {
        val number = values["bankAccountNumber"] as? String ?: return emptyMap()
        return mapOf("bankAccountNumber" to mask(number))
    }

    fun item(row: MovementRow): MovementItem =
        MovementItem(
            id = row.id,
            number = row.number,
            kind = row.kind,
            status = row.status,
            periodId = row.periodId,
            frequency = row.frequency,
            employeeId = row.employeeId,
            employeeCode = row.employeeId?.let { files.rowOf(it)?.code },
            effectiveFrom = row.effectiveFrom,
            effectiveTo = row.effectiveTo,
            reference = row.reference,
            reason = row.reason,
            employerIgssNumber = row.employerIgssNumber,
            salaryAdjustment = row.salaryAdjustment,
            proof = row.proof,
            revision = row.revision,
            runId = row.runId,
            recordedBy = row.recordedBy,
            recordedAt = row.createdAt,
            authorisedBy = row.authorisedBy,
            authorisedAt = row.authorisedAt,
            withdrawnBy = row.withdrawnBy,
            withdrawnAt = row.withdrawnAt,
            withdrawReason = row.withdrawReason,
            version = row.version,
        )

    fun response(
        row: MovementRow,
        session: CurrentSession,
        withRevisions: Boolean,
    ): MovementResponse {
        val item = item(row)
        return MovementResponse(
            id = item.id,
            number = item.number,
            kind = item.kind,
            status = item.status,
            periodId = item.periodId,
            frequency = item.frequency,
            employeeId = item.employeeId,
            employeeCode = item.employeeCode,
            effectiveFrom = item.effectiveFrom,
            effectiveTo = item.effectiveTo,
            reference = item.reference,
            reason = item.reason,
            employerIgssNumber = item.employerIgssNumber,
            salaryAdjustment = item.salaryAdjustment,
            proof = item.proof,
            values = valuesOf(row, mayReadAccount(session)),
            revision = item.revision,
            runId = item.runId,
            recordedBy = item.recordedBy,
            recordedAt = item.recordedAt,
            authorisedBy = item.authorisedBy,
            authorisedAt = item.authorisedAt,
            withdrawnBy = item.withdrawnBy,
            withdrawnAt = item.withdrawnAt,
            withdrawReason = item.withdrawReason,
            revisions = if (withRevisions) store.revisions(row.id) else emptyList(),
            version = item.version,
        )
    }

    /** The audit events and revisions never carry the whole account number. */
    fun auditValues(row: MovementRow): Map<String, Any?> = valuesOf(row, seeBank = false)

    companion object {
        const val EMPLOYEE_UPDATE = "employee.update"
        const val EMPLOYEE_CREATE = "employee.create"
        const val EMPLOYEE_VERIFY = "employee.verify"

        fun mayReadAccount(session: CurrentSession): Boolean =
            EMPLOYEE_UPDATE in session.permissions || EMPLOYEE_VERIFY in session.permissions

        /** `****` and the last four characters. */
        fun mask(number: String): String = "****" + number.takeLast(4)
    }
}
