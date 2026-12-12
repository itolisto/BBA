package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * BR-PAY-043 as BR-PAY-051 reuses it: the account a regularisation note names is the account an adjustment of a payment may name
 * (an active posting account that no system role, subledger group, bank account or item names, outside the company's excluded
 * groups), read `FOR SHARE` until the posting, with the dimensions it requires given and the dimension values active. The database
 * proves the same at the approval (`supplier_payment_adjustment_proof`).
 */
@Component
internal class NoteAccountChecks(
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val holds: List<AccountHolds>,
    private val controlled: List<ControlledAccounts>,
    private val paymentSettings: PaymentSettingsService,
) {
    /** The dimension values a note names, as [DimensionRef] under a shared lock. */
    class Dims(
        val branch: DimensionRef,
        val costCenter: DimensionRef?,
        val businessLine: DimensionRef?,
        val project: DimensionRef?,
    )

    /**
     * The note's dimension values, shared-locked; a missing or inactive one is a field error (`REFERENCE_NOT_FOUND`,
     * `REFERENCE_INACTIVE`) joined to [errors]. Returns null when a fault was added.
     */
    fun dimensionsOf(
        branchId: UUID,
        costCenterId: UUID?,
        businessLineId: UUID?,
        projectId: UUID?,
        errors: MutableList<FieldError>,
    ): Dims? {
        val before = errors.size
        val found =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to listOf(branchId),
                    DimensionKind.COST_CENTER to listOfNotNull(costCenterId),
                    DimensionKind.BUSINESS_LINE to listOfNotNull(businessLineId),
                    DimensionKind.PROJECT to listOfNotNull(projectId),
                ),
                forShare = true,
            )

        fun one(
            kind: DimensionKind,
            id: UUID?,
            field: String,
        ): DimensionRef? {
            if (id == null) return null
            val value = found[kind]?.get(id)
            when {
                value == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                !value.active -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
            }
            return value
        }
        val branch = one(DimensionKind.BRANCH, branchId, "branchId")
        val costCenter = one(DimensionKind.COST_CENTER, costCenterId, "costCenterId")
        val businessLine = one(DimensionKind.BUSINESS_LINE, businessLineId, "businessLineId")
        val project = one(DimensionKind.PROJECT, projectId, "projectId")
        if (errors.size > before || branch == null) return null
        return Dims(branch, costCenter, businessLine, project)
    }

    /**
     * The account [accountId], read `FOR SHARE`, must be one a note may name (`PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED` with `reason`),
     * and the dimensions it requires are given ([errors] gets `REQUIRED` on the field). A missing account is `REFERENCE_NOT_FOUND`.
     */
    fun account(
        accountId: UUID,
        dims: Dims,
        errors: MutableList<FieldError>,
    ): AccountRef? {
        val account = accounts.find(listOf(accountId), forShare = true)[accountId]
        if (account == null) {
            errors += FieldError("accountId", FieldErrorCode.REFERENCE_NOT_FOUND)
            return null
        }
        val held =
            holds.any { it.holder(EXPENSE_HOLD_ROLE, accountId) != null } ||
                controlled.any { accountId in it.controlledAmong(listOf(accountId)) }
        val reason =
            when {
                account.role != "POSTING" -> "NOT_POSTING"
                account.status != "ACTIVE" -> "INACTIVE"
                account.systemRoles.isNotEmpty() || account.subledgerGroup -> "SYSTEM_ROLE"
                held -> "HELD"
                paymentSettings.excludedPrefixesShared().any { account.code.startsWith(it) } -> "GROUP"
                else -> null
            }
        if (reason != null) throw ApiException(PayErrorCode.PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED, mapOf("reason" to reason))
        if ("COST_CENTER" in account.requiredDimensions && dims.costCenter == null) {
            errors += FieldError("costCenterId", FieldErrorCode.REQUIRED)
        }
        if ("BUSINESS_LINE" in account.requiredDimensions && dims.businessLine == null) {
            errors += FieldError("businessLineId", FieldErrorCode.REQUIRED)
        }
        if ("PROJECT" in account.requiredDimensions && dims.project == null) errors += FieldError("projectId", FieldErrorCode.REQUIRED)
        return account
    }

    /** The faults of [errors] in one answer, when there are any. */
    fun throwIfAny(errors: List<FieldError>) {
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }
}
