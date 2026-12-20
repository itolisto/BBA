package com.bbacore.association.aso

import com.bbacore.audit.api.AuditSeverity
import com.bbacore.kernel.TextFold
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What UC-ASO-071's controller read from the body. */
internal class ExceptionCommand(
    val amount: Long,
    val reason: String,
    val reference: String,
)

/** The filters of UC-ASO-073, read and checked by the controller. */
internal class ExceptionFilter(
    val statuses: List<String>,
    val loanId: UUID?,
    val dueFrom: LocalDate?,
    val dueTo: LocalDate?,
)

/**
 * UC-ASO-071, UC-ASO-072 and UC-ASO-073 (BR-ASO-028, BR-ASO-016, BR-ASO-022, BR-APR-002, BR-APR-007): an exception to a loan's next
 * instalment is requested by one person and decided by another, by the credit's route. The request moves nothing in the loan.
 *
 * Lock order (`V20261219061000__aso_collections`): the request: the loan `FOR NO KEY UPDATE`, the advisory lock `association.loan:<tenant>`
 * (`EX-`, taken before the reference is compared so two requests of two loans cannot both pass), the insert. The decision: the exception's
 * loan id read unlocked, the loan, the exception `FOR NO KEY UPDATE`, the exception's update. An open lot is read in a plain query.
 */
@Service
internal class AssociationExceptionService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val collections: AsoCollectionsStore,
    private val numbers: LoanNumbers,
    private val clock: Clock,
) {
    /** UC-ASO-071: requests the exception for the loan's next instalment, `PENDIENTE`. */
    @Transactional
    fun request(
        loanId: UUID,
        request: ExceptionCommand,
        session: CurrentSession,
    ): AssociationExceptionResponse {
        gate.require()
        val row = store.require(loanId, lock = true)
        // E4, E5, E6.
        if (row.status != VIGENTE) throw loanStatusInvalid(row, "EXCEPTION_REQUEST")
        val standing = collections.standing(row.id)
        val number = standing.standing.taken + 1
        val planRow =
            collections.planRow(row.id, number)
                ?: throw ApiException(
                    AsoErrorCode.ASO_LOAN_STATUS_INVALID,
                    mapOf("status" to row.status, "action" to "EXCEPTION_REQUEST", "reason" to "NO_INSTALMENT"),
                )
        collections.holdingLot(row.id)?.let {
            throw ApiException(
                AsoErrorCode.ASO_LOAN_IN_OPEN_LOT,
                mapOf(
                    "lotId" to it.id,
                    "number" to it.number,
                ),
            )
        }
        collections.openException(row.id, number)?.let {
            throw ApiException(
                AsoErrorCode.ASO_EXCEPTION_OPEN,
                mapOf("exceptionId" to it.id, "number" to it.number, "status" to it.status),
            )
        }
        // Step 4: the amount is below the instalment of the live plan.
        val planned = planRow.interest + planRow.capital
        if (request.amount >= planned) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("amount", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0L, "max" to planned - 1))),
            )
        }
        val exceptionNumber = numbers.next(LoanSeries.EXCEPTION)
        // E7: compared as the unique index compares (case, repeated spaces) and without the Spanish accents.
        duplicateReference(
            request.reference,
        )?.let { throw ApiException(AsoErrorCode.ASO_EXCEPTION_REFERENCE_DUPLICATE, mapOf("number" to it)) }
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        try {
            jdbc
                .sql(
                    "INSERT INTO association_instalment_exception (id, tenant_id, number, loan_id, instalment, due_on, planned, amount, " +
                        "reason, reference, status, created_at, created_by, updated_at, updated_by) VALUES (:id, " +
                        ":tenant, :number, :loan, " +
                        ":instalment, :dueOn, :planned, :amount, :reason, :reference, 'PENDIENTE', :at, :by, :at, :by)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("number", exceptionNumber)
                .param("loan", row.id)
                .param("instalment", number)
                .param("dueOn", planRow.dueOn)
                .param("planned", planned)
                .param("amount", request.amount)
                .param("reason", request.reason)
                .param("reference", request.reference)
                .param("at", now)
                .param("by", session.userId)
                .update()
        } catch (_: DuplicateKeyException) {
            // The unique indexes are the backstop of the checks above (a concurrent request of the same instalment or reference).
            throw ApiException(AsoErrorCode.ASO_EXCEPTION_REFERENCE_DUPLICATE)
        }
        journal.record(
            session.userId,
            "association_exception.request",
            SUBJECT,
            row.id,
            mapOf(
                "exceptionId" to id,
                "number" to exceptionNumber,
                "loanNumber" to row.loanNumber,
                "instalment" to number,
                "amount" to request.amount,
                "reason" to request.reason,
            ),
        )
        return get(id)
    }

    /**
     * UC-ASO-072 E1, as the credit's decisions do (`AssociationCreditService.requireDecider`): the controller asks, before it reads
     * anything, that the caller holds one of the two codes; the route's own check follows the read.
     */
    fun requireDecider(session: CurrentSession) {
        if (AsoPermissions.EXCEPTION_APPROVE !in session.permissions &&
            AsoPermissions.EXCEPTION_APPROVE_UNLIMITED !in session.permissions
        ) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to AsoPermissions.EXCEPTION_APPROVE))
        }
    }

    /** UC-ASO-072: authorises or rejects the exception by the loan's route, another person than its requester. */
    @Transactional
    fun decide(
        id: UUID,
        expectedVersion: Long,
        authorise: Boolean,
        reference: String,
        session: CurrentSession,
    ): AssociationExceptionResponse {
        gate.require()
        // The loan first (its lock is the one every move of the loan holds), so the exception's loan is read unlocked.
        val loanId =
            jdbc
                .sql("SELECT loan_id FROM association_instalment_exception WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(UUID::class.java)
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        // E1: the route's permission, from the loan's amount and the limit now in force; asked again under the lock.
        val loan0 = store.require(loanId)
        routePermission(store.route(loan0.amount), session)
        val loan = store.require(loanId, lock = true)
        val exception = lockedException(id)
        if (exception.version !=
            expectedVersion
        ) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to exception.version))
        }
        if (exception.status != "PENDIENTE") {
            throw ApiException(
                AsoErrorCode.ASO_EXCEPTION_STATUS_INVALID,
                mapOf("status" to exception.status, "action" to "DECIDE"),
            )
        }
        val standing = collections.standing(loan.id)
        if (loan.status != VIGENTE || standing.standing.taken + 1 != exception.instalment) throw loanStatusInvalid(loan, "EXCEPTION_DECIDE")
        collections.holdingLot(loan.id)?.let {
            throw ApiException(
                AsoErrorCode.ASO_LOAN_IN_OPEN_LOT,
                mapOf(
                    "lotId" to it.id,
                    "number" to it.number,
                ),
            )
        }
        val route = store.route(loan.amount)
        routePermission(route, session)
        // E4, BR-APR-002, BR-APR-007: whoever requested it does not decide it, the administrator holding the route's permission included.
        if (exception.createdBy == session.userId) {
            throw ApiException(AsoErrorCode.ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT, mapOf("action" to "DECIDE"))
        }
        val with = if (route == GERENCIA && AsoPermissions.EXCEPTION_APPROVE in session.permissions) "APPROVE" else "APPROVE_UNLIMITED"
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_instalment_exception SET status = :status, decided_by = :by, decided_at = " +
                        ":at, decided_with = :with, " +
                        "decision_reference = :reference, updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'PENDIENTE'",
                ).param("status", if (authorise) "AUTORIZADA" else "RECHAZADA")
                .param("by", session.userId)
                .param("at", now)
                .param("with", with)
                .param("reference", reference)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the exception was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_exception.decide",
            SUBJECT,
            loan.id,
            mapOf(
                "exceptionId" to id,
                "number" to exception.number,
                "loanNumber" to loan.loanNumber,
                "instalment" to exception.instalment,
                "decision" to if (authorise) "AUTORIZAR" else "RECHAZAR",
                "with" to with,
            ),
            flag = authorise,
        )
        return get(id)
    }

    /**
     * UC-ASO-077: revokes an authorised exception whose instalment is not taken, by another person than its requester (BR-ASO-028). The
     * loan's lock first, as the decision: the exception's loan is read unlocked.
     */
    @Transactional
    fun revoke(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationExceptionResponse {
        gate.require()
        val loanId =
            jdbc
                .sql("SELECT loan_id FROM association_instalment_exception WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(UUID::class.java)
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        routePermission(store.route(store.require(loanId).amount), session)
        val loan = store.require(loanId, lock = true)
        val exception = lockedException(id)
        if (exception.version !=
            expectedVersion
        ) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to exception.version))
        }
        val standing = collections.standing(loan.id)
        // E5: authorised, and not spent (its instalment is taken once the loan's counter has passed it).
        if (exception.status != "AUTORIZADA" || standing.standing.taken >= exception.instalment) {
            throw ApiException(AsoErrorCode.ASO_EXCEPTION_STATUS_INVALID, mapOf("status" to exception.status, "action" to "REVOKE"))
        }
        if (loan.status != VIGENTE) throw loanStatusInvalid(loan, "EXCEPTION_REVOKE")
        collections.holdingLot(loan.id)?.let {
            throw ApiException(AsoErrorCode.ASO_LOAN_IN_OPEN_LOT, mapOf("lotId" to it.id, "number" to it.number))
        }
        routePermission(store.route(loan.amount), session)
        // E4, BR-APR-002, BR-APR-007: whoever requested it does not revoke it, the administrator holding the route's permission included.
        if (exception.createdBy == session.userId) {
            throw ApiException(AsoErrorCode.ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT, mapOf("action" to "REVOKE"))
        }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_instalment_exception SET status = 'REVOCADA', revoked_by = :by, revoked_at = :at, " +
                        "revoke_reason = :reason, updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'AUTORIZADA'",
                ).param("by", session.userId)
                .param("at", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the exception was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_exception.revoke",
            SUBJECT,
            loan.id,
            mapOf("exceptionId" to id, "number" to exception.number, "loanNumber" to loan.loanNumber, "instalment" to exception.instalment),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return get(id)
    }

    /** The loan's exceptions, newest first, for UC-ASO-043's detail; the caller has passed the gate and the read permission. */
    fun forLoan(loanId: UUID): List<AssociationExceptionResponse> {
        val limit = store.approvalLimit()
        return jdbc
            .sql("SELECT $COLUMNS $FROM WHERE e.tenant_id = :tenant AND e.loan_id = :loan ORDER BY e.created_at DESC, e.id DESC")
            .param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ -> map(rs, limit) }
            .list()
    }

    /** UC-ASO-073: the queue, pending first. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ExceptionFilter,
    ): AssociationExceptionListResponse {
        gate.require()
        val conditions = mutableListOf("e.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += filter.statuses.indices.joinToString(", ", "e.status IN (", ")") { ":status$it" }
            filter.statuses.forEachIndexed { index, value -> params["status$index"] = value }
        }
        filter.loanId?.let {
            conditions += "e.loan_id = :loan"
            params["loan"] = it
        }
        filter.dueFrom?.let {
            conditions += "e.due_on >= :dueFrom"
            params["dueFrom"] = it
        }
        filter.dueTo?.let {
            conditions += "e.due_on <= :dueTo"
            params["dueTo"] = it
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "status" -> STATUS_RANK
                        "dueOn" -> "e.due_on"
                        "number" -> "e.number"
                        "amount" -> "e.amount"
                        "loanNumber" -> "l.loan_number"
                        "memberName" -> "m.name"
                        "createdAt" -> "e.created_at"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", e.id"
        val limit = store.approvalLimit()
        val rows =
            jdbc
                .sql("SELECT $COLUMNS $FROM WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> map(rs, limit) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) $FROM WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return AssociationExceptionListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    // ---------------------------------------------------------------------------------------------------------------

    private class Locked(
        val number: String,
        val instalment: Int,
        val status: String,
        val createdBy: UUID,
        val version: Long,
    )

    /** The exception `FOR NO KEY UPDATE`, after its loan. */
    private fun lockedException(id: UUID): Locked =
        jdbc
            .sql(
                "SELECT number, instalment, status, created_by, version FROM association_instalment_exception " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    rs.getString("number"),
                    rs.getInt("instalment"),
                    rs.getString("status"),
                    rs.getObject("created_by", UUID::class.java),
                    rs.getLong("version"),
                )
            }.optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    /**
     * BR-ASO-016, BR-ASO-028: the route's permission the caller must hold: a loan up to the limit takes either code, a loan above it (or
     * any loan while the limit is 0) only `association_exception.approve_unlimited`. Answers the permission the refusal names.
     */
    private fun routePermission(
        route: String,
        session: CurrentSession,
    ): String {
        val allowed =
            if (route == GERENCIA) {
                AsoPermissions.EXCEPTION_APPROVE in session.permissions || AsoPermissions.EXCEPTION_APPROVE_UNLIMITED in session.permissions
            } else {
                AsoPermissions.EXCEPTION_APPROVE_UNLIMITED in session.permissions
            }
        val code = if (route == GERENCIA) AsoPermissions.EXCEPTION_APPROVE else AsoPermissions.EXCEPTION_APPROVE_UNLIMITED
        if (!allowed) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to code))
        return code
    }

    private fun duplicateReference(reference: String): String? =
        jdbc
            .sql(
                "SELECT number FROM association_instalment_exception WHERE tenant_id = :tenant AND " +
                    TextFold.sql("regexp_replace(reference, '[[:space:]]+', ' ', 'g')") + " = " +
                    TextFold.sql("regexp_replace(CAST(:reference AS text), '[[:space:]]+', ' ', 'g')") + " ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("reference", reference)
            .query(String::class.java)
            .optional()
            .orElse(null)

    private fun get(id: UUID): AssociationExceptionResponse {
        val limit = store.approvalLimit()
        return jdbc
            .sql("SELECT $COLUMNS $FROM WHERE e.tenant_id = :tenant AND e.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> map(rs, limit) }
            .single()
    }

    private fun map(
        rs: java.sql.ResultSet,
        limit: Long,
    ): AssociationExceptionResponse {
        val status = rs.getString("status")
        return AssociationExceptionResponse(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            loanId = rs.getObject("loan_id", UUID::class.java),
            loanNumber = rs.getString("loan_number"),
            memberName = rs.getString("member_name"),
            instalment = rs.getInt("instalment"),
            dueOn = rs.getObject("due_on", LocalDate::class.java),
            planned = rs.getLong("planned"),
            amount = rs.getLong("amount"),
            reason = rs.getString("reason"),
            reference = rs.getString("reference"),
            status = status,
            route = if (status == "PENDIENTE") (if (rs.getLong("loan_amount") <= limit) GERENCIA else JUNTA) else null,
            decidedBy = rs.getObject("decided_by", UUID::class.java),
            decidedAt = rs.instantOrNull("decided_at"),
            decidedWith = rs.getString("decided_with"),
            decisionReference = rs.getString("decision_reference"),
            revokedBy = rs.getObject("revoked_by", UUID::class.java),
            revokedAt = rs.instantOrNull("revoked_at"),
            revokeReason = rs.getString("revoke_reason"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            version = rs.getLong("version"),
        )
    }

    private companion object {
        const val VIGENTE = "VIGENTE"
        const val GERENCIA = "GERENCIA"
        const val JUNTA = "JUNTA"
        const val SUBJECT = "ASSOCIATION_LOAN"
        const val STATUS_RANK =
            "CASE e.status WHEN 'PENDIENTE' THEN 0 WHEN 'AUTORIZADA' THEN 1 WHEN 'RECHAZADA' THEN 2 ELSE 3 END"
        const val COLUMNS =
            "e.id, e.number, e.loan_id, l.loan_number, m.name AS member_name, l.amount AS loan_amount, e.instalment, " +
                "e.due_on, e.planned, " +
                "e.amount, e.reason, e.reference, e.status, e.decided_by, e.decided_at, e.decided_with, e.decision_reference, " +
                "e.revoked_by, e.revoked_at, e.revoke_reason, e.created_at, e.created_by, e.version"
        const val FROM =
            "FROM association_instalment_exception e JOIN association_loan l ON l.tenant_id = e.tenant_id AND l.id = e.loan_id " +
                "JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id"
    }
}
