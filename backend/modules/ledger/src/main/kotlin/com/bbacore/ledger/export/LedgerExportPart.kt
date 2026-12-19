package com.bbacore.ledger.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `ledger` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class LedgerExportPart : ExportPart {
    override val module = "ledger"

    override val tables =
        setOf(
            "account",
            "account_period_balance",
            "accounting_period",
            "balance_check_run",
            "exchange_rate",
            "journal_entry",
            "journal_entry_line",
            "ledger_chart_setting",
            "period_close_warning",
            "period_reopen_request",
            "period_setting",
            "system_account",
            "year_close",
            "year_close_part",
        )
}
