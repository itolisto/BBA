package com.bbacore.partners.cli

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "CLI". */
internal enum class CliErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /**
     * BR-CLI-015: a clean-up names customers that cannot be stopped; `params.customers` `[{code, reason}]`, the reason
     * `HAS_BALANCE` or `STATUS`. Nothing changes.
     */
    CLI_CLEANUP_REFUSED(409),

    /**
     * BR-BIL-005 (slice 20b): a contract line's fields do not fit its kind, or a new line's item is not an active `SERVICIO`;
     * `params.line` (1-based in the body) and `params.reason` (`FIELDS`, `NOT_SERVICE`).
     */
    CLI_CONTRACT_LINE_KIND_INVALID(422),

    /** BR-BIL-005 (slice 20b): a contract with a `PUESTO` line names no project; `params.contract` (its reference). */
    CLI_CONTRACT_PROJECT_REQUIRED(422),

    /** BR-CLI-007: the consumer final's fields named in `params.fields` cannot change, or it cannot be stopped. */
    CLI_FINAL_CONSUMER_FIXED(409),

    /** BR-CLI-009: the customer has a receivables balance, so it is not deactivated or blocked; `params.balance` (cents). */
    CLI_HAS_BALANCE(409),

    /** BR-CLI-010: the customer lacks what validation needs; `params.missing` lists it. */
    CLI_NOT_QUALIFIED(422),

    /** BR-BIL-006 (slice 20b): a new rate starts on or before the end of the line's last billed period; `params.billedThrough`. */
    CLI_RATE_BEFORE_BILLED(422),

    /**
     * BR-CLI-020 (T-AR A1): a new version is refused while one is in the works; `params.matrixId` is the one open.
     */
    CLI_MATRIX_OPEN(409),

    /** BR-CLI-020: a draft is changed, submitted or discarded only by its creator (a holder of `.approve` also discards). */
    CLI_MATRIX_NOT_DRAFT_CREATOR(403),

    /** BR-CLI-019: a range set is refused; `params.row` (1-based) and `params.reason` (`EMPTY`, `CEILING`, `INSTALMENTS`). */
    CLI_MATRIX_RANGES_INVALID(422),

    /** BR-CLI-020: the action is not allowed in the matrix's status; `params.status`. */
    CLI_MATRIX_STATUS_INVALID(409),

    /** BR-CLI-001: the action is not allowed in the customer's status. */
    CLI_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "CLI". [CliPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class CliPermission(
    override val code: String,
) : PermissionCode {
    CUSTOMER_APPROVE(CliPermissions.CUSTOMER_APPROVE),
    CUSTOMER_BLOCK(CliPermissions.CUSTOMER_BLOCK),
    CUSTOMER_CREATE(CliPermissions.CUSTOMER_CREATE),
    CUSTOMER_READ(CliPermissions.CUSTOMER_READ),
    CUSTOMER_REVIEW(CliPermissions.CUSTOMER_REVIEW),
    CUSTOMER_UPDATE(CliPermissions.CUSTOMER_UPDATE),
    STORE_CREDIT_MATRIX_APPROVE(CliPermissions.STORE_CREDIT_MATRIX_APPROVE),
    STORE_CREDIT_MATRIX_PREPARE(CliPermissions.STORE_CREDIT_MATRIX_PREPARE),
    STORE_CREDIT_READ(CliPermissions.STORE_CREDIT_READ),
}

internal object CliPermissions {
    const val CUSTOMER_APPROVE = "customer.approve"
    const val CUSTOMER_BLOCK = "customer.block"
    const val CUSTOMER_CREATE = "customer.create"
    const val CUSTOMER_READ = "customer.read"
    const val CUSTOMER_REVIEW = "customer.review"
    const val CUSTOMER_UPDATE = "customer.update"

    /** T-AR A1 (BR-CLI-020): another holder approves or rejects a matrix version, and any holder discards a draft. */
    const val STORE_CREDIT_MATRIX_APPROVE = "store_credit_matrix.approve"
    const val STORE_CREDIT_MATRIX_PREPARE = "store_credit_matrix.prepare"

    /** Declared here, the lower module, and used by `sales` for the plans, the batches and the ledger (V270 T-AR). */
    const val STORE_CREDIT_READ = "store_credit.read"
}

@Component
internal class CliPermissionCatalog : PermissionCatalog {
    override val permissions = CliPermission.entries
}
