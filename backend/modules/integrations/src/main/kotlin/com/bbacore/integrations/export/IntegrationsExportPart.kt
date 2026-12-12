package com.bbacore.integrations.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `integrations` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class IntegrationsExportPart : ExportPart {
    override val module = "integrations"

    override val tables =
        setOf(
            "dte_import_batch",
            "dte_import_row",
            "dte_import_row_line",
            "dte_item_map",
        )

    override val neverExported =
        mapOf(
            "fel_certifier_setting" to
                "holds a reference to the secret store entry of the company's FEL credentials (secret_ref), never the credentials",
        )
}
