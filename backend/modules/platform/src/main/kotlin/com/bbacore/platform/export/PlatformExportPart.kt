package com.bbacore.platform.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `platform` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class PlatformExportPart : ExportPart {
    override val module = "platform"

    override val tables =
        setOf(
            "stored_file",
        )

    override val neverExported =
        mapOf(
            "idempotency_key" to
                "stored answers to repeated requests, with the hash of each request: operational, not company data",
            "job" to
                "the job queue itself: operational, the export's own row among them",
            "outgoing_email" to
                "the mail queue: message bodies carry one-time links, and it is outside forced row-level security",
        )
}
