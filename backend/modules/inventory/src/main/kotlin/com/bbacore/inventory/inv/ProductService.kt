package com.bbacore.inventory.inv

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ProductHistory
import com.bbacore.inventory.api.ProductHistorySource
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.SupplierRef
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.list.Cursor
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-INV-001 and UC-INV-006 filters. */
internal class ProductFilter(
    val text: String?,
    val kinds: Set<ProductKind> = emptySet(),
    val active: Boolean? = null,
    val low: Boolean = false,
    val branchId: UUID? = null,
    /** The products on this node or on a node under it (UC-INV-001, revision 12a). */
    val classId: UUID? = null,
    /** BR-INV-017 and the origin (UC-INV-001, revision 12a-2). */
    val purchasable: Boolean? = null,
    val sellable: Boolean? = null,
    val consumable: Boolean? = null,
    val origins: Set<ProductOrigin> = emptySet(),
    /** UC-INV-006: only the products holding stock (a quantity above 0) at the branch asked for, else at any branch. */
    val withStock: Boolean = false,
)

/** The fields of a create (every one, defaults filled in) or of a change (only those sent). */
internal class ProductValues(
    val code: String? = null,
    val name: String? = null,
    val barcode: Patch<String>? = null,
    val category: Patch<String>? = null,
    val kind: ProductKind? = null,
    val unit: String? = null,
    val minimum: Long? = null,
    val priceTiers: List<PriceTier>? = null,
    /** UC-INV-004 as revised by slice 12d: the body named its tiers, which needs `sale_price.update`. */
    val pricesSent: Boolean = false,
    val active: Boolean? = null,
    val classId: Patch<UUID>? = null,
    val inventoryAccountId: Patch<UUID>? = null,
    val salesAccountId: Patch<UUID>? = null,
    val costAccountId: Patch<UUID>? = null,
    val businessLineId: Patch<UUID>? = null,
    /** Slice 12a-2: required on a create (the controller's), never cleared on a change. */
    val origin: ProductOrigin? = null,
    val mainSupplierId: Patch<UUID>? = null,
    val coverageDays: Patch<Int>? = null,
    /** BR-INV-016 (slice 12c): null leaves it (a create takes `UNIDAD`); the units null take 1 for `UNIDAD`. */
    val purchasePresentation: PurchasePresentation? = null,
    val unitsPerPresentation: Int? = null,
    /** BR-INV-017: null on a create takes the kind's default; on a change, leave it. */
    val purchasable: Boolean? = null,
    val sellable: Boolean? = null,
    val consumable: Boolean? = null,
    /** BR-INV-033 (slice 12g): a change may rewrite or clear the import's review note (UC-INV-005 A6); null leaves it. */
    val reviewNote: Patch<String>? = null,
) {
    /** True when the body names (a create) or sends (a change) an account or the business line: `item_account.update`. */
    val namesAccounts: Boolean get() = listOf(inventoryAccountId, salesAccountId, costAccountId, businessLineId).any { it != null }
}

/** A value a change sent, which may clear the field (null). */
internal class Patch<out T>(
    val value: T?,
)

/**
 * UC-INV-001..006: products, their tiers and their stock. Plain SQL: the balances and the kardex are written by the
 * database's movement trigger (V20261121120100__inv_stock.sql), so this class only reads them; products are a guarded record
 * with a conditional update.
 */
@Service
internal class ProductService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val rules: ItemAccountRules,
    private val resolver: ItemAccountResolver,
    private val audit: AuditWriter,
    private val clock: Clock,
    /** The upper modules' lines that name a product (BR-INV-010): `purchasing` and `sales` in the application. */
    private val histories: List<ProductHistory>,
    /** The main supplier a product names (slice 12a-2, BR-SUP-003). */
    private val suppliers: Suppliers,
    /** The photo's links (BR-INV-019, ADR-0019). */
    private val files: FileStorage,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val name: String,
        val barcode: String?,
        val category: String?,
        val kind: ProductKind,
        val unit: String,
        val minimum: Long,
        val active: Boolean,
        val basePrice: Long,
        val quantity: Long,
        val value: Long,
        val lowBranches: Int,
        val itemClass: ItemClassRef?,
        val own: AccountNames,
        val origin: ProductOrigin?,
        val mainSupplierId: UUID?,
        val coverageDays: Int?,
        val purchasePresentation: PurchasePresentation,
        val unitsPerPresentation: Int,
        val purchasable: Boolean,
        val sellable: Boolean,
        val consumable: Boolean,
        val photoFileId: UUID?,
        val photoThumbnailId: UUID?,
        val reviewNote: String?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-INV-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ProductFilter,
        session: CurrentSession,
    ): ListResponse<ProductResponse> {
        val (where, params) = where(filter)
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "code" -> "p.code"
                        "name" -> "p.name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", p.id"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM product p $STOCK_JOIN $CLASS_JOIN WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM product p WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val page = rows.take(request.size)
        val supplierNames = suppliersOf(page.mapNotNull { it.mainSupplierId }, session)
        // BR-INV-019 (slice 12a-3): the list carries the thumbnail only; one statement for the page's files, signed without a call.
        val thumbnails = files.downloadLinks(page.mapNotNull { it.photoThumbnailId })
        return ListResponse(
            page.map { row ->
                val thumbnail = row.photoThumbnailId?.let(thumbnails::get)
                val photo = thumbnail?.let { ProductPhoto(url = null, thumbnailUrl = it.url, expiresAt = it.expiresAt) }
                response(row, costs, null, null, supplier = row.mainSupplierId?.let(supplierNames::get), photo = photo)
            },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-INV-002. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): ProductResponse {
        val row = find(id, lock = false) ?: throw notFound()
        return full(row, session)
    }

    /** UC-INV-003: newest first, by date and then sequence (one order, BR-INV-009). */
    @Transactional(readOnly = true)
    fun movements(
        productId: UUID,
        branchId: UUID,
        cursor: String?,
        size: Int,
        session: CurrentSession,
    ): ListResponse<MovementResponse> {
        find(productId, lock = false) ?: throw notFound()
        val scope = "movements:$productId:$branchId"
        val after =
            cursor?.let {
                val parts = Cursor.decode(it, scope, 2)
                val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: throw Cursor.invalid()
                val sequence = parts[1].toLongOrNull() ?: throw Cursor.invalid()
                date to sequence
            }
        val rows =
            jdbc
                .sql(
                    "SELECT sequence, movement_date, kind, document_type, document_id, document_number, quantity_in, quantity_out, " +
                        "value_in, value_out, balance_quantity, balance_value FROM stock_movement " +
                        "WHERE tenant_id = :tenant AND product_id = :product AND branch_id = :branch" +
                        (if (after != null) " AND (movement_date, sequence) < (:date, :sequence)" else "") +
                        " ORDER BY movement_date DESC, sequence DESC LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("product", productId)
                .param("branch", branchId)
                .param("date", after?.first)
                .param("sequence", after?.second)
                .param("limit", size + 1)
                .query { rs, _ -> movement(rs) }
                .list()
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val page = rows.take(size)
        val next =
            if (rows.size > size) {
                page.last().let { Cursor.encode(scope, it.date.toString(), it.sequence.toString()) }
            } else {
                null
            }
        val items =
            page.map {
                if (costs) {
                    it
                } else {
                    it.copy(unitCost = null, valueIn = null, valueOut = null, balanceValue = null)
                }
            }
        return ListResponse(items, PageInfo(size = size, hasNext = next != null, nextCursor = next))
    }

    /** UC-INV-004. [values] holds every field. */
    @Transactional
    fun create(
        values: ProductValues,
        session: CurrentSession,
    ): ProductResponse {
        val kind = checkNotNull(values.kind)
        val minimum = checkNotNull(values.minimum)
        val barcode = values.barcode?.value
        val classId = values.classId?.value
        val inventory = values.inventoryAccountId?.value
        val sales = values.salesAccountId?.value
        val cost = values.costAccountId?.value
        val line = values.businessLineId?.value
        val supplier = values.mainSupplierId?.value
        val origin = checkNotNull(values.origin)
        val coverageDays = values.coverageDays?.value
        // BR-INV-017: a good is for purchase and for sale by default, a service for sale only, and never for purchase or consumption.
        val purchasable = values.purchasable ?: (kind == ProductKind.PRODUCTO)
        val sellable = values.sellable ?: true
        val consumable = values.consumable ?: false
        val presentation = values.purchasePresentation ?: PurchasePresentation.UNIDAD
        val units = values.unitsPerPresentation ?: if (presentation == PurchasePresentation.UNIDAD) 1 else null
        requireAccountPermission(values.namesAccounts, session) // UC-INV-004 E7
        // UC-INV-004 E10 (slice 12d, BR-INV-024): naming the first prices needs `sale_price.update`.
        if (values.pricesSent && InvPermissions.SALE_PRICE_UPDATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to InvPermissions.SALE_PRICE_UPDATE))
        }
        requireSupplierPermission(supplier != null, session) // UC-INV-004 E9
        val typed = values.code
        val classProblem = classId?.let { classError(it) }
        val errors =
            listOfNotNull(
                FieldError(CODE, FieldErrorCode.NOT_UNIQUE).takeIf { typed != null && taken("code", typed, except = null) },
                // BR-INV-018: a product left without a code is generated one only on a family or a subfamily.
                FieldError(CODE, FieldErrorCode.REQUIRED).takeIf {
                    typed == null && classProblem == null && (classId == null || familyOf(classId) == null)
                },
                FieldError(BARCODE, FieldErrorCode.NOT_UNIQUE).takeIf { barcode != null && taken("barcode", barcode, except = null) },
                serviceMinimum(kind, minimum),
                classProblem,
                supplier?.let { supplierError(it) },
            ) + serviceAccounts(kind, inventory, cost) + serviceFlags(kind, purchasable, consumable) +
                presentationErrors(kind, presentation, units)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        rules.check(namesOf(inventory, sales, cost, line)) // UC-INV-004 E6
        val code = typed ?: generateCode(checkNotNull(familyOf(checkNotNull(classId)))) // A2, after every check

        val now = clock.instant()
        val id = UuidV7.generate(now)
        try {
            jdbc
                .sql(
                    "INSERT INTO product (id, tenant_id, code, name, barcode, category, kind, unit, minimum, class_id, " +
                        "inventory_account_id, sales_account_id, cost_account_id, business_line_id, origin, main_supplier_id, " +
                        "coverage_days, purchasable, sellable, consumable, purchase_presentation, units_per_presentation, created_at, " +
                        "created_by, updated_at, updated_by) VALUES (:id, :tenant, :code, :name, :barcode, :category, :kind, :unit, " +
                        ":minimum, :class, :inventory, :sales, :cost, :line, :origin, :supplier, :days, :purchasable, :sellable, " +
                        ":consumable, :presentation, :units, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", code)
                .param("name", values.name)
                .param("barcode", barcode)
                .param("category", values.category?.value)
                .param("kind", kind.name)
                .param("unit", values.unit)
                .param("minimum", minimum)
                .param("class", classId)
                .param("inventory", inventory)
                .param("sales", sales)
                .param("cost", cost)
                .param("line", line)
                .param("origin", origin.name)
                .param("supplier", supplier)
                .param("days", coverageDays)
                .param("purchasable", purchasable)
                .param("sellable", sellable)
                .param("consumable", consumable)
                .param("presentation", presentation.name)
                .param("units", checkNotNull(units))
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate) // two requests at once: the unique index decides
        }
        val tiers = checkNotNull(values.priceTiers).sortedBy { it.fromQuantity }
        // BR-INV-025: the first prices are a history row too, with no reason (a new product has no stock to check, BR-INV-026).
        PricingService.insertChange(jdbc, now, id, null, emptyList(), tiers, null, false, null, session.userId)
        PricingService.insertTiers(jdbc, id, tiers)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "code" to code,
                        "name" to values.name,
                        "kind" to kind.name,
                        ORIGIN to origin.name,
                        PURCHASABLE to purchasable,
                        SELLABLE to sellable,
                        CONSUMABLE to consumable,
                        PURCHASE_PRESENTATION to presentation.name,
                        UNITS_PER_PRESENTATION to units,
                    ) +
                        listOfNotNull(
                            supplier?.let { MAIN_SUPPLIER to it },
                            coverageDays?.let { COVERAGE_DAYS to it },
                            classId?.let { CLASS_ID to it },
                            inventory?.let { INVENTORY_ACCOUNT to it },
                            sales?.let { SALES_ACCOUNT to it },
                            cost?.let { COST_ACCOUNT to it },
                            line?.let { BUSINESS_LINE to it },
                        ).toMap(),
            ),
        )
        return full(checkNotNull(find(id, lock = false)), session)
    }

    /** UC-INV-005. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: ProductValues,
        session: CurrentSession,
    ): ProductResponse {
        // Lock order: a supplier the change names is held FOR SHARE before the product, as every writer of a supplier's payables
        // locks the supplier before its products (`SupplierInvoiceService`, then `ItemAccounts.fixInventory`); db-reviewer 2026-12-03.
        val namedSupplier = values.mainSupplierId?.value?.let { suppliers.find(listOf(it), forShare = true)[it] }
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val before = mutableMapOf<String, Any?>()
        val after = mutableMapOf<String, Any?>()
        val sets = mutableListOf<String>()
        val params = mutableMapOf<String, Any?>()

        fun change(
            field: String,
            column: String,
            old: Any?,
            new: Any?,
        ) {
            if (old == new) return
            before[field] = old
            after[field] = new
            sets += "$column = :$column"
            params[column] = new
        }
        values.name?.let { change(NAME, "name", row.name, it) }
        values.barcode?.let { change(BARCODE, "barcode", row.barcode, it.value) }
        values.category?.let { change(CATEGORY, "category", row.category, it.value) }
        values.kind?.let { change(KIND, "kind", row.kind.name, it.name) }
        values.unit?.let { change(UNIT, "unit", row.unit, it) }
        values.minimum?.let { change(MINIMUM, "minimum", row.minimum, it) }
        values.active?.let { change(ACTIVE, "active", row.active, it) }
        values.classId?.let { change(CLASS_ID, "class_id", row.itemClass?.id, it.value) }
        values.inventoryAccountId?.let { change(INVENTORY_ACCOUNT, "inventory_account_id", row.own.inventory, it.value) }
        values.salesAccountId?.let { change(SALES_ACCOUNT, "sales_account_id", row.own.sales, it.value) }
        values.costAccountId?.let { change(COST_ACCOUNT, "cost_account_id", row.own.cost, it.value) }
        values.businessLineId?.let { change(BUSINESS_LINE, "business_line_id", row.own.businessLine, it.value) }
        values.origin?.let { change(ORIGIN, "origin", row.origin?.name, it.name) }
        values.mainSupplierId?.let { change(MAIN_SUPPLIER, "main_supplier_id", row.mainSupplierId, it.value) }
        values.coverageDays?.let { change(COVERAGE_DAYS, "coverage_days", row.coverageDays, it.value) }
        values.reviewNote?.let { change(REVIEW_NOTE, "review_note", row.reviewNote, it.value) } // A6 (slice 12g)
        // A5 (BR-INV-017): the flags follow a change of kind; a service is never for purchase or consumption.
        val nextKind = values.kind ?: row.kind
        val kindChanged = nextKind != row.kind
        val flagErrors = serviceFlags(nextKind, values.purchasable == true, values.consumable == true)
        val purchasable =
            when {
                kindChanged && nextKind == ProductKind.SERVICIO -> false
                kindChanged -> values.purchasable ?: true
                else -> values.purchasable
            }
        val consumable = if (kindChanged && nextKind == ProductKind.SERVICIO) false else values.consumable
        purchasable?.let { change(PURCHASABLE, "purchasable", row.purchasable, it) }
        values.sellable?.let { change(SELLABLE, "sellable", row.sellable, it) }
        consumable?.let { change(CONSUMABLE, "consumable", row.consumable, it) }
        // BR-INV-016 (slice 12c), A5: a SERVICIO is bought in no presentation, so a change of kind to SERVICIO sets UNIDAD/1 back;
        // a presentation changed to UNIDAD takes 1 when the units are left out.
        val presentation =
            if (kindChanged && nextKind == ProductKind.SERVICIO) {
                PurchasePresentation.UNIDAD
            } else {
                values.purchasePresentation ?: row.purchasePresentation
            }
        val units =
            when {
                kindChanged && nextKind == ProductKind.SERVICIO -> 1
                values.unitsPerPresentation != null -> values.unitsPerPresentation
                presentation == PurchasePresentation.UNIDAD -> 1
                presentation != row.purchasePresentation -> null // REQUIRED: a new presentation names its units
                else -> row.unitsPerPresentation
            }
        // A change to SERVICIO that also names another presentation is refused like a service's own (E2).
        val presentationErrors =
            if (kindChanged && nextKind == ProductKind.SERVICIO) {
                presentationErrors(nextKind, values.purchasePresentation ?: PurchasePresentation.UNIDAD, 1)
            } else {
                presentationErrors(nextKind, presentation, units)
            }
        change(PURCHASE_PRESENTATION, "purchase_presentation", row.purchasePresentation.name, presentation.name)
        change(UNITS_PER_PRESENTATION, "units_per_presentation", row.unitsPerPresentation, units)
        if (sets.isEmpty()) return full(row, session) // A1

        val accountColumns = listOf("inventory_account_id", "sales_account_id", "cost_account_id", "business_line_id")
        requireAccountPermission(accountColumns.any { it in params }, session) // UC-INV-005 E10
        val newSupplier = params["main_supplier_id"] as UUID?
        requireSupplierPermission(newSupplier != null, session) // UC-INV-005 E11 (UC-INV-004 E9); repeating the stored one is no change
        // E7 (BR-INV-010): the kind changes only while the product has no history, read under the product's lock (FOR UPDATE, which
        // also waits for any line or movement being inserted with it).
        val kind = (params["kind"] as String?)?.let { ProductKind.valueOf(it) } ?: row.kind
        if (kind != row.kind) {
            val history = historyOf(id)
            if (history.isNotEmpty()) throw ApiException(InvErrorCode.INV_PRODUCT_HAS_HISTORY, mapOf("history" to history.map { it.name }))
        }
        // E9 (BR-INV-015, slice 12b): a fixed inventory account does not change, read under the product's lock, which a movement's
        // insert also takes, so a first movement in flight is seen.
        if ("inventory_account_id" in params && row.own.inventory != null && moved(id)) {
            throw ApiException(InvErrorCode.INV_INVENTORY_ACCOUNT_FIXED, mapOf("accountId" to row.own.inventory))
        }
        val newClass = params["class_id"] as UUID?
        val classErrors = listOfNotNull(newClass?.let { classError(it) }) // E6: only a newly chosen class
        val finalInventory = if ("inventory_account_id" in params) params["inventory_account_id"] as UUID? else row.own.inventory
        val finalCost = if ("cost_account_id" in params) params["cost_account_id"] as UUID? else row.own.cost
        val accountErrors = serviceAccounts(kind, finalInventory, finalCost) // E8, with the kind after the change (A3)
        val barcode = (params["barcode"] as String?)
        val errors =
            listOfNotNull(
                FieldError(BARCODE, FieldErrorCode.NOT_UNIQUE).takeIf {
                    "barcode" in params &&
                        barcode != null &&
                        taken("barcode", barcode, id)
                },
                serviceMinimum(kind, values.minimum ?: row.minimum), // the stored minimum too when the kind becomes SERVICIO
            ) + classErrors + accountErrors + flagErrors + presentationErrors +
                listOfNotNull(newSupplier?.let { supplierError(it, namedSupplier) })
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        rules.check(
            namesOf(
                params["inventory_account_id"] as UUID?,
                params["sales_account_id"] as UUID?,
                params["cost_account_id"] as UUID?,
                params["business_line_id"] as UUID?,
            ),
        ) // E8: only the accounts this change names

        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE product SET ${(sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1"))
                            .joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(
                        params +
                            mapOf(
                                "updatedAt" to clock.instant().toSqlTimestamp(),
                                "updatedBy" to session.userId,
                                "tenant" to TenantContext.require(),
                                "id" to id,
                                "version" to row.version,
                            ),
                    ).update()
            check(updated == 1) { "the product was locked, so the conditional update must find it" }
        } catch (duplicate: DuplicateKeyException) {
            throw duplicateOf(duplicate)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code) + before,
                after = mapOf("code" to row.code) + after,
            ),
        )
        return full(checkNotNull(find(id, lock = false)), session)
    }

    /** UC-INV-006. Products only (a service holds no stock), in code order. */
    @Transactional(readOnly = true)
    fun stock(
        request: ListRequest,
        filter: ProductFilter,
        session: CurrentSession,
    ): StockResponse {
        // The low list leaves out an inactive product, as the "Por atender" count does (BR-INV-004).
        val active = if (filter.low) true else null
        val stockFilter =
            ProductFilter(filter.text, setOf(ProductKind.PRODUCTO), active, filter.low, filter.branchId, withStock = filter.withStock)
        val (where, params) = where(stockFilter)
        val products =
            jdbc
                .sql(
                    "SELECT p.id, p.code, p.name, p.unit, p.minimum, p.active FROM product p WHERE $where " +
                        "ORDER BY p.code, p.id LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    StockProduct(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("unit"),
                        rs.getLong("minimum"),
                        rs.getBoolean("active"),
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM product p WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = products.take(request.size)
        val balances = balancesOf(page.map { it.id }, filter.branchId)
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val totalValue =
            if (costs) {
                jdbc
                    .sql(
                        "SELECT coalesce(sum(b.value), 0)::bigint FROM stock_balance b JOIN product p " +
                            "ON p.tenant_id = b.tenant_id AND p.id = b.product_id WHERE $where" +
                            if (filter.branchId != null) " AND b.branch_id = :branch" else "",
                    ).params(params)
                    .query(Long::class.java)
                    .single()
            } else {
                null
            }
        val holding =
            jdbc
                .sql("SELECT DISTINCT branch_id FROM stock_balance WHERE tenant_id = :tenant AND quantity > 0")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> rs.getObject("branch_id", UUID::class.java) }
                .set()
        val branches =
            dimensions
                .all(DimensionKind.BRANCH)
                .filter { (it.active || it.id in holding) && (filter.branchId == null || it.id == filter.branchId) }
                .map { it.ref() }
        val rows =
            page.map { product ->
                val mine = balances[product.id].orEmpty()
                val byBranch = mine.associateBy { it.branchId }
                StockRow(
                    product = product,
                    // One cell per column; a branch with no stock record shows 0 and is never low (BR-INV-004).
                    cells =
                        branches.map { branch ->
                            val balance = byBranch[branch.id]
                            StockCell(branch.id, balance?.quantity ?: 0, balance != null && low(product.minimum, balance.quantity))
                        },
                    quantity = mine.sumOf { it.quantity },
                    value = if (costs) mine.sumOf { it.value } else null,
                )
            }
        return StockResponse(
            branches,
            rows,
            PageInfo(size = request.size, hasNext = products.size > request.size, total = total),
            totalValue,
        )
    }

    /** The product with its tiers and its stock per branch (UC-INV-002, and every write's answer). */
    private fun full(
        row: Row,
        session: CurrentSession,
    ): ProductResponse {
        val costs = InvPermissions.STOCK_COST_READ in session.permissions
        val balances = balancesOf(listOf(row.id), null)[row.id].orEmpty()
        val branches = dimensions.find(DimensionKind.BRANCH, balances.map { it.branchId })
        val order = dimensions.all(DimensionKind.BRANCH).mapIndexed { index, it -> it.id to index }.toMap()
        val stock =
            balances.sortedBy { order[it.branchId] ?: Int.MAX_VALUE }.map {
                BranchStock(
                    branch = checkNotNull(branches[it.branchId]).ref(),
                    quantity = it.quantity,
                    low = low(row.minimum, it.quantity),
                    averageCost = if (costs) averageCost(it.value, it.quantity) else null,
                    value = if (costs) it.value else null,
                )
            }
        // UC-INV-005 A3: the dialog offers the kind only while there is no history; a hint, read without a lock (E7 decides).
        val history = if (InvPermissions.PRODUCT_UPDATE in session.permissions) historyOf(row.id) else null
        // BR-INV-015 (slice 12b): fixed once it names an account and has a movement (the first movement fixes it).
        val fixed = row.own.inventory != null && moved(row.id)
        val supplier = row.mainSupplierId?.let { suppliersOf(listOf(it), session)[it] }
        return response(row, costs, tiersOf(row.id), stock, accountsOf(row), history, fixed, supplier, photoOf(row))
            .copy(branchPrices = branchPricesOf(row.id))
    }

    /** BR-INV-024 (UC-INV-002, revision 12d): the product's prices per branch, in branch code order. */
    private fun branchPricesOf(id: UUID): List<BranchPrice> {
        class Raw(
            val branchId: UUID,
            val unitPrice: Long,
            val version: Long,
            val updatedAt: Instant,
            val updatedBy: UUID,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT branch_id, unit_price, version, updated_at, updated_by FROM product_branch_price WHERE tenant_id = :tenant " +
                        "AND product_id = :id ORDER BY branch_id",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    Raw(
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getLong("unit_price"),
                        rs.getLong("version"),
                        checkNotNull(rs.instantOrNull("updated_at")),
                        rs.getObject("updated_by", UUID::class.java),
                    )
                }.list()
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId })
        return rows
            .map { BranchPrice(checkNotNull(branches[it.branchId]).ref(), it.unitPrice, it.version, it.updatedAt, it.updatedBy) }
            .sortedBy { it.branch.code }
    }

    /** BR-INV-019: the photo's two links, or null when it has none (UC-INV-002 as revised by slice 12a-3). */
    private fun photoOf(row: Row): ProductPhoto? {
        val photoId = row.photoFileId ?: return null
        val thumbnailId = checkNotNull(row.photoThumbnailId) { "product_photo_pair_ck" }
        val links = files.downloadLinks(listOf(photoId, thumbnailId))
        val photo = links[photoId] ?: return null
        val thumbnail = links[thumbnailId] ?: return null
        return ProductPhoto(photo.url, thumbnail.url, minOf(photo.expiresAt, thumbnail.expiresAt))
    }

    /** BR-INV-015: the product's own accounts, else its node's or a node above it, else the system role's (the shared resolver). */
    private fun accountsOf(row: Row): AccountDetail {
        val chain =
            row.itemClass
                ?.let { node ->
                    jdbc
                        .sql(
                            "SELECT c.inventory_account_id, c.sales_account_id, c.cost_account_id, c.business_line_id, " +
                                "p1.inventory_account_id AS p1_inventory, p1.sales_account_id AS p1_sales, " +
                                "p1.cost_account_id AS p1_cost, p1.business_line_id AS p1_line, " +
                                "p2.inventory_account_id AS p2_inventory, p2.sales_account_id AS p2_sales, " +
                                "p2.cost_account_id AS p2_cost, p2.business_line_id AS p2_line FROM item_class c " +
                                "LEFT JOIN item_class p1 ON p1.tenant_id = c.tenant_id AND p1.id = c.parent_id " +
                                "LEFT JOIN item_class p2 ON p2.tenant_id = c.tenant_id AND p2.id = p1.parent_id " +
                                "WHERE c.tenant_id = :tenant AND c.id = :id",
                        ).param("tenant", TenantContext.require())
                        .param("id", node.id)
                        .query { rs, _ ->
                            fun names(
                                inventory: String,
                                sales: String,
                                cost: String,
                                line: String,
                            ) = AccountNames(
                                rs.getObject(inventory, UUID::class.java),
                                rs.getObject(sales, UUID::class.java),
                                rs.getObject(cost, UUID::class.java),
                                rs.getObject(line, UUID::class.java),
                            )
                            listOf(
                                names("inventory_account_id", "sales_account_id", "cost_account_id", "business_line_id"),
                                names("p1_inventory", "p1_sales", "p1_cost", "p1_line"),
                                names("p2_inventory", "p2_sales", "p2_cost", "p2_line"),
                            )
                        }.single()
                }.orEmpty()
        val named = resolver.named(chain + row.own)
        return AccountDetail(
            inventory = named.account(row.own.inventory),
            sales = named.account(row.own.sales),
            cost = named.account(row.own.cost),
            businessLine = named.line(row.own.businessLine),
            effective =
                named.effective(listOf(Level(SOURCE_PRODUCT, row.own)) + chain.map { Level(SOURCE_NODE, it) }).let {
                    // BR-INV-015: a service holds no stock, so no inventory or cost account applies to it, not even a role's.
                    if (row.kind == ProductKind.SERVICIO) it.copy(inventoryAccount = null, costAccount = null) else it
                },
        )
    }

    /** BR-INV-014: a class a product chooses is an active node of the company, locked FOR SHARE until the end of the transaction. */
    private fun classError(classId: UUID): FieldError? {
        val active =
            jdbc
                .sql("SELECT active FROM item_class WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", classId)
                .query(Boolean::class.java)
                .optional()
                .orElse(null)
        return when (active) {
            null -> FieldError(CLASS_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            false -> FieldError(CLASS_ID, FieldErrorCode.REFERENCE_INACTIVE)
            true -> null
        }
    }

    /** BR-INV-017: a SERVICIO is neither for purchase nor for consumption (`NOT_ALLOWED_VALUE` on the flag sent true). */
    private fun serviceFlags(
        kind: ProductKind,
        purchasable: Boolean,
        consumable: Boolean,
    ): List<FieldError> =
        if (kind != ProductKind.SERVICIO) {
            emptyList()
        } else {
            listOfNotNull(
                FieldError(PURCHASABLE, FieldErrorCode.NOT_ALLOWED_VALUE).takeIf { purchasable },
                FieldError(CONSUMABLE, FieldErrorCode.NOT_ALLOWED_VALUE).takeIf { consumable },
            )
        }

    /**
     * BR-INV-016 (slice 12c): a SERVICIO is bought in no presentation (`NOT_ALLOWED_VALUE` on `purchasePresentation`); `UNIDAD` holds 1
     * (`NOT_ALLOWED_VALUE` on `unitsPerPresentation`); another presentation needs its units (`REQUIRED`, a create without them).
     */
    private fun presentationErrors(
        kind: ProductKind,
        presentation: PurchasePresentation,
        units: Int?,
    ): List<FieldError> =
        listOfNotNull(
            FieldError(
                PURCHASE_PRESENTATION,
                FieldErrorCode.NOT_ALLOWED_VALUE,
                mapOf("allowed" to listOf(PurchasePresentation.UNIDAD.name)),
            ).takeIf { kind == ProductKind.SERVICIO && presentation != PurchasePresentation.UNIDAD },
            when {
                units == null -> FieldError(UNITS_PER_PRESENTATION, FieldErrorCode.REQUIRED)
                presentation == PurchasePresentation.UNIDAD && units != 1 ->
                    FieldError(UNITS_PER_PRESENTATION, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(1)))
                else -> null
            },
        )

    /** BR-INV-015: a SERVICIO names no inventory and no cost account (`NOT_ALLOWED_VALUE` on the field). */
    private fun serviceAccounts(
        kind: ProductKind,
        inventory: UUID?,
        cost: UUID?,
    ): List<FieldError> =
        if (kind != ProductKind.SERVICIO) {
            emptyList()
        } else {
            listOfNotNull(
                inventory?.let { FieldError(INVENTORY_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE) },
                cost?.let { FieldError(COST_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE) },
            )
        }

    private fun requireAccountPermission(
        needed: Boolean,
        session: CurrentSession,
    ) {
        if (needed && InvPermissions.ITEM_ACCOUNT_UPDATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to InvPermissions.ITEM_ACCOUNT_UPDATE))
        }
    }

    /** UC-INV-004 E9: naming a main supplier needs `supplier.read`, so who cannot see suppliers cannot probe their ids. */
    private fun requireSupplierPermission(
        needed: Boolean,
        session: CurrentSession,
    ) {
        if (needed && InvPermissions.SUPPLIER_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to InvPermissions.SUPPLIER_READ))
        }
    }

    /**
     * BR-SUP-003: a main supplier a product newly names is an `ACTIVO` supplier of the company, read FOR SHARE until the end of the
     * transaction (the database's `product_supplier_guard` checks the same).
     */
    private fun supplierError(
        id: UUID,
        locked: SupplierRef? = suppliers.find(listOf(id), forShare = true)[id],
    ): FieldError? {
        val supplier = locked
        return when {
            supplier == null -> FieldError(MAIN_SUPPLIER, FieldErrorCode.REFERENCE_NOT_FOUND)
            supplier.status != SUPPLIER_ACTIVE -> FieldError(MAIN_SUPPLIER, FieldErrorCode.REFERENCE_INACTIVE)
            else -> null
        }
    }

    /** UC-INV-002 A3: the suppliers among [ids] for a holder of `supplier.read`; nothing for anyone else. */
    private fun suppliersOf(
        ids: List<UUID>,
        session: CurrentSession,
    ): Map<UUID, SupplierBrief> =
        if (ids.isEmpty() || InvPermissions.SUPPLIER_READ !in session.permissions) {
            emptyMap()
        } else {
            suppliers.find(ids.distinct()).mapValues { (_, it) -> SupplierBrief(it.id, it.code, it.legalName, it.status) }
        }

    /** A family node's id and the code prefix of its products, `CLASS-FAMILY` (BR-INV-018). */
    private class Family(
        val id: UUID,
        val prefix: String,
    )

    /** The family [classId] is or sits under (a subfamily's parent), or null for a class or a node not found. */
    private fun familyOf(classId: UUID): Family? =
        jdbc
            .sql(
                "SELECT c.level, c.id, c.code, p.id AS p_id, p.code AS p_code, g.code AS g_code FROM item_class c " +
                    "LEFT JOIN item_class p ON p.tenant_id = c.tenant_id AND p.id = c.parent_id " +
                    "LEFT JOIN item_class g ON g.tenant_id = p.tenant_id AND g.id = p.parent_id " +
                    "WHERE c.tenant_id = :tenant AND c.id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", classId)
            .query { rs, _ ->
                when (rs.getInt("level")) {
                    2 -> Family(rs.getObject("id", UUID::class.java), rs.getString("p_code") + "-" + rs.getString("code"))
                    3 -> Family(rs.getObject("p_id", UUID::class.java), rs.getString("g_code") + "-" + rs.getString("p_code"))
                    else -> null
                }
            }.optional()
            .orElse(null)

    /**
     * BR-INV-018: the family's next number, from its counter row (the upsert locks it until the commit, so two creations in one
     * family wait for each other, and a rollback gives the number back), skipping a code another product holds.
     */
    private fun generateCode(family: Family): String {
        while (true) {
            val number =
                jdbc
                    .sql(
                        "INSERT INTO item_code_counter (tenant_id, family_id, last_number) VALUES (:tenant, :family, 1) " +
                            "ON CONFLICT (tenant_id, family_id) DO UPDATE SET last_number = item_code_counter.last_number + 1 " +
                            "RETURNING last_number",
                    ).param("tenant", TenantContext.require())
                    .param("family", family.id)
                    .query(Int::class.java)
                    .single()
            val code = family.prefix + "-" + number.toString().padStart(CODE_DIGITS, '0')
            // A code typed by hand between this check and the insert still loses to the unique index: NOT_UNIQUE on `code`, and the
            // next attempt skips it (db-reviewer 2026-12-03, accepted). Codes typed by hand in the family's pattern are walked one by one.
            if (!taken("code", code, except = null)) return code
        }
    }

    private fun namesOf(
        inventory: UUID?,
        sales: UUID?,
        cost: UUID?,
        businessLine: UUID?,
    ) = ItemAccountNames(
        accounts =
            listOfNotNull(
                inventory?.let { ItemAccountKind.INVENTORY to it },
                sales?.let { ItemAccountKind.SALES to it },
                cost?.let { ItemAccountKind.COST to it },
            ).toMap(),
        businessLineId = businessLine,
    )

    /** The accounts part of the product's own answer (UC-INV-002, revision 12a). */
    private class AccountDetail(
        val inventory: NamedRef?,
        val sales: NamedRef?,
        val cost: NamedRef?,
        val businessLine: NamedRef?,
        val effective: EffectiveAccounts,
    )

    private fun response(
        row: Row,
        costs: Boolean,
        tiers: List<PriceTier>?,
        stock: List<BranchStock>?,
        accounts: AccountDetail? = null,
        history: List<ProductHistorySource>? = null,
        inventoryAccountFixed: Boolean? = null,
        supplier: SupplierBrief? = null,
        photo: ProductPhoto? = null,
    ): ProductResponse {
        val service = row.kind == ProductKind.SERVICIO
        return ProductResponse(
            id = row.id,
            code = row.code,
            name = row.name,
            barcode = row.barcode,
            category = row.category,
            kind = row.kind,
            unit = row.unit,
            minimum = row.minimum,
            active = row.active,
            basePrice = row.basePrice,
            quantity = if (service) null else row.quantity,
            lowBranches = row.lowBranches,
            averageCost = if (costs && !service) averageCost(row.value, row.quantity) else null,
            value = if (costs && !service) row.value else null,
            priceTiers = tiers,
            stock = if (service) emptyList<BranchStock>().takeIf { stock != null } else stock,
            itemClass = row.itemClass,
            inventoryAccount = accounts?.inventory,
            salesAccount = accounts?.sales,
            costAccount = accounts?.cost,
            businessLine = accounts?.businessLine,
            effective = accounts?.effective,
            history = history,
            inventoryAccountFixed = inventoryAccountFixed,
            origin = row.origin,
            mainSupplier = supplier,
            coverageDays = row.coverageDays,
            purchasePresentation = row.purchasePresentation,
            unitsPerPresentation = row.unitsPerPresentation,
            photo = photo,
            purchasable = row.purchasable,
            sellable = row.sellable,
            consumable = row.consumable,
            reviewNote = row.reviewNote,
            version = row.version,
            createdAt = row.createdAt,
            createdBy = row.createdBy,
            updatedAt = row.updatedAt,
            updatedBy = row.updatedBy,
        )
    }

    private class Balance(
        val branchId: UUID,
        val quantity: Long,
        val value: Long,
    )

    private fun balancesOf(
        productIds: List<UUID>,
        branchId: UUID?,
    ): Map<UUID, List<Balance>> {
        if (productIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT product_id, branch_id, quantity, value FROM stock_balance WHERE tenant_id = :tenant AND product_id = ANY(:ids)" +
                    (if (branchId != null) " AND branch_id = :branch" else "") + " ORDER BY product_id, branch_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *productIds.toTypedArray()))
            .param("branch", branchId)
            .query { rs, _ ->
                rs.getObject("product_id", UUID::class.java) to
                    Balance(rs.getObject("branch_id", UUID::class.java), rs.getLong("quantity"), rs.getLong("value"))
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    private fun tiersOf(id: UUID): List<PriceTier> =
        jdbc
            .sql(
                "SELECT from_quantity, unit_price FROM product_price_tier WHERE tenant_id = :tenant AND product_id = :id " +
                    "ORDER BY from_quantity",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> PriceTier(rs.getLong("from_quantity"), rs.getLong("unit_price")) }
            .list()

    /** The WHERE of UC-INV-001 and UC-INV-006 over `product p`, and its parameters. */
    private fun where(filter: ProductFilter): Pair<String, Map<String, Any?>> {
        val conditions = mutableListOf("p.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.kinds.isNotEmpty()) {
            conditions += "p.kind IN (:kinds)"
            params["kinds"] = filter.kinds.map { it.name }
        }
        filter.active?.let {
            conditions += "p.active = :active"
            params["active"] = it
        }
        filter.text?.let {
            conditions +=
                "(" +
                listOf(
                    "p.code",
                    "p.name",
                    "p.barcode",
                    "p.category",
                ).joinToString(" OR ") { c -> "${folded(c)} LIKE :q ESCAPE '\\'" } +
                ")"
            params["q"] = like(fold(it))
        }
        filter.classId?.let {
            // The node and the nodes under it: at most three levels (BR-INV-014). The tenant is bound, not correlated, so the inner
            // lookup runs once (db-reviewer 2026-12-01: 28 ms correlated against 9 ms bound, 22k products).
            conditions +=
                "p.class_id IN (SELECT n.id FROM item_class n WHERE n.tenant_id = :tenant AND (n.id = :class OR n.parent_id = :class " +
                "OR n.parent_id IN (SELECT m.id FROM item_class m WHERE m.tenant_id = :tenant AND m.parent_id = :class)))"
            params["class"] = it
        }
        val flags = listOf("purchasable" to filter.purchasable, "sellable" to filter.sellable, "consumable" to filter.consumable)
        flags.forEach { (column, value) ->
            if (value != null) {
                conditions += "p.$column = :$column"
                params[column] = value
            }
        }
        if (filter.origins.isNotEmpty()) {
            conditions += "p.origin IN (:origins)"
            params["origins"] = filter.origins.map { it.name }
        }
        if (filter.branchId != null) params["branch"] = filter.branchId
        if (filter.low) {
            conditions +=
                "p.minimum > 0 AND EXISTS (SELECT 1 FROM stock_balance lb WHERE lb.tenant_id = p.tenant_id AND lb.product_id = p.id " +
                "AND lb.quantity <= p.minimum" + (if (filter.branchId != null) " AND lb.branch_id = :branch" else "") + ")"
        }
        if (filter.withStock) {
            conditions +=
                "EXISTS (SELECT 1 FROM stock_balance sb WHERE sb.tenant_id = p.tenant_id AND sb.product_id = p.id AND sb.quantity > 0" +
                (if (filter.branchId != null) " AND sb.branch_id = :branch" else "") + ")"
        }
        return conditions.joinToString(" AND ") to params
    }

    private fun taken(
        column: String,
        value: String,
        except: UUID?,
    ): Boolean =
        jdbc
            .sql("SELECT count(*) FROM product WHERE tenant_id = :tenant AND $column = :value AND id IS DISTINCT FROM :except")
            .param("tenant", TenantContext.require())
            .param("value", value)
            .param("except", except)
            .query(Long::class.java)
            .single() > 0

    private fun duplicateOf(duplicate: DuplicateKeyException): ApiException {
        val field = if (duplicate.message.orEmpty().contains("product_barcode_uq")) BARCODE else CODE
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_UNIQUE)))
    }

    /** Whether a stock movement names the product (`stock_movement_book_idx`, one probe). */
    private fun moved(id: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM stock_movement WHERE tenant_id = :tenant AND product_id = :id)")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    /**
     * BR-INV-010: the sources of [id]'s history, in [ProductHistorySource] order: inventory's own (a stock movement, a transfer) and
     * those the upper modules hold ([histories]). One probe of an index per source.
     */
    private fun historyOf(id: UUID): List<ProductHistorySource> {
        val own =
            jdbc
                .sql(
                    "SELECT EXISTS (SELECT 1 FROM stock_movement WHERE tenant_id = :tenant AND product_id = :id) AS moved, " +
                        "EXISTS (SELECT 1 FROM stock_transfer_line WHERE tenant_id = :tenant AND product_id = :id) AS transferred, " +
                        "EXISTS (SELECT 1 FROM stock_adjustment_line WHERE tenant_id = :tenant AND product_id = :id) AS adjusted",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    listOfNotNull(
                        ProductHistorySource.STOCK_MOVEMENT.takeIf { rs.getBoolean("moved") },
                        ProductHistorySource.STOCK_TRANSFER.takeIf { rs.getBoolean("transferred") },
                        ProductHistorySource.STOCK_ADJUSTMENT.takeIf { rs.getBoolean("adjusted") },
                    )
                }.single()
        return (own + histories.flatMap { it.sources(id) }).toSortedSet().toList()
    }

    /** BR-INV-003: a service holds no stock, so its minimum is zero. */
    private fun serviceMinimum(
        kind: ProductKind,
        minimum: Long,
    ): FieldError? =
        FieldError(MINIMUM, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(0))).takeIf {
            kind == ProductKind.SERVICIO && minimum != 0L
        }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM product p $STOCK_JOIN $CLASS_JOIN WHERE p.tenant_id = :tenant AND p.id = :id" +
                    if (lock) " FOR UPDATE OF p" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            barcode = rs.getString("barcode"),
            category = rs.getString("category"),
            kind = ProductKind.valueOf(rs.getString("kind")),
            unit = rs.getString("unit"),
            minimum = rs.getLong("minimum"),
            active = rs.getBoolean("active"),
            basePrice = rs.getLong("base_price"),
            quantity = rs.getLong("stock_quantity"),
            value = rs.getLong("stock_value"),
            lowBranches = rs.getInt("low_branches"),
            itemClass =
                rs.getObject("class_id", UUID::class.java)?.let {
                    ItemClassRef(it, rs.getString("class_code"), rs.getString("class_name"), rs.getString("class_path"))
                },
            own =
                AccountNames(
                    rs.getObject("inventory_account_id", UUID::class.java),
                    rs.getObject("sales_account_id", UUID::class.java),
                    rs.getObject("cost_account_id", UUID::class.java),
                    rs.getObject("business_line_id", UUID::class.java),
                ),
            origin = rs.getString("origin")?.let { ProductOrigin.valueOf(it) },
            mainSupplierId = rs.getObject("main_supplier_id", UUID::class.java),
            coverageDays = (rs.getObject("coverage_days") as Number?)?.toInt(),
            purchasePresentation = PurchasePresentation.valueOf(rs.getString("purchase_presentation")),
            unitsPerPresentation = rs.getInt("units_per_presentation"),
            purchasable = rs.getBoolean("purchasable"),
            sellable = rs.getBoolean("sellable"),
            consumable = rs.getBoolean("consumable"),
            photoFileId = rs.getObject("photo_file_id", UUID::class.java),
            photoThumbnailId = rs.getObject("photo_thumbnail_id", UUID::class.java),
            reviewNote = rs.getString("review_note"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun movement(rs: ResultSet): MovementResponse {
        val quantityIn = rs.getLong("quantity_in")
        val quantityOut = rs.getLong("quantity_out")
        val valueIn = rs.getLong("value_in")
        val valueOut = rs.getLong("value_out")
        return MovementResponse(
            sequence = rs.getLong("sequence"),
            date = rs.getObject("movement_date", LocalDate::class.java),
            kind = MovementKind.valueOf(rs.getString("kind")),
            documentType = rs.getString("document_type"),
            documentId = rs.getObject("document_id", UUID::class.java),
            documentNumber = rs.getString("document_number"),
            quantityIn = quantityIn,
            quantityOut = quantityOut,
            balanceQuantity = rs.getLong("balance_quantity"),
            unitCost = averageCost(valueIn + valueOut, quantityIn + quantityOut),
            valueIn = valueIn,
            valueOut = valueOut,
            balanceValue = rs.getLong("balance_value"),
        )
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "product"
        const val CODE = "code"
        const val NAME = "name"
        const val BARCODE = "barcode"
        const val CATEGORY = "category"
        const val KIND = "kind"
        const val UNIT = "unit"
        const val MINIMUM = "minimum"
        const val ACTIVE = "active"
        const val CLASS_ID = "classId"
        const val INVENTORY_ACCOUNT = "inventoryAccountId"
        const val SALES_ACCOUNT = "salesAccountId"
        const val COST_ACCOUNT = "costAccountId"
        const val BUSINESS_LINE = "businessLineId"
        const val ORIGIN = "origin"
        const val MAIN_SUPPLIER = "mainSupplierId"
        const val COVERAGE_DAYS = "coverageDays"
        const val PURCHASE_PRESENTATION = "purchasePresentation"
        const val UNITS_PER_PRESENTATION = "unitsPerPresentation"
        const val REVIEW_NOTE = "reviewNote"
        const val PURCHASABLE = "purchasable"
        const val SELLABLE = "sellable"
        const val CONSUMABLE = "consumable"
        const val SUPPLIER_ACTIVE = "ACTIVO"
        const val CODE_DIGITS = 5
        const val SOURCE_PRODUCT = "PRODUCT"
        const val SOURCE_NODE = "NODE"

        private const val COLUMNS =
            "p.id, p.code, p.name, p.barcode, p.category, p.kind, p.unit, p.minimum, p.active, p.version, p.created_at, " +
                "p.created_by, p.updated_at, p.updated_by, p.class_id, ic.code AS class_code, ic.name AS class_name, " +
                "ic.path AS class_path, p.inventory_account_id, p.sales_account_id, p.cost_account_id, p.business_line_id, " +
                "p.origin, p.main_supplier_id, p.coverage_days, p.purchase_presentation, p.units_per_presentation, p.purchasable, " +
                "p.sellable, p.consumable, p.photo_file_id, " +
                "p.photo_thumbnail_id, p.review_note, " +
                "(SELECT t.unit_price FROM product_price_tier t WHERE t.tenant_id = p.tenant_id AND t.product_id = p.id " +
                "AND t.from_quantity = 0) AS base_price, s.stock_quantity, s.stock_value, s.low_branches"

        /** The node a product sits on (BR-INV-014). */
        private const val CLASS_JOIN = "LEFT JOIN item_class ic ON ic.tenant_id = p.tenant_id AND ic.id = p.class_id"

        /** A product's stock over every branch, and how many branches it is low at (BR-INV-004). */
        private const val STOCK_JOIN =
            "LEFT JOIN LATERAL (SELECT coalesce(sum(b.quantity), 0)::bigint AS stock_quantity, " +
                "coalesce(sum(b.value), 0)::bigint AS stock_value, " +
                "(count(*) FILTER (WHERE p.minimum > 0 AND b.quantity <= p.minimum))::int AS low_branches " +
                "FROM stock_balance b WHERE b.tenant_id = p.tenant_id AND b.product_id = p.id) s ON true"

        /** BR-INV-004: low where it has a stock record and a minimum, at or below it. */
        fun low(
            minimum: Long,
            quantity: Long,
        ): Boolean = minimum > 0 && quantity <= minimum

        /** Cents per unit from cents and thousandths, half up; null with no quantity. */
        fun averageCost(
            value: Long,
            quantity: Long,
        ): Long? = if (quantity <= 0) null else (value * 2000 + quantity) / (quantity * 2)

        /** Lower case without the accents of Spanish, as [folded] does to a column. */
        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u')

        /** `%text%` with the wildcards of the text escaped. */
        fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

        fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúü', 'aeiouu')"
    }
}

internal fun DimensionRef.ref() = BranchRef(id, code, name, active)
