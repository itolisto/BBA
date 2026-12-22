package com.bbacore.sales.bil

import com.bbacore.partners.api.ContractReferences
import com.bbacore.payroll.api.AttendanceHolds
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.api.BillsToReview
import com.bbacore.sales.api.BillsToReviewCount
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * What batch billing answers the modules below it, each a plain read in the caller's transaction with no lock of its own:
 * - `payroll.api.AttendanceHolds` (UC-PRL-016 E4): a live pre-invoice (`BORRADOR`, `REVISADA` or `EMITIDA`) whose period overlaps the
 *   range uses its verified hours;
 * - `partners.api.ContractReferences` (UC-CLI-015 A2, UC-CLI-023 A1, UC-CLI-024 E4): a pre-invoice's line or an extra service names a
 *   contract line, and a pre-invoice its contract, whatever their status (their foreign keys keep the row); a line's last billed
 *   period is the latest end of an emitted pre-invoice billing it;
 * - `sales.api.BillsToReview` ("Por atender", `BILLING_TO_REVIEW`).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class BillingHolds(
    private val jdbc: JdbcClient,
) : AttendanceHolds,
    ContractReferences,
    BillsToReview {
    override fun holds(
        from: LocalDate,
        to: LocalDate,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM billing_bill WHERE tenant_id = :tenant AND status IN ${BillingStore.LIVE} " +
                    "AND period_start <= :to AND period_end >= :from)",
            ).param("tenant", TenantContext.require())
            .param("from", from)
            .param("to", to)
            .query(Boolean::class.java)
            .single()

    override fun namedLines(lineIds: Collection<UUID>): Set<UUID> =
        if (lineIds.isEmpty()) {
            emptySet()
        } else {
            jdbc
                .sql(
                    "SELECT contract_line_id FROM billing_bill_line WHERE tenant_id = :tenant AND contract_line_id IN (:lines) " +
                        "UNION SELECT contract_line_id FROM billing_extra_service WHERE tenant_id = :tenant AND " +
                        "contract_line_id IN (:lines) " +
                        // Slice 21b: a sale's line names a contract line too (its foreign key keeps the row).
                        "UNION SELECT contract_line_id FROM sale_line WHERE tenant_id = :tenant AND contract_line_id IN (:lines) " +
                        "ORDER BY 1",
                ).param("tenant", TenantContext.require())
                .param("lines", lineIds.toSet())
                .query(UUID::class.java)
                .list()
                .filterNotNull()
                .toSet()
        }

    override fun namedContracts(contractIds: Collection<UUID>): Set<UUID> =
        if (contractIds.isEmpty()) {
            emptySet()
        } else {
            jdbc
                .sql(
                    "SELECT contract_id FROM billing_bill WHERE tenant_id = :tenant AND contract_id IN (:contracts) " +
                        "UNION SELECT contract_id FROM sale WHERE tenant_id = :tenant AND contract_id IN (:contracts) ORDER BY 1",
                ).param("tenant", TenantContext.require())
                .param("contracts", contractIds.toSet())
                .query(UUID::class.java)
                .list()
                .filterNotNull()
                .toSet()
        }

    override fun billedThrough(lineId: UUID): LocalDate? =
        jdbc
            .sql(
                "SELECT max(b.period_end) FROM billing_bill_line l JOIN billing_bill b ON b.tenant_id = l.tenant_id AND b.id = l.bill_id " +
                    "WHERE l.tenant_id = :tenant AND l.contract_line_id = :line AND b.status = 'EMITIDA'",
            ).param("tenant", TenantContext.require())
            .param("line", lineId)
            .query(LocalDate::class.java)
            .list()
            .firstOrNull()

    override fun count(userId: UUID): BillsToReviewCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE generated_by <> :me AND NOT (CAST(:me AS uuid) = ANY (changed_by))), count(*), " +
                    "(min(created_at) FILTER (WHERE generated_by <> :me AND NOT (CAST(:me AS uuid) = ANY (changed_by))) " +
                    "AT TIME ZONE 'America/Guatemala')::date " +
                    "FROM billing_bill WHERE tenant_id = :tenant AND status = 'BORRADOR'",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .query { rs, _ -> BillsToReviewCount(rs.getLong(1), rs.getLong(2)).since(rs.getObject(3, LocalDate::class.java)) }
            .single()
}
