package com.bbacore.association.aso

import com.bbacore.platform.api.xlsx.XlsxCellValue
import com.bbacore.platform.api.xlsx.XlsxLimits
import com.bbacore.platform.api.xlsx.XlsxReader
import com.bbacore.platform.api.xlsx.XlsxRefused
import com.bbacore.platform.api.xlsx.XlsxSheet
import java.math.BigDecimal
import java.util.UUID

/** What reading HR's file gave: the errors by cell (empty when clean) and, for a clean file, one deduction per loan in the lot's order. */
internal class LotReturnReading(
    val errors: List<AssociationLotReturnError>,
    val deductions: List<Deduction>,
)

/**
 * UC-ASO-065, BR-ASO-025: HR's XLSX read cell by cell against what the lot sent. Pure: the same bytes and rows always give the same
 * list. A whole-file problem answers one error with no cell; every other error names its cell (`I12`).
 */
internal object AsoLotReturnReader {
    private val CONTROL = Regex("[\\u0000-\\u001f\\u007f-\\u009f]")
    private val SPACES = Regex("\\s+")
    private const val DEDUCTED = 8
    private const val REASON = 9
    private const val LAST_COLUMN = 10
    private const val MIN_REASON = 3
    private const val MAX_REASON = 300
    private const val SPARE_ROWS = 50

    /** A reason as it is kept: control characters and runs of spaces become one space, trimmed (the payment's check needs no other). */
    fun reason(text: String): String = text.replace(CONTROL, " ").replace(SPACES, " ").trim()

    fun read(
        bytes: ByteArray,
        number: String,
        rows: List<AssociationLotRowResponse>,
    ): LotReturnReading {
        val workbook =
            try {
                XlsxReader.read(
                    bytes,
                    XlsxLimits(maxRows = AsoLotSheet.FIRST_ROW - 1 + rows.size + SPARE_ROWS, valuesOnly = false, flagSpecial = true),
                    AsoLotSheet.SHEET,
                )
            } catch (refused: XlsxRefused) {
                return whole(
                    when (refused.reason) {
                        XlsxRefused.Reason.NO_SHEET -> "NO_SHEET"
                        XlsxRefused.Reason.TOO_MANY_ROWS -> "TOO_MANY_ROWS"
                        XlsxRefused.Reason.TOO_MANY_COLUMNS -> "EXTRA_COLUMN"
                        else -> "NOT_XLSX"
                    },
                )
            }
        val sheet = workbook.rows
        val header = sheet.getOrNull(AsoLotSheet.HEADER_ROW - 1)
        if (header == null || AsoLotSheet.HEADERS.indices.any { text(header.getOrNull(it)) != AsoLotSheet.HEADERS[it] }) {
            return whole("HEADERS_CHANGED")
        }
        val lastRow = sheet.size
        val body = (AsoLotSheet.FIRST_ROW - 1 until lastRow).filter { index -> sheet[index].any { it.isFilled() } }
        if ((AsoLotSheet.HEADER_ROW - 1 until lastRow).any { index -> sheet[index].drop(LAST_COLUMN).any { it.isFilled() } }) {
            return whole("EXTRA_COLUMN")
        }
        if (body.size > rows.size) return whole("TOO_MANY_ROWS")

        val errors = mutableListOf<AssociationLotReturnError>()
        val byNumber = rows.associateBy { it.loanNumber }
        val seen = HashMap<UUID, Deduction?>()
        for (index in body) {
            val cells = sheet[index]
            val line = index + 1

            fun cell(column: Int) = XlsxSheet.letters(column + 1) + line
            val flagged = flagged(cells, line, errors)
            val lot = byNumber[text(cells.getOrNull(3))]
            if (lot == null) {
                if (3 !in flagged) errors += AssociationLotReturnError(cell(3), "LOAN_UNKNOWN")
                continue
            }
            if (lot.loanId in seen) {
                errors += AssociationLotReturnError(cell(3), "LOAN_DUPLICATE")
                continue
            }
            changed(number, lot, cells, flagged).forEach { errors += AssociationLotReturnError(cell(it), "ROW_CHANGED") }
            val deduction = deduction(lot, cells, flagged, ::cell, errors)
            seen[lot.loanId] = deduction
        }
        rows.filter { it.loanId !in seen }.forEach { errors += AssociationLotReturnError(null, "LOAN_MISSING") }
        if (errors.isNotEmpty()) return LotReturnReading(errors, emptyList())
        return LotReturnReading(emptyList(), rows.map { checkNotNull(seen[it.loanId]) })
    }

    private fun whole(code: String) = LotReturnReading(listOf(AssociationLotReturnError(null, code)), emptyList())

    private fun XlsxCellValue.isFilled(): Boolean =
        when (this) {
            XlsxCellValue.Empty -> false
            is XlsxCellValue.Text -> value.isNotBlank()
            else -> true
        }

    private fun text(cell: XlsxCellValue?): String =
        when (cell) {
            is XlsxCellValue.Text -> cell.value.trim()
            is XlsxCellValue.Number -> cell.value.stripTrailingZeros().toPlainString()
            else -> ""
        }

    /** A formula or an error cell among A to J: each is its own error, and the checks of that cell are skipped. */
    private fun flagged(
        cells: List<XlsxCellValue>,
        line: Int,
        errors: MutableList<AssociationLotReturnError>,
    ): Set<Int> {
        val flagged = mutableSetOf<Int>()
        for (column in 0 until LAST_COLUMN) {
            val code =
                when (cells.getOrNull(column)) {
                    XlsxCellValue.Formula -> "FORMULA"
                    XlsxCellValue.ErrorCell -> "CELL_ERROR"
                    else -> continue
                }
            flagged += column
            errors += AssociationLotReturnError(XlsxSheet.letters(column + 1) + line, code)
        }
        return flagged
    }

    /** The columns A to H whose value is not what the lot sent. */
    private fun changed(
        number: String,
        lot: AssociationLotRowResponse,
        cells: List<XlsxCellValue>,
        flagged: Set<Int>,
    ): List<Int> {
        val texts = AsoLotSheet.texts(number, lot)
        val changed = mutableListOf<Int>()
        for (column in texts.indices) {
            if (column !in flagged && text(cells.getOrNull(column)) != texts[column]) changed += column
        }
        if (5 !in flagged && !numberIs(cells.getOrNull(5), BigDecimal.valueOf(lot.instalment.toLong()))) changed += 5
        if (6 !in flagged && !dateIs(cells.getOrNull(6), lot)) changed += 6
        if (7 !in flagged && !numberIs(cells.getOrNull(7), BigDecimal.valueOf(lot.expected, 2))) changed += 7
        return changed.sorted()
    }

    private fun numberIs(
        cell: XlsxCellValue?,
        expected: BigDecimal,
    ): Boolean = cell is XlsxCellValue.Number && cell.value.compareTo(expected) == 0

    /** Column G is the due date as the lot wrote it (text), or a date cell when the spreadsheet turned it into one. */
    private fun dateIs(
        cell: XlsxCellValue?,
        lot: AssociationLotRowResponse,
    ): Boolean =
        when (cell) {
            is XlsxCellValue.Text -> cell.value.trim() == AsoLotSheet.dueText(lot.dueOn)
            is XlsxCellValue.Date -> cell.value == lot.dueOn
            else -> false
        }

    private fun deduction(
        lot: AssociationLotRowResponse,
        cells: List<XlsxCellValue>,
        flagged: Set<Int>,
        cell: (Int) -> String,
        errors: MutableList<AssociationLotReturnError>,
    ): Deduction? {
        var cents: Long? = null
        if (DEDUCTED !in flagged) {
            when (val value = cells.getOrNull(DEDUCTED)) {
                null, XlsxCellValue.Empty -> errors += AssociationLotReturnError(cell(DEDUCTED), "DEDUCTED_MISSING")
                is XlsxCellValue.Text ->
                    errors += AssociationLotReturnError(cell(DEDUCTED), if (value.value.isBlank()) "DEDUCTED_MISSING" else "NOT_A_NUMBER")
                is XlsxCellValue.Number -> {
                    val stripped = value.value.stripTrailingZeros()
                    when {
                        stripped.scale() > 2 || stripped.precision() - stripped.scale() > MAX_DIGITS ->
                            errors +=
                                AssociationLotReturnError(cell(DEDUCTED), "NOT_A_NUMBER")
                        value.value.signum() < 0 -> errors += AssociationLotReturnError(cell(DEDUCTED), "NEGATIVE")
                        else -> {
                            val asked =
                                value.value
                                    .movePointRight(2)
                                    .setScale(0, java.math.RoundingMode.UNNECESSARY)
                                    .longValueExact()
                            if (asked >
                                lot.expected
                            ) {
                                errors += AssociationLotReturnError(cell(DEDUCTED), "OVER_REQUESTED")
                            } else {
                                cents = asked
                            }
                        }
                    }
                }
                else -> errors += AssociationLotReturnError(cell(DEDUCTED), "NOT_A_NUMBER")
            }
        }
        var reason: String? = null
        if (cents != null && cents < lot.expected && REASON !in flagged) {
            val given = reason(text(cells.getOrNull(REASON)))
            when {
                given.length < MIN_REASON -> errors += AssociationLotReturnError(cell(REASON), "REASON_REQUIRED")
                given.length > MAX_REASON -> errors += AssociationLotReturnError(cell(REASON), "REASON_TOO_LONG")
                else -> reason = given
            }
        }
        val whole = cents ?: return null
        return if (whole < lot.expected && reason == null) null else Deduction(lot.loanId, whole, reason)
    }

    private const val MAX_DIGITS = 15
}
