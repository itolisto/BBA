package com.bbacore.assets.ast

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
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

/**
 * UC-AST-002, UC-AST-003, UC-AST-005: the register of assets. Plain SQL over `fixed_asset` (`V20261207230000__ast_fixed_asset.sql`),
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
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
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
    fun get(id: UUID): FixedAssetResponse = find(id) ?: throw notFound()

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
        return if (change.voidReason != null) void(row, change.voidReason, session) else change(row, change, session)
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
                startMonth = change.startMonth ?: row.startMonth,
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
        if (sets.isEmpty()) return checkNotNull(find(row.id)) // A1: nothing changes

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
        return checkNotNull(find(row.id))
    }

    /** A2: a mistaken opening asset set `ANULADO` (BR-AST-008; decision 9 of the 19 list). */
    private fun void(
        row: Locked,
        reason: String,
        session: CurrentSession,
    ): FixedAssetResponse {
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
        return checkNotNull(find(row.id))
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
        val startMonth: YearMonth,
        val version: Long,
    ) {
        fun amounts() = AssetAmounts(acquisitionDate, cost, openingAccumulated, depreciatedThrough, startMonth)
    }

    private fun lock(id: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, code, status, description, serial, custodian, previous_code, reference, class_id, asset_account_id, rate_bp, " +
                    "business_line_id, acquisition_date, cost, opening_accumulated, depreciated_through, start_month, version " +
                    "FROM fixed_asset WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("code"),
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
                    startMonth = YearMonth.from(rs.getObject("start_month", LocalDate::class.java)),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The asset in full (UC-AST-003), or null. */
    fun find(id: UUID): FixedAssetResponse? {
        val row =
            jdbc
                .sql("SELECT $SUMMARY, $DETAIL FROM fixed_asset a $JOINS $ACCOUNT_JOINS WHERE a.tenant_id = :tenant AND a.id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> rs.detail() }
                .optional()
                .orElse(null) ?: return null
        val names = actors.namesOf(listOfNotNull(row.createdBy, row.voidedBy))
        return row.copy(createdByName = row.createdBy?.let(names::get), voidedByName = row.voidedBy?.let(names::get))
    }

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
            branch = rs.ref("b"),
            costCenter = rs.ref("cc"),
            businessLine = rs.optionalRef("bl"),
            acquisitionDate = rs.getObject("acquisition_date", LocalDate::class.java),
            cost = rs.getLong("cost"),
            accumulated = rs.getLong("accumulated"),
            bookValue = rs.getLong("cost") - rs.getLong("accumulated"),
            version = rs.getLong("version"),
        )

    private fun ResultSet.detail(): FixedAssetResponse {
        val s = summary(this)
        val through = getObject("depreciated_through", LocalDate::class.java)?.let(YearMonth::from)
        val start = YearMonth.from(getObject("start_month", LocalDate::class.java))
        val amounts = AssetAmounts(s.acquisitionDate, s.cost, getLong("opening_accumulated"), through, start)
        return FixedAssetResponse(
            id = s.id,
            code = s.code,
            previousCode = s.previousCode,
            description = s.description,
            serial = s.serial,
            custodian = s.custodian,
            origin = s.origin,
            reference = getString("reference"),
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
            startMonth = start.toString(),
            cost = s.cost,
            openingAccumulated = amounts.openingAccumulated,
            depreciatedThrough = through?.toString(),
            // Stage 4 counts the live depreciation too; until then the accumulated is the opening amount.
            firstMonth = if (s.accumulated >= s.cost) null else amounts.firstMonth.toString(),
            accumulated = s.accumulated,
            bookValue = s.bookValue,
            depreciation = emptyList(),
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
        const val DESCRIPTION = "description"
        const val SERIAL = "serial"
        const val CUSTODIAN = "custodian"
        const val PREVIOUS_CODE = "previousCode"
        const val REFERENCE = "reference"
        const val CLASS_ID = "classId"
        const val RATE_BP = "rateBp"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val START_MONTH = AssetChecks.START_MONTH
        const val ACQUISITION_DATE = AssetChecks.ACQUISITION_DATE
        const val COST = "cost"
        const val OPENING_ACCUMULATED = AssetChecks.OPENING_ACCUMULATED
        const val DEPRECIATED_THROUGH = AssetChecks.DEPRECIATED_THROUGH

        /** The accumulated depreciation of an asset: its opening amount (stage 4 adds its live depreciation). */
        const val ACCUMULATED = "a.opening_accumulated"

        const val SUMMARY =
            "a.id, a.code, a.previous_code, a.description, a.serial, a.custodian, a.origin, a.status, " +
                "k.id AS k_id, k.code AS k_code, k.name AS k_name, k.rate_bp AS k_rate_bp, " +
                "b.id AS b_id, b.code AS b_code, b.name AS b_name, cc.id AS cc_id, cc.code AS cc_code, cc.name AS cc_name, " +
                "bl.id AS bl_id, bl.code AS bl_code, bl.name AS bl_name, " +
                "a.acquisition_date, a.cost, $ACCUMULATED AS accumulated, a.version"
        const val JOINS =
            "JOIN fixed_asset_class k ON k.tenant_id = a.tenant_id AND k.id = a.class_id " +
                "JOIN branch b ON b.tenant_id = a.tenant_id AND b.id = a.branch_id " +
                "JOIN cost_center cc ON cc.tenant_id = a.tenant_id AND cc.id = a.cost_center_id " +
                "LEFT JOIN business_line bl ON bl.tenant_id = a.tenant_id AND bl.id = a.business_line_id"
        const val DETAIL =
            "a.reference, a.rate_bp, a.start_month, a.opening_accumulated, a.depreciated_through, a.void_reason, a.voided_at, " +
                "a.voided_by, a.created_at, a.created_by, a.updated_at, a.updated_by, " +
                "aa.id AS aa_id, aa.code AS aa_code, aa.name AS aa_name, ac.id AS ac_id, ac.code AS ac_code, ac.name AS ac_name, " +
                "ae.id AS ae_id, ae.code AS ae_code, ae.name AS ae_name"
        const val ACCOUNT_JOINS =
            "JOIN account aa ON aa.tenant_id = a.tenant_id AND aa.id = a.asset_account_id " +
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
