package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.namedPerson
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A lot as the table holds it. */
internal class LotRecord(
    val id: UUID,
    val number: String,
    val month: String,
    val status: String,
    val rowsText: String,
    val rowCount: Int,
    val expectedTotal: Long,
    val fileId: UUID,
    val sentReference: String?,
    val sentBy: UUID?,
    val sentAt: Instant?,
    val cancelRoundId: UUID?,
    val cancelReason: String?,
    val cancelRequestedBy: UUID?,
    val cancelRequestedAt: Instant?,
    val cancelledBy: UUID?,
    val cancelledAt: Instant?,
    val appliedReturnId: UUID?,
    val appliedSha256: String?,
    val appliedBy: UUID?,
    val appliedAt: Instant?,
    val createdAt: Instant,
    val createdBy: UUID,
    val version: Long,
) {
    /** A cancellation request waits for its decision (BR-ASO-027). */
    val cancelPending: Boolean get() = cancelRoundId != null && status in OPEN
}

/** `EMITIDO` and `ENVIADO`: the lot is open and holds its loans (BR-ASO-022). */
internal val OPEN = setOf("EMITIDO", "ENVIADO")

/** One return as the table holds it. */
internal class ReturnRecord(
    val id: UUID,
    val lotId: UUID,
    val fileId: UUID,
    val sha256: String,
    val reference: String,
    val date: LocalDate,
    val total: Long,
    val errorsText: String,
    val deductionsText: String,
    val actualTotal: Long?,
    val createdAt: Instant,
    val createdBy: UUID,
)

/** A deduction of a clean return: what HR took from one loan. */
internal class Deduction(
    val loanId: UUID,
    val deducted: Long,
    val reason: String?,
)

/** The reads of a lot that the lot services share. */
@Component
internal class AssociationLotStore(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
) {
    /** The lot; with [lock] `FOR NO KEY UPDATE`, with [share] `FOR SHARE`. Another company's lot, or none, is a 404. */
    fun require(
        id: UUID,
        lock: Boolean = false,
        share: Boolean = false,
    ): LotRecord =
        jdbc
            .sql(
                "SELECT id, number, month, status, rows::text AS rows, row_count, " +
                    "expected_total, file_id, sent_reference, sent_by, sent_at, " +
                    "cancel_round_id, cancel_reason, cancel_requested_by, " +
                    "cancel_requested_at, cancelled_by, cancelled_at, applied_return_id, " +
                    "applied_sha256, applied_by, applied_at, created_at, created_by, version FROM association_lot " +
                    "WHERE tenant_id = :tenant AND id = :id" +
                    if (lock) {
                        " FOR NO KEY UPDATE"
                    } else if (share) {
                        " FOR SHARE"
                    } else {
                        ""
                    },
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                LotRecord(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("month"),
                    rs.getString("status"),
                    rs.getString("rows"),
                    rs.getInt("row_count"),
                    rs.getLong("expected_total"),
                    rs.getObject("file_id", UUID::class.java),
                    rs.getString("sent_reference"),
                    rs.getObject("sent_by", UUID::class.java),
                    rs.instantOrNull("sent_at"),
                    rs.getObject("cancel_round_id", UUID::class.java),
                    rs.getString("cancel_reason"),
                    rs.getObject("cancel_requested_by", UUID::class.java),
                    rs.instantOrNull("cancel_requested_at"),
                    rs.getObject("cancelled_by", UUID::class.java),
                    rs.instantOrNull("cancelled_at"),
                    rs.getObject("applied_return_id", UUID::class.java),
                    rs.getString("applied_sha256"),
                    rs.getObject("applied_by", UUID::class.java),
                    rs.instantOrNull("applied_at"),
                    checkNotNull(rs.instantOrNull("created_at")),
                    rs.getObject("created_by", UUID::class.java),
                    rs.getLong("version"),
                )
            }.optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    /** The loan ids of a lot's frozen rows, in id order (the order every lock on them is taken in). */
    fun loanIds(lot: LotRecord): List<UUID> = json.readTree(lot.rowsText).map { UUID.fromString(it.get("loanId").asString()) }.sorted()

    /** The frozen rows as a JSON array node. */
    fun rows(lot: LotRecord): JsonNode = json.readTree(lot.rowsText)

    /** The lot's returns, oldest first. */
    fun returns(lotId: UUID): List<ReturnRecord> =
        jdbc
            .sql(
                "SELECT id, lot_id, file_id, sha256, payroll_entry_reference, " +
                    "payroll_entry_date, payroll_entry_total, errors::text AS errors, " +
                    "deductions::text AS deductions, actual_total, created_at, created_by FROM association_lot_return " +
                    "WHERE tenant_id = :tenant AND lot_id = :lot ORDER BY created_at, id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query { rs, _ ->
                ReturnRecord(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("lot_id", UUID::class.java),
                    rs.getObject("file_id", UUID::class.java),
                    rs.getString("sha256"),
                    rs.getString("payroll_entry_reference"),
                    rs.getObject("payroll_entry_date", LocalDate::class.java),
                    rs.getLong("payroll_entry_total"),
                    rs.getString("errors"),
                    rs.getString("deductions"),
                    rs.getObject("actual_total", java.lang.Long::class.java)?.toLong(),
                    checkNotNull(rs.instantOrNull("created_at")),
                    rs.getObject("created_by", UUID::class.java),
                )
            }.list()

    /** The lot's last return in time: the one an apply uses (BR-ASO-026). */
    fun lastReturn(lotId: UUID): ReturnRecord? = returns(lotId).lastOrNull()

    fun deductions(record: ReturnRecord): List<Deduction> =
        json.readTree(record.deductionsText).map {
            Deduction(
                UUID.fromString(it.get("loanId").asString()),
                it.get("deducted").asLong(),
                it
                    .get("reason")
                    ?.takeIf { r ->
                        !r.isNull
                    }?.asString(),
            )
        }

    fun errors(record: ReturnRecord): List<AssociationLotReturnError> =
        json.readTree(record.errorsText).map {
            AssociationLotReturnError(
                it
                    .get("cell")
                    ?.takeIf { c ->
                        !c.isNull
                    }?.asString(),
                it.get("code").asString(),
            )
        }

    fun clean(record: ReturnRecord): Boolean = json.readTree(record.errorsText).size() == 0

    /** A lot's summary (UC-ASO-062). */
    fun summary(lot: LotRecord) =
        AssociationLotSummaryResponse(
            lot.id,
            lot.number,
            lot.month,
            lot.status,
            lot.rowCount,
            lot.expectedTotal,
            lot.sentReference,
            lot.sentAt,
            lot.cancelPending,
            lot.appliedAt,
            lot.createdAt,
            lot.createdBy,
            lot.version,
        )

    /** The lot whole (UC-ASO-075), read in the caller's transaction. */
    fun response(id: UUID): AssociationLotResponse {
        val lot = require(id)
        val rows = json.readTree(lot.rowsText).map { row(it) }
        val returns = returns(id)
        val last = returns.lastOrNull()?.id
        val returnResponses =
            returns.map {
                val errors = json.readTree(it.errorsText)
                AssociationLotReturnResponse(
                    it.id,
                    it.lotId,
                    it.sha256,
                    it.reference,
                    it.date,
                    it.total,
                    it.actualTotal,
                    errors.size(),
                    errors.take(MAX_LISTED_ERRORS).map { e ->
                        AssociationLotReturnError(e.get("cell")?.takeIf { c -> !c.isNull }?.asString(), e.get("code").asString())
                    },
                    errors.size() == 0,
                    it.id == last,
                    it.createdAt,
                    it.createdBy,
                )
            }
        return AssociationLotResponse(
            lot.id,
            lot.number,
            lot.month,
            lot.status,
            lot.rowCount,
            lot.expectedTotal,
            lot.sentReference,
            lot.sentAt,
            lot.cancelPending,
            lot.appliedAt,
            lot.createdAt,
            lot.createdBy,
            lot.version,
            rows,
            returnResponses,
            cancel(lot),
            lot.appliedReturnId,
            lot.appliedBy,
            payments(id),
            history(id),
        )
    }

    private fun cancel(lot: LotRecord): AssociationLotCancelResponse? {
        val roundId = lot.cancelRoundId ?: return null
        val round = approvals.history(Subject(SubjectType.ASOC_LOT_CANCEL, lot.id)).firstOrNull { it.id == roundId } ?: return null
        val names = actors.namesOf(round.steps.map { it.actorId }.toSet())
        return AssociationLotCancelResponse(
            roundId,
            checkNotNull(lot.cancelReason),
            checkNotNull(lot.cancelRequestedBy),
            checkNotNull(lot.cancelRequestedAt),
            round.status.name,
            round.steps.map { AssociationLotCancelStepResponse(it.kind.name, namedPerson(it.actorId, names), it.occurredAt) },
            lot.cancelledBy,
            lot.cancelledAt,
        )
    }

    private fun payments(lotId: UUID): List<AssociationLotPaymentResponse> =
        jdbc
            .sql(
                "SELECT p.id, p.number, p.loan_id, l.loan_number, p.amount, p.interest, p.capital, p.reason, p.status " +
                    "FROM association_loan_payment p JOIN association_loan l ON l.tenant_id = p.tenant_id AND l.id = p.loan_id " +
                    "WHERE p.tenant_id = :tenant AND p.lot_id = :lot ORDER BY p.number, p.id",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query { rs, _ ->
                AssociationLotPaymentResponse(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("loan_id", UUID::class.java),
                    rs.getString("loan_number"),
                    rs.getLong("amount"),
                    rs.getLong("interest"),
                    rs.getLong("capital"),
                    rs.getString("reason"),
                    rs.getString("status"),
                )
            }.list()

    private fun history(lotId: UUID): List<AssociationLotEventResponse> {
        class Event(
            val action: String,
            val at: Instant,
            val actor: UUID,
            val flagged: Boolean,
            val detail: Map<String, Any?>,
        )
        val events =
            jdbc
                .sql(
                    "SELECT event, at, actor, flag, detail::text AS detail FROM association_log WHERE tenant_id = :tenant AND " +
                        "subject_type = 'ASSOCIATION_LOT' AND subject_id = :lot ORDER BY at DESC, id DESC",
                ).param("tenant", TenantContext.require())
                .param("lot", lotId)
                .query { rs, _ ->
                    Event(
                        rs.getString("event"),
                        checkNotNull(rs.instantOrNull("at")),
                        rs.getObject("actor", UUID::class.java),
                        rs.getBoolean("flag"),
                        json.readValue(rs.getString("detail"), MAP),
                    )
                }.list()
        val names = actors.namesOf(events.map { it.actor }.toSet())
        return events.map { AssociationLotEventResponse(it.action, it.at, namedPerson(it.actor, names), it.flagged, it.detail) }
    }

    /** A frozen row of the table's jsonb as the response. */
    fun row(node: JsonNode): AssociationLotRowResponse =
        AssociationLotRowResponse(
            UUID.fromString(node.get("loanId").asString()),
            node.get("loanNumber").asString(),
            node.get("loanVersion").asLong(),
            node.get("memberCode").asString(),
            node.get("memberName").asString(),
            node.get("product").asString(),
            node.get("instalment").asInt(),
            LocalDate.parse(node.get("dueOn").asString()),
            node.get("planned").asLong(),
            node.get("expected").asLong(),
            node
                .get("exceptionId")
                ?.takeIf { !it.isNull }
                ?.asString()
                ?.let { UUID.fromString(it) },
            node.get("opening").asLong(),
            node.get("interest").asLong(),
            node.get("arrears")?.asLong() ?: 0L,
            node.get("warnings")?.map { it.asString() } ?: emptyList(),
        )

    companion object {
        const val MAX_LISTED_ERRORS = 50
        private val MAP = object : tools.jackson.core.type.TypeReference<Map<String, Any?>>() {}
    }
}
