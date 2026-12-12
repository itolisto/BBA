package com.bbacore.treasury.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `treasury` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class TreasuryExportPart : ExportPart {
    override val module = "treasury"

    override val tables =
        setOf(
            "account_cash_flow_rubro",
            "bank_account",
            "bank_match",
            "bank_match_item",
            "bank_movement",
            "bank_reference",
            "bank_statement",
            "bank_statement_format",
            "bank_statement_line",
            "bank_statement_line_claim",
            "bank_statement_outstanding",
            "bank_statement_reopening",
            "card_settlement",
            "cash_flow_commitment",
            "cash_flow_commitment_change",
            "cash_flow_expected_date",
            "cash_flow_rubro",
            "cash_flow_setting",
            "petty_cash_fund",
        )
}
