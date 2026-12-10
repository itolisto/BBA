package com.bbacore.assets.ast

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.Patched
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** UC-AST-002's filters. */
internal class FixedAssetFilter(
    val text: String?,
    val statuses: Set<String> = emptySet(),
    val classId: UUID? = null,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val invoiceId: UUID? = null,
)

/** The fields of a change (only those the body sent; a [Patched] may clear an optional one), or a void (`status` with `reason`). */
internal class FixedAssetChange(
    val description: String? = null,
    val serial: Patched<String>? = null,
    val custodian: Patched<String>? = null,
    val previousCode: Patched<String>? = null,
    val reference: Patched<String>? = null,
    val classId: UUID? = null,
    val rateBp: Int? = null,
    val businessLineId: Patched<UUID>? = null,
    val startMonth: YearMonth? = null,
    val acquisitionDate: LocalDate? = null,
    val cost: Long? = null,
    val openingAccumulated: Long? = null,
    val depreciatedThrough: Patched<YearMonth>? = null,
    val voidReason: String? = null,
)

/** UC-AST-004's body, parsed. */
internal class FixedAssetCompletion(
    val classId: UUID,
    val branchId: UUID,
    val costCenterId: UUID,
    val businessLineId: UUID?,
    val startMonth: YearMonth,
    val description: String?,
)

/**
 * UC-AST-002, UC-AST-003, UC-AST-004, UC-AST-005: the register of assets. Plain SQL over `fixed_asset` (`V20261207230000__ast_fixed_asset.sql`),
 * whose guard refuses what BR-AST-002, BR-AST-006 and BR-AST-008 refuse, so this class answers with codes first. The reads join the
 * class, the ledger's `account` and org's dimension tables for the codes and names a row shows and for the location order (reads of
 * lower modules' tables, never writes). Lock order of a change: the asset `FOR NO KEY UPDATE`, then a new business line `FOR SHARE`
 * (a class is not locked: the application cannot change one), then the first month's period (`Postings.checkPeriod`).
 */
@Service
internal class FixedAssetService(
    private val jdbc: JdbcClient,
    private val classes: FixedAssetClassService,
    private val dimensions: Dimensions,
    private val checks: AssetChecks,
    private val postings: Postings,
    private val movements: AssetMovementReader,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-AST-002. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: FixedAssetFilter,
    ): ListResponse<FixedAssetSummary> {
        val (where, params) = where(filter)
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "code" -> "a.code$direction"
                    "acquisitionDate" -> "a.acquisition_date$direction"
                    "location" -> "b.code$direction, cc.code$direction, a.code$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", a.id" + if (request.sort.last().descending) " DESC" else " ASC" // the tiebreaker follows the last key's direction
        val rows =
            jdbc
                .sql("SELECT $SUMMARY FROM fixed_asset a $JOINS WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset, "today" to BusinessDate.today(clock)))
                .query { rs, _ -> summary(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM fixed_asset a WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return ListResponse(rows.take(request.size), PageInfo(size = request.size, hasNext = rows.size > request.size, total = total))
    }

    /** UC-AST-003. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): FixedAssetResponse = find(id, session) ?: throw notFound()

    /** UC-AST-005. [change] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        change: FixedAssetChange,
        session: CurrentSession,
    ): FixedAssetResponse {
        val row = lock(id) ?: throw notFound() // E3
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != ACTIVO) throw ApiException(AstErrorCode.AST_ASSET_STATUS_INVALID, mapOf("status" to row.status)) // E4
        if (row.origin == FACTURA) {
            // E11 (slice 19a stage 2): an invoice asset is voided only by its invoice's void (BR-AST-013), and keeps what its invoice
            // line set: cost, date, class and rate (BR-AST-002, BR-AST-005).
            if (change.voidReason != null) {
                throw ApiException(AstErrorCode.AST_ASSET_STATUS_INVALID, mapOf("status" to row.status, "origin" to FACTURA))
            }
            val fixed =
                listOfNotNull(
                    PREVIOUS_CODE.takeIf { change.previousCode != null },
                    REFERENCE.takeIf { change.reference != null },
                    CLASS_ID.takeIf { change.classId != null && change.classId != row.classId },
                    RATE_BP.takeIf { change.rateBp != null && change.rateBp != row.rateBp },
                    ACQUISITION_DATE.takeIf { change.acquisitionDate != null && change.acquisitionDate != row.acquisitionDate },
                    COST.takeIf { change.cost != null && change.cost != row.cost },
                    OPENING_ACCUMULATED.takeIf { change.openingAccumulated != null && change.openingAccumulated != 0L },
                    DEPRECIATED_THROUGH.takeIf { change.depreciatedThrough?.value != null },
                )
            if (fixed.isNotEmpty()) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = fixed.map { FieldError(it, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("origin" to FACTURA)) },
                )
            }
        }
        return if (change.voidReason != null) void(row, change.voidReason, session) else change(row, change, session)
    }

    /**
     * UC-AST-004 (BR-AST-006, BR-AST-007): a `PENDIENTE` asset made `ACTIVO` with its class confirmed (the one its invoice line's
     * account set), an active branch and cost centre, an optional active business line, a start month not before its acquisition
     * month whose period is open when it is not after the current month, and the dimensions the class's expense account requires.
     * Lock order: the asset, the dimension values `FOR SHARE`, then the first month's period (`Postings.checkPeriod`).
     */
    @Transactional
    fun complete(
        id: UUID,
        expectedVersion: Long,
        completion: FixedAssetCompletion,
        session: CurrentSession,
    ): FixedAssetResponse {
        val row = lock(id) ?: throw notFound() // E3
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != PENDIENTE) throw ApiException(AstErrorCode.AST_ASSET_NOT_PENDING, mapOf("status" to row.status)) // E4
        // E5 (BR-AST-007, decision 1 of the 19 list): the class is the one whose asset account is the asset's own.
        if (completion.classId != row.classId) {
            throw ApiException(AstErrorCode.AST_CLASS_ACCOUNT_MISMATCH, mapOf("classId" to row.classId.toString()))
        }
        val assetClass = checkNotNull(classes.find(listOf(row.classId))[row.classId]) { "a foreign key" }
        val errors = mutableListOf<FieldError>()
        if (!assetClass.active) errors += FieldError(CLASS_ID, FieldErrorCode.REFERENCE_INACTIVE)
        // E6: the dimension values, read shared so none is inactivated under the asset.
        val found =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to listOf(completion.branchId),
                    DimensionKind.COST_CENTER to listOf(completion.costCenterId),
                    DimensionKind.BUSINESS_LINE to listOfNotNull(completion.businessLineId),
                ),
                forShare = true,
            )

        fun value(
            kind: DimensionKind,
            id: UUID?,
            field: String,
        ) {
            if (id == null) return
            val value = found[kind]?.get(id)
            when {
                value == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                !value.active -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        value(DimensionKind.BRANCH, completion.branchId, BRANCH_ID)
        value(DimensionKind.COST_CENTER, completion.costCenterId, COST_CENTER_ID)
        value(DimensionKind.BUSINESS_LINE, completion.businessLineId, BUSINESS_LINE_ID)
        // E7: the start month not before the acquisition month (BR-AST-006).
        val amounts = AssetAmounts(row.acquisitionDate, row.cost, 0, null, completion.startMonth)
        errors += checks.problems(amounts).map { FieldError(it.field, it.code, it.params) }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // E8: the dimensions the class's expense account requires (BR-AST-006).
        checks.missingDimension(assetClass.expenseAccountId, completion.businessLineId)?.let { throw checks.dimensionRequired(it) }
        // E9: the first month's period held open when it is not after the current month (BR-AST-006).
        checks.holdFirstMonth(amounts)

        val description = completion.description ?: row.description
        write(
            row,
            listOf(
                "status = 'ACTIVO'",
                "branch_id = :branch",
                "cost_center_id = :center",
                "business_line_id = :line",
                "start_month = :start",
                "rate_bp = :rate",
                "description = :description",
            ),
            mapOf(
                "branch" to completion.branchId,
                "center" to completion.costCenterId,
                "line" to completion.businessLineId,
                "start" to completion.startMonth.atDay(1),
                "rate" to assetClass.rateBp,
                "description" to description,
            ),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset.complete",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("code" to row.code, "status" to PENDIENTE),
                after =
                    buildMap {
                        put("code", row.code)
                        put("status", ACTIVO)
                        put("branchId", completion.branchId.toString())
                        put("costCenterId", completion.costCenterId.toString())
                        completion.businessLineId?.let { put("businessLineId", it.toString()) }
                        put("startMonth", completion.startMonth.toString())
                        if (description != row.description) put("description", description)
                    },
            ),
        )
        return checkNotNull(find(row.id, session))
    }

    private fun change(
        row: Locked,
        change: FixedAssetChange,
        session: CurrentSession,
    ): FixedAssetResponse {
        val errors = mutableListOf<FieldError>()
        // E5: a new class (BR-AST-006) and business line, the line read shared so it does not change under the asset.
        val newClass =
            change.classId?.takeIf { it != row.classId }?.let { classId ->
                val found = classes.find(listOf(classId))[classId]
                when {
                    found == null -> null.also { errors += FieldError(CLASS_ID, FieldErrorCode.REFERENCE_NOT_FOUND) }
                    !found.active -> null.also { errors += FieldError(CLASS_ID, FieldErrorCode.REFERENCE_INACTIVE) }
                    else -> found
                }
            }
        val assetClass = newClass ?: checkNotNull(classes.find(listOf(row.classId))[row.classId])
        val businessLine = change.businessLineId?.let { if (it.value == row.businessLineId) null else it }
        businessLine?.value?.let { lineId ->
            val found = dimensions.find(DimensionKind.BUSINESS_LINE, listOf(lineId), forShare = true)[lineId]
            when {
                found == null -> errors += FieldError(BUSINESS_LINE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                !found.active -> errors += FieldError(BUSINESS_LINE_ID, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        // A3: a class change takes the new class's rate unless a rate is sent (BR-AST-002).
        val rate = change.rateBp ?: if (newClass != null) newClass.rateBp else row.rateBp
        if ((change.rateBp != null || newClass != null) && rate > assetClass.rateBp) {
            errors += FieldError(RATE_BP, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to assetClass.rateBp))
        }

        val amounts =
            AssetAmounts(
                acquisitionDate = change.acquisitionDate ?: row.acquisitionDate,
                cost = change.cost ?: row.cost,
                openingAccumulated = change.openingAccumulated ?: row.openingAccumulated,
                depreciatedThrough = if (change.depreciatedThrough != null) change.depreciatedThrough.value else row.depreciatedThrough,
                startMonth = change.startMonth ?: checkNotNull(row.startMonth) { "an ACTIVO asset has its start month" },
            )
        // E7: each problem on the field the request sent, else on the stored one it conflicts with.
        errors += checks.problems(amounts).map { FieldError(it.field, it.code, it.params) }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        // E6: the dimensions the class's expense account requires (BR-AST-006), when the class or the business line changes.
        if (newClass != null || businessLine != null) {
            val lineAfter = if (businessLine != null) businessLine.value else row.businessLineId
            checks.missingDimension(assetClass.expenseAccountId, lineAfter)?.let { throw checks.dimensionRequired(it) }
        }

        val before = mutableMapOf<String, Any?>()
        val after = mutableMapOf<String, Any?>()
        val sets = mutableListOf<String>()
        val params = mutableMapOf<String, Any?>()

        fun set(
            field: String,
            column: String,
            old: Any?,
            new: Any?,
            stored: Any? = new,
        ) {
            if (old == new) return
            before[field] = old?.toString()
            after[field] = new?.toString()
            sets += "$column = :$column"
            params[column] = stored
        }
        change.description?.let { set(DESCRIPTION, "description", row.description, it) }
        change.serial?.let { set(SERIAL, "serial", row.serial, it.value) }
        change.custodian?.let { set(CUSTODIAN, "custodian", row.custodian, it.value) }
        change.previousCode?.let { set(PREVIOUS_CODE, "previous_code", row.previousCode, it.value) }
        change.reference?.let { set(REFERENCE, "reference", row.reference, it.value) }
        if (newClass != null) {
            set(CLASS_ID, "class_id", row.classId, newClass.id)
            set("assetAccountId", "asset_account_id", row.assetAccountId, newClass.assetAccountId)
        }
        set(RATE_BP, "rate_bp", row.rateBp, rate)
        businessLine?.let { set(BUSINESS_LINE_ID, "business_line_id", row.businessLineId, it.value) }
        set(START_MONTH, "start_month", row.startMonth, amounts.startMonth, amounts.startMonth.atDay(1))
        set(ACQUISITION_DATE, "acquisition_date", row.acquisitionDate, amounts.acquisitionDate)
        set(COST, "cost", row.cost, amounts.cost)
        set(OPENING_ACCUMULATED, "opening_accumulated", row.openingAccumulated, amounts.openingAccumulated)
        set(
            DEPRECIATED_THROUGH,
            "depreciated_through",
            row.depreciatedThrough,
            amounts.depreciatedThrough,
            amounts.depreciatedThrough?.atDay(1),
        )
        if (sets.isEmpty()) return checkNotNull(find(row.id, session)) // A1: nothing changes

        // E12 (slice 19a stage 4): a live depreciation freezes the asset's figures (BR-AST-006; the database refuses it too).
        val frozen = after.keys.filter { it in FROZEN }.sorted()
        if (frozen.isNotEmpty() && depreciated(row.id)) {
            throw ApiException(AstErrorCode.AST_ASSET_DEPRECIATED, mapOf("code" to row.code, "fields" to frozen))
        }

        // E8: the first month held open when the first month or the value left changed (BR-AST-008).
        val stored = row.amounts()
        if (amounts.firstMonth != stored.firstMonth ||
            amounts.cost - amounts.openingAccumulated != stored.cost - stored.openingAccumulated
        ) {
            checks.holdFirstMonth(amounts)
        }
        write(row, sets, params, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset.update",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("code" to row.code) + before,
                after = mapOf("code" to row.code) + after,
            ),
        )
        return checkNotNull(find(row.id, session))
    }

    /**
     * A2: a mistaken opening asset set `ANULADO` (BR-AST-008; decision 9 of the 19 list), never by whoever loaded it (E13, BR-APR-007:
     * the user's decision 2026-12-08; the database's `fixed_asset_void_author_tg` refuses it too).
     */
    private fun void(
        row: Locked,
        reason: String,
        session: CurrentSession,
    ): FixedAssetResponse {
        refuseVoidByAuthor(VOID_DOCUMENT, row.createdBy, session.userId) // E13
        // E14 (slice 19b, BR-AST-016): not while a movement of it waits, an authorisation of its sale in force counting (slice 19c,
        // BR-AST-017). The database's fixed_asset_guard refuses both too: a waiting one since V20261209002000, one in force on the void's
        // date since V20261210100000.
        movements.pendingOf(row.id, BusinessDate.today(clock))?.let {
            throw ApiException(AstErrorCode.AST_MOVEMENT_PENDING, mapOf("movementId" to it.id.toString(), "code" to it.code))
        }
        // E12 (slice 19a stage 4): an asset with a live depreciation is not voided (its run is voided first, UC-AST-009).
        if (depreciated(row.id)) throw ApiException(AstErrorCode.AST_ASSET_DEPRECIATED, mapOf("code" to row.code))
        val now = clock.instant().toSqlTimestamp()
        write(
            row,
            listOf("status = 'ANULADO'", "void_reason = :reason", "voided_at = :voidedAt", "voided_by = :voidedBy"),
            mapOf("reason" to reason, "voidedAt" to now, "voidedBy" to session.userId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fixed_asset.void",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("code" to row.code, "status" to ACTIVO),
                after = mapOf("code" to row.code, "status" to ANULADO, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return checkNotNull(find(row.id, session))
    }

    private fun write(
        row: Locked,
        sets: List<String>,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE fixed_asset SET ${(sets + listOf("updated_at = :updatedAt", "updated_by = :updatedBy", "version = version + 1"))
                        .joinToString()} WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "updatedAt" to clock.instant().toSqlTimestamp(),
                            "updatedBy" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the asset was locked, so the conditional update must find it" }
    }

    // ---- reads ---------------------------------------------------------------------------------------------------------------

    /** The stored asset as a change reads it, locked. */
    private class Locked(
        val id: UUID,
        val code: String,
        val origin: String,
        val status: String,
        val description: String,
        val serial: String?,
        val custodian: String?,
        val previousCode: String?,
        val reference: String?,
        val classId: UUID,
        val assetAccountId: UUID,
        val rateBp: Int,
        val businessLineId: UUID?,
        val acquisitionDate: LocalDate,
        val cost: Long,
        val openingAccumulated: Long,
        val depreciatedThrough: YearMonth?,
        val startMonth: YearMonth?,
        val createdBy: UUID?,
        val version: Long,
    ) {
        fun amounts() = AssetAmounts(acquisitionDate, cost, openingAccumulated, depreciatedThrough, checkNotNull(startMonth))
    }

    private fun lock(id: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, code, origin, status, description, serial, custodian, previous_code, reference, class_id, asset_account_id, " +
                    "rate_bp, " +
                    "business_line_id, acquisition_date, cost, opening_accumulated, depreciated_through, start_month, created_by, " +
                    "version FROM fixed_asset WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("code"),
                    origin = rs.getString("origin"),
                    status = rs.getString("status"),
                    description = rs.getString("description"),
                    serial = rs.getString("serial"),
                    custodian = rs.getString("custodian"),
                    previousCode = rs.getString("previous_code"),
                    reference = rs.getString("reference"),
                    classId = rs.getObject("class_id", UUID::class.java),
                    assetAccountId = rs.getObject("asset_account_id", UUID::class.java),
                    rateBp = rs.getInt("rate_bp"),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    acquisitionDate = rs.getObject("acquisition_date", LocalDate::class.java),
                    cost = rs.getLong("cost"),
                    openingAccumulated = rs.getLong("opening_accumulated"),
                    depreciatedThrough = rs.getObject("depreciated_through", LocalDate::class.java)?.let(YearMonth::from),
                    startMonth = rs.getObject("start_month", LocalDate::class.java)?.let(YearMonth::from),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The asset in full (UC-AST-003), with its movements as [session] sees them (slice 19b), or null. */
    fun find(
        id: UUID,
        session: CurrentSession,
    ): FixedAssetResponse? {
        val row =
            jdbc
                .sql("SELECT $SUMMARY, $DETAIL FROM fixed_asset a $JOINS $ACCOUNT_JOINS WHERE a.tenant_id = :tenant AND a.id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("today", BusinessDate.today(clock))
                .query { rs, _ -> rs.detail() }
                .optional()
                .orElse(null) ?: return null
        val names = actors.namesOf(listOfNotNull(row.createdBy, row.voidedBy))
        return row.copy(
            createdByName = row.createdBy?.let(names::get),
            voidedByName = row.voidedBy?.let(names::get),
            depreciation = months(id),
            movements = movements.ofAsset(id, session),
        )
    }

    /** UC-AST-003: the asset's live depreciation by month, oldest first, with each run's entry. */
    private fun months(id: UUID): List<DepreciationMonth> {
        val rows =
            jdbc
                .sql(
                    "SELECT l.year, l.month, l.amount, l.run_id, r.entry_id FROM depreciation_line l JOIN depreciation_run r " +
                        "ON r.tenant_id = l.tenant_id AND r.id = l.run_id WHERE l.tenant_id = :tenant AND l.asset_id = :id AND l.live " +
                        "ORDER BY l.year, l.month",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    listOf(rs.getInt("year"), rs.getInt("month"), rs.getLong("amount"), rs.getObject("run_id"), rs.getObject("entry_id"))
                }.list()
        if (rows.isEmpty()) return emptyList()
        val entries = postings.states(rows.map { it[4] as UUID })
        return rows.map {
            DepreciationMonth(
                year = it[0] as Int,
                month = it[1] as Int,
                amount = it[2] as Long,
                runId = it[3] as UUID,
                entryId = it[4] as UUID,
                entryNumber = entries.getValue(it[4] as UUID).number,
            )
        }
    }

    private fun depreciated(id: UUID): Boolean =
        jdbc
            .sql("SELECT $DEPRECIATED")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    private fun where(filter: FixedAssetFilter): Pair<String, Map<String, Any?>> {
        val conditions = mutableListOf("a.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "a.status IN (:statuses)"
            params["statuses"] = filter.statuses.toList()
        }
        filter.classId?.let {
            conditions += "a.class_id = :classId"
            params["classId"] = it
        }
        filter.branchId?.let {
            conditions += "a.branch_id = :branchId"
            params["branchId"] = it
        }
        filter.costCenterId?.let {
            conditions += "a.cost_center_id = :costCenterId"
            params["costCenterId"] = it
        }
        filter.invoiceId?.let {
            conditions += "a.invoice_id = :invoiceId"
            params["invoiceId"] = it
        }
        filter.text?.let {
            conditions +=
                "(" +
                listOf("a.code", "a.previous_code", "a.description", "a.serial", "a.custodian").joinToString(" OR ") { c ->
                    "${folded(c)} LIKE :q ESCAPE '\\'"
                } + ")"
            params["q"] = like(fold(it))
        }
        return conditions.joinToString(" AND ") to params
    }

    private fun summary(rs: ResultSet): FixedAssetSummary =
        FixedAssetSummary(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            previousCode = rs.getString("previous_code"),
            description = rs.getString("description"),
            serial = rs.getString("serial"),
            custodian = rs.getString("custodian"),
            origin = rs.getString("origin"),
            status = rs.getString("status"),
            assetClass = rs.classRef(),
            branch = rs.optionalRef("b"),
            costCenter = rs.optionalRef("cc"),
            businessLine = rs.optionalRef("bl"),
            acquisitionDate = rs.getObject("acquisition_date", LocalDate::class.java),
            cost = rs.getLong("cost"),
            accumulated = rs.getLong("accumulated"),
            bookValue = rs.getLong("cost") - rs.getLong("accumulated"),
            pendingMovement =
                rs.getObject("pm_id", UUID::class.java)?.let { PendingMovementRef(it, rs.getString("pm_code"), rs.getString("pm_kind")) },
            disposedOn = rs.getObject("disposed_on", LocalDate::class.java),
            version = rs.getLong("version"),
        )

    private fun ResultSet.detail(): FixedAssetResponse {
        val s = summary(this)
        val through = getObject("depreciated_through", LocalDate::class.java)?.let(YearMonth::from)
        val start = getObject("start_month", LocalDate::class.java)?.let(YearMonth::from)
        val amounts = start?.let { AssetAmounts(s.acquisitionDate, s.cost, getLong("opening_accumulated"), through, it) }
        return FixedAssetResponse(
            id = s.id,
            code = s.code,
            previousCode = s.previousCode,
            description = s.description,
            serial = s.serial,
            custodian = s.custodian,
            origin = s.origin,
            reference = getString("reference"),
            invoice =
                getObject("invoice_id", UUID::class.java)?.let {
                    AssetInvoiceRef(
                        id = it,
                        number = getString("si_number"),
                        lineNo = getInt("invoice_line_no"),
                        dteSeries = getString("si_dte_series"),
                        dteNumber = getString("si_dte_number"),
                        supplierName = getString("si_supplier_name"),
                    )
                },
            status = s.status,
            assetClass = s.assetClass,
            rateBp = getInt("rate_bp"),
            assetAccount = ref("aa"),
            accumulatedAccount = ref("ac"),
            expenseAccount = ref("ae"),
            branch = s.branch,
            costCenter = s.costCenter,
            businessLine = s.businessLine,
            acquisitionDate = s.acquisitionDate,
            startMonth = start?.toString(),
            cost = s.cost,
            openingAccumulated = getLong("opening_accumulated"),
            depreciatedThrough = through?.toString(),
            // Null for a pending asset (no start month yet) and a fully depreciated one (its opening amount and live depreciation).
            firstMonth = if (amounts == null || s.accumulated >= s.cost) null else amounts.firstMonth.toString(),
            accumulated = s.accumulated,
            bookValue = s.bookValue,
            pendingMovement = s.pendingMovement,
            disposedOn = s.disposedOn,
            depreciation = emptyList(),
            movements = emptyList(),
            voidReason = getString("void_reason"),
            voidedAt = getTimestamp("voided_at")?.toInstant(),
            voidedBy = getObject("voided_by", UUID::class.java),
            voidedByName = null,
            createdAt = getTimestamp("created_at").toInstant(),
            createdBy = getObject("created_by", UUID::class.java),
            createdByName = null,
            updatedAt = getTimestamp("updated_at").toInstant(),
            updatedBy = getObject("updated_by", UUID::class.java),
            version = s.version,
        )
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "fixed_asset"
        const val ACTIVO = "ACTIVO"
        const val ANULADO = "ANULADO"
        const val PENDIENTE = "PENDIENTE"

        /** `params.document` of `JRN_VOID_BY_AUTHOR` for an opening asset's void (UC-AST-005 E13). */
        const val VOID_DOCUMENT = "FIXED_ASSET"
        const val FACTURA = "FACTURA"
        const val DESCRIPTION = "description"
        const val SERIAL = "serial"
        const val CUSTODIAN = "custodian"
        const val PREVIOUS_CODE = "previousCode"
        const val REFERENCE = "reference"
        const val CLASS_ID = "classId"
        const val RATE_BP = "rateBp"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val START_MONTH = AssetChecks.START_MONTH
        const val ACQUISITION_DATE = AssetChecks.ACQUISITION_DATE
        const val COST = "cost"
        const val OPENING_ACCUMULATED = AssetChecks.OPENING_ACCUMULATED
        const val DEPRECIATED_THROUGH = AssetChecks.DEPRECIATED_THROUGH

        /** The accumulated depreciation of an asset: its opening amount and its live depreciation (BR-AST-012, slice 19a stage 4). */
        const val ACCUMULATED = "(a.opening_accumulated + ${DepreciationQueue.LIVE})"

        /**
         * The same at the date bound as `:date` (UC-AST-010): a month's live depreciation counts from the month's last day, the date
         * its entry carries, so the book agrees with the ledger's balance at that date.
         */
        const val ACCUMULATED_AT =
            "(a.opening_accumulated + coalesce((SELECT sum(l.amount) FROM depreciation_line l WHERE l.tenant_id = a.tenant_id " +
                "AND l.asset_id = a.id AND l.live AND (make_date(l.year, l.month, 1) + interval '1 month - 1 day')::date <= :date), 0))"

        /** Whether the asset has a live depreciation (the freeze of BR-AST-006). */
        const val DEPRECIATED =
            "EXISTS (SELECT 1 FROM depreciation_line l WHERE l.tenant_id = :tenant AND l.asset_id = :id AND l.live)"

        /** The fields a live depreciation freezes (BR-AST-006, UC-AST-005 E12). */
        val FROZEN =
            setOf(CLASS_ID, RATE_BP, BUSINESS_LINE_ID, START_MONTH, ACQUISITION_DATE, COST, OPENING_ACCUMULATED, DEPRECIATED_THROUGH)

        const val SUMMARY =
            "a.id, a.code, a.previous_code, a.description, a.serial, a.custodian, a.origin, a.status, a.disposed_on, " +
                "k.id AS k_id, k.code AS k_code, k.name AS k_name, k.rate_bp AS k_rate_bp, " +
                "b.id AS b_id, b.code AS b_code, b.name AS b_name, cc.id AS cc_id, cc.code AS cc_code, cc.name AS cc_name, " +
                "bl.id AS bl_id, bl.code AS bl_code, bl.name AS bl_name, " +
                "a.acquisition_date, a.cost, $ACCUMULATED AS accumulated, pm.id AS pm_id, pm.code AS pm_code, pm.kind AS pm_kind, a.version"
        const val JOINS =
            "JOIN fixed_asset_class k ON k.tenant_id = a.tenant_id AND k.id = a.class_id " +
                "LEFT JOIN branch b ON b.tenant_id = a.tenant_id AND b.id = a.branch_id " +
                "LEFT JOIN cost_center cc ON cc.tenant_id = a.tenant_id AND cc.id = a.cost_center_id " +
                "LEFT JOIN business_line bl ON bl.tenant_id = a.tenant_id AND bl.id = a.business_line_id " +
                // BR-AST-016 (slice 19b): the asset's waiting movement, at most one (fixed_asset_movement_pending_uq), or its
                // authorisation of a sale in force on :today (slice 19c, BR-AST-017); the two never coexist.
                "LEFT JOIN fixed_asset_movement pm ON pm.tenant_id = a.tenant_id AND pm.asset_id = a.id AND " +
                "(pm.status = 'PENDIENTE' OR (pm.kind = 'VENTA' AND pm.status = 'APROBADO' AND pm.authorized_until >= :today))"
        const val DETAIL =
            "a.reference, a.invoice_id, a.invoice_line_no, si.number AS si_number, si.dte_series AS si_dte_series, " +
                "si.dte_number AS si_dte_number, si.supplier_name AS si_supplier_name, a.rate_bp, a.start_month, a.opening_accumulated, " +
                "a.depreciated_through, a.void_reason, a.voided_at, " +
                "a.voided_by, a.created_at, a.created_by, a.updated_at, a.updated_by, " +
                "aa.id AS aa_id, aa.code AS aa_code, aa.name AS aa_name, ac.id AS ac_id, ac.code AS ac_code, ac.name AS ac_name, " +
                "ae.id AS ae_id, ae.code AS ae_code, ae.name AS ae_name"
        const val ACCOUNT_JOINS =
            "JOIN account aa ON aa.tenant_id = a.tenant_id AND aa.id = a.asset_account_id " +
                "LEFT JOIN supplier_invoice si ON si.tenant_id = a.tenant_id AND si.id = a.invoice_id " +
                "JOIN account ac ON ac.tenant_id = k.tenant_id AND ac.id = k.accumulated_account_id " +
                "JOIN account ae ON ae.tenant_id = k.tenant_id AND ae.id = k.expense_account_id"

        fun ResultSet.ref(prefix: String) =
            AstRef(getObject("${prefix}_id", UUID::class.java), getString("${prefix}_code"), getString("${prefix}_name"))

        fun ResultSet.optionalRef(prefix: String) = getObject("${prefix}_id", UUID::class.java)?.let { ref(prefix) }

        fun ResultSet.classRef() =
            AssetClassRef(getObject("k_id", UUID::class.java), getString("k_code"), getString("k_name"), getInt("k_rate_bp"))

        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')

        /** `%text%` with the wildcards of the text escaped. */
        fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

        fun folded(column: String) = "translate(lower(coalesce($column, '')), 'áéíóúüñ', 'aeiouun')"
    }
}
