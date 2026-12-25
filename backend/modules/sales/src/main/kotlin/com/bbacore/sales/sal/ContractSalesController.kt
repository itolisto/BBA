package com.bbacore.sales.sal

import com.bbacore.kernel.SortKey
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@Schema(description = "The service contract a list of sales names")
internal data class ContractSalesContract(
    val id: UUID,
    val reference: String,
    val customer: ContractSalesCustomer,
)

internal data class ContractSalesCustomer(
    val id: UUID,
    val code: String,
    val legalName: String,
)

@Schema(description = "The pre-invoice a sale was emitted from, with its period (UC-BIL-010)")
internal data class ContractSaleBill(
    val id: UUID,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
)

internal data class ContractSaleItem(
    val id: UUID,
    val number: String,
    val saleDate: LocalDate,
    val status: SaleStatus,
    val felStatus: FelStatus,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(
        description =
            "Cents: a credit sale's total, 0 once annulled, less what its posted receipts collected (BR-SAL-017, BR-SAL-050); 0 otherwise",
    )
    val balance: Long,
    val bill: ContractSaleBill?,
)

internal data class ContractSalesTotals(
    @field:Schema(description = "Cents: the live sales' totals of the range") val billed: Long,
    @field:Schema(description = "Cents: the same sales' balances, and what a voided sale of the range owes again") val balance: Long,
)

internal data class ContractSalesResponse(
    val contract: ContractSalesContract,
    val items: List<ContractSaleItem>,
    val page: PageInfo,
    val totals: ContractSalesTotals,
)

/**
 * UC-SAL-046 (slice 21b, BR-BIL-012): what has been billed on a service contract, from batch billing or typed on "Nueva factura".
 * Only `sales` reads sales; the contract's reference and customer come through `partners.api.CustomerContracts`.
 */
@RestController
@Tag(name = "SAL")
internal class ContractSalesController(
    private val contracts: CustomerContracts,
    private val collections: SaleCollections,
    private val jdbc: JdbcClient,
) {
    private val spec =
        ListSpec(
            sortable = setOf("saleDate", "number"),
            defaultSort = listOf(SortKey("saleDate", descending = true)),
            filters = setOf(FROM, TO),
        )

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping("/api/v1/customer-contracts/{id}/sales")
    @Transactional(readOnly = true)
    @Operation(operationId = "listContractSales", summary = "UC-SAL-046: See a contract's sales")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    fun list(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ContractSalesResponse {
        val contractId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val contract = contracts.contracts(listOf(contractId))[contractId] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val list = spec.parse(request.parameterMap)
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val tenant = TenantContext.require()
        val direction = if (list.sort.first().descending) " DESC" else " ASC"
        val order =
            list.sort.joinToString(", ") { key ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "saleDate" -> "s.sale_date$d, s.number$d"
                    "number" -> "s.number$d"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", s.id$direction"
        val window = "s.tenant_id = :tenant AND s.contract_id = :contract AND s.sale_date BETWEEN :from AND :to"
        val low = from ?: LocalDate.of(1900, 1, 1)
        val high = to ?: LocalDate.of(9999, 12, 31)
        val rows =
            jdbc
                .sql(
                    "SELECT s.id, s.number, s.sale_date, s.status, s.fel_status, s.total, s.condition, b.id AS bill_id, " +
                        "b.period_start, b.period_end FROM sale s " +
                        "LEFT JOIN billing_bill b ON b.tenant_id = s.tenant_id AND b.sale_id = s.id " +
                        "WHERE $window ORDER BY $order LIMIT :limit OFFSET :offset",
                ).param("tenant", tenant)
                .param("contract", contractId)
                .param("from", low)
                .param("to", high)
                .param("limit", list.size + 1)
                .param("offset", list.offset)
                .query { rs, _ ->
                    Row(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getObject("sale_date", LocalDate::class.java),
                        SaleStatus.valueOf(rs.getString("status")),
                        FelStatus.valueOf(rs.getString("fel_status")),
                        rs.getLong("total"),
                        rs.getString("condition") == SaleCondition.CREDITO.name,
                        rs.getObject("bill_id", UUID::class.java)?.let {
                            ContractSaleBill(
                                it,
                                rs.getObject("period_start", LocalDate::class.java),
                                rs.getObject("period_end", LocalDate::class.java),
                            )
                        },
                    )
                }.list()
        val page = rows.take(list.size)
        val settled = collections.settled(page.filter { it.credit }.map { it.id })
        // The totals of every live sale of the range, not of the page (BR-SAL-017's balance for each credit one).
        val live =
            jdbc
                .sql(
                    "SELECT s.id, s.status, s.total, s.condition FROM sale s WHERE $window " +
                        "AND (s.status = 'EMITIDA' OR s.fel_status = 'ANULADO') ORDER BY s.id",
                ).param("tenant", tenant)
                .param("contract", contractId)
                .param("from", low)
                .param("to", high)
                .query { rs, _ ->
                    Totalled(
                        rs.getObject("id", UUID::class.java),
                        SaleStatus.valueOf(rs.getString("status")),
                        rs.getLong("total"),
                        rs.getString("condition") == SaleCondition.CREDITO.name,
                    )
                }.list()
        val liveSettled = collections.settled(live.filter { it.credit }.map { it.id })
        return ContractSalesResponse(
            ContractSalesContract(
                contract.id,
                contract.reference,
                ContractSalesCustomer(contract.customerId, contract.customerCode, contract.customerLegalName),
            ),
            page.map {
                // A voided sale may owe again (BR-SAL-050): the same figure, its total counting 0.
                val open = it.credit && (it.status == SaleStatus.EMITIDA || it.felStatus == FelStatus.ANULADO)
                ContractSaleItem(
                    it.id,
                    it.number,
                    it.saleDate,
                    it.status,
                    it.felStatus,
                    it.total,
                    if (open) counted(it.status, it.total) - (settled[it.id] ?: 0) else 0,
                    it.bill,
                )
            },
            PageInfo(list.size, rows.size > list.size),
            ContractSalesTotals(
                live.sumOf { counted(it.status, it.total) },
                live.filter { it.credit }.sumOf { counted(it.status, it.total) - (liveSettled[it.id] ?: 0) },
            ),
        )
    }

    /** What a sale's total counts: 0 once annulled. */
    private fun counted(
        status: SaleStatus,
        total: Long,
    ): Long = if (status == SaleStatus.EMITIDA) total else 0

    private class Totalled(
        val id: UUID,
        val status: SaleStatus,
        val total: Long,
        val credit: Boolean,
    )

    private class Row(
        val id: UUID,
        val number: String,
        val saleDate: LocalDate,
        val status: SaleStatus,
        val felStatus: FelStatus,
        val total: Long,
        val credit: Boolean,
        val bill: ContractSaleBill?,
    )

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        list.filter(name).let { values ->
            if (values.size > 1) throw invalid(name)
            values.firstOrNull()?.let {
                if (!DATE_FORMAT.matches(it)) throw invalid(name)
                runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
            }
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val FROM = "from"
        const val TO = "to"
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
