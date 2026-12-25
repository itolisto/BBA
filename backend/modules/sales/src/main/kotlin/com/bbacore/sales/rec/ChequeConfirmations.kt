package com.bbacore.sales.rec

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.CustomerRefundHolds
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A cheque receipt's funds as treasury confirmed them (BR-SAL-053). */
@Schema(description = "BR-SAL-053: treasury's confirmation that the bank released a cheque's funds")
internal data class ChequeConfirmationView(
    @field:Schema(description = "The day the bank released the funds: from the receipt's date to the day of the confirmation")
    val fundsReleasedOn: LocalDate,
    val confirmedAt: Instant,
    val confirmedBy: ReceiptPerson,
)

/** The body of UC-SAL-068, for the OpenAPI document (the endpoint reads it field by field). */
internal data class ConfirmChequeRequest(
    @field:Schema(description = "The day the bank released the funds: from the receipt's date to today (Guatemala)")
    val fundsReleasedOn: LocalDate,
)

/**
 * The confirmations of receipts as their answers show them (UC-SAL-007, UC-SAL-008, the writes). Joins the caller's transaction;
 * reads without a lock.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ChequeConfirmationReads(
    private val jdbc: JdbcClient,
    private val actors: ActorDirectory,
) {
    /** The confirmation of each of [receiptIds] that has one. */
    fun of(receiptIds: Collection<UUID>): Map<UUID, ChequeConfirmationView> {
        if (receiptIds.isEmpty()) return emptyMap()
        val rows =
            jdbc
                .sql(
                    "SELECT id, funds_released_on, funds_confirmed_at, funds_confirmed_by FROM receipt " +
                        "WHERE tenant_id = :tenant AND id = ANY(:ids) AND funds_confirmed_at IS NOT NULL ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *receiptIds.distinct().toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        Triple(
                            rs.getObject("funds_released_on", LocalDate::class.java),
                            checkNotNull(rs.instantOrNull("funds_confirmed_at")),
                            rs.getObject("funds_confirmed_by", UUID::class.java),
                        )
                }.list()
        if (rows.isEmpty()) return emptyMap()
        val people = actors.namesOf(rows.map { it.second.third }.toSet())
        return rows.associate { (id, stored) ->
            id to ChequeConfirmationView(stored.first, stored.second, ReceiptPerson(stored.third, people[stored.third]))
        }
    }
}

/**
 * UC-SAL-068 and UC-SAL-069 (V344:Q3f, BR-SAL-053): treasury confirms by hand that the bank released a cheque receipt's funds, or
 * removes the confirmation. It posts no entry. Plain SQL with a lock and a conditional update, as the receipts; the database keeps
 * the same rules (`receipt_guard`, migration `sal_receipt_cheque_confirmation`).
 *
 * Lock order: the receipt `FOR NO KEY UPDATE`, then its sales in id order `FOR NO KEY UPDATE` (every receipt writer's order), so
 * whoever reads a sale's confirmed money under the sale's lock ([SaleMoneyReceived]) reads a figure that cannot move until it
 * commits. No balance changes, so no customer is locked.
 */
@Service
internal class ChequeConfirmationService(
    private val jdbc: JdbcClient,
    private val receipts: ReceiptService,
    private val reads: ChequeConfirmationReads,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val refundHolds: CustomerRefundHolds,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: ReceiptStatus,
        val form: ReceiptForm,
        val receiptDate: LocalDate,
        val reference: String?,
        val amount: Long,
        val confirmed: Boolean,
        val version: Long,
    )

    /** UC-SAL-068 step 4. The step and flow numbers are the use case's. */
    @Transactional
    fun confirm(
        receiptId: UUID,
        expectedVersion: Long,
        fundsReleasedOn: LocalDate,
        session: CurrentSession,
    ): ReceiptResponse {
        val receipt = open(receiptId, expectedVersion, confirmed = false, session)
        // E6: from the receipt's date to today in Guatemala.
        val today = BusinessDate.today(clock)
        if (fundsReleasedOn.isBefore(receipt.receiptDate) || fundsReleasedOn.isAfter(today)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            FUNDS_RELEASED_ON,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf("min" to receipt.receiptDate.toString(), "max" to today.toString()),
                        ),
                    ),
            )
        }
        val sales = lockSales(receipt.id).map { it.second }
        val now = clock.instant()
        write(receipt, fundsReleasedOn, now, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "receipt.confirm_cheque",
                entityType = ReceiptService.ENTITY,
                entityId = receipt.id,
                before = mapOf("number" to receipt.number),
                after =
                    linkedMapOf(
                        "number" to receipt.number,
                        "cheque" to receipt.reference,
                        "amount" to receipt.amount,
                        "fundsReleasedOn" to fundsReleasedOn.toString(),
                        "applications" to sales.map { mapOf("sale" to it) },
                    ),
            ),
        )
        return receipts.detailOf(receipt.id, session.permissions)
    }

    /** UC-SAL-069 step 3. The step and flow numbers are the use case's. */
    @Transactional
    fun remove(
        receiptId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): ReceiptResponse {
        val receipt = open(receiptId, expectedVersion, confirmed = true, session)
        val removed = checkNotNull(reads.of(listOf(receipt.id))[receipt.id]) { "a confirmed receipt, locked" }
        // BR-SAL-052: no confirmation is removed while a live refund stands on a sale of the receipt, read under the sales' locks.
        refundHolds.requireNone(lockSales(receipt.id).map { it.first })
        write(receipt, null, clock.instant(), session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "receipt.unconfirm_cheque",
                entityType = ReceiptService.ENTITY,
                entityId = receipt.id,
                before =
                    linkedMapOf(
                        "number" to receipt.number,
                        "fundsReleasedOn" to removed.fundsReleasedOn.toString(),
                        "confirmedBy" to removed.confirmedBy.id.toString(),
                        "confirmedAt" to removed.confirmedAt.toString(),
                    ),
                after = mapOf("number" to receipt.number, "cheque" to receipt.reference, "amount" to receipt.amount),
            ),
        )
        return receipts.detailOf(receipt.id, session.permissions)
    }

    /**
     * The checks both actions make, in order: `bank.read` before any lock (E1), then under the receipt's lock that it exists (E2), is
     * a cheque (E3), posted (E4), in the state the action needs (E5) and at the version the client read (E7).
     */
    private fun open(
        receiptId: UUID,
        expectedVersion: Long,
        confirmed: Boolean,
        session: CurrentSession,
    ): Row {
        if (SalPermissions.BANK_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
        }
        val receipt = lock(receiptId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (receipt.form != ReceiptForm.CHEQUE) {
            throw ApiException(SalErrorCode.SAL_RECEIPT_NOT_CHEQUE, mapOf("form" to receipt.form.name))
        }
        if (receipt.status != ReceiptStatus.CONTABILIZADO) {
            throw ApiException(SalErrorCode.SAL_RECEIPT_STATUS_INVALID, mapOf("status" to receipt.status.name))
        }
        if (receipt.confirmed != confirmed) {
            throw ApiException(
                if (confirmed) SalErrorCode.SAL_CHEQUE_NOT_CONFIRMED else SalErrorCode.SAL_CHEQUE_ALREADY_CONFIRMED,
            )
        }
        if (receipt.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to receipt.version))
        }
        return receipt
    }

    private fun lock(id: UUID): Row? =
        jdbc
            .sql(
                "SELECT id, number, status, form, receipt_date, reference, amount, funds_confirmed_at IS NOT NULL AS confirmed, " +
                    "version FROM receipt WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Row(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    status = ReceiptStatus.valueOf(rs.getString("status")),
                    form = ReceiptForm.valueOf(rs.getString("form")),
                    receiptDate = rs.getObject("receipt_date", LocalDate::class.java),
                    reference = rs.getString("reference"),
                    amount = rs.getLong("amount"),
                    confirmed = rs.getBoolean("confirmed"),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The sales the receipt applies to, locked in id order; their ids and numbers in that order. */
    private fun lockSales(receiptId: UUID): List<Pair<UUID, String>> =
        jdbc
            .sql(
                "SELECT id, number FROM sale WHERE tenant_id = :tenant AND id IN (SELECT sale_id FROM receipt_application " +
                    "WHERE tenant_id = :tenant AND receipt_id = :receipt AND sale_id IS NOT NULL) ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("receipt", receiptId)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
            .list()

    /** Sets the confirmation of the day [day], or removes it when null; the version one higher, under the lock held. */
    private fun write(
        receipt: Row,
        day: LocalDate?,
        now: Instant,
        user: UUID,
    ) {
        val columns =
            if (day == null) {
                "funds_released_on = NULL, funds_confirmed_at = NULL, funds_confirmed_by = NULL"
            } else {
                "funds_released_on = :day, funds_confirmed_at = :now, funds_confirmed_by = :user"
            }
        val updated =
            jdbc
                .sql(
                    "UPDATE receipt SET $columns, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CONTABILIZADO'",
                ).params(
                    listOfNotNull(
                        day?.let { "day" to it },
                        "now" to now.toSqlTimestamp(),
                        "user" to user,
                        "tenant" to TenantContext.require(),
                        "id" to receipt.id,
                        "version" to receipt.version,
                    ).toMap(),
                ).update()
        check(updated == 1) { "the receipt was locked, so the conditional update must find it" }
    }

    companion object {
        const val FUNDS_RELEASED_ON = "fundsReleasedOn"
    }
}
