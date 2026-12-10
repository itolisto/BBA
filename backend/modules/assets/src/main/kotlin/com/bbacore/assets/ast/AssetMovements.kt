package com.bbacore.assets.ast

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.EntryState
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@Schema(description = "Where an asset is, or goes: a branch, a cost centre and a custodian (UC-AST-012)")
internal data class MovementLocation(
    val branch: AstRef?,
    val costCenter: AstRef?,
    @field:Schema(description = "Null: none (origin), or the asset keeps its own (a transfer's destination)") val custodian: String?,
)

@Schema(description = "The asset a movement concerns: its id, code and description")
internal data class MovementAsset(
    val id: UUID,
    val code: String,
    val description: String,
)

@Schema(description = "An asset's movement (UC-AST-011..014, BR-AST-014, BR-AST-016)")
internal data class FixedAssetMovementResponse(
    val id: UUID,
    @field:Schema(description = "`MAF-YYYY-NNNNNN` (BR-NUM-002)") val code: String,
    val asset: MovementAsset,
    @field:Schema(allowableValues = ["TRASLADO", "BAJA", "VENTA"]) val kind: String,
    @field:Schema(allowableValues = ["PENDIENTE", "APROBADO", "RECHAZADO", "ANULADO", "APLICADO", "CANCELADO"]) val status: String,
    val reason: String,
    @field:Schema(description = "The asset's location and custodian when the movement was requested") val from: MovementLocation,
    @field:Schema(description = "A transfer's destination") val to: MovementLocation?,
    @field:Schema(description = "A write-off's cause, its day and its amounts (BR-AST-015)") val writeOff: MovementWriteOff?,
    @field:Schema(description = "A sale authorisation's price, its last day, and the sale that used it (BR-AST-017, slice 19c)")
    val sale: MovementSale?,
    val requestedBy: UUID,
    val requestedByName: String?,
    val requestedAt: Instant,
    val decidedBy: UUID?,
    val decidedByName: String?,
    val decidedAt: Instant?,
    val rejectReason: String?,
    @field:Schema(description = "An approval's business date: the day the asset moved or left") val effectiveDate: LocalDate?,
    val voidReason: String?,
    val voidedBy: UUID?,
    val voidedByName: String?,
    val voidedAt: Instant?,
    @field:Schema(description = "Whether the session may approve or reject it now (a `PENDIENTE` movement only)") val mayDecide: Boolean,
    @field:Schema(
        allowableValues = ["REQUESTER", "PERMISSION"],
        description =
            "Why the session may not decide a `PENDIENTE` movement, void an `APROBADO` write-off or cancel an `APROBADO` sale " +
                "authorisation: its requester (BR-APR-002, BR-APR-007), or without `fixed_asset.move`",
    )
    val barredReason: String?,
    @field:Schema(description = "Whether the session may void it now (an `APROBADO` write-off only, UC-AST-015)") val mayVoid: Boolean,
    @field:Schema(description = "Whether the session may cancel it now (an `APROBADO` sale authorisation nobody used, UC-AST-016)")
    val mayCancel: Boolean,
    val version: Long,
)

@Schema(description = "A write-off's entry (ADR-0016): its number and state, and its reversal once voided")
internal data class MovementEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val status: String,
    val reversalNumber: String?,
)

@Schema(description = "A write-off's own fields (BR-AST-015): the amounts and the entry once approved")
internal data class MovementWriteOff(
    @field:Schema(allowableValues = ["ROBO", "EXTRAVIO", "INSERVIBLE", "OTRO"]) val cause: String,
    @field:Schema(description = "The day it occurred, for information") val occurredOn: LocalDate,
    val evidenceReference: String?,
    @field:Schema(description = "Cents; null until approved") val cost: Long?,
    @field:Schema(description = "Cents: the opening amount plus the live depreciation; null until approved") val accumulated: Long?,
    @field:Schema(description = "Cents: cost - accumulated; null until approved") val bookValue: Long?,
    val entry: MovementEntryRef?,
)

@Schema(
    description =
        "A sale authorisation (BR-AST-017): the lowest unit price it allows (cents, IVA included), its last day once approved, and " +
            "once a sale invoice has used it the sale, the amounts of the disposal and its entry",
)
internal data class MovementSale(
    @field:Schema(description = "Cents, IVA included: the lowest unit price the sale may ask") val price: Long,
    @field:Schema(description = "Once approved: the last day of the month after the approval, the last day a sale may use it")
    val authorizedUntil: LocalDate?,
    val saleId: UUID?,
    @field:Schema(description = "`VTA-YYYY-NNNNNN` of the sale that used it") val saleNumber: String?,
    val saleDate: LocalDate?,
    @field:Schema(description = "The sale's line that sold the asset") val saleLineNo: Int?,
    @field:Schema(description = "Cents; null until a sale uses it") val cost: Long?,
    @field:Schema(description = "Cents: the opening amount plus the live depreciation; null until a sale uses it") val accumulated: Long?,
    @field:Schema(description = "Cents: cost - accumulated; null until a sale uses it") val bookValue: Long?,
    @field:Schema(description = "The disposal entry `BAJ`; null until a sale uses it") val entry: MovementEntryRef?,
)

@Schema(description = "A movement as UC-AST-002 and UC-AST-003 mark a waiting one: its id, code and kind")
internal data class PendingMovementRef(
    val id: UUID,
    val code: String,
    @field:Schema(allowableValues = ["TRASLADO", "BAJA", "VENTA"]) val kind: String,
)

@Schema(description = "The body of UC-AST-011: a movement requested")
internal data class FixedAssetMovementRequest(
    @field:Schema(format = "uuid") val assetId: UUID,
    @field:Schema(allowableValues = ["TRASLADO", "BAJA", "VENTA"]) val kind: String,
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(format = "uuid", description = "A transfer's branch") val toBranchId: UUID?,
    @field:Schema(format = "uuid", description = "A transfer's cost centre") val toCostCenterId: UUID?,
    @field:Schema(maxLength = 100, description = "A transfer's, optional: absent, the asset keeps its custodian") val toCustodian: String?,
    @field:Schema(allowableValues = ["ROBO", "EXTRAVIO", "INSERVIBLE", "OTRO"], description = "A write-off's") val cause: String?,
    @field:Schema(description = "A write-off's: the day it occurred, not after today") val occurredOn: LocalDate?,
    @field:Schema(maxLength = 100, description = "A write-off's; required for ROBO and EXTRAVIO") val evidenceReference: String?,
    @field:Schema(description = "A sale authorisation's: the lowest unit price, cents, IVA included") val price: Long?,
)

@Schema(description = "The body of UC-AST-015: the void's reason")
internal data class FixedAssetMovementVoidRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

@Schema(description = "The body of UC-AST-016: the cancellation's reason")
internal data class FixedAssetMovementCancelRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

@Schema(description = "The body of UC-AST-014: the rejection's reason")
internal data class FixedAssetMovementRejectRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** UC-AST-011's body, parsed. */
internal class MovementInput(
    val assetId: UUID,
    val kind: String,
    val reason: String,
    val toBranchId: UUID?,
    val toCostCenterId: UUID?,
    val toCustodian: String?,
    val cause: String? = null,
    val occurredOn: LocalDate? = null,
    val evidenceReference: String? = null,
    val price: Long? = null,
)

/** UC-AST-012's filters. */
internal class MovementFilter(
    val kinds: Set<String> = emptySet(),
    val statuses: Set<String> = emptySet(),
    val assetId: UUID? = null,
    val branchId: UUID? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

/**
 * UC-AST-011..015 (BR-AST-014..016, BR-AST-018; slice 19b): an asset's movement, requested by a holder of `fixed_asset.move` and
 * approved or rejected in one step by another (a `FIXED_ASSET_MOVEMENT` round; the engine bars the requester, BR-APR-002). A transfer
 * moves the asset; a write-off posts its entry `BAJ` and sets the asset `BAJA`, and is voided by another person than its requester
 * (UC-AST-015, BR-APR-007); a sale authorisation (slice 19c, `VENTA`) moves nothing and posts nothing when approved, a sale invoice
 * uses it through [AssetSales] (BR-AST-017). Plain SQL over `fixed_asset_movement` (`V20261209002000__ast_fixed_asset_movement.sql`,
 * `V20261209002200__ast_fixed_asset_write_off.sql`), whose guards refuse what this class refuses first. Lock order: for a write-off's
 * approval the depreciation's advisory lock first (as a run's generation and void take it); then the asset `FOR NO KEY UPDATE`, then
 * the movement `FOR UPDATE`, then the dimension values `FOR SHARE` or the ledger's posting (UseCase-AST.md, "Lock order").
 */
@Service
internal class AssetMovementService(
    private val jdbc: JdbcClient,
    private val reader: AssetMovementReader,
    private val dimensions: Dimensions,
    private val numbers: NumberSequences,
    private val approvals: Approvals,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val queue: DepreciationQueue,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-AST-011. */
    @Transactional
    fun request(
        input: MovementInput,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        val asset = lockAsset(input.assetId) ?: throw notFound() // E3
        if (asset.status != ACTIVO) throw ApiException(AstErrorCode.AST_ASSET_STATUS_INVALID, mapOf("status" to asset.status)) // E4
        val today = BusinessDate.today(clock)
        reader.pendingOf(asset.id, today)?.let { throw pending(it) } // E5 (BR-AST-016: an authorisation of a sale in force counts)
        if (input.kind == TRASLADO) {
            val toBranch = checkNotNull(input.toBranchId)
            val toCenter = checkNotNull(input.toCostCenterId)
            // E6: the destination's values, read shared so none is inactivated under the request.
            checkDestination(toBranch, toCenter)
            // E7 (BR-AST-014): somewhere other than where the asset is.
            if (toBranch == asset.branchId && toCenter == asset.costCenterId) throw ApiException(AstErrorCode.AST_TRANSFER_SAME_LOCATION)
        } else if (input.kind == BAJA && checkNotNull(input.occurredOn).isAfter(today)) {
            // E8 (BR-AST-015): a write-off occurred on or before the day it is requested.
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(OCCURRED_ON, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))),
            )
        }

        val now = clock.instant()
        val code = numbers.next(MAF, today.year)
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.FIXED_ASSET_MOVEMENT, id), session.userId)
        try {
            jdbc
                .sql(
                    "INSERT INTO fixed_asset_movement (id, tenant_id, code, asset_id, kind, reason, round_id, requested_by, " +
                        "requested_at, from_branch_id, from_cost_center_id, from_custodian, to_branch_id, to_cost_center_id, " +
                        "to_custodian, cause, occurred_on, evidence_reference, price, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :code, :asset, :kind, :reason, :round, :user, :now, :fromBranch, :fromCenter, " +
                        ":fromCustodian, :toBranch, :toCenter, :toCustodian, :cause, :occurredOn, :evidence, :price, :now, :user, " +
                        ":now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("code", code)
                .param("asset", asset.id)
                .param("kind", input.kind)
                .param("reason", input.reason)
                .param("round", round.id)
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .param("fromBranch", asset.branchId)
                .param("fromCenter", asset.costCenterId)
                .param("fromCustodian", asset.custodian)
                .param("toBranch", input.toBranchId)
                .param("toCenter", input.toCostCenterId)
                .param("toCustodian", input.toCustodian)
                .param("cause", input.cause)
                .param("occurredOn", input.occurredOn)
                .param("evidence", input.evidenceReference)
                .param("price", input.price)
                .update()
        } catch (_: DuplicateKeyException) {
            // The asset's lock orders two requests, so this is a backstop: fixed_asset_movement_pending_uq.
            throw pending(checkNotNull(reader.pendingOf(asset.id, today)))
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.request",
                entityType = ENTITY,
                entityId = id,
                after =
                    buildMap {
                        put("code", code)
                        put("assetId", asset.id.toString())
                        put("assetCode", asset.code)
                        put("kind", input.kind)
                        put("reason", input.reason)
                        put("fromBranchId", asset.branchId.toString())
                        put("fromCostCenterId", asset.costCenterId.toString())
                        input.toBranchId?.let { put("toBranchId", it.toString()) }
                        input.toCostCenterId?.let { put("toCostCenterId", it.toString()) }
                        input.toCustodian?.let { put("toCustodian", it) }
                        input.cause?.let { put("cause", it) }
                        input.occurredOn?.let { put("occurredOn", it.toString()) }
                        input.evidenceReference?.let { put("evidenceReference", it) }
                        input.price?.let { put("price", it) }
                    },
            ),
        )
        return reader.get(id, session)
    }

    /**
     * UC-AST-013: the round approved by the engine (which refuses the requester, E5); a transfer moves the asset today, a write-off
     * posts its entry today and sets the asset `BAJA` (BR-AST-015).
     */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        val (movement, asset) = lockBoth(id, expectedVersion, PENDIENTE)
        approvals.approve(movement.roundId, session.userId) // E5
        if (movement.kind == BAJA) return writeOff(id, movement, asset, session)
        if (movement.kind == VENTA) return authorizeSale(id, movement, asset, session)
        // E6: the destination still active, read shared until the commit.
        checkDestination(checkNotNull(movement.toBranchId), checkNotNull(movement.toCostCenterId))
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        decide(id, APROBADO, session, now, rejectReason = null, effectiveDate = today)
        // The asset after its movement (BR-AST-014): the guard proves it is the approved movement's, applied once.
        val custodian = movement.toCustodian ?: asset.custodian
        val updated =
            jdbc
                .sql(
                    "UPDATE fixed_asset SET branch_id = :branch, cost_center_id = :center, custodian = :custodian, " +
                        "last_movement_id = :movement, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("branch", movement.toBranchId)
                .param("center", movement.toCostCenterId)
                .param("custodian", custodian)
                .param("movement", id)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", asset.id)
                .param("version", asset.version)
                .update()
        check(updated == 1) { "the asset was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.approve",
                entityType = ENTITY,
                entityId = id,
                before =
                    buildMap {
                        put("code", movement.code)
                        put("status", PENDIENTE)
                        put("branchId", asset.branchId.toString())
                        put("costCenterId", asset.costCenterId.toString())
                        asset.custodian?.let { put("custodian", it) }
                    },
                after =
                    buildMap {
                        put("code", movement.code)
                        put("status", APROBADO)
                        put("kind", movement.kind)
                        put("assetId", asset.id.toString())
                        put("assetCode", asset.code)
                        put("branchId", movement.toBranchId.toString())
                        put("costCenterId", movement.toCostCenterId.toString())
                        custodian?.let { put("custodian", it) }
                        put("effectiveDate", today.toString())
                        put("requestedBy", movement.requestedBy.toString())
                    },
            ),
        )
        return reader.get(id, session)
    }

    /**
     * UC-AST-013 for a sale authorisation (BR-AST-017, slice 19c): decided `APROBADO` with the business date of the approval, in
     * force through the last day of the month after it (`authorized_until`, stored, never read from the clock again). It moves
     * nothing and posts nothing: the asset stays `ACTIVO` and keeps depreciating until a sale invoice uses the authorisation
     * (`FixedAssetSales.sold`).
     */
    private fun authorizeSale(
        id: UUID,
        movement: LockedMovement,
        asset: LockedAsset,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        val until = YearMonth.from(today).plusMonths(1).atEndOfMonth()
        jdbc
            .sql(
                "UPDATE fixed_asset_movement SET status = 'APROBADO', decided_by = :user, decided_at = :now, effective_date = :today, " +
                    "authorized_until = :until, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("today", today)
            .param("until", until)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.approve",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("code" to movement.code, "status" to PENDIENTE),
                after =
                    mapOf(
                        "code" to movement.code,
                        "status" to APROBADO,
                        "kind" to VENTA,
                        "assetId" to asset.id.toString(),
                        "assetCode" to asset.code,
                        "effectiveDate" to today.toString(),
                        "authorizedUntil" to until.toString(),
                        "requestedBy" to movement.requestedBy.toString(),
                    ),
            ),
        )
        return reader.get(id, session)
    }

    /**
     * UC-AST-013 for a write-off (BR-AST-015, BR-AST-018): every open month through today's that needs the asset's depreciation has
     * a live one (E10); its amounts under the asset's lock; its entry `BAJ` dated today; the movement decided with them; the asset
     * `BAJA`. The depreciation's advisory lock is held (taken in [lockBoth]), so no run generates or voids meanwhile.
     */
    private fun writeOff(
        id: UUID,
        movement: LockedMovement,
        asset: LockedAsset,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        val today = BusinessDate.today(clock)
        queue.firstWaiting(asset.id, YearMonth.from(today))?.let { (year, month) ->
            throw ApiException(AstErrorCode.AST_DEPRECIATION_INCOMPLETE, mapOf("year" to year, "month" to month)) // E10
        }
        val figures = figures(asset.id)
        val bookValue = figures.cost - figures.accumulated
        val loss =
            if (bookValue > 0) {
                systemAccounts.accountFor(ASSET_WRITE_OFF)
                    ?: throw ApiException(AstErrorCode.AST_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ASSET_WRITE_OFF)) // E11
            } else {
                null
            }
        val line = { debit: Long, credit: Long, account: UUID ->
            PostingLine(
                accountId = account,
                debit = debit,
                credit = credit,
                branchId = asset.branchId,
                costCenterId = asset.costCenterId,
                businessLineId = figures.businessLineId,
            )
        }
        val lines =
            listOfNotNull(
                figures.accumulated.takeIf { it > 0 }?.let { line(it, 0, figures.accumulatedAccountId) },
                loss?.let { line(bookValue, 0, it) },
                line(0, figures.cost, figures.assetAccountId),
            )
        // E12: the ledger's own refusals (JRN_PERIOD_CLOSED, JRN_ACCOUNT_INACTIVE, JRN_LINE_DIMENSION_REQUIRED...).
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.FIXED_ASSET_MOVEMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = BAJ,
                    date = today,
                    concept = "Baja de activo fijo ${asset.code}",
                    reference = movement.code,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        val now = clock.instant()
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "UPDATE fixed_asset_movement SET status = 'APROBADO', decided_by = :user, decided_at = :now, effective_date = :today, " +
                    "cost = :cost, accumulated = :accumulated, book_value = :bookValue, entry_id = :entry, updated_at = :now, " +
                    "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id",
            ).param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("today", today)
            .param("cost", figures.cost)
            .param("accumulated", figures.accumulated)
            .param("bookValue", bookValue)
            .param("entry", entry.id)
            .param("tenant", tenant)
            .param("id", id)
            .update()
        val updated =
            jdbc
                .sql(
                    "UPDATE fixed_asset SET status = 'BAJA', disposed_on = :today, last_movement_id = :movement, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("today", today)
                .param("movement", id)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", asset.id)
                .param("version", asset.version)
                .update()
        check(updated == 1) { "the asset was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.approve",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("code" to movement.code, "status" to PENDIENTE, "assetStatus" to ACTIVO),
                after =
                    mapOf(
                        "code" to movement.code,
                        "status" to APROBADO,
                        "kind" to BAJA,
                        "assetId" to asset.id.toString(),
                        "assetCode" to asset.code,
                        "assetStatus" to BAJA,
                        "effectiveDate" to today.toString(),
                        "cost" to figures.cost,
                        "accumulated" to figures.accumulated,
                        "bookValue" to bookValue,
                        "entry" to entry.number,
                        "requestedBy" to movement.requestedBy.toString(),
                    ),
            ),
        )
        return reader.get(id, session)
    }

    /** UC-AST-014: the round rejected by the engine with [reason] (which refuses the requester, E5); the asset unchanged. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        val (movement, asset) = lockBoth(id, expectedVersion, PENDIENTE)
        approvals.reject(movement.roundId, session.userId, reason) // E5
        decide(id, RECHAZADO, session, clock.instant(), rejectReason = reason, effectiveDate = null)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to movement.code, "status" to PENDIENTE),
                after =
                    mapOf(
                        "code" to movement.code,
                        "status" to RECHAZADO,
                        "kind" to movement.kind,
                        "assetId" to asset.id.toString(),
                        "assetCode" to asset.code,
                        "reason" to reason,
                        "requestedBy" to movement.requestedBy.toString(),
                    ),
            ),
        )
        return reader.get(id, session)
    }

    /**
     * UC-AST-015 (provisional id; the user's revision of the 19b list's point 5, 2026-12-08): an approved write-off voided with
     * [reason] by another person than its requester (E4, BR-APR-007); its entry reversed on its date (E5: `JRN_PERIOD_CLOSED` once
     * its month is closed); the asset `ACTIVO` again, so its month's depreciation run may be voided again (BR-AST-011).
     */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        lockDepreciation(jdbc) // BR-AST-019: the company's depreciation first, before any asset, as a run's generation takes it
        val (movement, asset) = lockBoth(id, expectedVersion, APROBADO)
        if (movement.kind != BAJA) {
            throw ApiException(AstErrorCode.AST_MOVEMENT_STATUS_INVALID, mapOf("status" to movement.status, "kind" to movement.kind))
        }
        refuseVoidByAuthor(DocumentType.FIXED_ASSET_MOVEMENT, movement.requestedBy, session.userId) // E4
        // E8 (BR-AST-019): not while a later month's run skipped the asset; that run is voided first, latest month first. No database
        // guard: it would also refuse the certifier's rejection of an asset sale, which cannot refuse (user, 2026-12-10).
        queue.skippedRun(asset.id)?.let { (year, month) ->
            throw ApiException(AstErrorCode.AST_LATER_RUN_SKIPPED, mapOf("year" to year, "month" to month, "code" to asset.code))
        }
        val voided = postings.voidFor(DocumentRef(DocumentType.FIXED_ASSET_MOVEMENT, id), reason, session.userId) // E5
        val now = clock.instant().toSqlTimestamp()
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "UPDATE fixed_asset_movement SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id",
            ).param("reason", reason)
            .param("now", now)
            .param("user", session.userId)
            .param("tenant", tenant)
            .param("id", id)
            .update()
        val updated =
            jdbc
                .sql(
                    "UPDATE fixed_asset SET status = 'ACTIVO', disposed_on = NULL, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", now)
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", asset.id)
                .param("version", asset.version)
                .update()
        check(updated == 1) { "the asset was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.void",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("code" to movement.code, "status" to APROBADO, "assetStatus" to BAJA),
                after =
                    mapOf(
                        "code" to movement.code,
                        "status" to ANULADO,
                        "assetId" to asset.id.toString(),
                        "assetCode" to asset.code,
                        "assetStatus" to ACTIVO,
                        "reason" to reason,
                        "reversal" to voided.firstOrNull()?.reversalNumber,
                        "requestedBy" to movement.requestedBy.toString(),
                    ),
            ),
        )
        return reader.get(id, session)
    }

    /**
     * UC-AST-016 (slice 19c; the user's decision of 2026-12-09): an approved sale authorisation nobody used is cancelled with
     * [reason] by another holder of `fixed_asset.move` than its requester (E4); it no longer counts as a movement waiting, so the
     * asset is free again (BR-AST-016). Nothing is posted and the asset does not change.
     */
    @Transactional
    fun cancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): FixedAssetMovementResponse {
        val (movement, asset) = lockBoth(id, expectedVersion, APROBADO)
        if (movement.kind != VENTA) {
            throw ApiException(AstErrorCode.AST_MOVEMENT_STATUS_INVALID, mapOf("status" to movement.status, "kind" to movement.kind))
        }
        refuseVoidByAuthor(DocumentType.FIXED_ASSET_MOVEMENT, movement.requestedBy, session.userId) // E4
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE fixed_asset_movement SET status = 'CANCELADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND status = 'APROBADO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .update()
        check(updated == 1) { "the movement was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset_movement.cancel",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("code" to movement.code, "status" to APROBADO),
                after =
                    mapOf(
                        "code" to movement.code,
                        "status" to CANCELADO,
                        "assetId" to asset.id.toString(),
                        "assetCode" to asset.code,
                        "reason" to reason,
                        "requestedBy" to movement.requestedBy.toString(),
                    ),
            ),
        )
        return reader.get(id, session)
    }

    /** The destination's branch and cost centre, read `FOR SHARE`: unknown or inactive is a field error (UC-AST-011 E6, UC-AST-013 E6). */
    private fun checkDestination(
        branchId: UUID,
        costCenterId: UUID,
    ) {
        val found =
            dimensions.findAll(
                mapOf(DimensionKind.BRANCH to listOf(branchId), DimensionKind.COST_CENTER to listOf(costCenterId)),
                forShare = true,
            )
        val errors = mutableListOf<FieldError>()
        listOf(
            Triple(DimensionKind.BRANCH, branchId, TO_BRANCH_ID),
            Triple(DimensionKind.COST_CENTER, costCenterId, TO_COST_CENTER_ID),
        ).forEach { (kind, valueId, field) ->
            val value = found[kind]?.get(valueId)
            when {
                value == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                !value.active -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /** What a write-off posts (BR-AST-015), read under the asset's lock. */
    private class WriteOffFigures(
        val cost: Long,
        val accumulated: Long,
        val assetAccountId: UUID,
        val accumulatedAccountId: UUID,
        val businessLineId: UUID?,
    )

    private fun figures(assetId: UUID): WriteOffFigures =
        jdbc
            .sql(
                "SELECT a.cost, a.opening_accumulated + ${DepreciationQueue.LIVE} AS accumulated, a.asset_account_id, " +
                    "k.accumulated_account_id, a.business_line_id FROM fixed_asset a " +
                    "JOIN fixed_asset_class k ON k.tenant_id = a.tenant_id AND k.id = a.class_id WHERE a.tenant_id = :tenant AND a.id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", assetId)
            .query { rs, _ ->
                WriteOffFigures(
                    cost = rs.getLong("cost"),
                    accumulated = rs.getLong("accumulated"),
                    assetAccountId = rs.getObject("asset_account_id", UUID::class.java),
                    accumulatedAccountId = rs.getObject("accumulated_account_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                )
            }.single()

    private class LockedAsset(
        val id: UUID,
        val code: String,
        val status: String,
        val branchId: UUID?,
        val costCenterId: UUID?,
        val custodian: String?,
        val version: Long,
    )

    private class LockedMovement(
        val code: String,
        val kind: String,
        val status: String,
        val roundId: UUID,
        val requestedBy: UUID,
        val toBranchId: UUID?,
        val toCostCenterId: UUID?,
        val toCustodian: String?,
        val version: Long,
    )

    private fun lockAsset(id: UUID): LockedAsset? =
        jdbc
            .sql(
                "SELECT id, code, status, branch_id, cost_center_id, custodian, version FROM fixed_asset " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                LockedAsset(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("code"),
                    status = rs.getString("status"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                    custodian = rs.getString("custodian"),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /**
     * For a pending write-off's decision the depreciation's advisory lock first; then the movement's asset `FOR NO KEY UPDATE`, then
     * the movement `FOR UPDATE`; E3 (404), E4 (412), and the movement in [expected] status else `AST_MOVEMENT_STATUS_INVALID`.
     */
    private fun lockBoth(
        id: UUID,
        expectedVersion: Long,
        expected: String,
    ): Pair<LockedMovement, LockedAsset> {
        val (assetId, kind) =
            jdbc
                .sql("SELECT asset_id, kind FROM fixed_asset_movement WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> rs.getObject("asset_id", UUID::class.java) to rs.getString("kind") }
                .optional()
                .orElseThrow { notFound() }
        // A kind never changes. A write-off's approval reads the asset's depreciation (BR-AST-018), so no run moves meanwhile.
        if (kind == BAJA && expected == PENDIENTE) lockDepreciation(jdbc)
        val asset = checkNotNull(lockAsset(assetId)) { "a foreign key" }
        val movement =
            jdbc
                .sql(
                    "SELECT code, kind, status, round_id, requested_by, to_branch_id, to_cost_center_id, to_custodian, version " +
                        "FROM fixed_asset_movement WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    LockedMovement(
                        code = rs.getString("code"),
                        kind = rs.getString("kind"),
                        status = rs.getString("status"),
                        roundId = rs.getObject("round_id", UUID::class.java),
                        requestedBy = rs.getObject("requested_by", UUID::class.java),
                        toBranchId = rs.getObject("to_branch_id", UUID::class.java),
                        toCostCenterId = rs.getObject("to_cost_center_id", UUID::class.java),
                        toCustodian = rs.getString("to_custodian"),
                        version = rs.getLong("version"),
                    )
                }.single()
        if (movement.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to movement.version))
        }
        if (movement.status != expected) {
            throw ApiException(AstErrorCode.AST_MOVEMENT_STATUS_INVALID, mapOf("status" to movement.status))
        }
        return movement to asset
    }

    @Suppress("LongParameterList")
    private fun decide(
        id: UUID,
        status: String,
        session: CurrentSession,
        now: Instant,
        rejectReason: String?,
        effectiveDate: LocalDate?,
    ) {
        jdbc
            .sql(
                "UPDATE fixed_asset_movement SET status = :status, decided_by = :user, decided_at = :now, reject_reason = :rejectReason, " +
                    "effective_date = :effective, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("status", status)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("rejectReason", rejectReason)
            .param("effective", effectiveDate)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
    }

    private fun pending(ref: PendingMovementRef) =
        ApiException(AstErrorCode.AST_MOVEMENT_PENDING, mapOf("movementId" to ref.id.toString(), "code" to ref.code))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "fixed_asset_movement"
        const val MAF = "MAF"
        const val BAJ = "BAJ"
        const val ASSET_WRITE_OFF = "ASSET_WRITE_OFF"
        const val ACTIVO = "ACTIVO"
        const val PENDIENTE = "PENDIENTE"
        const val APROBADO = "APROBADO"
        const val RECHAZADO = "RECHAZADO"
        const val ANULADO = "ANULADO"
        const val CANCELADO = "CANCELADO"
        const val TRASLADO = "TRASLADO"
        const val BAJA = "BAJA"
        const val VENTA = "VENTA"
        const val TO_BRANCH_ID = "toBranchId"
        const val TO_COST_CENTER_ID = "toCostCenterId"
        const val OCCURRED_ON = "occurredOn"
    }
}

/**
 * The reads of movements: UC-AST-012's list, one movement as UC-AST-011, 013 and 014 answer it, an asset's movements for UC-AST-003
 * and its waiting one (BR-AST-016). Each joins org's branch and cost centre for their codes and names.
 */
@Component
internal class AssetMovementReader(
    private val jdbc: JdbcClient,
    private val actors: ActorDirectory,
    private val postings: Postings,
) {
    /** UC-AST-012: offset paging with a total, sorted by [ListRequest.sort] (`requestedAt`, `code`), then the id. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: MovementFilter,
        session: CurrentSession,
    ): ListResponse<FixedAssetMovementResponse> {
        val conditions = mutableListOf("m.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.kinds.isNotEmpty()) {
            conditions += "m.kind IN (:kinds)"
            params["kinds"] = filter.kinds.toList()
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "m.status IN (:statuses)"
            params["statuses"] = filter.statuses.toList()
        }
        filter.assetId?.let {
            conditions += "m.asset_id = :assetId"
            params["assetId"] = it
        }
        filter.branchId?.let {
            conditions += "(m.from_branch_id = :branchId OR m.to_branch_id = :branchId)"
            params["branchId"] = it
        }
        // The request's business date (America/Guatemala): from the start of [from] to the end of [to].
        filter.from?.let {
            conditions += "m.requested_at >= :fromAt"
            params["fromAt"] = it.atStartOfDay(BusinessDate.ZONE).toInstant().toSqlTimestamp()
        }
        filter.to?.let {
            conditions += "m.requested_at < :toAt"
            params["toAt"] =
                it
                    .plusDays(1)
                    .atStartOfDay(BusinessDate.ZONE)
                    .toInstant()
                    .toSqlTimestamp()
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "requestedAt" -> "m.requested_at$direction"
                    "code" -> "m.code$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", m.id" + if (request.sort.last().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM fixed_asset_movement m $JOINS WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rs.movement(session) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM fixed_asset_movement m WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return ListResponse(
            named(rows.take(request.size)),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** One movement, as the session sees it. */
    fun get(
        id: UUID,
        session: CurrentSession,
    ): FixedAssetMovementResponse =
        named(
            jdbc
                .sql("SELECT $COLUMNS FROM fixed_asset_movement m $JOINS WHERE m.tenant_id = :tenant AND m.id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> rs.movement(session) }
                .list(),
        ).single()

    /** UC-AST-003: an asset's movements, newest first (an asset has a handful). */
    fun ofAsset(
        assetId: UUID,
        session: CurrentSession,
    ): List<FixedAssetMovementResponse> =
        named(
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM fixed_asset_movement m $JOINS WHERE m.tenant_id = :tenant AND m.asset_id = :asset " +
                        "ORDER BY m.requested_at DESC, m.id DESC",
                ).param("tenant", TenantContext.require())
                .param("asset", assetId)
                .query { rs, _ -> rs.movement(session) }
                .list(),
        )

    /**
     * The asset's waiting movement (BR-AST-016: at most one), through `fixed_asset_movement_pending_uq`, or its authorisation of a
     * sale in force on [today] (approved, unused, its last day not passed: BR-AST-017 counts it as waiting).
     */
    fun pendingOf(
        assetId: UUID,
        today: LocalDate,
    ): PendingMovementRef? =
        jdbc
            .sql(
                "SELECT id, code, kind FROM fixed_asset_movement WHERE tenant_id = :tenant AND asset_id = :asset AND " +
                    "(status = 'PENDIENTE' OR (kind = 'VENTA' AND status = 'APROBADO' AND authorized_until >= :today)) " +
                    "ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("asset", assetId)
            .param("today", today)
            .query { rs, _ -> PendingMovementRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("kind")) }
            .optional()
            .orElse(null)

    /** A movement as read, with its write-off's entry id (the ledger answers its number and state). */
    private class Row(
        val movement: FixedAssetMovementResponse,
        val entryId: UUID?,
    )

    private fun named(rows: List<Row>): List<FixedAssetMovementResponse> {
        if (rows.isEmpty()) return emptyList()
        val names =
            actors.namesOf(rows.flatMap { listOfNotNull(it.movement.requestedBy, it.movement.decidedBy, it.movement.voidedBy) }.distinct())
        val entries = postings.states(rows.mapNotNull { it.entryId })
        return rows.map { row ->
            val m = row.movement
            m.copy(
                requestedByName = names[m.requestedBy],
                decidedByName = m.decidedBy?.let(names::get),
                voidedByName = m.voidedBy?.let(names::get),
                writeOff =
                    m.writeOff?.copy(entry = row.entryId?.let { entryRef(entries.getValue(it)) }),
                sale = m.sale?.copy(entry = row.entryId?.let { entryRef(entries.getValue(it)) }),
            )
        }
    }

    private fun entryRef(entry: EntryState) = MovementEntryRef(entry.id, entry.number, entry.status, entry.reversalNumber)

    private fun ResultSet.movement(session: CurrentSession): Row {
        val status = getString("status")
        val kind = getString("kind")
        val requestedBy = getObject("requested_by", UUID::class.java)
        val voidable = status == AssetMovementService.APROBADO && kind == AssetMovementService.BAJA
        val cancellable = status == AssetMovementService.APROBADO && kind == AssetMovementService.VENTA
        val barred =
            when {
                status != AssetMovementService.PENDIENTE && !voidable && !cancellable -> null
                AstPermissions.FIXED_ASSET_MOVE !in session.permissions -> PERMISSION
                requestedBy == session.userId -> REQUESTER
                else -> null
            }
        val movement =
            FixedAssetMovementResponse(
                id = getObject("id", UUID::class.java),
                code = getString("code"),
                asset = MovementAsset(getObject("asset_id", UUID::class.java), getString("a_code"), getString("a_description")),
                kind = kind,
                status = status,
                reason = getString("reason"),
                from = MovementLocation(ref("fb"), ref("fc"), getString("from_custodian")),
                to =
                    if (getObject("tb_id") == null) {
                        null
                    } else {
                        MovementLocation(ref("tb"), ref("tc"), getString("to_custodian"))
                    },
                writeOff =
                    getString("cause")?.let { cause ->
                        MovementWriteOff(
                            cause = cause,
                            occurredOn = getObject("occurred_on", LocalDate::class.java),
                            evidenceReference = getString("evidence_reference"),
                            cost = longOrNull("cost"),
                            accumulated = longOrNull("accumulated"),
                            bookValue = longOrNull("book_value"),
                            entry = null,
                        )
                    },
                sale =
                    longOrNull("price")?.let { price ->
                        MovementSale(
                            price = price,
                            authorizedUntil = getObject("authorized_until", LocalDate::class.java),
                            saleId = getObject("sale_id", UUID::class.java),
                            saleNumber = getString("sale_number"),
                            saleDate = getObject("sale_date", LocalDate::class.java),
                            saleLineNo = getInt("sale_line_no").takeUnless { wasNull() },
                            cost = longOrNull("cost"),
                            accumulated = longOrNull("accumulated"),
                            bookValue = longOrNull("book_value"),
                            entry = null,
                        )
                    },
                requestedBy = requestedBy,
                requestedByName = null,
                requestedAt = instant("requested_at"),
                decidedBy = getObject("decided_by", UUID::class.java),
                decidedByName = null,
                decidedAt = instantOrNull("decided_at"),
                rejectReason = getString("reject_reason"),
                effectiveDate = getObject("effective_date", LocalDate::class.java),
                voidReason = getString("void_reason"),
                voidedBy = getObject("voided_by", UUID::class.java),
                voidedByName = null,
                voidedAt = instantOrNull("voided_at"),
                mayDecide = status == AssetMovementService.PENDIENTE && barred == null,
                barredReason = barred,
                mayVoid = voidable && barred == null,
                mayCancel = cancellable && barred == null,
                version = getLong("version"),
            )
        return Row(movement, getObject("entry_id", UUID::class.java))
    }

    private fun ResultSet.longOrNull(column: String): Long? = getLong(column).takeUnless { wasNull() }

    private fun ResultSet.ref(prefix: String): AstRef? =
        getObject("${prefix}_id", UUID::class.java)?.let { AstRef(it, getString("${prefix}_code"), getString("${prefix}_name")) }

    private companion object {
        const val REQUESTER = "REQUESTER"
        const val PERMISSION = "PERMISSION"
        const val COLUMNS =
            "m.id, m.code, m.asset_id, a.code AS a_code, a.description AS a_description, m.kind, m.status, m.reason, " +
                "fb.id AS fb_id, fb.code AS fb_code, fb.name AS fb_name, fc.id AS fc_id, fc.code AS fc_code, fc.name AS fc_name, " +
                "m.from_custodian, tb.id AS tb_id, tb.code AS tb_code, tb.name AS tb_name, tc.id AS tc_id, tc.code AS tc_code, " +
                "tc.name AS tc_name, m.to_custodian, m.requested_by, m.requested_at, m.decided_by, m.decided_at, m.reject_reason, " +
                "m.effective_date, m.cause, m.occurred_on, m.evidence_reference, m.cost, m.accumulated, m.book_value, m.entry_id, " +
                "m.price, m.authorized_until, m.sale_id, m.sale_number, m.sale_date, m.sale_line_no, " +
                "m.void_reason, m.voided_at, m.voided_by, m.version"
        const val JOINS =
            "JOIN fixed_asset a ON a.tenant_id = m.tenant_id AND a.id = m.asset_id " +
                "JOIN branch fb ON fb.tenant_id = m.tenant_id AND fb.id = m.from_branch_id " +
                "JOIN cost_center fc ON fc.tenant_id = m.tenant_id AND fc.id = m.from_cost_center_id " +
                "LEFT JOIN branch tb ON tb.tenant_id = m.tenant_id AND tb.id = m.to_branch_id " +
                "LEFT JOIN cost_center tc ON tc.tenant_id = m.tenant_id AND tc.id = m.to_cost_center_id"
    }
}

/**
 * UC-APR-001: an asset's movement (BR-AST-016, slice 19b, BR-APR-001 revised): a holder of `fixed_asset.move` requests it, another
 * holder approves or rejects it in one step; the requester is barred from both.
 */
@Component
internal class AssetMovementApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.FIXED_ASSET_MOVEMENT,
                module = "assets",
                submitPermissions = listOf(AstPermissions.FIXED_ASSET_MOVE),
                tiers =
                    listOf(PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(AstPermissions.FIXED_ASSET_MOVE))))),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-AST-016"),
            ),
        )
}
