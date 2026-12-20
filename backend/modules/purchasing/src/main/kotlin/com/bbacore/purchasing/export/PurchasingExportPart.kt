package com.bbacore.purchasing.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `purchasing` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class PurchasingExportPart : ExportPart {
    override val module = "purchasing"

    override val tables =
        setOf(
            "advance",
            "advance_refund",
            "import_duca",
            "import_file",
            "import_file_advance",
            "import_file_line",
            "import_late_cost",
            "isr_withholding",
            "purchase_order",
            "purchase_order_line",
            "purchase_order_revision",
            "purchase_order_revision_line",
            "payment_setting",
            "sat_payment",
            "sat_payment_line",
            "supplier_balance",
            "supplier_credit_note",
            "supplier_credit_note_line",
            "supplier_invoice",
            "supplier_invoice_line",
            "supplier_payment",
            "supplier_payment_line",
            "supplier_regularisation",
            "expense_report",
            "expense_report_line",
            "petty_cash_voucher",
            "salary_advance_decision",
        )
}
