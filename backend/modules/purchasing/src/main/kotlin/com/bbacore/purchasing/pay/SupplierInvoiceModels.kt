package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Barred
import com.bbacore.ledger.api.AccountRef
import com.bbacore.partners.api.SupplierTerms
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.purchasing.api.InvoiceDteType
import com.bbacore.purchasing.pur.BudgetCellView
import com.bbacore.purchasing.pur.LineKind
import io.swagger.v3.oas.annotations.media.Schema
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-011 (glossary): a recorded invoice is CONTABILIZADA, a voided one ANULADA (terminal). Since slice 12c (BR-PAY-021..023): one
 * that differs from its order waits PENDIENTE_AUTORIZACION, DIFERENCIA_RECHAZADA once its differences are rejected, and DESCARTADA
 * (terminal) when it is discarded instead of posted.
 */
internal enum class InvoiceStatus { CONTABILIZADA, ANULADA, PENDIENTE_AUTORIZACION, DIFERENCIA_RECHAZADA, DESCARTADA }

/** BR-PUR-009 (slice 12c): what makes an invoice wait. */
internal enum class DifferenceKind {
    /** The line's price per base unit is not its order line's. */
    PRICE,

    /** The line bills more base units than its order line has pending. */
    QUANTITY,

    /** A bulk record of a supplier with open orders, recorded as a direct expense (UC-INT-005, the 12c list's decision 1). */
    OPEN_ORDER_NOT_BILLED,
}

@Schema(description = "A difference of the invoice with its order (BR-PUR-009), as it stands now")
internal data class InvoiceDifference(
    val kind: DifferenceKind,
    @field:Schema(description = "The invoice's line; null for OPEN_ORDER_NOT_BILLED") val lineNo: Int?,
    val orderLineNo: Int?,
    @field:Schema(description = "PRICE: the order line's cents per presentation") val orderedUnitPrice: Long?,
    @field:Schema(description = "PRICE: the order line's base units per presentation") val orderedFactor: Int?,
    @field:Schema(description = "PRICE: the invoice line's cents per presentation") val invoicedUnitPrice: Long?,
    @field:Schema(description = "PRICE: the invoice line's base units per presentation") val invoicedFactor: Int?,
    @field:Schema(description = "QUANTITY: thousandths of the base unit the order line has pending") val pending: Long?,
    @field:Schema(description = "QUANTITY: thousandths of the base unit the line bills") val invoiced: Long?,
)

@Schema(description = "A step of an invoice's round")
internal data class InvoiceStepView(
    @field:Schema(allowableValues = ["SUBMIT", "APPROVE", "REJECT", "WITHDRAW"]) val kind: String,
    val actor: InvoicePerson,
    val occurredAt: Instant,
    val reason: String?,
)

@Schema(description = "A round of the invoice's authorisation (BR-PAY-022), with its steps")
internal data class InvoiceRoundView(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED", "WITHDRAWN"]) val status: String,
    val openedAt: Instant,
    val closedAt: Instant?,
    val steps: List<InvoiceStepView>,
)

@Schema(description = "The invoice's supplier")
internal data class InvoiceSupplierRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    @field:Schema(description = "Null for a supplier from abroad (BR-SUP-022)") val nit: String?,
    @field:Schema(description = "BR-SUP-003") val status: String,
)

@Schema(description = "A branch, cost centre, business line or project the invoice names")
internal data class InvoiceDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(description = "The purchase order the invoice bills")
internal data class InvoiceOrderRef(
    val id: UUID,
    val number: String,
    @field:Schema(description = "BR-PUR-002") val status: String,
)

@Schema(description = "The invoice's journal entry")
internal data class InvoiceEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val status: String,
)

@Schema(description = "The reversal of the invoice's entry, once voided")
internal data class InvoiceReversalRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "A person, with their name when known")
internal data class InvoicePerson(
    val id: UUID,
    val name: String?,
)

@Schema(description = "A line's product")
internal data class InvoiceProductRef(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val active: Boolean,
)

@Schema(description = "The account a line's entry line debits")
internal data class InvoiceAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "A line of the invoice (UC-PAY-002)")
internal data class InvoiceLineView(
    val lineNo: Int,
    val kind: LineKind,
    @field:Schema(description = "The order line it bills; null on a direct invoice") val orderLineNo: Int?,
    val product: InvoiceProductRef?,
    val description: String?,
    @field:Schema(
        description =
            "An INVENTARIO line's is the one its entry line debits: its product's fixed inventory account (since slice 12b; the " +
                "INVENTORY role's before)",
    )
    val account: InvoiceAccountRef?,
    @field:Schema(
        description = "The account and dimensions the line posts, or will post, to (BR-PUR-027): a posted invoice's are its entry line's",
    )
    val cell: BudgetCellView,
    @field:Schema(description = "`UNIDAD`, `DOCENA`, `CAJA` or `PAQUETE`, copied from the item's card at recording (BR-PUR-008)")
    val presentation: String,
    @field:Schema(description = "Base units in one presentation, copied with it (BR-INV-016)") val factor: Int,
    @field:Schema(description = "Thousandths of the presentation") val quantity: Long,
    @field:Schema(description = "Thousandths of the base unit: quantity x factor; what the stock and the order's billing count")
    val baseQuantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included") val unitPrice: Long,
    @field:Schema(
        description = "Quetzal cents: quantity x unit price / 1000, rounded half up; a US dollar line's amount x its rate, rounded half up",
    )
    val amount: Long,
    @field:Schema(description = "Cents: the amount without IVA when it is credited, the whole amount otherwise") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Thousandths of the base unit its authorisation let it bill above its order line's pending (BR-PAY-022)")
    val authorizedExcess: Long,
    @field:Schema(description = "An `IMPORTACION` line's rubro (BR-PUR-016); null on any other") val rubro: String? = null,
    @field:Schema(allowableValues = ["GTQ", "USD"]) val currency: String = "GTQ",
    @field:Schema(
        description = "Quetzales per dollar of a US dollar line (c-47 b), a decimal string; null on a GTQ line",
    ) val rate: String? =
        null,
    @field:Schema(description = "US dollar cents of a US dollar line (the unit price is in dollars too); null on a GTQ line")
    val amountForeign: Long? = null,
)

@Schema(description = "The ISR withholding an invoice carries (BR-PAY-025)")
internal data class InvoiceIsr(
    @field:Schema(allowableValues = ["AUTO", "MANUAL"]) val mode: String,
    @field:Schema(description = "Cents: the invoice's amount without IVA, frozen at recording") val base: Long,
    @field:Schema(description = "Cents: BR-TAX-009 on the base at `isrDate`") val suggested: Long,
    @field:Schema(description = "Cents: the ISR its posted payments withheld") val withheld: Long,
)

@Schema(description = "The advance an invoice applies (BR-PAY-032, BR-PAY-046; slice 14c-1)")
internal data class InvoiceAdvance(
    val id: UUID,
    @field:Schema(description = "`ANT-YYYY-NNNNNN`, or `AEM-YYYY-NNNNNN` for an employee's advance (BR-NUM-004)") val number: String,
    @field:Schema(description = "Cents: the part of the total the advance pays; 0 while the invoice waits (it applies when it posts)")
    val applied: Long,
    @field:Schema(description = "Cents: the ISR withheld at the application, kept on the advance as ISR to recover; 0 when none")
    val isr: Long,
)

@Schema(description = "A supplier invoice (UC-PAY-001..004). `lines` and `payments` only in the answers about one invoice")
internal data class SupplierInvoiceResponse(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val status: InvoiceStatus,
    val supplier: InvoiceSupplierRef,
    @field:Schema(description = "The supplier's NIT as copied at recording (slice 11a-1); `supplier.nit` is its NIT now")
    val supplierNit: String,
    @field:Schema(description = "The supplier's legal name as copied at recording (slice 11a-1); `supplier.legalName` is its name now")
    val supplierName: String,
    @field:Schema(description = "BR-PAY-009: FACT, FCAM, FPEQ, or NOFEL (a non-FEL document, BR-PAY-041)") val dteType: InvoiceDteType,
    @field:Schema(description = "True only on an invoice recorded before slice 11a-1, whose type the migration inferred")
    val dteTypeInferred: Boolean,
    val dteSeries: String,
    val dteNumber: String,
    val dteAuthorization: UUID?,
    val invoiceDate: LocalDate,
    @field:Schema(description = "The invoice date plus the supplier's credit days at recording (BR-PAY-007)") val dueDate: LocalDate,
    @field:Schema(
        description = "The business date of its posting, the date of its stock (BR-INV-011 as revised); null while it is not posted",
    )
    val stockDate: LocalDate?,
    val branch: InvoiceDimensionRef,
    val costCenter: InvoiceDimensionRef?,
    val businessLine: InvoiceDimensionRef?,
    val project: InvoiceDimensionRef?,
    val purchaseOrder: InvoiceOrderRef?,
    val vatCredit: Boolean,
    @field:Schema(description = "Basis points: 1200 is 12 %") val vatRate: Int,
    @field:Schema(allowableValues = ["GTQ", "USD"]) val currency: String,
    @field:Schema(description = "Quetzales per dollar of a US dollar invoice (BR-PUR-022), a decimal string; null for GTQ") val rate:
        String? = null,
    @field:Schema(description = "The date of the stored rate it converted at; null for GTQ", type = "string", format = "date")
    val rateDate: LocalDate? = null,
    @field:Schema(description = "The import file of an import document (slice 16c); null for any other")
    val importFileId: UUID? = null,
    @field:Schema(description = "Quetzal cents, IVA and IDP included: base + vat + idp") val total: Long,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(
        description = "Cents: the IDP of a fuel purchase (BR-TAX-030, provisional), outside the IVA base; 0 when the invoice has none",
    )
    val idp: Long,
    @field:Schema(description = "BR-PAY-041: a NOFEL invoice's support and its review; null on a DTE") val support: InvoiceSupport?,
    @field:Schema(
        description =
            "Cents: what the supplier is owed for it, the total less the advance it applies (BR-PAY-032) and its credit notes " +
                "(BR-PAY-049); while it waits, the total " +
                "(its advance applies when it posts)",
    )
    val payable: Long,
    @field:Schema(description = "BR-PAY-049: cents the live credit notes took off the payable part (0 when none)") val creditApplied: Long,
    @field:Schema(description = "BR-PAY-032: the advance it applies; null when none") val advance: InvoiceAdvance?,
    @field:Schema(
        description =
            "N-13 a: true when the supplier had an open advance and the invoice applies none on purpose; null when it had none or the " +
                "invoice applies one",
    )
    val independentOfAdvance: Boolean?,
    @field:Schema(description = "Cents: the payable part less its posted payments (BR-PAY-013); 0 once voided") val balance: Long,
    @field:Schema(description = "Cents: what its payments pending approval hold (BR-PAY-013); 0 when none") val pendingPayments: Long,
    @field:Schema(
        description =
            "BR-PAY-025, BR-PAY-026: the ISR withholding the invoice carries, null when it carries none; `suggested` is BR-TAX-009 at " +
                "the `isrDate` asked (default today in Guatemala), `withheld` the ISR of its posted payments",
    )
    val isr: InvoiceIsr?,
    val lineCount: Int,
    val notes: String?,
    @field:Schema(description = "Null while it is not posted (BR-PAY-021)") val entry: InvoiceEntryRef?,
    val reversal: InvoiceReversalRef?,
    val recordedBy: InvoicePerson,
    @field:Schema(description = "When it posted: its recording, or its authorisation or comparison; null while it is not posted")
    val postedAt: Instant?,
    val postedBy: InvoicePerson?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: InvoicePerson?,
    val discardReason: String?,
    val discardedAt: Instant?,
    val discardedBy: InvoicePerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val lines: List<InvoiceLineView>? = null,
    @field:Schema(
        description =
            "The payments applied to it in any status, newest first (UC-PAY-002); only in the answers about one invoice, and null " +
                "for a session without `payment.read`",
    )
    val payments: List<InvoicePaymentView>? = null,
    @field:Schema(
        description =
            "BR-PUR-009: its differences with its order as it stands now, while it waits (PENDIENTE_AUTORIZACION, " +
                "DIFERENCIA_RECHAZADA); only in the answers about one invoice, null otherwise",
    )
    val differences: List<InvoiceDifference>? = null,
    @field:Schema(
        description =
            "BR-PAY-022, BR-PAY-023: true while it is PENDIENTE_AUTORIZACION and its differences as they stand are not those its " +
                "round was opened on, so it is compared again (UC-PAY-014) rather than authorised or rejected; only in the answers " +
                "about one invoice, null otherwise",
    )
    val differencesChanged: Boolean? = null,
    @field:Schema(
        description =
            "BR-PUR-010: the number of its order's pending revision, while it waits; nothing is authorised or compared until the " +
                "revision is decided. Only in the answers about one invoice, null otherwise",
    )
    val orderPendingRevision: Int? = null,
    @field:Schema(description = "Its authorisation's rounds, newest first; only in the answers about one invoice")
    val rounds: List<InvoiceRoundView>? = null,
    @field:Schema(
        description =
            "BR-APR-008: while it is PENDIENTE_AUTORIZACION and the session holds `supplier_invoice.approve`, the role that keeps " +
                "it from authorising or rejecting it (the recorder is SUBMITTER, BR-PAY-022; else the round's bar, BR-APR-002); null otherwise",
    )
    val barred: Barred? = null,
)

@Schema(description = "A line of the record's body")
internal data class SupplierInvoiceLineRequest(
    val kind: LineKind,
    @field:Schema(description = "Required on an order's invoice, refused on a direct one") val orderLineNo: Int?,
    @field:Schema(description = "Required for `INVENTARIO`, refused otherwise") val productId: UUID?,
    @field:Schema(maxLength = 200, description = "Required for `ACTIVO_FIJO` and `GASTO`") val description: String?,
    @field:Schema(description = "Required for `ACTIVO_FIJO` and `GASTO`, refused for `INVENTARIO`") val accountId: UUID?,
    @field:Schema(
        description =
            "Thousandths of the line's presentation (the item card's, BR-PUR-008), 1 to 1 000 000 000; the base quantity it gives " +
                "(quantity x factor) is at most 1 000 000 000 too",
    )
    val quantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included, 1 to 1 000 000 000 000") val unitPrice: Long,
    @field:Schema(
        description = "An INVENTARIO line in the base unit (`UNIDAD`, factor 1) instead of the card's presentation; default false",
    )
    val inBaseUnit: Boolean?,
    @field:Schema(
        description = "Required for `IMPORTACION` (BR-PUR-016): MERCADERIA (with its productId) or a cost's rubro, refused otherwise",
    )
    val rubro: String?,
)

@Schema(description = "The body of UC-PAY-003")
internal data class SupplierInvoiceRequest(
    val supplierId: UUID,
    @field:Schema(
        description = "BR-PAY-009: required; an FPEQ or a NOFEL claims no IVA credit (BR-PAY-008), a NOFEL carries no authorisation",
    )
    val dteType: InvoiceDteType,
    @field:Schema(description = "BR-PAY-041: a NOFEL's confirmed support (UC-PAY-036's `id`); required with NOFEL, refused otherwise")
    val supportFileId: UUID?,
    @field:Schema(
        description = "BR-PAY-050: an NDEB debit note's cited invoice, a posted invoice of the supplier; required with NDEB only",
    )
    val citedInvoiceId: UUID?,
    @field:Schema(maxLength = 20, pattern = "^[A-Za-z0-9-]+$") val dteSeries: String,
    @field:Schema(maxLength = 20, pattern = "^[A-Za-z0-9-]+$") val dteNumber: String,
    val dteAuthorization: UUID?,
    @field:Schema(description = "Not after today in Guatemala, not before 2026-01-01") val invoiceDate: LocalDate,
    val branchId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val purchaseOrderId: UUID?,
    val vatCredit: Boolean,
    @field:Schema(
        description = "`GTQ` (default), or `USD` for an `EXTERIOR` supplier's import document (every line `IMPORTACION`, dteType `NOFEL`)",
        allowableValues = ["GTQ", "USD"],
    )
    val currency: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    @field:Schema(
        description =
            "Cents, 0 to 1e12, default 0: the IDP of a fuel purchase, outside the lines and the IVA base, debited to the role " +
                "FUEL_IDP's account (BR-TAX-030, provisional on a-66; slice 17-rest stage 5)",
        minimum = "0",
        maximum = "1000000000000",
    )
    val idp: Long?,
    @field:Schema(
        description =
            "BR-PAY-032 (slice 14c-1): a paid PROVEEDOR advance of the supplier the invoice applies, min(total, its open balance); " +
                "not with independentOfAdvance (UC-PAY-003 E2, E25)",
    )
    val advanceId: UUID?,
    @field:Schema(
        description =
            "N-13 a (slice 14c-1): true when the invoice applies none of the supplier's open advances on purpose; required while " +
                "one is open and no advanceId is given (UC-PAY-003 E24); default false",
    )
    val independentOfAdvance: Boolean?,
    @field:Schema(
        description =
            "UC-PAY-003 as revised (slice 16c): the open import file of the supplier the document belongs to (USD import documents " +
                "only); merchandise lines name the file's products and need its DUCA recorded first (BR-PUR-022)",
    )
    val importFileId: UUID?,
    @field:Schema(minLength = 1, maxLength = 50) val lines: List<SupplierInvoiceLineRequest>,
)

@Schema(description = "The body of UC-PAY-004")
internal data class VoidSupplierInvoiceRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

@Schema(description = "The body of UC-PAY-013 and UC-PAY-015")
internal data class InvoiceReasonRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/**
 * A valid line of the record's body: [quantity] in presentations (BR-PUR-008); [presentation] and [factor] are the item card's,
 * set by the service once the products are read (`UNIDAD`/1 until then, and for a line [inBaseUnit] or not INVENTARIO).
 */
internal data class InvoiceLineCommand(
    val kind: LineKind,
    val orderLineNo: Int?,
    val productId: UUID?,
    val description: String?,
    val accountId: UUID?,
    val quantity: Long,
    val unitPrice: Long,
    val inBaseUnit: Boolean = false,
    val presentation: String = "UNIDAD",
    val factor: Int = 1,
    /** Slice 16b (BR-PUR-016): an `IMPORTACION` line's rubro, null on any other. */
    val rubro: String? = null,
) {
    /** The amount in the line's own currency: quantity x unit price / 1000, rounded half up. */
    val amount: Long get() = invoiceAmountOf(quantity, unitPrice)

    /**
     * BR-PUR-022, a-49 a: the quetzal amount, fixed at recording; [rate] null for a GTQ line. A US dollar line's amount (to the cent)
     * x the rate, rounded half up to the cent, once per line: the rule `supplier_invoice_line.amount` generates.
     */
    fun amountAt(rate: java.math.BigDecimal?): Long =
        if (rate ==
            null
        ) {
            amount
        } else {
            java.math.BigDecimal
                .valueOf(amount)
                .multiply(rate)
                .setScale(0, java.math.RoundingMode.HALF_UP)
                .toLong()
        }

    /** Thousandths of the base unit: what the stock, the order's pending and its billing count. */
    val baseQuantity: Long get() = quantity * factor
}

/** A valid body of UC-PAY-003. */
internal class InvoiceCommand(
    val supplierId: UUID,
    val dteType: InvoiceDteType,
    val dteSeries: String,
    val dteNumber: String,
    val dteAuthorization: UUID?,
    val invoiceDate: LocalDate,
    val branchId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val purchaseOrderId: UUID?,
    val vatCredit: Boolean,
    val notes: String?,
    val lines: List<InvoiceLineCommand>,
    /** BR-PAY-041 (slice 14b stage 2): a NOFEL invoice's support, a confirmed file of the supplier uploaded by the recorder. */
    val supportFileId: UUID? = null,
    /**
     * Cents: the IDP of a fuel purchase (BR-TAX-030, slice 17-rest stage 5; provisional on a-66), 0 when none. Outside the lines and
     * the IVA base (BR-TAX-024): the invoice's total is the lines' amounts plus it, and its entry debits it to the role FUEL_IDP.
     */
    val idp: Long = 0,
    /** BR-PAY-032 (slice 14c-1 part b): the paid advance of the supplier the invoice applies, min(total, its open balance). */
    val advanceId: UUID? = null,
    /** N-13 a: the invoice applies none of the supplier's open advances on purpose; required while one is open (E24). */
    val independentOfAdvance: Boolean = false,
    /** BR-PAY-050 (slice 14d-1): an `NDEB` debit note's cited invoice, a posted invoice of the supplier; null on every other type. */
    val citedInvoiceId: UUID? = null,
    /** Slice 16b (BR-PAY-009): `GTQ`, or `USD` for an `EXTERIOR` supplier's import document (c-102 a). */
    val currency: String = "GTQ",
    /** Slice 16c (UC-PAY-003 as revised): the open import file of the supplier the USD import document belongs to. */
    val importFileId: UUID? = null,
) {
    /** The lines' amounts, IVA included, without the IDP (in the invoice's currency). */
    val linesTotal: Long get() = lines.sumOf { it.amount }

    /** BR-PAY-009 and BR-TAX-030: what the supplier is owed, the DTE's total. */
    val total: Long get() = linesTotal + idp
}

/** The filters of UC-PAY-001, already checked by the controller. */
internal class InvoiceFilter(
    val supplierId: UUID?,
    val statuses: List<InvoiceStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val purchaseOrderId: UUID?,
    val q: String?,
    val open: Boolean?,
    /** UC-PAY-001, slice 14b stage 2: true is the live invoices whose support waits for its review ("Soporte por revisar"). */
    val supportPending: Boolean? = null,
    /** UC-PAY-001, slice 14a: the date the ISR suggestion is read at; null is today in Guatemala. */
    val isrDate: LocalDate? = null,
)

@Schema(description = "The amounts of a payables row or of the totals (UC-PAY-005), cents")
internal data class PayablesAmounts(
    val invoiceCount: Long,
    val total: Long,
    @field:Schema(description = "Not yet due at `asOf`") val current: Long,
    val due1To30: Long,
    val due31To60: Long,
    val due61To90: Long,
    val due91To120: Long,
    val dueOver120: Long,
)

@Schema(description = "One supplier's payables at `asOf`")
internal data class PayablesItem(
    val supplier: InvoiceSupplierRef,
    val invoiceCount: Long,
    val total: Long,
    val current: Long,
    val due1To30: Long,
    val due31To60: Long,
    val due61To90: Long,
    val due91To120: Long,
    val dueOver120: Long,
)

@Schema(description = "The payables aged by supplier (UC-PAY-005)")
internal data class PayablesResponse(
    val asOf: LocalDate,
    val items: List<PayablesItem>,
    @field:Schema(description = "The same sums over every row, not only the page") val totals: PayablesAmounts,
    val page: com.bbacore.platform.api.list.PageInfo,
)

/**
 * BR-PAY-009: quantity (thousandths) x unit price (cents) / 1000, rounded half up, exactly; a result past a Long is answered as
 * [Long.MAX_VALUE] (over the line's limit anyway).
 */
internal fun invoiceAmountOf(
    quantity: Long,
    unitPrice: Long,
): Long {
    val exact = (BigInteger.valueOf(quantity) * BigInteger.valueOf(unitPrice) + HALF) / THOUSAND
    return if (exact.bitLength() < Long.SIZE_BITS) exact.toLong() else Long.MAX_VALUE
}

/** BR-PAY-008: the base of [amount] cents at [rateBp] basis points, rounded half up: amount x 10 000 / (10 000 + rate). */
internal fun baseOf(
    amount: Long,
    rateBp: Int,
): Long {
    val divisor = BigInteger.valueOf(BASIS + rateBp)
    return ((BigInteger.valueOf(amount) * BigInteger.valueOf(2 * BASIS) + divisor) / (divisor * TWO)).toLong()
}

private const val BASIS = 10_000L
private val HALF = BigInteger.valueOf(500)
private val THOUSAND = BigInteger.valueOf(1000)
private val TWO = BigInteger.valueOf(2)

/**
 * BR-PAY-010 as narrowed by slice 14a: an invoice is refused when its supplier does not pay its ISR directly and is in a profile the
 * withholding at payment does not cover ([withholdsIsr]): a NO_RESIDENTE regime, an OPCIONAL_SIMPLIFICADO one whose mode is
 * NO_APLICA, or a mode AUTO or MANUAL with another regime.
 */
internal fun withholdingRequired(supplier: SupplierTerms): Boolean =
    !supplier.isrPaidDirectly &&
        !withholdsIsr(supplier) &&
        (supplier.isrWithholdingMode in WITHHELD_MODES || supplier.isrRegime in WITHHELD_REGIMES)

/** BR-PAY-025: the invoice of this supplier carries ISR withholding (an OPCIONAL_SIMPLIFICADO supplier in mode AUTO or MANUAL). */
internal fun withholdsIsr(supplier: SupplierTerms): Boolean =
    !supplier.isrPaidDirectly && supplier.isrRegime == REGIME_SIMPLIFIED && supplier.isrWithholdingMode in WITHHELD_MODES

private const val REGIME_SIMPLIFIED = "OPCIONAL_SIMPLIFICADO"
private val WITHHELD_MODES = setOf("AUTO", "MANUAL")
private val WITHHELD_REGIMES = setOf(REGIME_SIMPLIFIED, "NO_RESIDENTE")

/**
 * BR-PAY-009 (BR-TRE-005's rule for a document's own account), for an invoice line's account and, since 10b, a received DTE's
 * expense (`ReceivedDteChecks`): an active posting account no system role names, not beside the receivables, suppliers or inventory
 * account, and not a bank account's ledger account ([held], asked of `AccountHolds` with [EXPENSE_HOLD_ROLE]; since slice 12a stage 3
 * also of `ControlledAccounts`: an account a catalogue node or a product names, or in the group of one named as inventory,
 * BR-INV-015). Null when allowed.
 */
internal fun expenseAccountError(
    account: AccountRef,
    held: Boolean,
): FieldErrorCode? =
    when {
        account.role != "POSTING" || account.systemRoles.isNotEmpty() || account.subledgerGroup || held ->
            FieldErrorCode.REFERENCE_NOT_ALLOWED
        account.status != "ACTIVE" -> FieldErrorCode.REFERENCE_INACTIVE
        else -> null
    }

/**
 * The role an expense account is asked of `AccountHolds` with: a role outside the subledger roles, so the holders answer for the
 * account itself (a bank account's ledger account, active or not), not for the accounts beside it, which [expenseAccountError]'s
 * subledger test already covers for the three roles.
 */
internal const val EXPENSE_HOLD_ROLE = "CASH"
