package com.bbacore.payroll.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `payroll` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class PayrollExportPart : ExportPart {
    override val module = "payroll"

    // The export engine reads every column named "proof" as a secret: a suspension's proof file (UC-PRL-103) is left out of the CSV.
    // A draft's typed values (`draft_data`) can hold the new employee's whole bank account number and other personal fields, as the
    // partner's own account number is left out of the export (BR-SUP-023): the draft is never exported; a registered movement keeps
    // its values in the file and the partner, and its revisions hold the account number masked.
    override val excludedColumns =
        mapOf(
            "payroll_personnel_movement" to setOf("draft_data", "proof_key", "proof_name", "proof_mime", "proof_size"),
        )

    override val tables =
        setOf(
            "attendance_import",
            "attendance_row",
            "payroll_advance_rule",
            "payroll_benefit_application",
            "payroll_benefit_opening",
            "payroll_contribution_payment",
            "payroll_employee",
            "payroll_file_change",
            "payroll_held_case",
            "payroll_held_case_line",
            "payroll_hr_control",
            "payroll_hr_declaration",
            "payroll_lot",
            "payroll_lot_line",
            "payroll_loan",
            "payroll_monthly_entry",
            "payroll_novelty",
            "payroll_operator_report",
            "payroll_pay_change",
            "payroll_pay_concept",
            "payroll_payment",
            "payroll_payment_cheque",
            "payroll_period",
            "payroll_personnel_movement",
            "payroll_post_assignment",
            "payroll_request_revision",
            "payroll_run",
            "payroll_run_annex",
            "payroll_run_deduction",
            "payroll_run_isr_entry",
            "payroll_run_card",
            "payroll_run_line",
            "payroll_run_maker",
            "payroll_run_recipient",
            "payroll_run_revision",
            "payroll_salary",
            "payroll_settings",
            "payroll_settlement_draft",
            "payroll_staff_document",
        )
}
