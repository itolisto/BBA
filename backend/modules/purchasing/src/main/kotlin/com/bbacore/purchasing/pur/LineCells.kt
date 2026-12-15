package com.bbacore.purchasing.pur

import com.bbacore.inventory.api.ItemAccounts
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
import com.bbacore.purchasing.api.FixedAssetIntake
import com.bbacore.purchasing.pay.EXPENSE_HOLD_ROLE
import com.bbacore.purchasing.pay.expenseAccountError
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Component
import java.util.UUID

@Schema(description = "The account a line names or posts to")
internal data class CellAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "A cost centre or business line of a line's cell")
internal data class CellDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(
    description =
        "The account and dimensions a line posts, or will post, to (BR-PUR-027): an empty one is \"Sin asignar\". The account is null " +
            "on an `INVENTARIO` line whose item names none, on an `IMPORTACION` line and on a late cost, and on a line of an order " +
            "saved before B3 that names none",
)
internal data class BudgetCellView(
    val account: CellAccountRef?,
    val costCenter: CellDimensionRef?,
    val businessLine: CellDimensionRef?,
)

/** One line whose cell is asked: an `INVENTARIO` line its [productId], any other its [accountId] (null on an order saved before B3). */
internal data class CellLine(
    val kind: LineKind,
    val productId: UUID?,
    val accountId: UUID?,
)

/**
 * BR-PUR-027: the cell of a draft or stored line, resolved as the posting resolves it and never by the web (BR-REP-034). An
 * `INVENTARIO` line takes its item's inventory account and the item's business line, else the document's (`ItemAccounts`, BR-INV-015,
 * BR-DIM-002 as revised, read without a lock: a read); the others the account they name and the document's business line; the cost
 * centre is always the document's. A posted invoice's cells are its entry's, not these (`SupplierInvoiceService`).
 */
@Component
internal class LineCells(
    private val itemAccounts: ItemAccounts,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
) {
    /** The cells of [lines] in their order, for a document with [costCenterId] and [businessLineId]. */
    fun resolve(
        costCenterId: UUID?,
        businessLineId: UUID?,
        lines: List<CellLine>,
    ): List<BudgetCellView> {
        if (lines.isEmpty()) return emptyList()
        val items = itemAccounts.posting(lines.mapNotNull { it.productId }.distinct(), null)
        val accountIds =
            lines.map { line ->
                if (line.kind == LineKind.INVENTARIO) line.productId?.let { items[it] }?.inventoryAccountId else line.accountId
            }
        // BR-DIM-002 as revised: the item's business line on its line, else the document's.
        val lineIds = lines.map { line -> line.productId?.let { items[it] }?.businessLineId ?: businessLineId }
        val refs = refs(accountIds, costCenterId, lineIds)
        return lines.indices.map { index ->
            BudgetCellView(
                account = accountIds[index]?.let { refs.accounts[it] },
                costCenter = refs.costCenter,
                businessLine = lineIds[index]?.let { refs.businessLines[it] },
            )
        }
    }

    /** The cells of lines whose account and business line are already known (a posted invoice's entry lines, an IMPORTACION line). */
    fun named(
        costCenterId: UUID?,
        lines: List<Pair<UUID?, UUID?>>,
    ): List<BudgetCellView> {
        val refs = refs(lines.map { it.first }, costCenterId, lines.map { it.second })
        return lines.map { (account, businessLine) ->
            BudgetCellView(account?.let { refs.accounts[it] }, refs.costCenter, businessLine?.let { refs.businessLines[it] })
        }
    }

    private data class Refs(
        val accounts: Map<UUID, CellAccountRef>,
        val costCenter: CellDimensionRef?,
        val businessLines: Map<UUID, CellDimensionRef>,
    )

    private fun refs(
        accountIds: List<UUID?>,
        costCenterId: UUID?,
        businessLineIds: List<UUID?>,
    ): Refs {
        val named =
            accounts
                .find(accountIds.filterNotNull().distinct())
                .mapValues { (_, a) -> CellAccountRef(a.id, a.code, a.name) }
        val values =
            dimensions.findAll(
                mapOf(
                    DimensionKind.COST_CENTER to listOfNotNull(costCenterId),
                    DimensionKind.BUSINESS_LINE to businessLineIds.filterNotNull().distinct(),
                ),
            )

        fun ref(value: DimensionRef) = CellDimensionRef(value.id, value.code, value.name, value.active)
        return Refs(
            named,
            costCenterId?.let { values[DimensionKind.COST_CENTER]?.get(it) }?.let(::ref),
            values[DimensionKind.BUSINESS_LINE].orEmpty().mapValues { (_, v) -> ref(v) },
        )
    }
}

/**
 * BR-PAY-009's test of the account a `GASTO` or `ACTIVO_FIJO` line names, and BR-AST-007's for an asset line, shared by the supplier
 * invoice and the purchase order (BR-PUR-026: an order's account is never one the invoice would refuse). Fail closed:
 * `FixedAssetIntake` absent refuses an asset line (backend/CLAUDE.md).
 */
@Component
internal class LineAccountChecks(
    private val accounts: Accounts,
    private val holds: List<AccountHolds>,
    /** Since slice 12a stage 3: the accounts of `inventory`'s nodes and products (BR-INV-015, BR-PAY-009 as widened). */
    private val controlled: List<ControlledAccounts>,
    private val assetIntake: ObjectProvider<FixedAssetIntake>,
) {
    /**
     * BR-PAY-009 (BR-TRE-005's rule for a document's own account): an active posting account no system role names, not beside the
     * receivables, suppliers or inventory account, and not a bank account's ledger account; since slice 12a stage 3 not an account a
     * catalogue node or a product names, nor one in the group of one named as inventory (BR-INV-015).
     */
    fun accountError(
        id: UUID,
        found: Map<UUID, AccountRef>,
    ): FieldErrorCode? {
        val account = found[id] ?: return FieldErrorCode.REFERENCE_NOT_FOUND
        val held = holds.any { it.holder(EXPENSE_HOLD_ROLE, id) != null } || controlled.any { id in it.controlledAmong(listOf(id)) }
        return expenseAccountError(account, held = held)
    }

    /**
     * BR-AST-007 (slice 19a stage 2): the accounts of the `ACTIVO_FIJO` lines among [lines] that are an active class's asset account,
     * asked of `assets` in one statement; none asked when there is no asset line.
     */
    fun assetAccountsOf(lines: List<Pair<LineKind, UUID?>>): Set<UUID> {
        val asked = lines.filter { it.first == LineKind.ACTIVO_FIJO }.mapNotNull { it.second }.distinct()
        return if (asked.isEmpty()) emptySet() else assetIntake().assetAccountsAmong(asked)
    }

    /** [accountError], and for an `ACTIVO_FIJO` line an account that is no active class's asset account (BR-AST-007). */
    fun assetLineError(
        kind: LineKind,
        id: UUID,
        found: Map<UUID, AccountRef>,
        assetAccounts: Set<UUID>,
    ): FieldErrorCode? =
        accountError(id, found)
            ?: FieldErrorCode.REFERENCE_NOT_ALLOWED.takeIf { kind == LineKind.ACTIVO_FIJO && id !in assetAccounts }

    /**
     * BR-PUR-026 (UC-PUR-003 E3, E7, E8; UC-PUR-011 E10, E11): the accounts of an order's lines. [ApiException]-free: a not-found or
     * inactive account is a field error at the line's `path.accountId`, in [OrderLineAccounts.errors]; the first line (in order) that
     * lacks its account, has one it may not have, or whose account the invoice's test refuses is [OrderLineAccounts.fault]
     * (`PUR_LINE_ACCOUNT_REQUIRED`, `PUR_LINE_ACCOUNT_NOT_ALLOWED`), thrown by the caller once the other references are sound.
     */
    fun orderLines(lines: List<OrderLineAccount>): OrderLineAccounts {
        val named = lines.filter { it.kind != LineKind.INVENTARIO }.mapNotNull { it.accountId }.distinct()
        val found = if (named.isEmpty()) emptyMap() else accounts.find(named)
        val assetAccounts = assetAccountsOf(lines.map { it.kind to it.accountId })
        val errors = mutableListOf<FieldError>()
        val faults = sortedMapOf<Int, ApiException>()
        lines.forEachIndexed { index, line ->
            val id = line.accountId
            when {
                line.kind == LineKind.INVENTARIO ->
                    if (id != null) faults[index] = notAllowed(line.lineNo, REASON_NOT_FOR_INVENTORY)
                id == null -> faults[index] = ApiException(PurErrorCode.PUR_LINE_ACCOUNT_REQUIRED, mapOf("lineNo" to line.lineNo))
                else ->
                    when (val code = assetLineError(line.kind, id, found, assetAccounts)) {
                        null -> Unit
                        FieldErrorCode.REFERENCE_NOT_ALLOWED ->
                            faults[index] =
                                notAllowed(
                                    line.lineNo,
                                    if (line.kind ==
                                        LineKind.ACTIVO_FIJO
                                    ) {
                                        REASON_ASSET_ACCOUNT
                                    } else {
                                        REASON_EXPENSE_ACCOUNT
                                    },
                                )
                        else -> errors += FieldError("${line.path}.accountId", code)
                    }
            }
        }
        return OrderLineAccounts(errors, faults.values.firstOrNull())
    }

    private fun notAllowed(
        lineNo: Int,
        reason: String,
    ) = ApiException(PurErrorCode.PUR_LINE_ACCOUNT_NOT_ALLOWED, mapOf("lineNo" to lineNo, "reason" to reason))

    /** The assets module (fail closed: an asset line is never accepted without it, `FixedAssetIntake`). */
    private fun assetIntake(): FixedAssetIntake =
        checkNotNull(assetIntake.ifAvailable) { "no FixedAssetIntake is wired: an ACTIVO_FIJO line needs the assets module" }
}

/** A line of an order's body whose account is checked: [path] its place in the body, [lineNo] the number it has or would take. */
internal data class OrderLineAccount(
    val path: String,
    val lineNo: Int,
    val kind: LineKind,
    val accountId: UUID?,
)

internal class OrderLineAccounts(
    val errors: List<FieldError>,
    val fault: ApiException?,
)

internal const val REASON_NOT_FOR_INVENTORY = "NOT_FOR_INVENTORY"
internal const val REASON_EXPENSE_ACCOUNT = "EXPENSE_ACCOUNT"
internal const val REASON_ASSET_ACCOUNT = "ASSET_ACCOUNT"
