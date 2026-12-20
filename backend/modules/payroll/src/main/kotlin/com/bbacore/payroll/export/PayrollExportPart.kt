package com.bbacore.payroll.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `payroll` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class PayrollExportPart : ExportPart {
    override val module = "payroll"

    override val tables =
        setOf(
            "attendance_import",
            "attendance_row",
            "payroll_benefit_application",
            "payroll_benefit_opening",
            "payroll_contribution_payment",
            "payroll_employee",
            "payroll_file_change",
            "payroll_held_case",
            "payroll_held_case_line",
            "payroll_lot",
            "payroll_lot_line",
            "payroll_loan",
            "payroll_novelty",
            "payroll_pay_change",
            "payroll_pay_concept",
            "payroll_payment",
            "payroll_payment_cheque",
            "payroll_period",
            "payroll_post_assignment",
            "payroll_request_revision",
            "payroll_run",
            "payroll_run_line",
            "payroll_run_maker",
            "payroll_run_recipient",
            "payroll_salary",
            "payroll_settings",
            "payroll_settlement_draft",
            "payroll_staff_document",
        )
}
