package com.bbacore.reporting.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `reporting` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class ReportingExportPart : ExportPart {
    override val module = "reporting"

    override val tables =
        setOf(
            "budget_line",
            "budget_line_manager",
            "budget_reservation",
            "budget_segment",
            "budget_segment_editor",
            "budget_segment_line",
            "budget_version",
            "budget_warning_threshold",
        )
}
