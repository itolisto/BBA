package com.bbacore.treasury.tre

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/** Registry: PERMISSIONS.md, "TRE": the petty-cash funds (UC-TRE-032..035, BR-TRE-019). */
internal enum class PettyCashPermission(
    override val code: String,
) : PermissionCode {
    PETTY_CASH_CONFIGURE(PettyCashPermissions.CONFIGURE),
    PETTY_CASH_READ(PettyCashPermissions.READ),
}

internal object PettyCashPermissions {
    const val CONFIGURE = "petty_cash.configure"
    const val READ = "petty_cash.read"
}

@Component
internal class PettyCashPermissionCatalog : PermissionCatalog {
    override val permissions = PettyCashPermission.entries
}

/** Registry: ERROR_CODES.md, "TRE". */
internal enum class PettyCashErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-TRE-019: a closed fund is final; `params.status`. UC-TRE-035 E4. */
    TRE_FUND_STATUS_INVALID(409),

    /** BR-TRE-019: the fund still has a ledger balance, so it is not closed; `params.balance` (cents). UC-TRE-035 E5. */
    TRE_FUND_BALANCE_OPEN(409),

    /** BR-TRE-019: the fund has open vouchers or a pending report or restoring payment, so it is not closed. UC-TRE-035 E6. */
    TRE_FUND_HAS_OPEN_DOCUMENTS(409),

    /** BR-TRE-019: the new amount is below the vouchers the fund has open; `params.open` (cents). UC-TRE-035 E7. */
    TRE_FUND_AMOUNT_BELOW_OPEN(422),

    /** BR-APR-007, BR-PAY-048: the custodian does not change while the fund has an open voucher or a report or restoring payment waiting. UC-TRE-035 E9. */
    TRE_FUND_CUSTODIAN_LOCKED(409),
    ;

    override val code: String get() = name
}

@Schema(description = "A ledger account, a branch or a user a fund names")
internal data class FundRefResponse(
    val id: UUID,
    val code: String?,
    val name: String,
)

@Schema(description = "A petty-cash fund (UC-TRE-032, UC-TRE-033; BR-TRE-019)")
internal data class PettyCashFundResponse(
    val id: UUID,
    val name: String,
    @field:Schema(description = "The cash account the fund moves: a posting account under 111 only its documents move")
    val account: FundRefResponse,
    val branch: FundRefResponse,
    @field:Schema(description = "The company user who keeps the fund and records its vouchers")
    val custodian: FundRefResponse,
    @field:Schema(description = "Cents: the amount authorised") val amount: Long,
    val status: PettyCashFundStatus,
    @field:Schema(description = "Cents: the fund's ledger balance now") val ledgerBalance: Long,
    @field:Schema(description = "Cents: the vouchers still open (`ABIERTO`, `EN_REPOSICION`)") val openVouchers: Long,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

internal enum class PettyCashFundStatus { ACTIVO, CERRADO }

@Schema(description = "The body of UC-TRE-034 and UC-TRE-035")
internal data class PettyCashFundRequest(
    @field:Schema(maxLength = 120) val name: String?,
    @field:Schema(description = "Create only: an active posting account under 111 no bank account or role holds") val accountId: UUID?,
    @field:Schema(description = "Create only") val branchId: UUID?,
    val custodianUserId: UUID?,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long?,
    @field:Schema(description = "Change only: `CERRADO`, once the ledger balance is 0 and nothing is open") val status:
        PettyCashFundStatus?,
)

/** The fields of a create (every one) or of a change (only those sent). */
internal class PettyCashFundValues(
    val name: String? = null,
    val accountId: UUID? = null,
    val branchId: UUID? = null,
    val custodianUserId: UUID? = null,
    val amount: Long? = null,
    val status: PettyCashFundStatus? = null,
)
