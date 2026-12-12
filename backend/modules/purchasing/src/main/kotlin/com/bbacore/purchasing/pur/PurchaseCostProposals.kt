package com.bbacore.purchasing.pur

import com.bbacore.inventory.api.LastPurchases
import com.bbacore.inventory.api.Products
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.tax.api.TaxRates
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** One item's proposed price for a purchase order line (UC-PUR-032, BR-PUR-023). */
@Schema(description = "The proposed price of an item for a supplier's order line (UC-PUR-032)")
internal data class CostProposalView(
    val productId: UUID,
    @field:Schema(description = "The presentation the line would copy (BR-PUR-008)", example = "CAJA")
    val presentation: String,
    @field:Schema(description = "Units per presentation")
    val factor: Int,
    @field:Schema(description = "Cents per base unit, net of IVA: the item's last net purchase (BR-INV-028); null when never bought")
    val lastNetCost: Long?,
    @field:Schema(description = "The date of that purchase's invoice; null when never bought")
    val lastPurchaseDate: LocalDate?,
    @field:Schema(description = "Cents per presentation, IVA included when `vatAdded`; null when never bought")
    val proposedPrice: Long?,
    @field:Schema(description = "Whether IVA was added: the supplier's regime is GENERAL_12 and a rate is in force on the order date")
    val vatAdded: Boolean,
)

@Schema(description = "The proposed prices of some items for one supplier on one date (UC-PUR-032)")
internal data class CostProposalsResponse(
    val supplierId: UUID,
    val date: LocalDate,
    val items: List<CostProposalView>,
)

/**
 * UC-PUR-032, BR-PUR-023: the price an order's inventory line proposes. Per item, the last net purchase per base unit (BR-INV-028,
 * the same read as the price list's, one statement for all the items) times the item's units per presentation, plus IVA at the rate
 * of the order date when the supplier's regime is `GENERAL_12` (BR-PAY-008), rounded half up to the cent. A read: the person's typed
 * price is the order's, so nothing here is stored or audited.
 */
@Service
internal class PurchaseCostProposals(
    private val suppliers: Suppliers,
    private val products: Products,
    private val lastPurchases: LastPurchases,
    private val rates: TaxRates,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun of(
        supplierId: UUID,
        date: LocalDate,
        productIds: List<UUID>,
        session: CurrentSession,
    ): CostProposalsResponse {
        // The cost is an invoice's own price (BR-INV-028 as revised): a person who may not read supplier invoices does not get it.
        if (PurPermissions.SUPPLIER_INVOICE_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PurPermissions.SUPPLIER_INVOICE_READ))
        }
        val supplier = suppliers.terms(supplierId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val ids = productIds.distinct()
        val found = products.find(ids)
        // A product of another company, like an unknown one, is not found (ADR-0004); a service is not bought by an order's line.
        val missing = ids.firstOrNull { found[it]?.kind != "PRODUCTO" }
        if (missing != null) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val last = lastPurchases.of(ids, emptySet())
        val rate = if (supplier.vatRegime == VAT_GENERAL) rates.vatRateBp(date) else null
        val items =
            ids.map { id ->
                val product = found.getValue(id)
                val purchase = last[id]
                val net = purchase?.let { it.unitCost * product.unitsPerPresentation }
                CostProposalView(
                    productId = id,
                    presentation = product.purchasePresentation,
                    factor = product.unitsPerPresentation,
                    lastNetCost = purchase?.unitCost,
                    lastPurchaseDate = purchase?.date,
                    proposedPrice = net?.let { if (rate != null) withVat(it, rate) else it },
                    vatAdded = rate != null,
                )
            }
        return CostProposalsResponse(supplierId, date, items)
    }

    private companion object {
        const val VAT_GENERAL = "GENERAL_12"

        /** [net] cents plus [rateBp] basis points of it, half up. */
        fun withVat(
            net: Long,
            rateBp: Int,
        ): Long = (net * (10_000 + rateBp) + 5_000) / 10_000
    }
}
