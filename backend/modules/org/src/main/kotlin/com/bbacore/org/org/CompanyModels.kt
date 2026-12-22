package com.bbacore.org.org

import com.bbacore.platform.api.request.Patched
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** UC-ORG-001: the profile (every field null and version 0 before its first save) and the company's establishments by code. */
internal data class CompanyResponse(
    val legalName: String?,
    val tradeName: String?,
    @field:Schema(description = "BR-SUP-007's form: digits and an optional final K, no leading zero")
    val nit: String?,
    val fiscalAddress: String?,
    val dteEmail: String?,
    @field:Schema(
        description = "The company's IVA affiliation (BR-ORG-006); null until set",
        allowableValues = ["GENERAL_12", "PEQUENO", "EXENTO"],
    )
    val vatRegime: String?,
    @field:Schema(
        description = "The company's ISR regime (BR-ORG-006); null until set",
        allowableValues = ["UTILIDADES", "OPCIONAL_SIMPLIFICADO", "EXENTO"],
    )
    val isrRegime: String?,
    @field:Schema(description = "0 while the profile was never saved; send it quoted in If-Match")
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
    val establishments: List<EstablishmentResponse>,
)

/** One FEL establishment (UC-ORG-001, UC-ORG-003, UC-ORG-004). */
internal data class EstablishmentResponse(
    val id: UUID,
    @field:Schema(description = "1 to 999, never changed (BR-ORG-003)")
    val code: Int,
    val name: String,
    val address: String,
    @field:Schema(
        description = "One of Guatemala's 22 departments, or null",
        allowableValues = [
            "GUA", "AVE", "BVE", "IZA", "CHI", "ZAC", "PRO", "JUT", "JAL", "SRO", "CHM",
            "SAC", "ESC", "QUE", "SMA", "TOT", "SOL", "RET", "SUC", "HUE", "QUI", "PET",
        ],
    )
    val department: String?,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    @field:Schema(description = "The branches that point to it, by code; null without dimension.read")
    val branches: List<EstablishmentBranch>?,
)

internal data class EstablishmentBranch(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

/** The body of `PATCH /company`, for the OpenAPI document: a merge patch. */
internal data class CompanyPatchRequest(
    @field:Schema(maxLength = 200, description = "Required on the first save")
    val legalName: String?,
    @field:Schema(maxLength = 200, description = "null clears it")
    val tradeName: String?,
    @field:Schema(description = "Required on the first save; normalised (BR-SUP-007)")
    val nit: String?,
    @field:Schema(maxLength = 300, description = "Required on the first save")
    val fiscalAddress: String?,
    @field:Schema(maxLength = 254, description = "null clears it")
    val dteEmail: String?,
    @field:Schema(
        description = "Once set, changed to another value of the list, never cleared (BR-ORG-006)",
        allowableValues = ["GENERAL_12", "PEQUENO", "EXENTO"],
    )
    val vatRegime: String?,
    @field:Schema(
        description = "Once set, changed to another value of the list, never cleared (BR-ORG-006)",
        allowableValues = ["UTILIDADES", "OPCIONAL_SIMPLIFICADO", "EXENTO"],
    )
    val isrRegime: String?,
)

/** The body of `POST /company/establishments`, for the OpenAPI document. */
internal data class EstablishmentCreateRequest(
    @field:Schema(minimum = "1", maximum = "999")
    val code: Int,
    @field:Schema(maxLength = 120)
    val name: String,
    @field:Schema(maxLength = 300)
    val address: String,
    val department: String?,
)

/** The body of `PATCH /company/establishments/{id}`, for the OpenAPI document: a merge patch; the code never changes. */
internal data class EstablishmentPatchRequest(
    @field:Schema(maxLength = 120)
    val name: String?,
    @field:Schema(maxLength = 300)
    val address: String?,
    @field:Schema(description = "null clears it")
    val department: String?,
    val active: Boolean?,
)

/** A valid body of UC-ORG-002: a null field was not sent. */
internal data class ProfilePatch(
    val legalName: String?,
    val tradeName: Patched<String>?,
    val nit: String?,
    val fiscalAddress: String?,
    val dteEmail: Patched<String>?,
    val vatRegime: Patched<String>?,
    val isrRegime: Patched<String>?,
)

/** A valid body of UC-ORG-003. */
internal data class EstablishmentCommand(
    val code: Int,
    val name: String,
    val address: String,
    val department: String?,
)

/** A valid body of UC-ORG-004: a null field was not sent. */
internal data class EstablishmentPatch(
    val name: String?,
    val address: String?,
    val department: Patched<String>?,
    val active: Boolean?,
)
