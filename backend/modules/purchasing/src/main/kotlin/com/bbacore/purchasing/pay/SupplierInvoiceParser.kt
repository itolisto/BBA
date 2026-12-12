package com.bbacore.purchasing.pay

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.InvoiceDteType
import com.bbacore.purchasing.pur.LineKind
import com.bbacore.purchasing.pur.assetUnitsError
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate

/**
 * UC-PAY-003's body (BR-PAY-009): the one parser of `POST /api/v1/supplier-invoices` and of `purchasing.api.SupplierInvoices.parse`
 * (UC-INT-004 records a received DTE with the same body), moved here from the controller with increment 10b stage 2 so the two cannot
 * drift. No lock, no write.
 */
@Component
internal class SupplierInvoiceParser(
    private val clock: Clock,
) {
    /** UC-PAY-003 E2: every fault of the body in one answer (BR-PAY-009). */
    fun parse(body: JsonNode?): InvoiceCommand {
        val fields =
            JsonBody.of(
                body,
                SUPPLIER_ID,
                DTE_TYPE,
                DTE_SERIES,
                DTE_NUMBER,
                DTE_AUTHORIZATION,
                INVOICE_DATE,
                BRANCH_ID,
                COST_CENTER_ID,
                BUSINESS_LINE_ID,
                PROJECT_ID,
                PURCHASE_ORDER_ID,
                VAT_CREDIT,
                CURRENCY,
                NOTES,
                LINES,
                IDP,
                SUPPORT_FILE_ID,
                ADVANCE_ID,
                INDEPENDENT_OF_ADVANCE,
                IMPORT_FILE_ID,
                CITED_INVOICE_ID,
            )
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val supplier = fields.uuid(SUPPLIER_ID)
        // Slice 11a-1 (BR-PAY-009 as revised): the DTE's type, required, one of FACT, FCAM, FPEQ.
        val dteType =
            fields.string(DTE_TYPE, required = true, maxLength = MAX_KIND)?.let { value ->
                InvoiceDteType.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                DTE_TYPE,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to InvoiceDteType.entries.map { t -> t.name },
                                ),
                            )
                    }
            }
        val series = fields.string(DTE_SERIES, required = true, maxLength = MAX_DTE, trim = true, singleLine = true, pattern = DTE)
        val number = fields.string(DTE_NUMBER, required = true, maxLength = MAX_DTE, trim = true, singleLine = true, pattern = DTE)
        val authorization = fields.optionalUuid(DTE_AUTHORIZATION)
        // BR-PAY-041 (slice 14b stage 2): a NOFEL document has no authorisation and cites its support; no other type cites one. A
        // NOFEL without it is PAY_SUPPORT_REQUIRED, the service's.
        val support = fields.optionalUuid(SUPPORT_FILE_ID)
        if (dteType == InvoiceDteType.NOFEL && authorization != null) {
            extra += FieldError(DTE_AUTHORIZATION, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        if (dteType != null && dteType != InvoiceDteType.NOFEL && support != null) {
            extra += FieldError(SUPPORT_FILE_ID, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(InvoiceDteType.NOFEL.name)))
        }
        // BR-PAY-050 (slice 14d-1): an NDEB debit note cites the invoice it adds to; no other type does.
        val cited = fields.optionalUuid(CITED_INVOICE_ID)
        if (dteType == InvoiceDteType.NDEB && cited == null) extra += FieldError(CITED_INVOICE_ID, FieldErrorCode.REQUIRED)
        if (dteType != null && dteType != InvoiceDteType.NDEB && cited != null) {
            extra += FieldError(CITED_INVOICE_ID, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(InvoiceDteType.NDEB.name)))
        }
        val invoiceDate =
            fields.date(INVOICE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(INVOICE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                // BR-PAY-009: no IVA rate on record before it (tax.api.TaxRates).
                if (it.isBefore(MIN_INVOICE_DATE)) {
                    extra += FieldError(INVOICE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_INVOICE_DATE.toString()))
                }
            }
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        val order = fields.optionalUuid(PURCHASE_ORDER_ID)
        val vatCredit =
            body?.get(VAT_CREDIT).let {
                when {
                    it == null || it.isNull -> null.also { extra += FieldError(VAT_CREDIT, FieldErrorCode.REQUIRED) }
                    !it.isBoolean ->
                        null.also {
                            extra +=
                                FieldError(VAT_CREDIT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean"))
                        }
                    else -> it.booleanValue()
                }
            }
        // Slice 16b (c-102 a): GTQ, or USD for a supplier from abroad's import document; the service checks it against the supplier.
        val currency =
            body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
                if (!it.isString || it.stringValue() !in CURRENCIES) {
                    null.also { extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to CURRENCIES)) }
                } else {
                    it.stringValue()
                }
            } ?: CURRENCY_GTQ
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        // BR-TAX-030 (slice 17-rest stage 5, provisional): the DTE's IDP, optional, 0 when absent or null.
        val idp = body?.get(IDP)?.takeUnless { it.isNull }?.let { fields.integer(IDP, 0, MAX_AMOUNT) } ?: 0L
        // BR-PAY-032 (slice 14c-1 part b): the advance the invoice applies, or its statement that it is independent of the supplier's
        // open advances (N-13 a); never both. Whether the supplier has one open is the service's, under the supplier's lock.
        val advance = fields.optionalUuid(ADVANCE_ID)
        // Slice 16c (UC-PAY-003 as revised): the import file a USD import document belongs to; the service checks it.
        val importFile = fields.optionalUuid(IMPORT_FILE_ID)
        val independent =
            body?.get(INDEPENDENT_OF_ADVANCE)?.takeUnless { it.isNull }?.let {
                if (!it.isBoolean) {
                    null.also { extra += FieldError(INDEPENDENT_OF_ADVANCE, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
                } else {
                    it.booleanValue()
                }
            }
        if (advance != null && independent == true) extra += FieldError(INDEPENDENT_OF_ADVANCE, FieldErrorCode.NOT_ALLOWED_VALUE)
        // 1 to 50 lines: an empty list and one of more than 50 are both OUT_OF_RANGE on `lines`.
        val raw = body?.get(LINES)
        val billing = body?.get(PURCHASE_ORDER_ID)?.let { !it.isNull } ?: false
        val lineFields =
            if (billing) {
                arrayOf(KIND, ORDER_LINE_NO, PRODUCT_ID, DESCRIPTION, ACCOUNT_ID, QUANTITY, UNIT_PRICE, IN_BASE_UNIT, RUBRO)
            } else {
                arrayOf(KIND, PRODUCT_ID, DESCRIPTION, ACCOUNT_ID, QUANTITY, UNIT_PRICE, IN_BASE_UNIT, RUBRO)
            }
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, *lineFields)?.also { if (it.isEmpty()) extra += linesOutOfRange() }
            }
        val parsed =
            lines?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val sent = raw?.get(index)
                val kind =
                    line.string(KIND, required = true, maxLength = MAX_KIND)?.let { value ->
                        LineKind.entries.firstOrNull { it.name == value }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        "$path.$KIND",
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf(
                                            "allowed" to LineKind.entries.map { k -> k.name },
                                        ),
                                    )
                            }
                    }
                val orderLineNo = if (billing) line.integer(ORDER_LINE_NO, 1, MAX_LINES.toLong())?.toInt() else null

                fun refused(field: String) {
                    val value = sent?.get(field)
                    if (value != null && !value.isNull) extra += FieldError("$path.$field", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                val inventory = kind == LineKind.INVENTARIO
                val import = kind == LineKind.IMPORTACION
                // BR-PUR-016: an import line names its rubro; the merchandise names its product, a cost none.
                val rubro =
                    if (import) {
                        line.string(RUBRO, required = true, maxLength = MAX_KIND)?.let { value ->
                            value.takeIf { it in RUBROS }
                                ?: null.also {
                                    extra +=
                                        FieldError("$path.$RUBRO", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to RUBROS.toList()))
                                }
                        }
                    } else {
                        null.also { refused(RUBRO) }
                    }
                val product =
                    when {
                        kind == null -> line.optionalUuid(PRODUCT_ID)
                        inventory -> line.uuid(PRODUCT_ID)
                        import && rubro == RUBRO_MERCADERIA -> line.uuid(PRODUCT_ID)
                        import && rubro == null -> line.optionalUuid(PRODUCT_ID)
                        else -> null.also { refused(PRODUCT_ID) }
                    }
                val account =
                    when {
                        kind == null -> line.optionalUuid(ACCOUNT_ID)
                        inventory || import -> null.also { refused(ACCOUNT_ID) }
                        else -> line.uuid(ACCOUNT_ID)
                    }
                val description =
                    line.string(
                        DESCRIPTION,
                        required = kind != null && !inventory,
                        maxLength = MAX_DESCRIPTION,
                        trim = true,
                        singleLine = true,
                    )
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                // BR-AST-007 (slice 19a stage 2): an asset line is in whole units, 1 to 100 (one pending asset per unit, BR-AST-005).
                if (kind == LineKind.ACTIVO_FIJO && quantity != null) assetUnitsError("$path.$QUANTITY", quantity)?.let { extra += it }
                val unitPrice = line.integer(UNIT_PRICE, 1, MAX_UNIT_PRICE)
                if (quantity != null && unitPrice != null && invoiceAmountOf(quantity, unitPrice) !in 1..MAX_AMOUNT) {
                    extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
                }
                // BR-PUR-008 (slice 12c): an INVENTARIO line in the base unit instead of its card's presentation (decision 2).
                // An import line is always in the base unit (no presentation, factor 1).
                val inBaseUnit = ((line.patchBoolean(IN_BASE_UNIT) ?: false) && inventory) || import
                kind?.let { k ->
                    InvoiceLineCommand(
                        k,
                        orderLineNo,
                        product,
                        description,
                        account,
                        quantity ?: 0,
                        unitPrice ?: 0,
                        inBaseUnit,
                        rubro = rubro,
                    )
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return InvoiceCommand(
            supplierId = checkNotNull(supplier),
            dteType = checkNotNull(dteType),
            dteSeries = checkNotNull(series),
            dteNumber = checkNotNull(number),
            dteAuthorization = authorization,
            invoiceDate = checkNotNull(invoiceDate),
            branchId = checkNotNull(branch),
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
            purchaseOrderId = order,
            vatCredit = checkNotNull(vatCredit),
            notes = notes,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
            supportFileId = support,
            idp = idp,
            advanceId = advance,
            independentOfAdvance = independent ?: false,
            currency = currency,
            importFileId = importFile,
            citedInvoiceId = cited,
        )
    }

    private fun linesOutOfRange() = FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))

    private companion object {
        /** BR-PAY-009: the first date with an IVA rate on record (`tax.api.TaxRates`). */
        val MIN_INVOICE_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val SUPPLIER_ID = "supplierId"
        const val DTE_TYPE = "dteType"
        const val PURCHASE_ORDER_ID = "purchaseOrderId"
        const val DTE_SERIES = "dteSeries"
        const val DTE_NUMBER = "dteNumber"
        const val DTE_AUTHORIZATION = "dteAuthorization"
        const val INVOICE_DATE = "invoiceDate"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val VAT_CREDIT = "vatCredit"
        const val CURRENCY = "currency"
        const val NOTES = "notes"
        const val LINES = "lines"
        const val IDP = "idp"
        const val SUPPORT_FILE_ID = "supportFileId"
        const val CITED_INVOICE_ID = "citedInvoiceId"
        const val ADVANCE_ID = "advanceId"
        const val INDEPENDENT_OF_ADVANCE = "independentOfAdvance"
        const val IMPORT_FILE_ID = "importFileId"
        const val KIND = "kind"
        const val ORDER_LINE_NO = "orderLineNo"
        const val PRODUCT_ID = "productId"
        const val DESCRIPTION = "description"
        const val ACCOUNT_ID = "accountId"
        const val QUANTITY = "quantity"
        const val UNIT_PRICE = "unitPrice"
        const val IN_BASE_UNIT = "inBaseUnit"
        const val CURRENCY_GTQ = "GTQ"
        val CURRENCIES = listOf("GTQ", "USD")
        const val RUBRO = "rubro"
        const val RUBRO_MERCADERIA = "MERCADERIA"

        /** BR-PUR-016: the dated list of an import's rubros, in code (no user-added ones). */
        val RUBROS =
            linkedSetOf(
                RUBRO_MERCADERIA,
                "FLETE_INTERNACIONAL",
                "SEGURO",
                "DAI",
                "AGENTE_ADUANERO",
                "TRANSPORTE_LOCAL",
                "IMPUESTOS_NO_RECUPERABLES",
                "OTROS_COSTOS",
            )
        const val MAX_DTE = 20
        const val MAX_NOTES = 500
        const val MAX_DESCRIPTION = 200
        const val MAX_KIND = 30
        const val MAX_LINES = 50
        const val MAX_QUANTITY = 1_000_000_000L
        const val MAX_UNIT_PRICE = 1_000_000_000_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DTE = Regex("^[A-Za-z0-9-]+$")
    }
}
