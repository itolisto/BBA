package com.bbacore.partners.cli

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** UC-CLI-011: a batch's members counted by status. `other` is INACTIVO or BLOQUEADO. */
internal data class CustomerBatchCounts(
    val pendingValidation: Int,
    val pendingApproval: Int,
    val active: Int,
    val rejected: Int,
    val other: Int,
)

/** The step of the batch a member waits at (BR-CLI-014), or the step a bulk rejection names (UC-CLI-018). */
internal enum class BatchStep(
    val status: CustomerStatus,
    /** A member at this step is unchanged since its load (1) or its validation (2): one update, the validation, since its insert. */
    val version: Long,
) {
    VALIDATION(CustomerStatus.PENDIENTE_VALIDACION, 1),
    APPROVAL(CustomerStatus.PENDIENTE_APROBACION, 2),
    ;

    companion object {
        /** The step [status] and [version] put a member at, or null when it has left the batch's steps. */
        fun of(
            status: CustomerStatus,
            version: Long,
        ): BatchStep? = entries.firstOrNull { it.status == status && it.version == version }
    }
}

/** UC-CLI-016: one member of a batch. */
internal data class CustomerBatchMember(
    val id: UUID,
    val code: String,
    val legalName: String,
    @field:Schema(allowableValues = ["NIT", "CUI"])
    val idKind: String,
    val nit: String,
    val employeeCode: String?,
    val status: CustomerStatus,
    val version: Long,
    /** The batch's step the member waits at, or null once it changed or moved on alone. */
    val batchStep: BatchStep?,
)

/** UC-CLI-010, UC-CLI-011, UC-CLI-016: a batch. [members] only on the batch's own page and the bulk actions' answers. */
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class CustomerBatchResponse(
    val id: UUID,
    val sourceLabel: String,
    val rowCount: Int,
    val createdAt: Instant,
    val createdBy: UUID?,
    val createdByName: String?,
    val counts: CustomerBatchCounts,
    val atValidation: Int,
    val atApproval: Int,
    val members: List<CustomerBatchMember>? = null,
)

/** UC-CLI-012, UC-CLI-017, UC-CLI-018: a member the action left out, and why: `STATUS` (not at the step) or `CHANGED` (changed since, or a later round). */
internal data class BatchLeftOut(
    val code: String,
    val status: CustomerStatus,
    @field:Schema(allowableValues = ["STATUS", "CHANGED"])
    val reason: String,
)

/** The answer of UC-CLI-012, UC-CLI-017 and UC-CLI-018. */
internal data class BatchDecisionResponse(
    val acted: Int,
    val leftOut: List<BatchLeftOut>,
    val batch: CustomerBatchResponse,
)

/** UC-CLI-010's body, for the OpenAPI document only: the controller reads the body with `JsonBody`. */
internal data class CustomerBatchRequest(
    @field:Schema(maxLength = 120)
    val sourceLabel: String,
    @field:Schema(minLength = 1)
    val rows: List<CustomerBatchRowRequest>,
)

/** One roster row (UC-CLI-010): a `SOCIO` person; credit only with both a limit and days. */
internal data class CustomerBatchRowRequest(
    @field:Schema(maxLength = 20)
    val employeeCode: String,
    @field:Schema(maxLength = 200)
    val legalName: String,
    @field:Schema(allowableValues = ["NIT", "CUI"], defaultValue = "NIT")
    val idKind: String?,
    @field:Schema(maxLength = 20)
    val nit: String,
    val fiscalVerified: Boolean?,
    @field:Schema(description = "Cents")
    val creditLimit: Long?,
    val creditDays: Int?,
    val email: String?,
    val phone: String?,
)

/** UC-CLI-018's body. */
internal data class BatchRejectRequest(
    val step: BatchStep,
    @field:Schema(maxLength = 500)
    val reason: String,
)
