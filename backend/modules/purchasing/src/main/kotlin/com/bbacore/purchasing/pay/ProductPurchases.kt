package com.bbacore.purchasing.pay

import com.bbacore.inventory.api.Products
import com.bbacore.kernel.SortKey
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.pur.PurPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@Schema(description = "An invoice as a product's purchase history names it")
internal data class PurchaseInvoiceRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "The supplier as the invoice copied it (BR-PAY-010)")
internal data class PurchaseSupplier(
    val nit: String,
    val name: String,
)

@Schema(description = "A branch, by code and name")
internal data class PurchaseBranch(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "One inventory line of a live supplier invoice naming the product (UC-INV-015)")
internal data class ProductPurchase(
    val invoice: PurchaseInvoiceRef,
    val invoiceDate: LocalDate,
    val supplier: PurchaseSupplier,
    val branch: PurchaseBranch,
    val lineNo: Int,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents: the value its stock entered at, without IVA when the IVA is credited (BR-INV-011)")
    val base: Long,
    @field:Schema(description = "Cents per unit, `base` × 1000 / `quantity` rounded half away from zero") val unitCost: Long,
)

/**
 * UC-INV-015: a product's purchase history. The lines are `purchasing`'s, so it serves the endpoint (as `reporting` serves the
 * inventory book of UC-INV-007); the product is found through `inventory.api.Products`. Read through
 * `supplier_invoice_line_product_idx` and the invoice's primary key for a typical product; the planner may walk the invoice date
 * index for a product with thousands of lines (measured 0.4 to 33 ms, UseCase-INV.md, UC-INV-015).
 */
@Service
internal class ProductPurchaseService(
    private val jdbc: JdbcClient,
    private val products: Products,
    private val dimensions: Dimensions,
) {
    @Transactional(readOnly = true)
    fun list(
        productId: UUID,
        request: ListRequest,
        session: CurrentSession,
    ): ListResponse<ProductPurchase> {
        if (PRODUCT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PRODUCT_READ)) // E1
        }
        products.find(listOf(productId))[productId] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        val descending = request.sort.single().descending
        val direction = if (descending) "DESC" else "ASC"
        val from =
            "FROM supplier_invoice_line l JOIN supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id " +
                "WHERE l.tenant_id = :tenant AND l.product_id = :product AND l.kind = 'INVENTARIO' AND i.status = 'CONTABILIZADA'"
        val params = mapOf("tenant" to TenantContext.require(), "product" to productId)
        val rows =
            jdbc
                .sql(
                    "SELECT i.id, i.number, i.invoice_date, i.supplier_nit, i.supplier_name, i.branch_id, l.line_no, l.quantity, " +
                        "l.base $from ORDER BY i.invoice_date $direction, i.number $direction, l.line_no, i.id " +
                        "LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    Row(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("invoice_date", LocalDate::class.java),
                        rs.getString("supplier_nit"),
                        rs.getString("supplier_name"),
                        rs.getObject("branch_id", UUID::class.java),
                        rs.getInt("line_no"),
                        rs.getLong("quantity"),
                        rs.getLong("base"),
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) $from")
                .params(params)
                .query(Long::class.java)
                .single()
        val page = rows.take(request.size)
        val branches = dimensions.find(DimensionKind.BRANCH, page.map { it.branchId }.distinct())
        return ListResponse(
            page.map {
                val branch = checkNotNull(branches[it.branchId]) { "an invoice's branch is a branch of its company" }
                ProductPurchase(
                    invoice = PurchaseInvoiceRef(it.invoiceId, it.number),
                    invoiceDate = it.date,
                    supplier = PurchaseSupplier(it.nit, it.name),
                    branch = PurchaseBranch(branch.id, branch.code, branch.name),
                    lineNo = it.lineNo,
                    quantity = it.quantity,
                    base = it.base,
                    unitCost = unitCost(it.base, it.quantity),
                )
            },
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private class Row(
        val invoiceId: UUID,
        val number: String,
        val date: LocalDate,
        val nit: String,
        val name: String,
        val branchId: UUID,
        val lineNo: Int,
        val quantity: Long,
        val base: Long,
    )

    companion object {
        const val PRODUCT_READ = "product.read"

        /** Cents per unit from cents and thousandths, half away from zero (both are positive on an inventory line). */
        fun unitCost(
            base: Long,
            quantity: Long,
        ): Long = (base * 2000 + quantity) / (quantity * 2)
    }
}

/** UC-INV-015, served by `purchasing` (its tag is the use case's prefix, as `reporting`'s inventory book). */
@RestController
@Tag(name = "INV")
internal class ProductPurchaseController(
    private val purchases: ProductPurchaseService,
) {
    // UC-INV-015: offset paging, default `-invoiceDate` (then the number descending, the line number and the id); no filter.
    private val listSpec = ListSpec(sortable = setOf("invoiceDate"), defaultSort = listOf(SortKey("invoiceDate", descending = true)))

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping("/api/v1/products/{id}/purchases")
    @Operation(
        operationId = "listProductPurchases",
        summary = "UC-INV-015: See a product's purchase history",
        description = "Needs `product.read` as well (403 with `params.permission` `product.read` otherwise).",
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`invoiceDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<ProductPurchase> {
        val productId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        return purchases.list(productId, listSpec.parse(request.parameterMap), session)
    }
}
