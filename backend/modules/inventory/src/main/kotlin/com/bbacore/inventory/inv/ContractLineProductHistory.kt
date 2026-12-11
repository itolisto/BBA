package com.bbacore.inventory.inv

import com.bbacore.inventory.api.ProductHistory
import com.bbacore.inventory.api.ProductHistorySource
import com.bbacore.partners.api.CustomerContracts
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Backlog B-008 (closed with slice 21a): an item a service contract's line names keeps its kind (BR-BIL-005: a line's item is a
 * `SERVICIO`; UC-INV-005 E7, BR-INV-010's history). `partners` owns the lines and sits below `inventory`, so it cannot implement
 * [ProductHistory]; inventory asks it through `partners.api.CustomerContracts.namesProduct`, with the product already locked
 * `FOR UPDATE` by UC-INV-005. The database refuses the same change (`V20261211210000__cli_product_kind_contract_line`).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ContractLineProductHistory(
    private val contracts: CustomerContracts,
) : ProductHistory {
    override fun sources(productId: UUID): Set<ProductHistorySource> =
        if (contracts.namesProduct(productId)) setOf(ProductHistorySource.CONTRACT_LINE) else emptySet()
}
