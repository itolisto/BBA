package com.bbacore.payroll.prl.benefit

import com.bbacore.payroll.prl.FileRef
import com.bbacore.platform.api.persistence.instant
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

/** The columns of an opening as UC-PRL-061 shows it, with its file's code. */
internal const val OPENING_SELECT =
    "SELECT o.id, o.payroll_employee_id, f.employee_code, o.benefit, o.cycle_start, o.amount, o.days, o.reference, o.status, " +
        "o.recorded_by, o.resolved_by, o.resolved_at, o.reject_reason, o.version, o.created_at " +
        "FROM payroll_benefit_opening o JOIN payroll_employee f ON f.tenant_id = o.tenant_id AND f.id = o.payroll_employee_id"

/** The columns of an application as UC-PRL-067 shows it, with its file's code. */
internal const val APPLICATION_SELECT =
    "SELECT a.id, a.payroll_employee_id, f.employee_code, a.benefit, a.cycle_start, a.amount, a.application_date, a.reference, " +
        "a.status, a.proposed_by, a.approved_by, a.approved_at, a.rejected_by, a.rejected_at, a.reject_reason, a.paid_by, a.paid_at, " +
        "a.bank_account_id, a.payment_kind, a.payment_reference, a.payment_date, a.entry_id, a.voided_by, a.voided_at, a.void_reason, " +
        "a.netted_run_id, a.version, a.created_at " +
        "FROM payroll_benefit_application a JOIN payroll_employee f ON f.tenant_id = a.tenant_id AND f.id = a.payroll_employee_id"

internal fun openingOf(rs: ResultSet): BenefitOpeningResponse {
    val fileId = rs.getObject("payroll_employee_id", UUID::class.java)
    return BenefitOpeningResponse(
        id = rs.getObject("id", UUID::class.java),
        employeeId = fileId,
        employee = FileRef(fileId, rs.getString("employee_code")),
        benefit = BenefitKind.valueOf(rs.getString("benefit")),
        cycleStart = rs.getObject("cycle_start", LocalDate::class.java),
        amount = rs.getLong("amount"),
        days = rs.getLong("days").takeUnless { rs.wasNull() },
        reference = rs.getString("reference"),
        status = OpeningStatus.valueOf(rs.getString("status")),
        recordedBy = rs.getObject("recorded_by", UUID::class.java),
        resolvedBy = rs.getObject("resolved_by", UUID::class.java),
        resolvedAt = rs.getTimestamp("resolved_at")?.toInstant(),
        rejectReason = rs.getString("reject_reason"),
        version = rs.getLong("version"),
        createdAt = rs.instant("created_at"),
    )
}

internal fun applicationOf(rs: ResultSet): BenefitApplicationResponse {
    val fileId = rs.getObject("payroll_employee_id", UUID::class.java)
    val kind = rs.getString("payment_kind")
    val entry = rs.getObject("entry_id", UUID::class.java)
    return BenefitApplicationResponse(
        id = rs.getObject("id", UUID::class.java),
        employee = FileRef(fileId, rs.getString("employee_code")),
        benefit = BenefitKind.valueOf(rs.getString("benefit")),
        cycleStart = rs.getObject("cycle_start", LocalDate::class.java),
        amount = rs.getLong("amount"),
        date = rs.getObject("application_date", LocalDate::class.java),
        reference = rs.getString("reference"),
        status = ApplicationStatus.valueOf(rs.getString("status")),
        proposedBy = rs.getObject("proposed_by", UUID::class.java),
        approvedBy = rs.getObject("approved_by", UUID::class.java),
        approvedAt = rs.getTimestamp("approved_at")?.toInstant(),
        rejectedBy = rs.getObject("rejected_by", UUID::class.java),
        rejectedAt = rs.getTimestamp("rejected_at")?.toInstant(),
        rejectReason = rs.getString("reject_reason"),
        paidBy = rs.getObject("paid_by", UUID::class.java),
        paidAt = rs.getTimestamp("paid_at")?.toInstant(),
        bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
        payment =
            if (kind == null || entry == null) {
                null
            } else {
                BenefitPaymentInfo(
                    method = VoucherMethod.valueOf(kind),
                    reference = rs.getString("payment_reference"),
                    date = rs.getObject("payment_date", LocalDate::class.java),
                    entryId = entry,
                )
            },
        voidedBy = rs.getObject("voided_by", UUID::class.java),
        voidedAt = rs.getTimestamp("voided_at")?.toInstant(),
        voidReason = rs.getString("void_reason"),
        nettedRunId = rs.getObject("netted_run_id", UUID::class.java),
        version = rs.getLong("version"),
        createdAt = rs.instant("created_at"),
    )
}
