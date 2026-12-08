package com.bbacore.sales.quote

import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SaleStatus
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-SAL-030: a quote's state as read. `ABIERTA` and `ANULADA` are stored; `CONVERTIDA` while a live sale names it, `VENCIDA` while
 * open, unconverted and past its validity (derived on each read, never stored).
 */
internal enum class QuoteStatus { ABIERTA, VENCIDA, CONVERTIDA, ANULADA }

/** A prospect: a party that is not an `ACTIVO` customer (BR-SAL-030). */
internal data class Prospect(
    val name: String,
    val nit: String?,
    val contact: String?,
)

/** One line of UC-SAL-022/023's body, numbered by its place. [unitPrice] null takes the list price at the quote's branch (BR-INV-024, else the tier, BR-INV-006). */
internal data class QuoteLineCommand(
    val productId: UUID,
    val description: String?,
    val quantity: Long,
    val unitPrice: Long?,
)

/** UC-SAL-022's body parsed, and UC-SAL-023's merged over the stored quote. Exactly one of [customerId] and [prospect]. */
internal data class QuoteCommand(
    val quoteDate: LocalDate,
    val validityDays: Int,
    val customerId: UUID?,
    val prospect: Prospect?,
    val branchId: UUID,
    val discount: Long,
    val notes: String?,
    val lines: List<QuoteLineCommand>,
)

/** UC-SAL-020's filters. */
internal class QuoteFilter(
    val statuses: List<QuoteStatus>,
    val customerId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

internal data class QuoteCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    @field:Schema(description = "BR-CLI-001's code, as it is now") val status: String,
    val finalConsumer: Boolean,
)

@Schema(description = "A prospect (BR-SAL-030): a name with an optional NIT and one contact text")
internal data class QuoteProspectView(
    val name: String,
    val nit: String?,
    val contact: String?,
)

internal data class QuoteDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

internal data class QuotePerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

@Schema(description = "A sale that names the quote (BR-SAL-031)")
internal data class QuoteSaleRef(
    val id: UUID,
    @field:Schema(description = "VTA-YYYY-NNNNNN") val number: String,
    val status: SaleStatus,
    val felStatus: FelStatus,
    val saleDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
)

internal data class QuoteProductRef(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    @field:Schema(allowableValues = ["PRODUCTO", "SERVICIO"], description = "The product's kind when the line was written")
    val kind: String,
    @field:Schema(description = "Whether the product is active now") val active: Boolean,
    @field:Schema(description = "Whether the product is for sale now (BR-INV-017)") val forSale: Boolean,
)

@Schema(description = "One line of a quote (UC-SAL-021)")
internal data class QuoteLineView(
    val lineNo: Int,
    val product: QuoteProductRef,
    val description: String?,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(
        description = "Cents: the list price for the quantity at the quote's branch when written (BR-INV-024, else the tier, BR-INV-006)",
    ) val listPrice: Long,
    @field:Schema(description = "Cents, IVA included: the quoted price") val unitPrice: Long,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(description = "Cents: the line's share of the header discount (BR-SAL-006)") val discount: Long,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
)

/** UC-SAL-020..024: the quote's shape. `lines` and `sales` only on a single quote (UC-SAL-021 and the writes). */
internal data class QuoteResponse(
    val id: UUID,
    @field:Schema(description = "COT-YYYY-NNNNNN") val number: String,
    val status: QuoteStatus,
    val quoteDate: LocalDate,
    val validityDays: Int,
    @field:Schema(description = "The quote date plus its validity: valid through this date") val validUntil: LocalDate,
    @field:Schema(description = "Null for a prospect") val customer: QuoteCustomerRef?,
    @field:Schema(description = "Null for a customer") val prospect: QuoteProspectView?,
    val branch: QuoteDimensionRef,
    val notes: String?,
    val currency: String,
    @field:Schema(description = "Basis points (1200 is 12 %), the rate of the quote date") val vatRate: Int,
    val vatExempt: Boolean,
    @field:Schema(description = "Cents") val subtotal: Long,
    @field:Schema(description = "Cents") val discount: Long,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    val lineCount: Int,
    @field:Schema(description = "The live sale that converted it (status CONVERTIDA), else null")
    val sale: QuoteSaleRef?,
    val quotedBy: QuotePerson,
    val cancelReason: String?,
    val cancelledAt: Instant?,
    val cancelledBy: QuotePerson?,
    @field:Schema(description = "UC-SAL-021 and the writes only: the lines in order")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val lines: List<QuoteLineView>? = null,
    @field:Schema(description = "UC-SAL-021 and the writes only: every sale that names the quote, newest first")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val sales: List<QuoteSaleRef>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of UC-SAL-022, for the OpenAPI document (the endpoint reads it field by field); UC-SAL-023 sends any part of it. */
internal data class QuoteRequest(
    val quoteDate: LocalDate,
    @field:Schema(description = "1 to 365; default 15") val validityDays: Int?,
    @field:Schema(description = "An ACTIVO customer; exactly one of customerId and prospect") val customerId: UUID?,
    val prospect: ProspectRequest?,
    val branchId: UUID,
    @field:Schema(description = "Cents, IVA included; default 0") val discount: Long?,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    val notes: String?,
    val lines: List<QuoteLineRequest>,
)

/** UC-SAL-023's body, a merge patch: any part of UC-SAL-022's; `customerId` or `prospect` replaces the party, `lines` all lines. */
internal data class QuotePatchRequest(
    val quoteDate: LocalDate?,
    val validityDays: Int?,
    val customerId: UUID?,
    val prospect: ProspectRequest?,
    val branchId: UUID?,
    val discount: Long?,
    val currency: String?,
    @field:Schema(description = "`null` clears it") val notes: String?,
    val lines: List<QuoteLineRequest>?,
)

internal data class ProspectRequest(
    val name: String,
    @field:Schema(description = "A NIT, normalised (digits and K)") val nit: String?,
    @field:Schema(description = "A phone, an email or a person, as one text") val contact: String?,
)

internal data class QuoteLineRequest(
    val productId: UUID,
    val description: String?,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents, IVA included; default the list price at the quote's branch (BR-INV-024)") val unitPrice: Long?,
)

internal data class CancelQuoteRequest(
    val reason: String,
)
