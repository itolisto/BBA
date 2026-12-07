package com.bbacore.org.dim

import com.bbacore.org.api.DimensionKind
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/**
 * The five kinds as the API names them (`{kind}` of `/api/v1/dimensions/{kind}`) and as the database keeps them: one table per
 * kind (ADR-0015). [table] is a constant of this enum, never a client value, so it can be written into SQL.
 */
internal enum class KindSpec(
    val path: String,
    val kind: DimensionKind,
    val table: String,
    /** BR-DIM-003. */
    val codePattern: Regex,
    /** The kind's own column beside code and name, written as the API field it maps to; null when it has none. */
    val extra: Extra?,
) {
    REGIONS("regions", DimensionKind.REGION, "region", Regex("[0-9]{2}"), null),
    BRANCHES("branches", DimensionKind.BRANCH, "branch", Regex("[0-9]{4}"), Extra.DEPARTMENT),
    COST_CENTERS("cost-centers", DimensionKind.COST_CENTER, "cost_center", Regex("[0-9]{2}"), Extra.OWNER),
    BUSINESS_LINES("business-lines", DimensionKind.BUSINESS_LINE, "business_line", Regex("[0-9]{2}"), Extra.LEGACY_CODE),
    PROJECTS("projects", DimensionKind.PROJECT, "project", Regex("[0-9]{3}"), null),
    ;

    companion object {
        fun ofPath(path: String): KindSpec? = entries.firstOrNull { it.path == path }

        fun of(kind: DimensionKind): KindSpec = entries.first { it.kind == kind }
    }
}

/** A kind's own field: its name in the API, its column, and how long it may be. */
internal enum class Extra(
    val field: String,
    val column: String,
    val maxLength: Int,
) {
    OWNER("owner", "owner", 80),
    LEGACY_CODE("legacyCode", "legacy_code", 20),
    DEPARTMENT("department", "department", 3),
}

/** Guatemala's 22 departments, the prototype's codes (`DEPTS` L3545; UseCase-DIM.md, "Entities"). */
internal val DEPARTMENTS =
    setOf(
        "GUA",
        "AVE",
        "BVE",
        "IZA",
        "CHI",
        "ZAC",
        "PRO",
        "JUT",
        "JAL",
        "SRO",
        "CHM",
        "SAC",
        "ESC",
        "QUE",
        "SMA",
        "TOT",
        "SOL",
        "RET",
        "SUC",
        "HUE",
        "QUI",
        "PET",
    )

/** One dimension value as the API returns it (UC-DIM-001..003): one shape for every kind, a field of another kind is null. */
internal data class DimensionValueResponse(
    val id: UUID,
    @field:Schema(description = "BR-DIM-003: 2 digits, 4 for a branch (beginning with its region's), 3 for a project")
    val code: String,
    val name: String,
    val active: Boolean,
    @field:Schema(description = "Branches: the branch's region")
    val regionId: UUID?,
    @field:Schema(description = "Branches: the code of the branch's region")
    val regionCode: String?,
    @field:Schema(
        description = "Branches: one of Guatemala's 22 departments, or null",
        allowableValues = [
            "GUA", "AVE", "BVE", "IZA", "CHI", "ZAC", "PRO", "JUT", "JAL", "SRO", "CHM",
            "SAC", "ESC", "QUE", "SMA", "TOT", "SOL", "RET", "SUC", "HUE", "QUI", "PET",
        ],
    )
    val department: String?,
    @field:Schema(description = "Branches: the FEL establishment it points to, or null (BR-ORG-003)")
    val establishmentId: UUID?,
    @field:Schema(description = "Branches: the code of that establishment, or null")
    val establishmentCode: Int?,
    @field:Schema(description = "Cost centres: the person in charge, or null")
    val owner: String?,
    @field:Schema(description = "Business lines: the company's earlier code, or null")
    val legacyCode: String?,
    @field:Schema(description = "Regions: their branches, active or not")
    val branchCount: Int?,
    @field:Schema(
        description =
            "Every kind but regions: the journal lines that carry the value, in any state, counted up to 1001 " +
                "(1001 means more than 1000)",
    )
    val lineCount: Int?,
    val version: Long,
    val createdAt: Instant,
    /** Null for values loaded with the tenant's seed data. */
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of `POST /dimensions/{kind}`, for the OpenAPI document: `regionId` and the kind's own field only where they apply. */
internal data class DimensionCreateRequest(
    val code: String,
    @field:Schema(maxLength = 80)
    val name: String,
    @field:Schema(description = "Branches only, required there")
    val regionId: UUID?,
    @field:Schema(description = "Branches only")
    val department: String?,
    @field:Schema(description = "Branches only: an active FEL establishment (BR-ORG-003)")
    val establishmentId: UUID?,
    @field:Schema(description = "Cost centres only", maxLength = 80)
    val owner: String?,
    @field:Schema(description = "Business lines only", maxLength = 20)
    val legacyCode: String?,
)

/** The body of `PATCH /dimensions/{kind}/{id}`, for the OpenAPI document: a merge patch; the code and a branch's region never change. */
internal data class DimensionPatchRequest(
    @field:Schema(maxLength = 80)
    val name: String?,
    val active: Boolean?,
    @field:Schema(description = "Branches only; null clears it")
    val department: String?,
    @field:Schema(description = "Branches only: an active FEL establishment; null clears it (BR-ORG-003)")
    val establishmentId: UUID?,
    @field:Schema(description = "Cost centres only; null clears it", maxLength = 80)
    val owner: String?,
    @field:Schema(description = "Business lines only; null clears it", maxLength = 20)
    val legacyCode: String?,
)

/** What a valid body of UC-DIM-002 holds. */
internal data class CreateDimensionCommand(
    val code: String,
    val name: String,
    val regionId: UUID?,
    /** The kind's own field ([KindSpec.extra]), or null. */
    val extra: String?,
    /** Branches only: the FEL establishment, or null. */
    val establishmentId: UUID? = null,
)

/** What a valid body of UC-DIM-003 holds: a null field was not sent; a [com.bbacore.platform.api.request.Patched] with no value clears it. */
internal data class DimensionPatch(
    val name: String?,
    val active: Boolean?,
    val extra: com.bbacore.platform.api.request.Patched<String>?,
    /** Branches only: the FEL establishment; a [com.bbacore.platform.api.request.Patched] with no value clears it. */
    val establishment: com.bbacore.platform.api.request.Patched<UUID>? = null,
)
