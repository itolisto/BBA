package com.bbacore.payroll.prl

import com.bbacore.payroll.api.StaffDocumentsCount
import com.bbacore.payroll.api.StaffDocumentsToDecide
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** [StaffDocumentsToDecide] over `payroll_staff_document_status_idx`-style filters on `(tenant_id, status)`. */
@Component
internal class StaffDocumentsToDecideImpl(
    private val jdbc: JdbcClient,
) : StaffDocumentsToDecide {
    override fun count(userId: UUID): StaffDocumentsCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE recorded_by <> :me), count(*), " +
                    "(min(created_at) FILTER (WHERE recorded_by <> :me) AT TIME ZONE 'America/Guatemala')::date " +
                    "FROM payroll_staff_document " +
                    "WHERE tenant_id = :tenant AND status = 'PENDIENTE'",
            ).param("tenant", TenantContext.require())
            .param("me", userId)
            .query { rs, _ -> StaffDocumentsCount(rs.getLong(1), rs.getLong(2)).since(rs.getObject(3, LocalDate::class.java)) }
            .single()
}
