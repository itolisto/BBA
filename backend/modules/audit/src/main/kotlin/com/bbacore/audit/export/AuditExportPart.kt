package com.bbacore.audit.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `audit` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class AuditExportPart : ExportPart {
    override val module = "audit"

    override val tables =
        setOf(
            "audit_event",
        )
}
