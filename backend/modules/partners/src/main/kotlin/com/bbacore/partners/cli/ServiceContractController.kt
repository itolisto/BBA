package com.bbacore.partners.cli

import com.bbacore.kernel.SortKey
import com.bbacore.partners.common.PartnerText.fold
import com.bbacore.partners.common.PartnerText.folded
import com.bbacore.partners.common.PartnerText.like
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
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/** UC-CLI-025: the page of service contracts. */
internal data class ServiceContractListResponse(
    val items: List<ServiceContractItem>,
    val page: PageInfo,
)

/** UC-CLI-025's filters, checked. */
internal data class ServiceContractFilter(
    val date: LocalDate?,
    val text: String?,
    val customerId: UUID?,
    val frequency: String?,
    val inForce: Boolean,
)

@RestController
@RequestMapping("/api/v1/customer-contracts")
@Tag(name = "CLI")
internal class ServiceContractController(
    private val contracts: ServiceContractList,
) {
    // UC-CLI-025: offset paging, sortable by `customer` (legal name) and `reference`; default the customer, then the reference.
    private val listSpec =
        ListSpec(
            sortable = setOf(CUSTOMER, REFERENCE),
            defaultSort = listOf(SortKey(CUSTOMER), SortKey(REFERENCE)),
            filters = setOf(DATE, Q, CUSTOMER_ID, FREQUENCY, IN_FORCE),
        )

    @RequiresPermission(CliPermissions.CUSTOMER_READ)
    @GetMapping
    @Operation(operationId = "listServiceContracts", summary = "UC-CLI-025: List service contracts")
    @Parameter(
        name = DATE,
        `in` = ParameterIn.QUERY,
        description = "Default today in Guatemala",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Reference, unit, the customer's code or name",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FREQUENCY, `in` = ParameterIn.QUERY, schema = Schema(type = "string", allowableValues = ["QUINCENAL", "MENSUAL"]))
    @Parameter(
        name = IN_FORCE,
        `in` = ParameterIn.QUERY,
        description = "Default `true`: only the contracts and lines in force on `date`",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`customer`, `reference`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ServiceContractListResponse {
        val list = listSpec.parse(request.parameterMap)
        val date =
            single(list, DATE)?.let {
                try {
                    LocalDate.parse(it)
                } catch (_: DateTimeParseException) {
                    throw invalid(DATE)
                }
            }
        val text =
            single(list, Q)?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val frequency = single(list, FREQUENCY)?.also { if (it !in CustomerContractStore.FREQUENCIES) throw invalid(FREQUENCY) }
        val inForce =
            when (single(list, IN_FORCE)) {
                null, "true" -> true
                "false" -> false
                else -> throw invalid(IN_FORCE)
            }
        return contracts.list(list, ServiceContractFilter(date, text, customer, frequency, inForce))
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? {
        val values = list.filter(name)
        if (values.size > 1) throw invalid(name)
        return values.singleOrNull()
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val DATE = "date"
        const val Q = "q"
        const val CUSTOMER_ID = "customerId"
        const val FREQUENCY = "frequency"
        const val IN_FORCE = "inForce"
        const val CUSTOMER = "customer"
        const val REFERENCE = "reference"
        const val MAX_Q = 50
    }
}

/**
 * UC-CLI-025: one statement for the page of contracts with their customers, then [CustomerContractStore.views]' statements for their
 * lines and rates on the date read. In force on a date: the contract's dates hold it; its lines are then filtered the same way.
 */
@Service
internal class ServiceContractList(
    private val jdbc: JdbcClient,
    private val contracts: CustomerContractStore,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ServiceContractFilter,
    ): ServiceContractListResponse {
        val date = filter.date ?: contracts.today()
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        filter.customerId?.let {
            conditions += "c.customer_id = :customer"
            params["customer"] = it
        }
        filter.frequency?.let {
            conditions += "c.frequency = :frequency"
            params["frequency"] = it
        }
        if (filter.inForce) {
            conditions += "(c.valid_from IS NULL OR c.valid_from <= :date) AND (c.valid_to IS NULL OR c.valid_to >= :date)"
            params["date"] = date
        }
        filter.text?.let { text ->
            val searched = listOf("c.reference", "c.unit", "cu.code", "cu.legal_name").map { "${folded(it)} LIKE :q ESCAPE '\\'" }
            conditions += "(" + searched.joinToString(" OR ") + ")"
            params["q"] = like(fold(text))
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "customer" -> "cu.legal_name"
                        "reference" -> "lower(c.reference)"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", c.id"
        val rows =
            jdbc
                .sql(
                    "SELECT c.id, cu.id AS customer_id, cu.code, cu.legal_name, cu.status FROM customer_contract c " +
                        "JOIN customer cu ON cu.tenant_id = c.tenant_id AND cu.id = c.customer_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        ContractCustomerRef(
                            id = rs.getObject("customer_id", UUID::class.java),
                            code = rs.getString("code"),
                            legalName = rs.getString("legal_name"),
                            status = rs.getString("status"),
                        )
                }.list()
        val page = rows.take(request.size)
        val stored =
            contracts
                .storedWhere(
                    "c.id IN (:ids)",
                    mapOf("ids" to page.map { it.first }.ifEmpty { listOf(NONE) }),
                ).associateBy { it.id }
        val views = contracts.views(page.mapNotNull { stored[it.first] }, date).associateBy { it.id }
        val items =
            page.mapNotNull { (id, customer) ->
                views[id]?.let { view ->
                    val shown = if (filter.inForce) view.copy(lines = view.lines.filter { inForce(it, date) }) else view
                    ServiceContractItem.of(customer, shown)
                }
            }
        return ServiceContractListResponse(items, PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    private fun inForce(
        line: ContractLineView,
        date: LocalDate,
    ): Boolean = (line.validFrom == null || !date.isBefore(line.validFrom)) && (line.validTo == null || !date.isAfter(line.validTo))

    private companion object {
        val NONE: UUID = UUID(0, 0)
    }
}
