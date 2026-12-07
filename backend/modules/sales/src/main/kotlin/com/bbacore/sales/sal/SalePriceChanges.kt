package com.bbacore.sales.sal

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.auth.api.CoSignatures
import com.bbacore.inventory.api.Products
import com.bbacore.kernel.SortKey
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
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
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** What a sale's co-signature authorised (BR-SAL-023): a line's price off its list price, or the manual discount. */
internal enum class SalePriceChangeKind { LINE_PRICE, DISCOUNT }

@Schema(description = "One authorised price change at sale (UC-SAL-013)")
internal data class SalePriceChangeView(
    val kind: SalePriceChangeKind,
    val sale: SalePriceChangeSale,
    val branch: SaleDimensionRef,
    val customer: SaleCustomerRef,
    @field:Schema(description = "Who issued the sale and asked for the co-signature") val seller: SalePerson,
    @field:Schema(description = "Who co-signed (BR-SAL-023)") val cosigner: SalePerson,
    val reason: String,
    @field:Schema(description = "When the supervisor co-signed") val authorizedAt: Instant,
    @field:Schema(description = "LINE_PRICE only: the line's number; 0 for the discount") val lineNo: Int,
    @field:Schema(description = "LINE_PRICE only") val product: SaleProductRef?,
    @field:Schema(description = "LINE_PRICE only: thousandths") val quantity: Long?,
    @field:Schema(description = "LINE_PRICE only: cents, the list price at the branch (BR-INV-024)") val listPrice: Long?,
    @field:Schema(description = "LINE_PRICE only: cents, the price sold") val unitPrice: Long?,
    @field:Schema(description = "DISCOUNT only: cents") val subtotal: Long?,
    @field:Schema(description = "DISCOUNT only: cents") val discount: Long?,
)

internal data class SalePriceChangeSale(
    val id: UUID,
    val number: String,
    val status: SaleStatus,
    val saleDate: LocalDate,
)

/**
 * UC-SAL-013: the price changes at sale (BR-SAL-023), read from sales' own lines and headers that name a co-signature, with what
 * auth's [CoSignatures.find] says of each (who signed, why, when). Few rows: the two unique partial indexes on the co-signature
 * columns hold only the co-signed lines and discounts of the company.
 */
@Service
internal class SalePriceChanges(
    private val jdbc: JdbcClient,
    private val coSignatures: CoSignatures,
    private val customers: Customers,
    private val dimensions: Dimensions,
    private val products: Products,
    private val actors: ActorDirectory,
) {
    private class Row(
        val saleId: UUID,
        val number: String,
        val status: SaleStatus,
        val saleDate: LocalDate,
        val branchId: UUID,
        val customerId: UUID,
        val createdBy: UUID,
        val lineNo: Int,
        val productId: UUID?,
        val productKind: String?,
        val quantity: Long?,
        val listPrice: Long?,
        val unitPrice: Long?,
        val subtotal: Long?,
        val discount: Long?,
        val cosignatureId: UUID,
    )

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SalePriceChangeFilter,
    ): ListResponse<SalePriceChangeView> {
        val conditions = mutableListOf("TRUE")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.from?.let {
            conditions += "x.sale_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "x.sale_date <= :to"
            params["to"] = it
        }
        filter.branchId?.let {
            conditions += "x.branch_id = :branch"
            params["branch"] = it
        }
        filter.sellerId?.let {
            conditions += "x.created_by = :seller"
            params["seller"] = it
        }
        filter.kind?.let { conditions += if (it == SalePriceChangeKind.DISCOUNT) "x.line_no = 0" else "x.line_no > 0" }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "saleDate" -> "x.sale_date$direction, x.number$direction"
                    "number" -> "x.number$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", x.line_no ASC, x.sale_id ASC"
        val rows =
            jdbc
                .sql(
                    """
                    SELECT x.* FROM (
                      SELECT s.id AS sale_id, s.number, s.status, s.sale_date, s.branch_id, s.customer_id, s.created_by, l.line_no,
                             l.product_id, l.product_kind, l.quantity, l.list_price, l.unit_price, NULL::bigint AS subtotal,
                             NULL::bigint AS discount, l.price_cosignature_id AS cosignature_id
                        FROM sale_line l JOIN sale s ON s.tenant_id = l.tenant_id AND s.id = l.sale_id
                       WHERE l.tenant_id = :tenant AND l.price_cosignature_id IS NOT NULL
                      UNION ALL
                      SELECT s.id, s.number, s.status, s.sale_date, s.branch_id, s.customer_id, s.created_by, 0, NULL, NULL, NULL, NULL,
                             NULL, s.subtotal, s.discount, s.discount_cosignature_id
                        FROM sale s
                       WHERE s.tenant_id = :tenant AND s.discount_cosignature_id IS NOT NULL
                    ) x
                    WHERE ${conditions.joinToString(" AND ")}
                    ORDER BY $order LIMIT :limit OFFSET :offset
                    """.trimIndent(),
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    Row(
                        saleId = rs.getObject("sale_id", UUID::class.java),
                        number = rs.getString("number"),
                        status = SaleStatus.valueOf(rs.getString("status")),
                        saleDate = rs.getObject("sale_date", LocalDate::class.java),
                        branchId = rs.getObject("branch_id", UUID::class.java),
                        customerId = rs.getObject("customer_id", UUID::class.java),
                        createdBy = rs.getObject("created_by", UUID::class.java),
                        lineNo = rs.getInt("line_no"),
                        productId = rs.getObject("product_id", UUID::class.java),
                        productKind = rs.getString("product_kind"),
                        quantity = rs.getObject("quantity", java.lang.Long::class.java)?.toLong(),
                        listPrice = rs.getObject("list_price", java.lang.Long::class.java)?.toLong(),
                        unitPrice = rs.getObject("unit_price", java.lang.Long::class.java)?.toLong(),
                        subtotal = rs.getObject("subtotal", java.lang.Long::class.java)?.toLong(),
                        discount = rs.getObject("discount", java.lang.Long::class.java)?.toLong(),
                        cosignatureId = rs.getObject("cosignature_id", UUID::class.java),
                    )
                }.list()
        val page = rows.take(request.size)
        val signed = coSignatures.find(page.map { it.cosignatureId })
        val customerMap = customers.find(page.map { it.customerId }.distinct())
        val branches =
            dimensions
                .findAll(
                    mapOf(DimensionKind.BRANCH to page.map { it.branchId }.distinct()),
                )[DimensionKind.BRANCH]
                .orEmpty()
        val found = products.find(page.mapNotNull { it.productId }.distinct())
        val people = actors.namesOf((page.map { it.createdBy } + signed.values.map { it.cosignerId }).toSet())
        return ListResponse(
            page.map { row ->
                val proof = signed.getValue(row.cosignatureId)
                val customer = customerMap.getValue(row.customerId)
                val branch = branches.getValue(row.branchId)
                SalePriceChangeView(
                    kind = if (row.lineNo == 0) SalePriceChangeKind.DISCOUNT else SalePriceChangeKind.LINE_PRICE,
                    sale = SalePriceChangeSale(row.saleId, row.number, row.status, row.saleDate),
                    branch = SaleDimensionRef(branch.id, branch.code, branch.name, branch.active),
                    customer =
                        SaleCustomerRef(
                            customer.id,
                            customer.code,
                            customer.legalName,
                            customer.nit,
                            customer.status,
                            customer.finalConsumer,
                        ),
                    seller = SalePerson(row.createdBy, people[row.createdBy]),
                    cosigner = SalePerson(proof.cosignerId, people[proof.cosignerId]),
                    reason = proof.reason,
                    authorizedAt = proof.createdAt,
                    lineNo = row.lineNo,
                    product =
                        row.productId?.let { id ->
                            found
                                .getValue(
                                    id,
                                ).let { SaleProductRef(it.id, it.code, it.name, it.unit, checkNotNull(row.productKind), it.active) }
                        },
                    quantity = row.quantity,
                    listPrice = row.listPrice,
                    unitPrice = row.unitPrice,
                    subtotal = row.subtotal,
                    discount = row.discount,
                )
            },
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }
}

internal data class SalePriceChangeFilter(
    val from: LocalDate?,
    val to: LocalDate?,
    val branchId: UUID?,
    val sellerId: UUID?,
    val kind: SalePriceChangeKind?,
)

@RestController
@Tag(name = "SAL")
internal class SalePriceChangeController(
    private val changes: SalePriceChanges,
) {
    // UC-SAL-013: offset paging, default `-saleDate` (then the number descending, the line ascending, the sale's id).
    private val listSpec =
        ListSpec(
            sortable = setOf("saleDate", "number"),
            defaultSort = listOf(SortKey("saleDate", descending = true)),
            filters = setOf(FROM, TO, BRANCH_ID, SELLER_ID, KIND),
        )

    @RequiresPermission(SalPermissions.PRICE_OVERRIDE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSalePriceChanges", summary = "UC-SAL-013: List the price changes at sale and who authorised them")
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Sale date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Sale date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = SELLER_ID,
        `in` = ParameterIn.QUERY,
        description = "The user who issued the sale",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, schema = Schema(implementation = SalePriceChangeKind::class))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`saleDate`, `number`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<SalePriceChangeView> {
        val list = listSpec.parse(request.parameterMap)
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val seller = single(list, SELLER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SELLER_ID) }
        val kind = single(list, KIND)?.let { value -> SalePriceChangeKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }
        return changes.list(list, SalePriceChangeFilter(from, to, branch, seller, kind))
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/sale-price-changes"
        const val FROM = "from"
        const val TO = "to"
        const val BRANCH_ID = "branchId"
        const val SELLER_ID = "sellerId"
        const val KIND = "kind"
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
