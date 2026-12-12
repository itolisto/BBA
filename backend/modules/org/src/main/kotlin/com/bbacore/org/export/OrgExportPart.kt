package com.bbacore.org.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `org` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class OrgExportPart : ExportPart {
    override val module = "org"

    override val tables =
        setOf(
            "branch",
            "business_line",
            "company_export",
            "company_profile",
            "cost_center",
            "fel_establishment",
            "project",
            "region",
        )
}
