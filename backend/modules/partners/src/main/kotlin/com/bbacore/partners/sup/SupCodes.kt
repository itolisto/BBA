package com.bbacore.partners.sup

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "SUP". */
internal enum class SupErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-SUP-020: the supplier keeps the most live documents allowed; `params.max`. */
    SUP_DOCUMENT_LIMIT(422),

    /** BR-SUP-020: the document is already removed; `params.status`. */
    SUP_DOCUMENT_STATUS_INVALID(409),

    /** BR-SUP-023: the employee's bank details are verified already. */
    SUP_EMPLOYEE_BANK_ALREADY_VERIFIED(409),

    /** BR-SUP-023: the employee has no bank details to verify. */
    SUP_EMPLOYEE_BANK_MISSING(422),

    /** BR-SUP-023, BR-APR-002: whoever last set the employee's bank details does not verify them; `params.setBy`. */
    SUP_EMPLOYEE_BANK_SELF_VERIFY(422),

    /** BR-SUP-023: the action is not allowed in the employee's status; `params.status`. */
    SUP_EMPLOYEE_STATUS_INVALID(409),

    /** BR-SUP-002: the supplier has a payables balance, so it is not deactivated or blocked; `params.balance` (cents). */
    SUP_HAS_BALANCE(409),

    /** BR-SUP-002: the supplier has open orders or unposted invoices of its orders (waiting or rejected); `params.orders`, `params.waitingInvoices`. */
    SUP_HAS_OPEN_ORDERS(409),

    /** BR-SUP-002 (slice 16c): the supplier has import files open or with their close requested; `params.imports`. */
    SUP_HAS_OPEN_IMPORTS(409),

    /** BR-SUP-006: the supplier lacks what validation needs; `params.missing` lists it. */
    SUP_NOT_QUALIFIED(422),

    /** BR-SUP-003: the action is not allowed in the supplier's status. */
    SUP_STATUS_INVALID(409),

    /** BR-SUP-021: an authorised third party that is not rejected has the DPI; `params.number`. */
    SUP_THIRD_PARTY_DPI_DUPLICATE(409),

    /** BR-SUP-021: the authorised third party has no proof, so it is not approved. */
    SUP_THIRD_PARTY_PROOF_MISSING(422),

    /** BR-SUP-021: the action is not allowed in the third party's status, or not to this caller; `params.status` or `params.requester`. */
    SUP_THIRD_PARTY_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "SUP". [SupPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class SupPermission(
    override val code: String,
) : PermissionCode {
    EMPLOYEE_BLOCK(SupPermissions.EMPLOYEE_BLOCK),
    EMPLOYEE_CREATE(SupPermissions.EMPLOYEE_CREATE),
    EMPLOYEE_READ(SupPermissions.EMPLOYEE_READ),
    EMPLOYEE_UPDATE(SupPermissions.EMPLOYEE_UPDATE),
    EMPLOYEE_VERIFY(SupPermissions.EMPLOYEE_VERIFY),
    SUPPLIER_APPROVE(SupPermissions.SUPPLIER_APPROVE),
    SUPPLIER_BLOCK(SupPermissions.SUPPLIER_BLOCK),
    SUPPLIER_CREATE(SupPermissions.SUPPLIER_CREATE),
    SUPPLIER_READ(SupPermissions.SUPPLIER_READ),
    SUPPLIER_REVIEW(SupPermissions.SUPPLIER_REVIEW),
    SUPPLIER_UPDATE(SupPermissions.SUPPLIER_UPDATE),
}

internal object SupPermissions {
    const val EMPLOYEE_BLOCK = "employee.block"
    const val EMPLOYEE_CREATE = "employee.create"
    const val EMPLOYEE_READ = "employee.read"
    const val EMPLOYEE_UPDATE = "employee.update"
    const val EMPLOYEE_VERIFY = "employee.verify"
    const val SUPPLIER_APPROVE = "supplier.approve"
    const val SUPPLIER_BLOCK = "supplier.block"
    const val SUPPLIER_CREATE = "supplier.create"
    const val SUPPLIER_READ = "supplier.read"
    const val SUPPLIER_REVIEW = "supplier.review"
    const val SUPPLIER_UPDATE = "supplier.update"
}

@Component
internal class SupPermissionCatalog : PermissionCatalog {
    override val permissions = SupPermission.entries
}
