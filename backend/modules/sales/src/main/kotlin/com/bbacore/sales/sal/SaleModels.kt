package com.bbacore.sales.sal

import com.bbacore.sales.rec.ReceiptForm
import com.bbacore.sales.rec.ReceiptStatus
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-SAL-010: the sale's own state. */
internal enum class SaleStatus { EMITIDA, ANULADA }

/** BR-SAL-010: the FEL state. */
internal enum class FelStatus { PENDIENTE, CERTIFICADO, RECHAZADO, ANULACION_PENDIENTE, ANULADO }

/** BR-SAL-004: on credit (a receivable) or for cash. */
internal enum class SaleCondition { CONTADO, CREDITO }

/** Slice 14f stage 3 (BR-SAL-033): a sale, or a customer's advance with its own invoice. */
internal enum class SaleKind { VENTA, ANTICIPO }

/** Slice 14f stage 3 (BR-SAL-034): an advance a sale applies, IVA included, cents. */
internal class AdvanceApplicationCommand(
    val advanceSaleId: UUID,
    val amount: Long,
)

/** UC-SAL-001 filters. */
internal class SaleFilter(
    val customerId: UUID?,
    val statuses: List<SaleStatus>,
    val felStatuses: List<FelStatus>,
    val condition: SaleCondition?,
    val branchId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
    /** A2 (7b-2): `true` keeps the live credit sales with a balance above 0, `false` the others; null both. */
    val open: Boolean? = null,
    /** 15a (UC-SAL-001 A-revision): the sales that name this quote. */
    val quoteId: UUID? = null,
    /** T-REF stage 4 (UC-SAL-001 A2): `true` keeps the sales a further credit note can take from, `false` the others; null both. */
    val creditable: Boolean? = null,
)

/**
 * Where a cash sale was received (BR-SAL-014): the CASH role's account, from 7d by card (the CARD_RECEIVABLES role's account,
 * BR-POS-003), or one of the company's bank accounts; since slice 15b stage 3 part in Caja and part by card (BR-POS-012). A CASH,
 * CARD or MIXED sale is counted in its issuer's open cash session (BR-POS-004).
 */
internal sealed interface ReceivedIn {
    data object Cash : ReceivedIn

    data object Card : ReceivedIn

    /** Slice 15b stage 3 (BR-POS-012): both parts above 0; that they add up to the total is the service's check. */
    data class Mixed(
        val cashAmount: Long,
        val cardAmount: Long,
    ) : ReceivedIn

    data class Bank(
        val bankAccountId: UUID,
    ) : ReceivedIn
}

/**
 * One line of UC-SAL-003's body, numbered by its place. [unitPrice] null takes the list price (A9); [priceCosignatureId] is the
 * supervisor's co-signature of a price off the list price (BR-SAL-023, slice 12d).
 */
internal class SaleLineCommand(
    val productId: UUID?,
    val description: String?,
    val quantity: Long,
    val unitPrice: Long?,
    val priceCosignatureId: UUID? = null,
    /** Slice 19c (BR-AST-017): the asset a line of an asset sale sells (then no product, one unit, a price); else null. */
    val fixedAssetId: UUID? = null,
    /** Slice 21b (BR-BIL-012): the contract line a line sells, at its rate in force on the sale's date; null for any other line. */
    val contractLineId: UUID? = null,
)

/** UC-SAL-003's body, parsed. */
internal class SaleCommand(
    val customerId: UUID,
    val saleDate: LocalDate,
    val branchId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val condition: SaleCondition,
    val receivedIn: ReceivedIn?,
    val discount: Long,
    val notes: String?,
    val lines: List<SaleLineCommand>,
    /** 7d (BR-POS-003): the cash the customer handed over, only with [ReceivedIn.Cash]; null when not sent. */
    val cashTendered: Long? = null,
    /**
     * Slice 15b (BR-POS-011): the card voucher's authorisation or the transfer's reference, required with [ReceivedIn.Card] and
     * [ReceivedIn.Bank], refused otherwise; null when not sent.
     */
    val paymentReference: String? = null,
    /** Slice 12d (BR-SAL-023): the supervisor's co-signature of a manual [discount]. */
    val discountCosignatureId: UUID? = null,
    /** 15a (BR-SAL-031): the quote the sale converts, or null. */
    val quoteId: UUID? = null,
    /** Slice 19c (BR-AST-017): the lines are assets (each names its `fixedAssetId`). */
    val assetSale: Boolean = false,
    /** Slice 14f stage 3 (BR-SAL-033): an advance has one line, its description and amount (one unit at that price). */
    val kind: SaleKind = SaleKind.VENTA,
    /** Slice 14f stage 3 (BR-SAL-034): the advances the sale applies, 0 to 10, each once. */
    val advanceApplications: List<AdvanceApplicationCommand> = emptyList(),
    /** Slice 21b (BR-BIL-012): the customer's own `INSTITUCIONAL` contract the sale names, or null. */
    val contractId: UUID? = null,
    /** Slice 21b (UC-BIL-010): the pre-invoice this sale emits, carried to the audit event; null for any other sale. */
    val billId: UUID? = null,
)

internal data class SaleCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
    val finalConsumer: Boolean,
)

@Schema(
    description =
        "The DTE's receiver as issued: the customer's NIT or CUI and legal name, or `CF` and \"Consumidor Final\"; `idKind` says " +
            "which (T-AR, BR-CLI-002)",
)
internal data class SaleReceiver(
    val nit: String,
    val name: String,
    @field:Schema(allowableValues = ["NIT", "CUI", "CF"])
    val idKind: String,
)

internal data class SaleDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

internal data class SaleBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
)

@Schema(
    description =
        "Where a cash sale was received; null on credit. `bankAccount` names the account of a BANK_ACCOUNT sale only for a holder " +
            "of bank.read, and is absent otherwise",
)
internal data class SaleReceivedIn(
    @field:Schema(allowableValues = ["CASH", "CARD", "BANK_ACCOUNT", "MIXED"])
    val kind: String,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val bankAccount: SaleBankAccountRef? = null,
    @field:Schema(description = "Slice 15b stage 3 (BR-POS-012): a MIXED sale's part in Caja, cents; absent otherwise")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val cashAmount: Long? = null,
    @field:Schema(description = "Slice 15b stage 3 (BR-POS-012): a MIXED sale's part by card, cents; absent otherwise")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val cardAmount: Long? = null,
)

@Schema(description = "The DTE's data, each null until the state sets it (BR-SAL-010)")
internal data class SaleFelView(
    val uuid: UUID?,
    val series: String?,
    val number: String?,
    val certifiedAt: Instant?,
    val rejectCode: String?,
    val cancelRefusalCode: String?,
    val cancelledAt: Instant?,
)

internal data class SaleEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"])
    val status: String,
)

@Schema(description = "15a: the quote a sale converts (BR-SAL-031)")
internal data class SaleQuoteRef(
    val id: UUID,
    @field:Schema(description = "COT-YYYY-NNNNNN") val number: String,
)

@Schema(description = "The cash session that counts a CASH or CARD sale (BR-POS-004, 7d)")
internal data class SaleCashSessionRef(
    val id: UUID,
    @field:Schema(description = "CAJ-YYYY-NNNNNN") val number: String,
    @field:Schema(
        description = "The session's state now; `sale.void_till` voids only while it is `ABIERTA` (UC-SAL-004)",
        allowableValues = ["ABIERTA", "EN_REVISION", "CERRADA"],
    )
    val status: String,
)

internal data class SaleReversalRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "A receipt applied to the sale (UC-SAL-002, 7b-2); `amount` the part applied to this sale, in cents")
internal data class SaleReceiptRef(
    val id: UUID,
    val number: String,
    val status: ReceiptStatus,
    val receiptDate: LocalDate,
    val form: ReceiptForm,
    val reference: String?,
    val amount: Long,
)

internal data class SalePerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

internal data class SaleProductRef(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    @field:Schema(allowableValues = ["PRODUCTO", "SERVICIO"])
    val kind: String,
    val active: Boolean,
)

@Schema(description = "Slice 19c (BR-AST-017): the asset a line of an asset sale sold, its code and description as the sale copied them")
internal data class SaleAssetRef(
    val id: UUID,
    @field:Schema(description = "`AF-YYYY-NNNNNN`") val code: String,
    val description: String,
)

/** Slice 12d (BR-SAL-023, UC-SAL-002): who co-signed a price off the list or a manual discount, why and when. */
internal data class SaleAuthorization(
    val cosigner: SalePerson,
    val reason: String,
    val authorizedAt: Instant,
)

@Schema(description = "One line of a sale (UC-SAL-002)")
internal data class SaleLineView(
    val lineNo: Int,
    @field:Schema(description = "Null on a line of an asset sale, which names `fixedAsset` instead")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val product: SaleProductRef?,
    @field:Schema(description = "Slice 19c: the asset a line of an asset sale sold; null on a product line")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val fixedAsset: SaleAssetRef?,
    val description: String?,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents: the list price for the quantity at the branch at issue (BR-INV-024)") val listPrice: Long,
    @field:Schema(description = "Cents, IVA included") val unitPrice: Long,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(description = "Cents: the line's share of the header discount (BR-SAL-006)") val discount: Long,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents: the value its stock exit took; null for a service or without `stock_cost.read`")
    val cost: Long?,
    @field:Schema(description = "Slice 12d: the supervisor's co-signature of a price off the list price (BR-SAL-023); else null")
    val priceAuthorization: SaleAuthorization? = null,
    @field:Schema(
        description =
            "Slice 14f (BR-SAL-034): cents, IVA included, the line's share of the advances the sale applies; the line's net is its " +
                "amount less its discount and this share",
    )
    val advanceShare: Long = 0,
    @field:Schema(description = "Slice 21b (BR-BIL-012): the contract line the line sells, else null")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val contractLine: SaleContractLineRef? = null,
)

@Schema(description = "Slice 21b: a service contract a sale names")
internal data class SaleContractRef(
    val id: UUID,
    val reference: String,
)

@Schema(description = "Slice 21b: a contract line a sale's line sells (`number` is its number in the contract)")
internal data class SaleContractLineRef(
    val id: UUID,
    val number: Int,
)

@Schema(description = "Slice 14f (BR-SAL-034): an advance a sale applies, or a sale that applies an advance; cents")
internal data class SaleAdvanceApplicationView(
    @field:Schema(description = "The advance (on a sale) or the sale that applies it (on an advance)") val saleId: UUID,
    @field:Schema(description = "VTA-YYYY-NNNNNN") val number: String,
    val saleDate: LocalDate,
    @field:Schema(description = "The other sale's status: an application is live while the applying sale is EMITIDA")
    val status: SaleStatus,
    @field:Schema(description = "IVA included") val amount: Long,
    val base: Long,
    val vat: Long,
)

/** UC-SAL-001..004: the sale's shape. `lines` and `voidableUntil` only on a single sale (UC-SAL-002 and the writes). */
internal data class SaleResponse(
    val id: UUID,
    val number: String,
    val status: SaleStatus,
    val felStatus: FelStatus,
    val customer: SaleCustomerRef,
    val receiver: SaleReceiver,
    val saleDate: LocalDate,
    val dueDate: LocalDate,
    val stockDate: LocalDate,
    val branch: SaleDimensionRef,
    val costCenter: SaleDimensionRef?,
    val businessLine: SaleDimensionRef?,
    val project: SaleDimensionRef?,
    val condition: SaleCondition,
    val receivedIn: SaleReceivedIn?,
    @field:Schema(description = "7d: the session that counts a CASH or CARD sale, else null")
    val cashSession: SaleCashSessionRef?,
    @field:Schema(description = "15a: the quote the sale converts (BR-SAL-031), else null")
    val quote: SaleQuoteRef?,
    @field:Schema(description = "7d: cents, the cash the customer handed over (CASH only), or null")
    val cashTendered: Long?,
    @field:Schema(description = "7d: cents, cashTendered - total (computed, never stored), or null")
    val change: Long?,
    @field:Schema(
        description =
            "Slice 15b (BR-POS-011): the card voucher's authorisation or the transfer's reference of a CARD or BANK_ACCOUNT sale; " +
                "null for the others and for the sales issued before",
    )
    val paymentReference: String?,
    val vatExempt: Boolean,
    val exemptionDocument: String?,
    @field:Schema(description = "Basis points (1200 is 12 %)") val vatRate: Int,
    val currency: String,
    @field:Schema(description = "Cents") val subtotal: Long,
    @field:Schema(description = "Cents") val discount: Long,
    @field:Schema(
        description = "BR-SAL-006: the discount's kind; a sale issued before slice 12d reads MANUAL with a discount, else NONE",
        allowableValues = ["NONE", "MANUAL", "ASSOCIATE", "SEGMENT"],
    )
    val discountKind: String,
    @field:Schema(description = "ASSOCIATE only (a sale issued before T-PRICE stage 5): the associate rate in basis points")
    val associateRate: Int?,
    @field:Schema(
        description = "SEGMENT only (T-PRICE stage 5, BR-SAL-024): the customer's segment whose discount the sale took",
        allowableValues = ["SOCIO", "EMPLEADO", "INSTITUCIONAL"],
    )
    val discountSegment: String?,
    @field:Schema(description = "SEGMENT only: the segment's rate in basis points when the sale was issued") val segmentRate: Int?,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents: the bases of the PRODUCTO and ACTIVO_FIJO lines") val goodsBase: Long,
    @field:Schema(description = "Cents: the bases of the SERVICIO lines and of an advance's line (slice 14f)") val servicesBase: Long,
    @field:Schema(
        description =
            "Cents: a credit sale's total, 0 once annulled, less what its posted receipts collected (BR-SAL-017, BR-SAL-050); 0 for " +
                "cash. Above 0 on an annulled sale only when it owes again",
    )
    val balance: Long,
    @field:Schema(
        description =
            "Cents: what the company owes back to the customer on this sale (BR-SAL-050, \"Por devolver al cliente\"); 0 when nothing",
    )
    val refundOwed: Long,
    @field:Schema(
        description =
            "UC-SAL-004 E6: what has to be voided before this live, certified credit sale can be: a posted receipt that withheld its " +
                "IVA, or a posted abono; null when neither, and for any other sale",
    )
    val voidBlockedBy: VoidBlock?,
    @field:Schema(
        description =
            "Cents, UC-SAL-004: what the posted receipts of a live, certified credit sale apply to it, owed to its customer once it " +
                "is voided (0 when none); null for any other sale",
    )
    val voidWouldOwe: Long?,
    @field:Schema(
        description =
            "Cents: what a further credit note on this live credit sale can still take, its total less its authorised and pending " +
                "credit notes, the IVA withheld and the abonos (BR-SAL-050), whatever was collected; null for another sale",
    )
    val creditNoteAvailable: Long?,
    val lineCount: Int,
    @field:Schema(
        description =
            "Slice 19c (BR-AST-017): a sale of fixed assets (asset lines only, no discount, no quote, never in Caja, by card or at " +
                "the counter: on credit or received on a bank account)",
    )
    val assetSale: Boolean,
    val notes: String?,
    val fel: SaleFelView,
    val entry: SaleEntryRef,
    val costEntry: SaleEntryRef?,
    val reversal: SaleReversalRef?,
    val costReversal: SaleReversalRef?,
    val issuedBy: SalePerson,
    val voidReason: String?,
    val voidRequestedAt: Instant?,
    val voidRequestedBy: SalePerson?,
    val voidedAt: Instant?,
    @field:Schema(description = "Null for a rejection settled by the worker")
    val voidedBy: SalePerson?,
    @field:Schema(
        description =
            "UC-SAL-004 (V344:N-103b): what the void's request said happened to the goods; null when no units come back, on a sale " +
                "voided or asked before it was asked, on a rejected one and after a refused cancellation",
    )
    val goodsOutcome: SaleNoteGoodsOutcome?,
    @field:Schema(description = "UC-SAL-004: the warehouse's receipt the void's request cited, else null")
    val goodsReference: String?,
    @field:Schema(
        description =
            "UC-SAL-004 E23: a void of this sale would put units back in stock, so it asks `goodsOutcome` and `goodsReference`: a " +
                "live sale (`PENDIENTE` or `CERTIFICADO`) with product lines; false for any other",
    )
    val voidReturnsGoods: Boolean,
    @field:Schema(description = "UC-SAL-002 and the writes only: who co-signed a MANUAL discount (BR-SAL-023)")
    val discountAuthorization: SaleAuthorization? = null,
    @field:Schema(description = "Slice 14f (BR-SAL-033): VENTA, or ANTICIPO for a customer's advance with its own invoice")
    val kind: SaleKind = SaleKind.VENTA,
    @field:Schema(
        description =
            "Slice 14f (BR-SAL-034): cents, IVA included, the advances the sale applies; its DTE and `total` are for the balance, " +
                "`subtotal - discount - advanceApplied`",
    )
    val advanceApplied: Long = 0,
    @field:Schema(
        description =
            "Slice 14f (BR-SAL-033): an advance's open balance, its total less its live applications (0 once voided); null on a sale",
    )
    val advanceBalance: Long? = null,
    @field:Schema(
        description =
            "UC-SAL-002 and the writes only (slice 14f): on a sale the advances it applies, in order; on an advance the sales that " +
                "apply it, oldest first; null in the list",
    )
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val advanceApplications: List<SaleAdvanceApplicationView>? = null,
    @field:Schema(description = "Slice 21b (BR-BIL-012): the service contract the sale names, else null")
    val contract: SaleContractRef? = null,
    @field:Schema(description = "UC-SAL-002 and the writes only: the lines in order")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val lines: List<SaleLineView>? = null,
    @field:Schema(
        description = "The cancellation deadline (BR-SAL-001) on UC-SAL-002 and the writes; null unless CERTIFICADO, and null in the list",
    )
    val voidableUntil: LocalDate? = null,
    @field:Schema(
        description =
            "UC-SAL-002 and the writes (7b-2): the receipts applied to the sale in any status, newest first; null for a session " +
                "without `receipt.read`, and null in the list",
    )
    val receipts: List<SaleReceiptRef>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of UC-SAL-003, for the OpenAPI document (the endpoint reads it field by field). */
internal data class SaleRequest(
    val customerId: UUID,
    val saleDate: LocalDate,
    val branchId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    @field:Schema(allowableValues = ["CONTADO", "CREDITO"])
    val condition: String,
    @field:Schema(description = "Cash only; default `{ \"kind\": \"CASH\" }`")
    val receivedIn: ReceivedInRequest?,
    @field:Schema(description = "7d: cents, the cash handed over; only with CASH, at least the total (BR-POS-003)")
    val cashTendered: Long?,
    @field:Schema(
        description =
            "Cents, IVA included; default 0. Above 0 it needs `discountCosignatureId`; refused on an associate's sale at the till",
    )
    val discount: Long?,
    @field:Schema(description = "Slice 12d: the co-signature (UC-AUTH-015, `SALE_DISCOUNT`) of a manual discount (BR-SAL-023)")
    val discountCosignatureId: UUID?,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    val notes: String?,
    @field:Schema(description = "15a: the quote the sale converts, ABIERTA and for this customer (BR-SAL-031)")
    val quoteId: UUID?,
    @field:Schema(
        description =
            "Slice 14f (BR-SAL-033): default VENTA; ANTICIPO is a customer's advance: CONTADO, one line `{ description, amount }`, " +
                "no discount, quote or advance applied",
        allowableValues = ["VENTA", "ANTICIPO"],
    )
    val kind: String?,
    @field:Schema(description = "Slice 14f (BR-SAL-034): 1 to 10 advances of the customer the sale applies, each once")
    val advanceApplications: List<AdvanceApplicationRequest>?,
    @field:Schema(description = "Slice 21b (BR-BIL-012): the customer's own INSTITUCIONAL contract in force on the sale's date")
    val contractId: UUID?,
    val lines: List<SaleLineRequest>,
)

internal data class AdvanceApplicationRequest(
    @field:Schema(description = "An EMITIDA, CERTIFICADO advance of the sale's customer dated on or before it") val advanceSaleId: UUID,
    @field:Schema(description = "Cents, IVA included; at most the advance's open balance") val amount: Long,
)

internal data class ReceivedInRequest(
    @field:Schema(allowableValues = ["CASH", "CARD", "BANK_ACCOUNT", "MIXED"])
    val kind: String,
    val bankAccountId: UUID?,
    @field:Schema(description = "Slice 15b stage 3 (BR-POS-012): MIXED only, 1 or more; with cardAmount the sale's total exactly")
    val cashAmount: Long?,
    @field:Schema(description = "Slice 15b stage 3 (BR-POS-012): MIXED only, 1 or more")
    val cardAmount: Long?,
    @field:Schema(
        description =
            "Slice 15b (BR-POS-011): required for CARD, BANK_ACCOUNT and MIXED, refused for CASH; 1 to 30 of letters, digits, dashes, " +
                "slashes and spaces",
    )
    val reference: String?,
)

internal data class SaleLineRequest(
    @field:Schema(description = "A product line's product; an asset line names `fixedAssetId` instead (slice 19c)")
    val productId: UUID?,
    @field:Schema(description = "Slice 19c (BR-AST-017): the asset an asset line sells, with its `unitPrice` (required) and no quantity")
    val fixedAssetId: UUID?,
    val description: String?,
    @field:Schema(description = "Thousandths; absent on an asset line, which is one unit") val quantity: Long?,
    @field:Schema(description = "Cents, IVA included; default the list price (BR-INV-024); another needs `priceCosignatureId`")
    val unitPrice: Long?,
    @field:Schema(description = "Slice 12d: the co-signature (UC-AUTH-015, `PRICE_OVERRIDE`) of a price off the list (BR-SAL-023)")
    val priceCosignatureId: UUID?,
    @field:Schema(description = "Slice 14f (BR-SAL-033): an advance's line only, cents IVA included, with its required `description`")
    val amount: Long?,
    @field:Schema(description = "Slice 21b (BR-BIL-012): a line of the sale's contract; sells its item at its rate (no co-signature)")
    val contractLineId: UUID?,
)

internal data class VoidSaleRequest(
    val reason: String,
    @field:Schema(
        implementation = SaleNoteGoodsOutcome::class,
        description = "Required when the void puts units back in stock (`voidReturnsGoods`), refused otherwise (BR-SAL-039)",
    )
    val goodsOutcome: String? = null,
    @field:Schema(
        description =
            "The warehouse's receipt for those units, trimmed: required with `RECIBIDA` except on a cash sale counted in a cash " +
                "session, optional with `NO_SALIO`, refused when none come back",
        minLength = 3,
        maxLength = 80,
    )
    val goodsReference: String? = null,
)
