package com.bbacore.inventory.inv

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

@Schema(description = "An account or a business line a node names (UC-INV-012)")
internal data class NamedRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "The account or business line that applies to the items on a node, and where it comes from (BR-INV-015)")
internal data class EffectiveRef(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "`NODE` (the node's own), `ANCESTOR` (a node above it) or `ROLE` (the account the system role names)")
    val source: String,
)

@Schema(description = "What applies to the items on a node: its own, else its nearest ancestor's, else the system role's (BR-INV-015)")
internal data class EffectiveAccounts(
    val inventoryAccount: EffectiveRef?,
    val salesAccount: EffectiveRef?,
    val costAccount: EffectiveRef?,
    @field:Schema(description = "Own or an ancestor's; a business line has no system role") val businessLine: EffectiveRef?,
)

@Schema(description = "A node's sales account at one branch (T-PRICE stage 4, R-21 b, provisional; BR-INV-015)")
internal data class BranchSalesAccount(
    val branch: NamedRef,
    val salesAccount: NamedRef,
)

@Schema(description = "One branch's sales account in UC-INV-013/014's body")
internal data class BranchSalesAccountRequest(
    @field:Schema(format = "uuid") val branchId: UUID,
    @field:Schema(format = "uuid") val salesAccountId: UUID,
)

@Schema(description = "A node of the item catalogue: a class, a family or a subfamily (UC-INV-012..014)")
internal data class ItemClassResponse(
    val id: UUID,
    @field:Schema(description = "1 to 6 capital letters or digits; never changes (BR-INV-014)") val code: String,
    val name: String,
    @field:Schema(description = "1 class, 2 family, 3 subfamily") val level: Int,
    @field:Schema(description = "null for a class") val parentId: UUID?,
    @field:Schema(description = "The codes from the class down joined with `/`, such as `AB/BEB`") val path: String,
    val active: Boolean,
    val inventoryAccount: NamedRef?,
    val salesAccount: NamedRef?,
    @field:Schema(
        description =
            "The node's sales account per branch, by branch code (R-21 b): an item under it sold at that branch posts there, " +
                "before the node's own sales account",
    )
    val branchSalesAccounts: List<BranchSalesAccount>,
    val costAccount: NamedRef?,
    val businessLine: NamedRef?,
    val effective: EffectiveAccounts,
    @field:Schema(description = "Active child nodes") val childCount: Int,
    @field:Schema(description = "Products that sit on this node itself") val productCount: Long,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-INV-013 (create) and UC-INV-014 (change; `code` and `parentId` are not accepted)")
internal data class ItemClassRequest(
    @field:Schema(description = "Create only; never changes", maxLength = 6, pattern = "^[A-Z0-9]+$") val code: String?,
    @field:Schema(maxLength = 100) val name: String?,
    @field:Schema(description = "Create only; absent or null for a class", format = "uuid", nullable = true) val parentId: UUID?,
    @field:Schema(description = "Change only") val active: Boolean?,
    @field:Schema(format = "uuid", nullable = true) val inventoryAccountId: UUID?,
    @field:Schema(format = "uuid", nullable = true) val salesAccountId: UUID?,
    @field:Schema(format = "uuid", nullable = true) val costAccountId: UUID?,
    @field:Schema(format = "uuid", nullable = true) val businessLineId: UUID?,
    @field:Schema(
        description =
            "The whole set of the node's sales accounts per branch, at most one per branch (`[]` removes them); absent keeps " +
                "them. Needs `item_account.update`",
    )
    val branchSalesAccounts: List<BranchSalesAccountRequest>?,
)
