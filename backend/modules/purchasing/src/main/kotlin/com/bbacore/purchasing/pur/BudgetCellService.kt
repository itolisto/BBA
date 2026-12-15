package com.bbacore.purchasing.pur

import com.bbacore.inventory.api.Products
import com.bbacore.ledger.api.Accounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Schema(description = "A draft line's cell (UC-PUR-033)")
internal data class BudgetCellItem(
    val kind: LineKind,
    @field:Schema(description = "The product (`INVENTARIO`) or the account the line names") val id: UUID,
    val cell: BudgetCellView,
)

@Schema(description = "UC-PUR-033: the cells of the asked lines, in the order asked")
internal data class BudgetCellsResponse(
    val items: List<BudgetCellItem>,
)

/** UC-PUR-033: reads, stores and audits nothing; the cells are [LineCells]'s (BR-PUR-027). */
@Service
internal class BudgetCellService(
    private val products: Products,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val lineCells: LineCells,
) {
    @Transactional(readOnly = true)
    fun cells(
        costCenterId: UUID?,
        businessLineId: UUID?,
        lines: List<Pair<LineKind, UUID>>,
    ): BudgetCellsResponse {
        // E3: every id named must be the company's, a product of kind PRODUCTO; the same 404 for a missing and a foreign one.
        costCenterId?.let { if (dimensions.find(DimensionKind.COST_CENTER, listOf(it))[it] == null) throw notFound() }
        businessLineId?.let { if (dimensions.find(DimensionKind.BUSINESS_LINE, listOf(it))[it] == null) throw notFound() }
        val productIds = lines.filter { it.first == LineKind.INVENTARIO }.map { it.second }.distinct()
        val found = products.find(productIds)
        if (productIds.any { found[it]?.kind != PRODUCT_KIND }) throw notFound()
        val accountIds = lines.filter { it.first != LineKind.INVENTARIO }.map { it.second }.distinct()
        if (accountIds.isNotEmpty() && accounts.find(accountIds).size != accountIds.size) throw notFound()
        val cells =
            lineCells.resolve(
                costCenterId,
                businessLineId,
                lines.map { (kind, id) ->
                    if (kind == LineKind.INVENTARIO) CellLine(kind, id, null) else CellLine(kind, null, id)
                },
            )
        return BudgetCellsResponse(lines.mapIndexed { index, (kind, id) -> BudgetCellItem(kind, id, cells[index]) })
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val PRODUCT_KIND = "PRODUCTO"
    }
}
