package com.bbacore.org.org

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "ORG". */
internal enum class OrgErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-ORG-003: another establishment of the company has the code. */
    ORG_ESTABLISHMENT_CODE_TAKEN(409),

    /** BR-ORG-003: an active branch points to the establishment, so it cannot be made inactive. */
    ORG_ESTABLISHMENT_IN_USE(409),

    /** BR-ORG-004: an export of the company is already being prepared. */
    ORG_EXPORT_RUNNING(409),

    /** BR-ORG-004: the export is not ready (still being prepared, or it failed): there is no file to download. */
    ORG_EXPORT_NOT_READY(409),

    /** BR-ORG-005: the export's seven days have passed and its file is gone. */
    ORG_EXPORT_EXPIRED(410),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "ORG". [OrgPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class OrgPermission(
    override val code: String,
) : PermissionCode {
    COMPANY_UPDATE(OrgPermissions.COMPANY_UPDATE),
    COMPANY_EXPORT(OrgPermissions.COMPANY_EXPORT),
}

internal object OrgPermissions {
    const val COMPANY_UPDATE = "company.update"
    const val COMPANY_EXPORT = "company.export"
}

@Component
internal class OrgPermissionCatalog : PermissionCatalog {
    override val permissions = OrgPermission.entries
}

/**
 * A NIT as BR-SUP-007 stores it (BR-ORG-002): digits and K, upper case, without punctuation or leading zeros, 2 to 13 characters
 * starting with a digit other than 0, a K only last. `partners` keeps its own copy (`PartnerText.parseNit`), and `integrations`
 * another; `org` sits below both, so it cannot share theirs.
 */
internal object OrgNit {
    private val NIT = Regex("^[1-9][0-9]{0,11}[0-9K]$")

    fun parse(text: String): String? {
        val characters = text.uppercase().filter { it.isDigit() || it == 'K' }
        if (characters.length != text.count { it.isLetterOrDigit() }) return null
        return characters.trimStart('0').takeIf { NIT.matches(it) }
    }
}
