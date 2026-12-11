package com.bbacore.partners.emp

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** BR-SUP-023: an employee is `ACTIVO` or `INACTIVO`. */
internal enum class EmployeeStatus { ACTIVO, INACTIVO }

/** The company user who is the employee, with the user's name (null when the user no longer exists in the company). */
internal data class EmployeeUser(
    val id: UUID,
    val name: String?,
)

/** UC-SUP-010..015: an employee as every endpoint answers it ("The employee's shape", UseCase-SUP.md). */
internal data class EmployeeResponse(
    val id: UUID,
    @field:Schema(description = "`EMP-YYYY-NNNNNN`")
    val code: String,
    val name: String,
    @field:Schema(description = "The DPI's CUI, 13 digits")
    val cui: String,
    @field:Schema(description = "Digits with an optional final K; null when not given")
    val nit: String?,
    val status: EmployeeStatus,
    @field:Schema(description = "The last status change's reason, who and when; null while the status never changed")
    val statusReason: String?,
    val statusChangedAt: Instant?,
    val statusChangedBy: UUID?,
    @field:Schema(description = "The bank's code; null until slice 14b-5 brings the list of banks")
    val bankCode: String?,
    val bankName: String?,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"])
    val bankAccountType: String?,
    @field:Schema(
        description =
            "Whole only for a holder of `employee.update` or `employee.verify`; to a reader alone masked to `****` and its last " +
                "four characters (BR-SUP-023)",
    )
    val bankAccountNumber: String?,
    @field:Schema(description = "Who last set or changed the bank details, and when; null while they were never set")
    val bankDetailsSetBy: UUID?,
    val bankDetailsSetAt: Instant?,
    @field:Schema(description = "BR-SUP-023: verified by another person than `bankDetailsSetBy`; cleared when the details change")
    val bankVerified: Boolean,
    val bankVerifiedBy: UUID?,
    val bankVerifiedAt: Instant?,
    val user: EmployeeUser?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

internal data class EmployeeListResponse(
    val items: List<EmployeeResponse>,
    val page: com.bbacore.platform.api.list.PageInfo,
)

/** UC-SUP-012 (every field but `name` and `cui` optional) and UC-SUP-013 (a merge patch: `null` clears an optional field). */
internal data class EmployeeRequest(
    @field:Schema(description = "1 to 200 characters, one line")
    val name: String?,
    @field:Schema(description = "13 digits; spaces and hyphens between them are removed")
    val cui: String?,
    @field:Schema(description = "A NIT: digits, the last may be K; punctuation and leading zeros are removed")
    val nit: String?,
    @field:Schema(description = "Up to 80 characters; the bank details are all three or none")
    val bankName: String?,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"])
    val bankAccountType: String?,
    @field:Schema(description = "Up to 40 characters")
    val bankAccountNumber: String?,
    @field:Schema(description = "A user of the company who is this employee; one employee per user")
    val userId: UUID?,
)

/** UC-SUP-015. */
internal data class EmployeeStatusRequest(
    @field:Schema(allowableValues = ["ACTIVO", "INACTIVO"])
    val status: String,
    @field:Schema(description = "1 to 500 characters")
    val reason: String,
)
