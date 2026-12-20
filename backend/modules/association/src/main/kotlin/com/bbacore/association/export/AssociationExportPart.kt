package com.bbacore.association.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `association` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class AssociationExportPart : ExportPart {
    override val module = "association"

    override val tables =
        setOf(
            "association_account_default",
            "association_disbursement",
            "association_instalment_exception",
            "association_loan",
            "association_loan_instalment",
            "association_loan_payment",
            "association_loan_plan_revision",
            "association_log",
            "association_lot",
            "association_lot_return",
            "association_member",
            "association_payroll_instruction",
            "association_rate_agreement",
            "association_release_signature",
            "association_saving",
            "association_settings",
        )

    /** A member's bank account number is masked for most readers (BR-ASO-004): a holder of `company.export` does not get it whole. */
    override val excludedColumns = mapOf("association_member" to setOf("bank_account_number"))
}
