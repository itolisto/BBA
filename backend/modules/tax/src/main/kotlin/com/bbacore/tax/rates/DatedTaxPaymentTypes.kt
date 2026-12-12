package com.bbacore.tax.rates

import com.bbacore.tax.api.TaxPaymentType
import com.bbacore.tax.api.TaxPaymentTypes
import org.springframework.stereotype.Component
import java.time.LocalDate

/**
 * [TaxPaymentTypes] as a dated list in code, as [DatedSalesParameters] (ADR-0012). Every row is provisional until the accountant
 * answers N-9 (the account of each type, whether the quarterly ISR prepayment debits 112020103, whether IVA's payment needs the
 * month's declaration figure). The roles' accounts are the company's (BR-COA-007); the demo names V231's `taxOptions152` L26461 ones.
 *
 * The ISR withheld from salaries (V41's 211020203 "ISR empleados") is the type `ISR_ASALARIADOS` since slice 20g, on payroll's role
 * `ISR_SALARIES_WITHHELD`; its month's total is UC-PRL-035's. Not in the list: DAI is slice 16's DUCA, a kind of payment of its own;
 * the ISR withheld from suppliers is the kind `ISR_RETENCIONES`, paid with its withholdings (BR-PAY-027).
 */
@Component
internal class DatedTaxPaymentTypes : TaxPaymentTypes {
    override fun on(date: LocalDate): List<TaxPaymentType> = TYPES.filter { !date.isBefore(it.from) }

    override fun all(): List<TaxPaymentType> = TYPES

    private companion object {
        val FROM: LocalDate = LocalDate.of(2026, 1, 1)

        /** BR-TAX-026: the seven types (N-9 b's six, slice 14h, and slice 20g's ISR on salaries), each with its role. Provisional. */
        val TYPES: List<TaxPaymentType> =
            listOf(
                TaxPaymentType("IVA", "VAT_DEBIT", FROM),
                TaxPaymentType("ISR_PAGAR", "ISR_PAYABLE", FROM),
                TaxPaymentType("ISR_ANUAL", "ISR_ANNUAL_PAYABLE", FROM),
                TaxPaymentType("ISR_TRIMESTRAL", "ISR_PREPAYMENT", FROM),
                TaxPaymentType("ISO", "ISO_PAYABLE", FROM),
                TaxPaymentType("IVA_FACTURAS_ESPECIALES", "VAT_SPECIAL_WITHHELD", FROM),
                // Slice 20g: the ISR withheld from salaries, on the role payroll's run credits (BR-PRL-031), its total from UC-PRL-035.
                TaxPaymentType("ISR_ASALARIADOS", "ISR_SALARIES_WITHHELD", FROM),
            )
    }
}
