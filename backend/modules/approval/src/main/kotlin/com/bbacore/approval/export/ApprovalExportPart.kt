package com.bbacore.approval.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `approval` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class ApprovalExportPart : ExportPart {
    override val module = "approval"

    override val tables =
        setOf(
            "approval_round",
            "approval_step",
        )
}
