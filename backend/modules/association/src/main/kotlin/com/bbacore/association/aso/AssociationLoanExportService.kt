package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.MoneyCell
import com.bbacore.platform.api.xlsx.XlsxSheet
import com.bbacore.platform.api.xlsx.XlsxWriter
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

/** The file of UC-ASO-031: its [name] and its [bytes]. */
internal class LoanPlanFile(
    val name: String,
    val bytes: ByteArray,
)

/**
 * UC-ASO-031 (BR-ASO-013): the plan UC-ASO-030 answers for the same request, written as a workbook. The plan is computed again by
 * [AssociationLoanSimulationService] (the web never sends figures to print); nothing is stored or audited.
 */
@Service
internal class AssociationLoanExportService(
    private val simulations: AssociationLoanSimulationService,
    private val clock: Clock,
) {
    fun export(values: LoanSimulationValues): LoanPlanFile {
        val plan = simulations.simulate(values)
        val stamp = clock.today().toString().replace("-", "")
        return LoanPlanFile("simulacion-prestamo-$stamp.xlsx", XlsxWriter.write(sheet(plan)))
    }

    private fun sheet(plan: LoanSimulationResponse): XlsxSheet {
        val summary =
            mutableListOf<Pair<String, Any>>(
                "Producto" to PlanSheet.product(plan.product),
                "Monto" to MoneyCell(plan.amount),
                "Tasa" to PlanSheet.percent(plan.rateBps),
                "Método" to PlanSheet.method(plan.method),
                "Política" to PlanSheet.policy(plan.policy),
                "Fecha de desembolso" to PlanSheet.date(plan.disbursedOn),
            )
        if (plan.termMonths != null) {
            summary += "Plazo" to "${plan.termMonths} meses"
        } else {
            summary += "Vencimiento" to PlanSheet.date(plan.maturity)
            plan.dayBase?.let { summary += "Base de días" to it }
        }
        if (!plan.formalisable) summary += FREE_RATE_NOTE to ""
        return PlanSheet.build("SIMULACION", "Simulación de préstamo", summary, plan.instalments, plan.totals)
    }

    private companion object {
        const val FREE_RATE_NOTE = "Tasa libre: solo para simular"
    }
}

/** The sheet of a plan, shared by the simulator's export (UC-ASO-031) and a loan's (UC-ASO-057): the layout is one. */
internal object PlanSheet {
    private val HEADERS = listOf("N.º", "Fecha", "Saldo inicial", "Cuota", "Interés", "Abono a capital", "Saldo final")
    private val WIDTHS = listOf(24, 14, 16, 16, 16, 16, 16)
    private val PRODUCT_NAMES =
        mapOf(
            "FINANCIAMIENTO" to "Financiamiento",
            "EXTRAFINANCIAMIENTO" to "Extrafinanciamiento",
            "BONO14" to "Bono 14",
            "AGUINALDO" to "Aguinaldo",
        )
    private val METHOD_NAMES =
        mapOf(
            "ANTICIPADA" to "Cuota anticipada",
            "VENCIDA" to "Cuota vencida",
            "CAPITAL_UNIFORME" to "Capital uniforme",
            "PLAN_VARIABLE" to "Plan variable",
            "UNICO" to "Pago único",
        )
    private val POLICY_NAMES = mapOf("TARIFARIO" to "Tarifario", "VEHICULO" to "Vehículo", "LIBRE" to "Libre")

    fun product(code: String): String = PRODUCT_NAMES[code] ?: code

    fun method(code: String): String = METHOD_NAMES[code] ?: code

    fun policy(code: String): String = POLICY_NAMES[code] ?: code

    /** A title, a block of labelled values (a value of `""` is a label alone), the header, one row per instalment and the totals. */
    fun build(
        sheetName: String,
        title: String,
        summary: List<Pair<String, Any>>,
        instalments: List<LoanInstalmentResponse>,
        totals: LoanTotals,
    ): XlsxSheet {
        val sheet = XlsxSheet(sheetName)
        var row = 1
        sheet.set("A$row", title)
        row += 2
        summary.forEach { (label, value) ->
            sheet.set("A$row", label)
            if (value != "") sheet.set("B$row", value)
            row++
        }
        row++
        HEADERS.forEachIndexed { index, text -> sheet.set("${XlsxSheet.letters(index + 1)}$row", text) }
        row++
        instalments.forEach {
            sheet.set("A$row", it.number)
            sheet.set("B$row", date(it.dueOn))
            sheet.set("C$row", MoneyCell(it.opening))
            sheet.set("D$row", MoneyCell(it.payment))
            sheet.set("E$row", MoneyCell(it.interest))
            sheet.set("F$row", MoneyCell(it.capital))
            sheet.set("G$row", MoneyCell(it.closing))
            row++
        }
        sheet.set("A$row", "Totales")
        sheet.set("D$row", MoneyCell(totals.payments))
        sheet.set("E$row", MoneyCell(totals.interest))
        sheet.set("F$row", MoneyCell(totals.capital))
        WIDTHS.forEachIndexed { index, width -> sheet.widths[index + 1] = width }
        return sheet
    }

    /** Basis points as a percent with two decimals, by integer arithmetic (`1450` is `14.50 %`). */
    fun percent(bps: Int): String = "${bps / 100}.${(bps % 100).toString().padStart(2, '0')} %"

    /** `dd/mm/yyyy` as text, so that no spreadsheet reads it again in another locale. */
    fun date(day: LocalDate): String =
        "${day.dayOfMonth.toString().padStart(
            2,
            '0',
        )}/${day.monthValue.toString().padStart(2, '0')}/${day.year.toString().padStart(4, '0')}"
}
