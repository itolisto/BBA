package com.bbacore.payroll.prl

import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.ContractReferences
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PRL-022 (slice 20b): a guard's posts (`payroll_post_assignment`), read for UC-PRL-005 and written by UC-PRL-008 and UC-PRL-009
 * in the caller's transaction, with the file already locked `FOR UPDATE`. Also `partners.api.ContractReferences`: a contract line a
 * guard was ever assigned to is named, so UC-CLI-015 and UC-CLI-023 end it instead of deleting it.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PostAssignments(
    private val jdbc: JdbcClient,
    private val contracts: CustomerContracts,
    private val clock: Clock,
) : ContractReferences {
    internal class Stored(
        val id: UUID,
        val lineId: UUID,
        val validFrom: LocalDate,
        val validTo: LocalDate?,
    )

    /** A file's assignments, newest first. */
    fun of(fileId: UUID): List<Stored> =
        jdbc
            .sql(
                "SELECT id, contract_line_id, valid_from, valid_to FROM payroll_post_assignment " +
                    "WHERE tenant_id = :tenant AND payroll_employee_id = :file ORDER BY valid_from DESC",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ ->
                Stored(
                    id = rs.getObject("id", UUID::class.java),
                    lineId = rs.getObject("contract_line_id", UUID::class.java),
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    validTo = rs.getObject("valid_to", LocalDate::class.java),
                )
            }.list()

    /** UC-PRL-005: the views of [assignments], each with its post as `partners` reads it. */
    fun views(assignments: List<Stored>): List<PostAssignmentItem> =
        assignments.map { stored ->
            val line = contracts.line(stored.lineId)
            PostAssignmentItem(
                contractLineId = stored.lineId,
                customerCode = line?.customerCode,
                contractReference = line?.contractReference,
                lineNumber = line?.number,
                description = line?.description,
                schedule = line?.schedule,
                validFrom = stored.validFrom,
                validTo = stored.validTo,
            )
        }

    /** UC-PRL-008, UC-PRL-009: the open assignment ends on [end]. */
    fun end(
        assignmentId: UUID,
        end: LocalDate,
        user: UUID,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_post_assignment SET valid_to = :end, ended_at = :now, ended_by = :user " +
                        "WHERE tenant_id = :tenant AND id = :id AND valid_to IS NULL",
                ).param("tenant", TenantContext.require())
                .param("id", assignmentId)
                .param("end", end)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", user)
                .update()
        check(updated == 1) { "the file is locked, so its open assignment is still open" }
    }

    /** UC-PRL-008: the new open assignment. */
    fun insert(
        fileId: UUID,
        lineId: UUID,
        validFrom: LocalDate,
        user: UUID,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO payroll_post_assignment (id, tenant_id, payroll_employee_id, contract_line_id, valid_from, created_at, " +
                    "created_by) VALUES (:id, :tenant, :file, :line, :from, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("line", lineId)
            .param("from", validFrom)
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .update()
    }

    override fun namedLines(lineIds: Collection<UUID>): Set<UUID> =
        if (lineIds.isEmpty()) {
            emptySet()
        } else {
            jdbc
                .sql(
                    "SELECT contract_line_id FROM payroll_post_assignment WHERE tenant_id = :tenant AND contract_line_id IN (:lines) " +
                        "UNION SELECT contract_line_id FROM attendance_row WHERE tenant_id = :tenant AND contract_line_id IN (:lines) " +
                        "ORDER BY contract_line_id",
                ).param("tenant", TenantContext.require())
                .param("lines", lineIds.toList())
                .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                .list()
                .toSet()
        }
}
