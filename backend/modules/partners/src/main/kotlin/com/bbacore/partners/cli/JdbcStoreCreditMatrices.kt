package com.bbacore.partners.cli

import com.bbacore.partners.api.StoreCreditMatrices
import com.bbacore.partners.api.StoreCreditMatrix
import com.bbacore.partners.api.StoreCreditRange
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** `partners.api.StoreCreditMatrices` over the matrix tables (BR-CLI-019, BR-CLI-020); a read in the caller's transaction, no lock. */
@Component
internal class JdbcStoreCreditMatrices(
    private val jdbc: JdbcClient,
) : StoreCreditMatrices {
    override fun inForce(): StoreCreditMatrix? = read("AND status = 'APROBADA'", null)

    override fun byId(id: UUID): StoreCreditMatrix? = read("AND id = :id", id)

    private fun read(
        condition: String,
        id: UUID?,
    ): StoreCreditMatrix? {
        val tenant = TenantContext.require()
        val statement =
            jdbc
                .sql("SELECT id, number FROM store_credit_matrix WHERE tenant_id = :tenant $condition")
                .param("tenant", tenant)
        val head =
            (if (id != null) statement.param("id", id) else statement)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getInt("number") }
                .optional()
                .orElse(null) ?: return null
        val ranges =
            jdbc
                .sql(
                    "SELECT ceiling, first_purchase, second_purchase FROM store_credit_matrix_range " +
                        "WHERE tenant_id = :tenant AND matrix_id = :id ORDER BY row_no",
                ).param("tenant", tenant)
                .param("id", head.first)
                .query { rs, _ -> StoreCreditRange(rs.getLong("ceiling"), rs.getInt("first_purchase"), rs.getInt("second_purchase")) }
                .list()
        return StoreCreditMatrix(head.first, head.second, ranges)
    }
}
