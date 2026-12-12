package com.bbacore.numbering.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `numbering` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class NumberingExportPart : ExportPart {
    override val module = "numbering"

    override val tables =
        setOf(
            "number_sequence",
        )
}
