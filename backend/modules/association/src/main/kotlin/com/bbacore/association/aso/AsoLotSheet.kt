package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.MoneyCell
import com.bbacore.platform.api.xlsx.XlsxSheet
import com.bbacore.platform.api.xlsx.XlsxWriter
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The lot's XLSX (UC-ASO-061, BR-ASO-024): sheet `Descuentos`, rows 1 to 4 the title, the lot's number, the month and the total, the
 * headers on row 5 (columns A to J), one row per loan from row 6. HR fills `Descontado` (I) and `Motivo` (J); the return's reader
 * (UC-ASO-065) compares columns A to H with what is written here, so the one object holds both sides.
 */
internal object AsoLotSheet {
    const val SHEET = "Descuentos"
    const val HEADER_ROW = 5
    const val FIRST_ROW = 6
    val HEADERS = listOf("Lote", "Código", "Asociado", "Préstamo", "Producto", "Cuota", "Vencimiento", "Solicitado", "Descontado", "Motivo")

    private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    /** Columns A to E of a row, as text. */
    fun texts(
        number: String,
        row: AssociationLotRowResponse,
    ): List<String> = listOf(number, row.memberCode, row.memberName, row.loanNumber, row.product)

    fun dueText(date: LocalDate): String = date.format(DATE)

    fun build(
        number: String,
        month: String,
        total: Long,
        rows: List<AssociationLotRowResponse>,
    ): ByteArray {
        val sheet = XlsxSheet(SHEET)
        sheet.set("A1", "Descuentos para RR. HH.")
        sheet.set("A2", "Lote").set("B2", number)
        sheet.set("A3", "Mes").set("B3", month)
        sheet.set("A4", "Total solicitado").set("B4", MoneyCell(total))
        HEADERS.forEachIndexed { index, text -> sheet.set(XlsxSheet.letters(index + 1) + HEADER_ROW, text) }
        rows.forEachIndexed { index, row ->
            val line = FIRST_ROW + index
            texts(number, row).forEachIndexed { column, text -> sheet.set(XlsxSheet.letters(column + 1) + line, text) }
            sheet.set("F$line", row.instalment.toLong())
            sheet.set("G$line", dueText(row.dueOn))
            sheet.set("H$line", MoneyCell(row.expected))
        }
        sheet.widths[1] = 16
        sheet.widths[3] = 34
        sheet.widths[7] = 14
        return XlsxWriter.write(sheet)
    }
}
