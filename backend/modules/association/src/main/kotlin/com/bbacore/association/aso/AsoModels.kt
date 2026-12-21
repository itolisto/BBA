package com.bbacore.association.aso

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal data class AccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

/** One operation's default account (BR-ASO-002); `account` is null while none is set. */
internal data class AccountDefaultView(
    val key: String,
    val account: AccountRef?,
)

/** UC-ASO-001. `enabled` false (no settings row) answers nothing else but the caller's seats (BR-ASO-001). */
internal data class SettingsResponse(
    val enabled: Boolean,
    @field:Schema(description = "Cents; 0 sends every credit to the Junta (BR-ASO-016)")
    val approvalLimit: Long?,
    val limitReference: String?,
    val accounts: List<AccountDefaultView>,
    @field:Schema(description = "The seat codes the caller holds (BR-ASO-033)")
    val seats: List<String>,
    val version: Long?,
)

internal data class AccountDefaultRequest(
    @field:Schema(description = "An active posting account of the company's chart")
    val accountId: UUID,
)

internal data class BankView(
    val bankCode: String,
    val bankName: String,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"])
    val accountType: String,
    @field:Schema(
        description = "Whole only for a holder of `association_member.bank_read`; otherwise `****` and its last four (BR-ASO-004)",
    )
    val accountNumber: String,
    val setBy: UUID?,
    val setAt: Instant?,
    val verified: Boolean,
    val verifiedBy: UUID?,
    val verifiedAt: Instant?,
)

/** The member's payroll instruction with V338's projection tiles (BR-ASO-006). */
internal data class InstructionResponse(
    val id: UUID,
    @field:Schema(description = "`YYYY-MM`")
    val effectiveMonth: String,
    @field:Schema(allowableValues = ["PENDIENTE", "HABILITADA", "SUSPENDIDA"])
    val state: String,
    val baseSalary: Long,
    val ordinaryBps: Int,
    @field:Schema(allowableValues = ["NO_APLICA", "PORCENTAJE", "MONTO_FIJO"])
    val extraMode: String,
    val extraBps: Int?,
    val extraAmount: Long?,
    val otherAmount: Long,
    val otherLabel: String?,
    @field:Schema(description = "Cents, half-up on the base")
    val ordinary: Long,
    val extraordinary: Long,
    @field:Schema(description = "The member's fixed deduction: ordinary + extraordinary + other")
    val deduction: Long,
    @field:Schema(description = "The employer's contribution (300 bps of the base), shown apart; never part of the deduction")
    val employerContribution: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
)

internal data class InstructionListResponse(
    val items: List<InstructionResponse>,
)

internal data class MemberResponse(
    val id: UUID,
    @field:Schema(description = "`ASO-YYYY-NNNNNN`")
    val number: String,
    val employerCode: String,
    val legacyCode: String?,
    val name: String,
    val position: String?,
    val area: String?,
    val workEmail: String?,
    val phone: String?,
    val address: String?,
    val hiredOn: LocalDate?,
    val affiliatedOn: LocalDate?,
    val leftOn: LocalDate?,
    @field:Schema(allowableValues = ["POR_CONFIRMAR", "ACTIVO", "INACTIVO"])
    val status: String,
    val bank: BankView?,
    @field:Schema(description = "The latest instruction; null while the member has none")
    val instruction: InstructionResponse?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

internal data class MemberListResponse(
    val items: List<MemberResponse>,
    val page: PageInfo,
)

internal data class RateAgreementResponse(
    val id: UUID,
    @field:Schema(allowableValues = ["HASTA_100K", "TRAMO_100K_101K", "MAYOR_101K", "VEHICULO", "RENDIMIENTO_AHORRO"])
    val band: String,
    @field:Schema(description = "Basis points (two decimals of percent); null is \"Por definir\"")
    val rateBps: Int?,
    val effectiveOn: LocalDate,
    val previousBps: Int?,
    val actReference: String,
    val reason: String,
    val recordedBy: UUID?,
    val recordedAt: Instant,
)

internal data class RateInForce(
    val band: String,
    val rateBps: Int?,
    val effectiveOn: LocalDate?,
    val actReference: String?,
    @field:Schema(description = "False while the band has no rate: a loan of it cannot be formalised (BR-ASO-010)")
    val formalisable: Boolean,
)

internal data class RatesResponse(
    val date: LocalDate,
    val bands: List<RateInForce>,
    @field:Schema(description = "Every agreement, the latest effective date first")
    val history: List<RateAgreementResponse>,
)

internal data class RateRequest(
    val band: String,
    val rateBps: Int,
    val effectiveOn: LocalDate,
    val actReference: String,
    val reason: String,
)

internal data class Officer(
    val userId: UUID,
    val name: String,
)

internal data class SeatView(
    val seat: String,
    val code: String,
    val officers: List<Officer>,
)

internal data class LimitView(
    val amount: Long,
    val reference: String?,
    val setBy: UUID?,
    val setAt: Instant?,
)

internal data class AuthorisationMatrixResponse(
    val limit: LimitView,
    @field:Schema(description = "Up to the limit, inclusive: the holders of `upToLimit`; above it, of `aboveLimit` (BR-ASO-016)")
    val routing: Map<String, String>,
    val seats: List<SeatView>,
    val version: Long,
)

internal data class LimitRequest(
    @field:Schema(description = "Cents; 0 sends every credit to the Junta")
    val approvalLimit: Long,
    val actReference: String,
)
