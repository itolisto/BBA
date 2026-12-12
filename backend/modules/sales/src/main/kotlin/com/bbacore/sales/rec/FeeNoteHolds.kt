package com.bbacore.sales.rec

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.treasury.api.BankMovementHolds
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Slice 15c (BR-SAL-037): a bank movement or a receipt return that a live fee note, pending or posted, names is not voided: the void asks
 * here once it has the movement or the return locked, and the database refuses it too (`fee_document_hold`). The person withdraws or voids
 * the note first. Joins the caller's transaction.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class FeeNoteHolds(
    private val jdbc: JdbcClient,
) : BankMovementHolds {
    override fun refuseVoid(movementId: UUID) = refuse("bank_movement_id", movementId)

    /** A receipt return's void (UC-SAL-012). */
    fun refuseReturnVoid(returnId: UUID) = refuse("receipt_return_id", returnId)

    private fun refuse(
        column: String,
        id: UUID,
    ) {
        val live =
            jdbc
                .sql(
                    "SELECT number, status FROM customer_note WHERE tenant_id = :tenant AND $column = :id " +
                        "AND status IN ('PENDIENTE', 'CONTABILIZADA') ORDER BY number",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> rs.getString("number") to rs.getString("status") }
                .list()
                .firstOrNull() ?: return
        throw ApiException(SalErrorCode.SAL_CUSTOMER_NOTE_FEE_HELD, mapOf("note" to live.first, "status" to live.second))
    }
}
