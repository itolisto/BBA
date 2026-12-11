package com.bbacore.partners.cli

import com.bbacore.partners.api.ContractLineKey
import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.ContractRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * `partners.api.CustomerContracts` (slice 20b): the contracts' lines for payroll and, from slice 21, sales, read in the caller's
 * transaction. [shareLine] holds the customer `FOR SHARE`, the lock every contract writer takes `FOR UPDATE` first, so the line,
 * its contract and the segment read stay as they are until the caller commits.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcCustomerContracts(
    private val jdbc: JdbcClient,
) : CustomerContracts {
    override fun line(id: UUID): ContractLineRef? = read("l.id = :id", mapOf("id" to id), lock = false).singleOrNull()

    override fun shareLine(id: UUID): ContractLineRef? = read("l.id = :id", mapOf("id" to id), lock = true).singleOrNull()

    override fun lines(ids: Collection<UUID>): Map<UUID, ContractLineRef> =
        if (ids.isEmpty()) emptyMap() else read("l.id IN (:ids)", mapOf("ids" to ids.toSet()), lock = false).associateBy { it.id }

    override fun linesByRef(keys: Collection<ContractLineKey>): Map<ContractLineKey, ContractLineRef> {
        if (keys.isEmpty()) return emptyMap()
        val wanted = keys.toSet()
        val codes = wanted.map { it.customerCode }.distinct()
        val references = wanted.map { it.contractReference.lowercase(Locale.ROOT) }.distinct()
        val found =
            read(
                "cu.code IN (:codes) AND lower(c.reference) IN (:references)",
                mapOf("codes" to codes, "references" to references),
                lock = true,
            )
        val byKey = found.associateBy { Triple(it.customerCode, it.contractReference.lowercase(Locale.ROOT), it.number) }
        return wanted
            .mapNotNull { key ->
                byKey[Triple(key.customerCode, key.contractReference.lowercase(Locale.ROOT), key.number)]?.let { key to it }
            }.toMap()
    }

    override fun namesProduct(productId: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM customer_contract_line WHERE tenant_id = :tenant AND product_id = :product)")
            .param("tenant", TenantContext.require())
            .param("product", productId)
            .query(Boolean::class.java)
            .single()

    override fun contracts(ids: Collection<UUID>): Map<UUID, ContractRef> =
        if (ids.isEmpty()) emptyMap() else contractsWhere("c.id IN (:ids)", mapOf("ids" to ids.toSet()), lock = false).associateBy { it.id }

    override fun shareContracts(ids: Collection<UUID>): Map<UUID, ContractRef> =
        if (ids.isEmpty()) emptyMap() else contractsWhere("c.id IN (:ids)", mapOf("ids" to ids.toSet()), lock = true).associateBy { it.id }

    override fun contractsOfFrequency(frequency: String): List<ContractRef> =
        contractsWhere("c.frequency = :frequency", mapOf("frequency" to frequency), lock = false)

    override fun contractsOf(customerId: UUID): List<ContractRef> =
        contractsWhere("c.customer_id = :customer", mapOf("customer" to customerId), lock = false)

    override fun contractLines(contractIds: Collection<UUID>): List<ContractLineRef> =
        if (contractIds.isEmpty()) {
            emptyList()
        } else {
            read("l.contract_id IN (:contracts)", mapOf("contracts" to contractIds.toSet()), lock = false)
                .sortedWith(compareBy<ContractLineRef> { it.contractId }.thenBy { it.number })
        }

    override fun postsInForce(
        from: LocalDate,
        to: LocalDate,
        customerId: UUID?,
    ): List<ContractLineRef> =
        read(
            "l.kind = 'PUESTO' AND (l.valid_from IS NULL OR l.valid_from <= :to) AND (l.valid_to IS NULL OR l.valid_to >= :from) " +
                "AND (c.valid_from IS NULL OR c.valid_from <= :to) AND (c.valid_to IS NULL OR c.valid_to >= :from)" +
                if (customerId != null) " AND c.customer_id = :customer" else "",
            mapOf("from" to from, "to" to to, "customer" to customerId),
            lock = false,
        ).sortedWith(compareBy<ContractLineRef> { it.contractId }.thenBy { it.number })

    override fun ratesOn(
        lineIds: Collection<UUID>,
        date: LocalDate,
    ): Map<UUID, Long> =
        if (lineIds.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT DISTINCT ON (contract_line_id) contract_line_id, rate FROM customer_contract_rate " +
                        "WHERE tenant_id = :tenant AND contract_line_id IN (:lines) AND valid_from <= :date " +
                        "ORDER BY contract_line_id, valid_from DESC",
                ).param("tenant", TenantContext.require())
                .param("lines", lineIds.toSet())
                .param("date", date)
                .query { rs, _ -> rs.getObject("contract_line_id", UUID::class.java) to rs.getLong("rate") }
                .list()
                .toMap()
        }

    private fun contractsWhere(
        condition: String,
        params: Map<String, Any?>,
        lock: Boolean,
    ): List<ContractRef> =
        jdbc
            .sql(
                "SELECT c.id, c.reference, c.unit, c.valid_from, c.valid_to, c.frequency, c.branch_id, c.project_id, c.customer_id, " +
                    "cu.code, cu.legal_name, cu.nit, cu.status, cu.segment, cu.vat_exempt, cu.exemption_valid_until " +
                    "FROM customer_contract c JOIN customer cu ON cu.tenant_id = c.tenant_id AND cu.id = c.customer_id " +
                    "WHERE c.tenant_id = :tenant AND $condition " +
                    // Locked, the customers come in id order (as every lock of many customers).
                    if (lock) "ORDER BY cu.id, c.id FOR SHARE OF cu" else "ORDER BY c.reference, c.id",
            ).param("tenant", TenantContext.require())
            .params(params)
            .query { rs, _ ->
                ContractRef(
                    id = rs.getObject("id", UUID::class.java),
                    reference = rs.getString("reference"),
                    unit = rs.getString("unit"),
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    validTo = rs.getObject("valid_to", LocalDate::class.java),
                    frequency = rs.getString("frequency"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    customerCode = rs.getString("code"),
                    customerLegalName = rs.getString("legal_name"),
                    customerNit = rs.getString("nit"),
                    customerStatus = rs.getString("status"),
                    customerSegment = rs.getString("segment"),
                    customerVatExempt = rs.getBoolean("vat_exempt"),
                    customerExemptionValidUntil = rs.getObject("exemption_valid_until", LocalDate::class.java),
                )
            }.list()

    private fun read(
        condition: String,
        params: Map<String, Any?>,
        lock: Boolean,
    ): List<ContractLineRef> =
        jdbc
            .sql(
                "SELECT l.id, l.contract_id, c.customer_id, cu.code, cu.segment, c.reference, l.number, l.kind, l.product_id, " +
                    "l.description, l.schedule, l.shift_hours, l.monthly_hours, l.quantity, l.valid_from, l.valid_to, " +
                    "c.valid_from AS contract_from, c.valid_to AS contract_to, c.project_id, c.frequency, c.branch_id " +
                    "FROM customer_contract_line l " +
                    "JOIN customer_contract c ON c.tenant_id = l.tenant_id AND c.id = l.contract_id " +
                    "JOIN customer cu ON cu.tenant_id = c.tenant_id AND cu.id = c.customer_id " +
                    // Locked, the customers come in id order (as every lock of many customers), the lines after.
                    "WHERE l.tenant_id = :tenant AND $condition " +
                    if (lock) "ORDER BY cu.id, l.id FOR SHARE OF cu" else "ORDER BY l.id",
            ).param("tenant", TenantContext.require())
            .params(params)
            .query { rs, _ -> ref(rs) }
            .list()

    private fun ref(rs: ResultSet) =
        ContractLineRef(
            id = rs.getObject("id", UUID::class.java),
            contractId = rs.getObject("contract_id", UUID::class.java),
            customerId = rs.getObject("customer_id", UUID::class.java),
            customerCode = rs.getString("code"),
            customerSegment = rs.getString("segment"),
            contractReference = rs.getString("reference"),
            number = rs.getInt("number"),
            kind = rs.getString("kind"),
            productId = rs.getObject("product_id", UUID::class.java),
            description = rs.getString("description"),
            schedule = rs.getString("schedule"),
            shiftHours = rs.getObject("shift_hours", java.lang.Long::class.java)?.toLong(),
            monthlyHours = rs.getObject("monthly_hours", java.lang.Long::class.java)?.toLong(),
            quantity = rs.getObject("quantity", java.lang.Long::class.java)?.toLong(),
            validFrom = rs.getObject("valid_from", LocalDate::class.java),
            validTo = rs.getObject("valid_to", LocalDate::class.java),
            contractValidFrom = rs.getObject("contract_from", LocalDate::class.java),
            contractValidTo = rs.getObject("contract_to", LocalDate::class.java),
            projectId = rs.getObject("project_id", UUID::class.java),
            frequency = rs.getString("frequency"),
            branchId = rs.getObject("branch_id", UUID::class.java),
        )
}
