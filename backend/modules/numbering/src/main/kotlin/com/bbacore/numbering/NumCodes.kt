package com.bbacore.numbering

import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: PERMISSIONS.md, "NUM". [NumPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class NumPermission(
    override val code: String,
) : PermissionCode {
    NUMBERING_READ(NumPermissions.NUMBERING_READ),
}

internal object NumPermissions {
    const val NUMBERING_READ = "numbering.read"
}

@Component
internal class NumPermissionCatalog : PermissionCatalog {
    override val permissions = NumPermission.entries
}

/**
 * Every type that takes a number (BR-NUM-001 for the journal, BR-NUM-002 for the rest), in the order the series list shows them.
 * A module that numbers a new kind of document adds its type here first. LOT, EXP and the association's ASO, AH, SC, CT, PG, PR, SD, DS, CB,
 * EX and RH joined at the V338 wave end (BR-NUM-002).
 */
internal val SERIES_TYPES: List<String> =
    listOf(
        "AEM",
        "AF",
        "AH",
        "AJ",
        "AJI",
        "ANT",
        "AP",
        "ASO",
        "BAJ",
        "CAJ",
        "CB",
        "CI",
        "CLI",
        "CMP",
        "CO",
        "COT",
        "CT",
        "DEP",
        "DI",
        "DS",
        "EG",
        "EMP",
        "EX",
        "EXP",
        "FI",
        "FM",
        "GAS",
        "IMP",
        "IN",
        "INI",
        "LOT",
        "MAF",
        "MOV",
        "MP",
        "NCC",
        "NCV",
        "NDV",
        "NOM",
        "NRC",
        "OC",
        "PAG",
        "PCS",
        "PG",
        "PL",
        "PR",
        "PRV",
        "PSA",
        "RAN",
        "RCL",
        "REC",
        "REG",
        "RF",
        "RH",
        "RV",
        "SAT",
        "SC",
        "SD",
        "TB",
        "TRA",
        "VE",
        "VTA",
    )

/** `TIPO-YYYY-NNNNNN` (BR-NUM-001, BR-NUM-002): six digits, seven past 999 999. A fixed locale, so the digits are ASCII. */
internal fun formatNumber(
    type: String,
    year: Int,
    value: Long,
): String = "%s-%04d-%06d".format(java.util.Locale.ROOT, type, year, value)
