package com.bbacore.inventory.inv

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "INV". */
internal enum class InvErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-INV-030 (slice 17-adj, designed): the adjustment is not pending; `params.status`. */
    INV_ADJUSTMENT_STATUS_INVALID(409),

    /** BR-INV-031 (slice 17-adj, designed): an entry line has no value and the approval sends none; `params.line`. */
    INV_ADJUSTMENT_VALUE_REQUIRED(422),

    /** BR-INV-014: a node with active child nodes is not deactivated; `params.count`. */
    INV_CLASS_HAS_ACTIVE_CHILDREN(409),

    /** BR-INV-014: a node whose parent is inactive is not reactivated. */
    INV_CLASS_PARENT_INACTIVE(409),

    /** BR-INV-033 (slice 12g): a new import row's barcode is another product's; `params.row` (1-based), `params.product`. */
    INV_IMPORT_BARCODE_TAKEN(409),

    /** BR-INV-033 (slice 12g): a new import row names a class the company does not have; `params.row`, `params.classCode`. */
    INV_IMPORT_CLASS_UNKNOWN(422),

    /** BR-INV-033 (slice 12g): a family or subfamily code exists under its parent with another name; `params.row`, `params.path`. */
    INV_IMPORT_NODE_NAME_MISMATCH(409),

    /** BR-INV-002: the origin holds less than the transfer moves; `params`: product, branch, available, requested. */
    INV_INSUFFICIENT_STOCK(422),

    /**
     * BR-PAY-049 (slice 14d-1, c-107 b): a return to a supplier leaves at its purchase's cost, and the stock holds less value than that, or
     * the return empties the stock and leaves value behind; `params`: product, branch, `stockValue`, `returnValue` (cents).
     */
    INV_RETURN_STOCK_VALUE(422),

    /** BR-INV-015 (slice 12b): the item has stock movements, so its inventory account is fixed; `params.accountId`. */
    INV_INVENTORY_ACCOUNT_FIXED(409),

    /** BR-INV-015, BR-INV-021 (slice 12f): no level and no role names an inventory account for the product; `params.product`. */
    INV_INVENTORY_ACCOUNT_MISSING(422),

    /** BR-INV-015: an account a node or an item names is not one the rule allows; `params`: field, reason. */
    INV_ITEM_ACCOUNT_NOT_ALLOWED(422),

    /**
     * BR-INV-040 (T-PRICE): a price asked as a margin on a cost source the product has no cost of (no stock at the branch for
     * `AVERAGE`, no live purchase for `LAST_PURCHASE`, a service); `params.productId`, `params.costSource`.
     */
    INV_MARGIN_COST_MISSING(422),

    /**
     * BR-INV-040 (T-PRICE stage 2): one line of a price batch was refused, so nothing of the batch was written; `params.line` (its
     * position, from 0), `params.productId`, `params.reason` (the refusing code) and `params.reasonParams` (that code's params).
     */
    INV_PRICE_BATCH_LINE_REFUSED(422),

    /** BR-INV-009: a movement would be dated before the last one of its product and branch; `params.product`, `params.lastDate`. */
    INV_MOVEMENT_BEFORE_LAST(409),

    /** BR-INV-021 (slice 12f): a load's product already has movements at the branch; `params.line` (1-based), `params.product`. */
    INV_OPENING_HAS_MOVEMENTS(409),

    /** BR-INV-022 (slice 12f): a movement follows a line's `APERTURA` at the branch, so the load is not voided; `params.product`. */
    INV_OPENING_MOVED(409),

    /** BR-INV-022 (slice 12f): the load is not in the status the action needs; `params.status`. */
    INV_OPENING_STATUS_INVALID(409),

    /** BR-INV-010: the kind of a product with history does not change; `params.history`, the sources that exist. */
    INV_PRODUCT_HAS_HISTORY(409),

    /**
     * BR-INV-003, BR-INV-010: under its lock a product named by a document is no longer of the kind the document read (its kind
     * changed while the document was being recorded); `params.product` (code). Answered by `inventory.api`, never by a trigger.
     */
    INV_PRODUCT_KIND_CHANGED(409),

    /** BR-INV-017: a purchase line names a product not available for purchase; `params.product`, `params.lineNo` when known. */
    INV_PRODUCT_NOT_FOR_PURCHASE(422),

    /** BR-INV-032 (slice 17-adj, designed): a consumption line's product is not for consumption; `params.line`, `params.product`. */
    INV_PRODUCT_NOT_FOR_CONSUMPTION(422),

    /** BR-INV-032 (slice 17-adj, designed): the consumption account fails the test; `params.reason`. */
    INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED(422),

    /** BR-COA-007, BR-INV-031 (slice 17-adj, designed): a role the adjustment's entry posts to names no account; `params.role`. */
    INV_SYSTEM_ACCOUNT_MISSING(422),

    /** BR-INV-017: a sale line names a product not available for sale; `params.product`, `params.lineNo` when known. */
    INV_PRODUCT_NOT_FOR_SALE(422),

    /**
     * BR-INV-026 (slice 12d): the store-segment price falls below the average cost at one branch or more and the body did not confirm;
     * `params.branches`, each `{branch, unitPrice, averageCost, netPrice}` (the two figures null without `stock_cost.read`); for a
     * batch (UC-INV-042) `params.lines`, each `{line, productId, branches}`.
     */
    INV_PRICE_BELOW_COST(409),

    /** BR-INV-005: the transfer is no longer pending; `params.status`. */
    INV_TRANSFER_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "INV". [InvPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class InvPermission(
    override val code: String,
) : PermissionCode {
    ITEM_ACCOUNT_UPDATE(InvPermissions.ITEM_ACCOUNT_UPDATE),
    ITEM_CLASS_CREATE(InvPermissions.ITEM_CLASS_CREATE),
    ITEM_CLASS_UPDATE(InvPermissions.ITEM_CLASS_UPDATE),
    PRODUCT_CREATE(InvPermissions.PRODUCT_CREATE),
    PRODUCT_IMPORT(InvPermissions.PRODUCT_IMPORT),
    PRODUCT_READ(InvPermissions.PRODUCT_READ),
    PRODUCT_UPDATE(InvPermissions.PRODUCT_UPDATE),
    SALE_PRICE_UPDATE(InvPermissions.SALE_PRICE_UPDATE),
    STOCK_ADJUSTMENT_APPROVE(InvPermissions.STOCK_ADJUSTMENT_APPROVE),
    STOCK_ADJUSTMENT_CREATE(InvPermissions.STOCK_ADJUSTMENT_CREATE),
    STOCK_ADJUSTMENT_READ(InvPermissions.STOCK_ADJUSTMENT_READ),
    STOCK_COST_READ(InvPermissions.STOCK_COST_READ),
    STOCK_READ(InvPermissions.STOCK_READ),
    STOCK_OPENING_CREATE(InvPermissions.STOCK_OPENING_CREATE),
    STOCK_OPENING_VOID(InvPermissions.STOCK_OPENING_VOID),
    STOCK_TRANSFER_APPROVE(InvPermissions.STOCK_TRANSFER_APPROVE),
    STOCK_TRANSFER_CREATE(InvPermissions.STOCK_TRANSFER_CREATE),
    STOCK_TRANSFER_READ(InvPermissions.STOCK_TRANSFER_READ),
}

internal object InvPermissions {
    const val ITEM_ACCOUNT_UPDATE = "item_account.update"
    const val ITEM_CLASS_CREATE = "item_class.create"
    const val ITEM_CLASS_UPDATE = "item_class.update"
    const val PRODUCT_CREATE = "product.create"
    const val PRODUCT_IMPORT = "product.import"
    const val PRODUCT_READ = "product.read"
    const val PRODUCT_UPDATE = "product.update"
    const val SALE_PRICE_UPDATE = "sale_price.update"
    const val STOCK_ADJUSTMENT_APPROVE = "stock_adjustment.approve"
    const val STOCK_ADJUSTMENT_CREATE = "stock_adjustment.create"
    const val STOCK_ADJUSTMENT_READ = "stock_adjustment.read"
    const val STOCK_COST_READ = "stock_cost.read"
    const val STOCK_READ = "stock.read"
    const val STOCK_OPENING_CREATE = "stock_opening.create"
    const val STOCK_OPENING_VOID = "stock_opening.void"
    const val STOCK_TRANSFER_APPROVE = "stock_transfer.approve"
    const val STOCK_TRANSFER_CREATE = "stock_transfer.create"
    const val STOCK_TRANSFER_READ = "stock_transfer.read"

    /** `partners`' code: naming a product's main supplier needs it, and the card shows the supplier only with it (UC-INV-002/004/005). */
    const val SUPPLIER_READ = "supplier.read"
}

@Component
internal class InvPermissionCatalog : PermissionCatalog {
    override val permissions = InvPermission.entries
}
