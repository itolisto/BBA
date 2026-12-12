package com.bbacore.assets.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `assets` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class AssetsExportPart : ExportPart {
    override val module = "assets"

    override val tables =
        setOf(
            "depreciation_line",
            "depreciation_run",
            "fixed_asset",
            "fixed_asset_class",
            "fixed_asset_movement",
        )
}
