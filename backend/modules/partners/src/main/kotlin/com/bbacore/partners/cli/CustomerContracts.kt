package com.bbacore.partners.cli

import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * BR-CLI-016: an institutional customer's contracts (`customer_contract`), read for UC-CLI-002 and replaced by UC-CLI-015 in the
 * caller's transaction, with the customer already locked `FOR UPDATE` (so the set is never replaced twice at once and the segment
 * the database's guard reads cannot change under it). A contract is matched by its reference ignoring case: kept, it keeps its row
 * and its version rises when a value changes; left out, it is deleted (nothing references one until slice 21).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class CustomerContracts(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val clock: Clock,
) {
    private class Stored(
        val id: UUID,
        val reference: String,
        val businessLineId: UUID?,
        val unit: String,
        val validFrom: LocalDate?,
        val validTo: LocalDate?,
        val version: Long,
    )

    /** A customer's contracts by reference (case ignored), then the id. */
    fun of(customerId: UUID): List<CustomerContractView> {
        val stored = stored(customerId)
        val lines = businessLines(stored.mapNotNull { it.businessLineId })
        return stored.map { view(it, lines) }
    }

    /**
     * UC-CLI-015: the set becomes [items] (references unique, checked by the caller). A business line is checked active only on a
     * contract that is new or names another one (E2): a kept contract whose line was deactivated since is not refused. Answers the
     * set before and after, for the audit event.
     */
    fun replace(
        customerId: UUID,
        items: List<ContractInput>,
        session: CurrentSession,
    ): Pair<List<Map<String, Any?>>, List<Map<String, Any?>>> {
        val stored = stored(customerId)
        val byKey = stored.associateBy { key(it.reference) }
        val named =
            items
                .withIndex()
                .filter { (_, item) -> item.businessLineId != null && byKey[key(item.reference)]?.businessLineId != item.businessLineId }
        val namedIds = named.map { checkNotNull(it.value.businessLineId) }.toSet()
        val found = if (namedIds.isEmpty()) emptyMap() else dimensions.find(DimensionKind.BUSINESS_LINE, namedIds, forShare = true)
        val errors =
            named.mapNotNull { (index, item) ->
                val line = found[item.businessLineId]
                val field = "$CONTRACTS[$index].businessLineId"
                when {
                    line == null -> FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                    !line.active -> FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                }
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        val tenant = TenantContext.require()
        val instant = clock.instant()
        val now = instant.toSqlTimestamp()
        val kept = items.map { key(it.reference) }.toSet()
        // Deletes first, then changes and inserts: a reference kept never collides in the unique index on lower(reference).
        stored.filter { key(it.reference) !in kept }.sortedBy { it.id }.forEach { gone ->
            jdbc
                .sql("DELETE FROM customer_contract WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", tenant)
                .param("id", gone.id)
                .update()
        }
        items.forEachIndexed { index, item ->
            val old = byKey[key(item.reference)]
            val params =
                mapOf(
                    "tenant" to tenant,
                    "reference" to item.reference,
                    "line" to item.businessLineId,
                    "unit" to item.unit,
                    "from" to item.validFrom,
                    "to" to item.validTo,
                    "now" to now,
                    "user" to session.userId,
                )
            try {
                if (old == null) {
                    jdbc
                        .sql(
                            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, business_line_id, unit, valid_from, " +
                                "valid_to, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :customer, :reference, " +
                                ":line, :unit, :from, :to, :now, :user, :now, :user)",
                        ).params(params + mapOf("id" to UuidV7.generate(instant), "customer" to customerId))
                        .update()
                } else if (changed(old, item)) {
                    val updated =
                        jdbc
                            .sql(
                                "UPDATE customer_contract SET reference = :reference, business_line_id = :line, unit = :unit, " +
                                    "valid_from = :from, valid_to = :to, updated_at = :now, updated_by = :user, version = version + 1 " +
                                    "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                            ).params(params + mapOf("id" to old.id, "version" to old.version))
                            .update()
                    check(updated == 1) { "the customer is locked, so its contract cannot have changed" }
                }
            } catch (refused: DuplicateKeyException) {
                // The controller compares references in Kotlin's lower case; the index in PostgreSQL's, which differs on a few
                // letters (db-reviewer 2026-12-08). The index decides, answered as the controller's own refusal (E2).
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("$CONTRACTS[$index].reference", FieldErrorCode.NOT_UNIQUE)),
                )
            }
        }
        val lines = businessLines((stored.mapNotNull { it.businessLineId } + items.mapNotNull { it.businessLineId }).distinct())
        val before = stored.map { audited(it.reference, it.businessLineId, it.unit, it.validFrom, it.validTo, lines) }
        val after =
            items
                .sortedWith(compareBy({ key(it.reference) }, { it.reference }))
                .map { audited(it.reference, it.businessLineId, it.unit, it.validFrom, it.validTo, lines) }
        return before to after
    }

    private fun changed(
        old: Stored,
        item: ContractInput,
    ): Boolean =
        old.reference != item.reference ||
            old.businessLineId != item.businessLineId ||
            old.unit != item.unit ||
            old.validFrom != item.validFrom ||
            old.validTo != item.validTo

    private fun stored(customerId: UUID): List<Stored> =
        jdbc
            .sql(
                "SELECT id, reference, business_line_id, unit, valid_from, valid_to, version FROM customer_contract " +
                    "WHERE tenant_id = :tenant AND customer_id = :customer ORDER BY lower(reference), id",
            ).param("tenant", TenantContext.require())
            .param("customer", customerId)
            .query { rs, _ ->
                Stored(
                    id = rs.getObject("id", UUID::class.java),
                    reference = rs.getString("reference"),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    unit = rs.getString("unit"),
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    validTo = rs.getObject("valid_to", LocalDate::class.java),
                    version = rs.getLong("version"),
                )
            }.list()

    private fun businessLines(ids: Collection<UUID>): Map<UUID, CustomerDimensionRef> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dimensions.find(DimensionKind.BUSINESS_LINE, ids.toSet()).mapValues { (_, it) ->
                CustomerDimensionRef(it.id, it.code, it.name, it.active)
            }
        }

    private fun view(
        stored: Stored,
        lines: Map<UUID, CustomerDimensionRef>,
    ) = CustomerContractView(
        id = stored.id,
        reference = stored.reference,
        businessLine = stored.businessLineId?.let { lines[it] },
        unit = stored.unit,
        validFrom = stored.validFrom,
        validTo = stored.validTo,
        version = stored.version,
    )

    private fun audited(
        reference: String,
        businessLineId: UUID?,
        unit: String,
        validFrom: LocalDate?,
        validTo: LocalDate?,
        lines: Map<UUID, CustomerDimensionRef>,
    ): Map<String, Any?> =
        mapOf(
            "reference" to reference,
            "businessLine" to businessLineId?.let { lines[it]?.code ?: it.toString() },
            "unit" to unit,
            "validFrom" to validFrom?.toString(),
            "validTo" to validTo?.toString(),
        )

    companion object {
        const val CONTRACTS = "contracts"
        const val MAX_CONTRACTS = 100

        /** BR-CLI-016: a reference is the same contract whatever its case (the database's `lower(reference)`). */
        fun key(reference: String): String = reference.lowercase(Locale.ROOT)
    }
}
