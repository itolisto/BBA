package com.bbacore.inventory.inv

import com.bbacore.approval.api.Barred
import com.bbacore.inventory.api.ProductHistorySource
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-INV-003: a service never moves stock. */
internal enum class ProductKind { PRODUCTO, SERVICIO }

/** Where an item is bought (slice 12a-2); read by nothing until imports. */
internal enum class ProductOrigin { LOCAL, IMPORTADO }

/** BR-INV-005. */
internal enum class TransferStatus { PENDIENTE, COMPLETADO, RECHAZADO }

/**
 * The kinds of stock movement: APERTURA, by the demo seeds (no document) and since slice 12f an opening load's line, whose void is
 * ANULACION_APERTURA (BR-INV-021, BR-INV-022); COMPRA and ANULACION_COMPRA are a supplier invoice's and its void's (BR-INV-011,
 * BR-INV-012), VENTA and ANULACION_VENTA a sale's and its void's or rejection's (BR-INV-013), written through
 * `inventory.api.StockEntries`.
 */
internal enum class MovementKind {
    APERTURA,
    TRASPASO_SALIDA,
    TRASPASO_ENTRADA,
    COMPRA,
    ANULACION_COMPRA,
    VENTA,
    ANULACION_VENTA,
    ANULACION_APERTURA,

    /** An approved stock adjustment's entry line and exit line (BR-INV-031, slice 17-adj); never undone (BR-INV-030). */
    AJUSTE_ENTRADA,
    AJUSTE_SALIDA,

    /** A supplier's credit note's return of purchased stock and its void (BR-PAY-049, slice 14d-1), written by `StockEntries`. */
    DEVOLUCION_COMPRA,
    ANULACION_DEVOLUCION_COMPRA,

    /** A sale's credit note's return of sold goods and its undo (BR-SAL-039, slice 15d stage 3), written by `StockEntries`. */
    DEVOLUCION_VENTA,
    ANULACION_DEVOLUCION_VENTA,

    /** An import file's close brings its merchandise into stock at its landed cost (BR-PUR-019, slice 16d). */
    IMPORTACION,

    /** A cost that arrives after an import's close and its void (BR-PUR-024, slice 16e-a): a value only, no quantity. */
    COSTO_POSTERIOR,
    ANULACION_COSTO_POSTERIOR,
}

@Schema(description = "A branch as inventory shows it")
internal data class BranchRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(description = "A volume tier: the unit price from a quantity on (BR-INV-006)")
internal data class PriceTier(
    @field:Schema(description = "Thousandths") val fromQuantity: Long,
    @field:Schema(description = "Cents") val unitPrice: Long,
)

@Schema(description = "A product's stock at one branch")
internal data class BranchStock(
    val branch: BranchRef,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "At or below the minimum at this branch (BR-INV-004)") val low: Boolean,
    @field:Schema(description = "Cents per unit, rounded; null without `stock_cost.read`") val averageCost: Long?,
    @field:Schema(description = "Cents; null without `stock_cost.read`") val value: Long?,
)

@Schema(description = "The catalogue node a product sits on (BR-INV-014)")
internal data class ItemClassRef(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "The codes from the class down, such as `AB/BEB`") val path: String,
)

@Schema(description = "A product's photo (BR-INV-019, slice 12a-3): presigned links that stop working at `expiresAt` (ADR-0019)")
internal data class ProductPhoto(
    @field:Schema(description = "The photo as picked; null in the list (UC-INV-001), which carries the thumbnail only") val url: String?,
    @field:Schema(description = "The thumbnail, a JPEG of at most 240 px") val thumbnailUrl: String,
    @field:Schema(description = "When the links stop working; read the product again for fresh ones") val expiresAt: Instant,
)

@Schema(description = "A product's main supplier (slice 12a-2), as `partners` names it")
internal data class SupplierBrief(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "BR-SUP-003; a product keeps a supplier stopped after it was named") val status: String,
)

@Schema(description = "A product (UC-INV-001, UC-INV-002)")
internal data class ProductResponse(
    val id: UUID,
    val code: String,
    val name: String,
    val barcode: String?,
    val category: String?,
    val kind: ProductKind,
    val unit: String,
    @field:Schema(description = "Thousandths; 0 is no minimum") val minimum: Long,
    val active: Boolean,
    @field:Schema(description = "Cents: the tier from zero") val basePrice: Long,
    @field:Schema(description = "Thousandths, every branch; null for a service") val quantity: Long?,
    @field:Schema(description = "How many branches it is low at (BR-INV-004)") val lowBranches: Int,
    @field:Schema(description = "Cents per unit over every branch; null for a service or without `stock_cost.read`")
    val averageCost: Long?,
    @field:Schema(description = "Cents; null for a service or without `stock_cost.read`") val value: Long?,
    @field:Schema(description = "Only in the product's own answer (UC-INV-002)") val priceTiers: List<PriceTier>?,
    @field:Schema(description = "Only in the product's own answer (UC-INV-002), in branch code order") val stock: List<BranchStock>?,
    @field:Schema(description = "The node it sits on, or null (BR-INV-014)") val itemClass: ItemClassRef?,
    @field:Schema(description = "Only in the product's own answer (UC-INV-002): the product's own account") val inventoryAccount: NamedRef?,
    @field:Schema(description = "Only in the product's own answer (UC-INV-002)") val salesAccount: NamedRef?,
    @field:Schema(description = "Only in the product's own answer (UC-INV-002)") val costAccount: NamedRef?,
    @field:Schema(description = "Only in the product's own answer (UC-INV-002)") val businessLine: NamedRef?,
    @field:Schema(
        description = "Only in the product's own answer (UC-INV-002): what applies, `source` `PRODUCT`, `NODE` or `ROLE` (BR-INV-015)",
    )
    val effective: EffectiveAccounts?,
    @field:Schema(
        description =
            "Only in the product's own answer (UC-INV-002) and only for `product.update`: the sources of its history in this order " +
                "(`STOCK_MOVEMENT`, `STOCK_TRANSFER`, `STOCK_ADJUSTMENT`, `PURCHASE_ORDER`, `SUPPLIER_INVOICE`, `SALE`); empty while " +
                "its kind may change (BR-INV-010, UC-INV-005 A3); null otherwise",
    )
    val history: List<ProductHistorySource>?,
    @field:Schema(
        description =
            "Only in the product's own answer (UC-INV-002): true once its inventory account is fixed by its stock movements and " +
                "no longer changes (BR-INV-015, slice 12b); null in the list",
    )
    val inventoryAccountFixed: Boolean?,
    @field:Schema(description = "Available for purchase: a purchase line may name it (BR-INV-017); false for a service")
    val purchasable: Boolean,
    @field:Schema(description = "Available for sale: a sale line may name it (BR-INV-017)") val sellable: Boolean,
    @field:Schema(description = "For internal consumption; read by no process yet; false for a service") val consumable: Boolean,
    @field:Schema(description = "`LOCAL` or `IMPORTADO`; null on a product from before slice 12a-2 until a change sets it")
    val origin: ProductOrigin?,
    @field:Schema(description = "Null when it names none, and for a caller without `supplier.read`") val mainSupplier: SupplierBrief?,
    @field:Schema(description = "Days of sales the stock should cover, or null") val coverageDays: Int?,
    @field:Schema(description = "How it is bought (BR-INV-016); `UNIDAD` for a service") val purchasePresentation: PurchasePresentation,
    @field:Schema(description = "Base units in one presentation, 1 to 100 000; 1 for `UNIDAD` (BR-INV-016)")
    val unitsPerPresentation: Int,
    @field:Schema(description = "Null when it has none (BR-INV-019)") val photo: ProductPhoto?,
    @field:Schema(description = "Why the item import asks to look at it (BR-INV-033, slice 12g); null when none")
    val reviewNote: String? = null,
    @field:Schema(
        description =
            "Only in the product's own answer (UC-INV-002, revision 12d): its prices per branch, in branch code order, each replacing " +
                "the tiers at its branch (BR-INV-024); null in the list",
    )
    val branchPrices: List<BranchPrice>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-INV-004 and UC-INV-005")
internal data class ProductRequest(
    @field:Schema(
        description =
            "Create only; never changes. Left out for a product on a family or a subfamily, generated as `CLASS-FAMILY-NNNNN` " +
                "(BR-INV-018)",
        maxLength = 30,
        pattern = "^[A-Z0-9][A-Z0-9._-]*$",
    )
    val code: String?,
    @field:Schema(maxLength = 200) val name: String?,
    @field:Schema(maxLength = 50, nullable = true) val barcode: String?,
    @field:Schema(maxLength = 60, nullable = true) val category: String?,
    @field:Schema(description = "On a change, only while the product has no history (BR-INV-010)") val kind: ProductKind?,
    @field:Schema(maxLength = 20) val unit: String?,
    @field:Schema(description = "Thousandths") val minimum: Long?,
    @field:Schema(
        description =
            "Create only (UC-INV-004 as revised by slice 12d): needs `sale_price.update`; left out, the product starts with the tier " +
                "from 0 at 0. A change of tiers is UC-INV-025",
    )
    val priceTiers: List<PriceTier>?,
    @field:Schema(description = "Change only") val active: Boolean?,
    @field:Schema(description = "A node of the catalogue; null for none", format = "uuid", nullable = true) val classId: UUID?,
    @field:Schema(description = "Needs `item_account.update`", format = "uuid", nullable = true) val inventoryAccountId: UUID?,
    @field:Schema(description = "Needs `item_account.update`", format = "uuid", nullable = true) val salesAccountId: UUID?,
    @field:Schema(description = "Needs `item_account.update`", format = "uuid", nullable = true) val costAccountId: UUID?,
    @field:Schema(description = "Needs `item_account.update`", format = "uuid", nullable = true) val businessLineId: UUID?,
    @field:Schema(description = "Default true for a good, false (and only false) for a service (BR-INV-017)") val purchasable: Boolean?,
    @field:Schema(description = "Default true (BR-INV-017)") val sellable: Boolean?,
    @field:Schema(description = "Default false; false for a service (BR-INV-017)") val consumable: Boolean?,
    @field:Schema(description = "Required on a create; never cleared once set") val origin: ProductOrigin?,
    @field:Schema(description = "An `ACTIVO` supplier; needs `supplier.read`", format = "uuid", nullable = true) val mainSupplierId: UUID?,
    @field:Schema(description = "0 to 999", nullable = true, minimum = "0", maximum = "999") val coverageDays: Int?,
    @field:Schema(description = "Default `UNIDAD` on a create; only `UNIDAD` for a service (BR-INV-016)")
    val purchasePresentation: PurchasePresentation?,
    @field:Schema(
        description = "1 to 100 000; 1 (or left out) for `UNIDAD`; required with another presentation on a create (BR-INV-016)",
        minimum = "1",
        maximum = "100000",
    )
    val unitsPerPresentation: Int?,
    @field:Schema(
        description = "Change only (UC-INV-005 A6, slice 12g): the import's review note rewritten, or cleared with `null` (BR-INV-033)",
        maxLength = 500,
    )
    val reviewNote: String? = null,
)

/** BR-INV-016: how an item is bought (V136 L13403). */
internal enum class PurchasePresentation { UNIDAD, DOCENA, CAJA, PAQUETE }

@Schema(description = "One movement of the kardex (UC-INV-003)")
internal data class MovementResponse(
    val sequence: Long,
    val date: LocalDate,
    val kind: MovementKind,
    val documentType: String?,
    val documentId: UUID?,
    val documentNumber: String?,
    @field:Schema(description = "Thousandths") val quantityIn: Long,
    @field:Schema(description = "Thousandths") val quantityOut: Long,
    @field:Schema(description = "Thousandths") val balanceQuantity: Long,
    @field:Schema(description = "Cents per unit; null without `stock_cost.read`") val unitCost: Long?,
    @field:Schema(description = "Cents; null without `stock_cost.read`") val valueIn: Long?,
    @field:Schema(description = "Cents; null without `stock_cost.read`") val valueOut: Long?,
    @field:Schema(description = "Cents; null without `stock_cost.read`") val balanceValue: Long?,
)

@Schema(description = "A product in the stock page")
internal data class StockProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val minimum: Long,
    val active: Boolean,
)

@Schema(description = "One branch's cell of a stock row")
internal data class StockCell(
    val branchId: UUID,
    @field:Schema(description = "Thousandths") val quantity: Long,
    val low: Boolean,
)

@Schema(description = "One product of the stock page")
internal data class StockRow(
    val product: StockProduct,
    @field:Schema(description = "One per column of `branches`, in that order") val cells: List<StockCell>,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents; null without `stock_cost.read`") val value: Long?,
)

@Schema(description = "UC-INV-006: stock by branch")
internal data class StockResponse(
    @field:Schema(description = "The columns: every active branch and any inactive one that holds stock, in code order")
    val branches: List<BranchRef>,
    val items: List<StockRow>,
    val page: com.bbacore.platform.api.list.PageInfo,
    @field:Schema(description = "Cents, the whole inventory of the filter; null without `stock_cost.read`") val totalValue: Long?,
)

@Schema(description = "A person, by id and name")
internal data class PersonRef(
    val id: UUID,
    val name: String?,
)

@Schema(description = "A product as a transfer names it")
internal data class TransferProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
)

@Schema(description = "The first line of a transfer, as the list shows it (UC-INV-008, revision UX-31)")
internal data class TransferFirstLine(
    val product: TransferProduct,
    @field:Schema(description = "Thousandths") val quantity: Long,
)

@Schema(description = "A transfer's approval round; `steps` only where the transfer's page asks for it (UC-INV-044)")
internal data class TransferRound(
    val number: Int,
    val status: String,
    val submittedBy: UUID?,
    val steps: List<TransferStep>?,
)

@Schema(description = "One step of a transfer's round (UC-INV-044)")
internal data class TransferStep(
    val kind: String,
    val actor: PersonRef,
    val at: Instant,
    val reason: String?,
)

@Schema(description = "A stock transfer (UC-INV-008..011)")
internal data class TransferResponse(
    val id: UUID,
    val number: String,
    val requestedOn: LocalDate,
    val origin: BranchRef,
    val destination: BranchRef,
    @field:Schema(description = "How many lines it has, 1 to 100 (BR-INV-043)") val lineCount: Int,
    val firstLine: TransferFirstLine,
    val status: TransferStatus,
    @field:Schema(description = "Cents moved, once completed; null before or without `stock_cost.read`") val value: Long?,
    val completedOn: LocalDate?,
    val requestedBy: PersonRef,
    @field:Schema(description = "Who authorised or rejected it") val decidedBy: PersonRef?,
    val decidedAt: Instant?,
    val rejectionReason: String?,
    val round: TransferRound,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this row; null when it does not")
    val barred: Barred?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Schema(description = "One line of a transfer (UC-INV-044)")
internal data class TransferLineResponse(
    val lineNo: Int,
    val product: TransferProduct,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents moved, once completed; null before or without `stock_cost.read`") val value: Long?,
)

@Schema(description = "A stock transfer with its lines and its round (UC-INV-044)")
internal data class TransferDetailResponse(
    val id: UUID,
    val number: String,
    val requestedOn: LocalDate,
    val origin: BranchRef,
    val destination: BranchRef,
    val lineCount: Int,
    val lines: List<TransferLineResponse>,
    val status: TransferStatus,
    @field:Schema(description = "Cents moved, once completed; null before or without `stock_cost.read`") val value: Long?,
    val completedOn: LocalDate?,
    val requestedBy: PersonRef,
    @field:Schema(description = "Who authorised or rejected it") val decidedBy: PersonRef?,
    val decidedAt: Instant?,
    val rejectionReason: String?,
    val round: TransferRound,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Schema(description = "One line of the body of UC-INV-009")
internal data class TransferLineRequest(
    val productId: UUID,
    @field:Schema(description = "Thousandths, at least 1") val quantity: Long,
)

@Schema(description = "The body of UC-INV-009")
internal data class TransferRequest(
    val originBranchId: UUID,
    val destinationBranchId: UUID,
    @field:Schema(description = "1 to 100 lines, a product once") val lines: List<TransferLineRequest>,
)

@Schema(description = "The body of UC-INV-011")
internal data class TransferRejectRequest(
    @field:Schema(maxLength = 500) val reason: String,
)
