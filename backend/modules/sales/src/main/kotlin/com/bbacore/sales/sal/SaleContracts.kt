package com.bbacore.sales.sal

import com.bbacore.inventory.api.PriceSource
import com.bbacore.inventory.api.SalePrice
import com.bbacore.inventory.api.SalePrices
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.ContractRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * A contract a sale names (BR-BIL-012), read after the customer's lock: the contract, the lines the sale's lines name and the rate of
 * each in force on the sale's date.
 */
internal class ContractSale(
    val contract: ContractRef,
    val lines: Map<UUID, ContractLineRef>,
    val rates: Map<UUID, Long>,
) {
    /**
     * UC-SAL-003 step 5, A16: the list prices in the order of [lines]: a line naming a contract line lists at that line's rate, any
     * other at [ordinary]'s next price, so the ordinary prices are read for the other lines only.
     */
    fun listPrices(
        lines: List<SaleLineCommand>,
        ordinary: SalePrices,
    ): SalePrices {
        val rest = ordinary.lines.iterator()
        return SalePrices(
            lines.map { line ->
                line.contractLineId?.let { SalePrice(rates.getValue(it), PriceSource.TIER) } ?: rest.next()
            },
            ordinary.rates,
        )
    }
}

/**
 * The contract side of UC-SAL-003 (slice 21b, A16 and E28), apart from [SaleService] so that its text stays one call. Every refusal
 * is `SAL_CONTRACT_NOT_IN_FORCE` with the contract's reference, and for a line its number, before anything is written.
 */
@Component
internal class SaleContracts(
    private val contracts: CustomerContracts,
) {
    /**
     * The contract [command] names, null when it names none. [customerId] is already locked by the caller (the customer first, then
     * the contract's rows: a contract is written under its customer's lock), so the contract is shared only when it is the
     * customer's own. A line's `productId` must be its contract line's item (`lines[n].productId` `NOT_ALLOWED_VALUE`).
     */
    fun resolve(
        command: SaleCommand,
        customerId: UUID,
    ): ContractSale? {
        val id = command.contractId ?: return null
        val date = command.saleDate
        val first = contracts.contracts(listOf(id))[id]
        if (first == null || first.customerId != customerId) throw refused(first?.reference ?: id.toString(), null)
        val contract = contracts.shareContracts(listOf(id))[id] ?: throw refused(first.reference, null)
        if (contract.customerSegment != ContractLineRef.INSTITUCIONAL || !contract.inForceOver(date, date)) {
            throw refused(contract.reference, null)
        }
        val named = command.lines.mapNotNull { it.contractLineId }.distinct()
        val lines = contracts.lines(named)
        val rates = contracts.ratesOn(named, date)
        val errors = mutableListOf<FieldError>()
        command.lines.forEachIndexed { index, line ->
            val lineId = line.contractLineId ?: return@forEachIndexed
            val found = lines[lineId]
            if (found == null || found.contractId != contract.id || !found.inForce(date) || lineId !in rates) {
                throw refused(contract.reference, index + 1)
            }
            if (line.productId != found.productId) errors += FieldError("lines[$index].productId", FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return ContractSale(contract, lines, rates)
    }

    private fun refused(
        reference: String,
        line: Int?,
    ) = ApiException(
        SalErrorCode.SAL_CONTRACT_NOT_IN_FORCE,
        if (line == null) mapOf("contract" to reference) else mapOf("contract" to reference, "line" to line),
    )

    companion object {
        /** The date a contract line's rate is read on: the sale's own. */
        fun rateDate(command: SaleCommand): LocalDate = command.saleDate
    }
}
