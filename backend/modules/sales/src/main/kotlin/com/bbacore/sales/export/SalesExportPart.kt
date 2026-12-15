package com.bbacore.sales.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `sales` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class SalesExportPart : ExportPart {
    override val module = "sales"

    override val tables =
        setOf(
            "billing_batch",
            "billing_bill",
            "billing_bill_line",
            "billing_extra_service",
            "cash_deposit",
            "cash_deposit_confirmation",
            "cash_deposit_correction",
            "cash_session",
            "cash_setting",
            "cash_shortage_repayment",
            "cash_terminal",
            "customer_balance",
            "customer_note",
            "customer_note_application",
            "quote",
            "quote_line",
            "receipt",
            "receipt_application",
            "receipt_return",
            "sale",
            "sale_advance_application",
            "sale_line",
            "sale_note",
            "sale_note_line",
            "sale_payroll_deduction",
            "sale_payroll_plan",
            "sale_store_credit",
            "sale_store_credit_reconciliation",
            "store_credit_application",
            "store_credit_batch",
            "store_credit_batch_line",
            "store_credit_return_row",
        )

    override val neverExported =
        mapOf(
            "sale_fel_outbox" to
                "the certifier's work queue: reconstructible from the sales, and an operational record",
        )
}
