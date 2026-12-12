package com.bbacore.auth.export

import com.bbacore.platform.api.export.ExportPart
import org.springframework.stereotype.Component

/** The tables of `auth` in the company's data export (ADR-0026, UC-ORG-005). */
@Component
internal class AuthExportPart : ExportPart {
    override val module = "auth"

    override val tables =
        setOf(
            "app_user",
            "profile",
            "profile_permission",
        )

    override val neverExported =
        mapOf(
            "auth_link_token" to
                "invitation and password links: credentials, and outside forced row-level security",
            "auth_membership" to
                "a person in several companies: platform-level identity data, outside forced row-level security",
            "auth_refresh_token" to
                "session credentials",
            "auth_session" to
                "session data",
            "co_signature" to
                "a supervisor co-signature proof: a credential (ADR-0006)",
        )
}
