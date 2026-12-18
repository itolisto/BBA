package com.bbacore.payroll.prl

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.payroll.api.AttendanceHolds
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-047, UC-PRL-010, UC-PRL-015, UC-PRL-016: the pay periods and their novelty state (BR-PRL-021, BR-PRL-023). Plain SQL under
 * the period's lock `FOR NO KEY UPDATE` with a conditional update; the database's guards keep each invariant again (the validator
 * none of the contributors, a validated period frozen). [AttendanceService] shares [locked], [stored] and [addContributor].
 */
@Service
internal class PayrollPeriodService(
    private val jdbc: JdbcClient,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val holds: ObjectProvider<AttendanceHolds>,
    private val documents: StaffDocumentService,
) {
    /** A period as stored, with its contributors. */
    internal class Stored(
        val id: UUID,
        val kind: PayrollPeriodKind,
        val month: YearMonth,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val status: NoveltyStatus,
        val validatedBy: UUID?,
        val validatedAt: java.time.Instant?,
        val reopenReason: String?,
        val reopenedBy: UUID?,
        val reopenedAt: java.time.Instant?,
        val contributors: Set<UUID>,
        val version: Long,
    )

    // ---- UC-PRL-047 ---------------------------------------------------------------------------------------------------------

    /** The period of [kind] and [month], inserted unless the company has it; `first` true when this call created it (A1). */
    @Transactional
    fun open(
        kind: PayrollPeriodKind,
        month: YearMonth,
        session: CurrentSession,
    ): Pair<PayrollPeriodResponse, Boolean> {
        val first = month.atDay(1)
        val (start, end) =
            when (kind) {
                PayrollPeriodKind.Q1 -> first to month.atDay(QUINCENA)
                PayrollPeriodKind.Q2 -> month.atDay(QUINCENA + 1) to month.atEndOfMonth()
                PayrollPeriodKind.MES -> first to month.atEndOfMonth()
            }
        val now = clock.instant().toSqlTimestamp()
        val inserted =
            jdbc
                .sql(
                    "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, created_at, " +
                        "created_by, updated_at, updated_by) VALUES (:id, :tenant, :kind, :month, :start, :end, 'ABIERTO', :now, :user, " +
                        ":now, :user) ON CONFLICT ON CONSTRAINT payroll_period_kind_month_uq DO NOTHING",
                ).param("id", UuidV7.generate(clock.instant()))
                .param("tenant", TenantContext.require())
                .param("kind", kind.name)
                .param("month", first)
                .param("start", start)
                .param("end", end)
                .param("now", now)
                .param("user", session.userId)
                .update() == 1
        val stored =
            jdbc
                .sql("SELECT $COLUMNS FROM payroll_period p WHERE p.tenant_id = :tenant AND p.kind = :kind AND p.period_month = :month")
                .param("tenant", TenantContext.require())
                .param("kind", kind.name)
                .param("month", first)
                .query { rs, _ -> storedOf(rs) }
                .single()
        if (inserted) {
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "payroll_period.create",
                    entityType = ENTITY,
                    entityId = stored.id,
                    after = mapOf("kind" to kind.name, "month" to month.toString(), "startDate" to "$start", "endDate" to "$end"),
                ),
            )
        }
        return response(stored, session) to inserted
    }

    // ---- UC-PRL-010 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        session: CurrentSession,
    ): PayrollPeriodListResponse {
        mayRead(session, PrlPermissions.READ, PrlPermissions.VALIDATE, PrlPermissions.ATTENDANCE)
        val conditions = mutableListOf("p.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        request.filter(MONTH).singleOrNull()?.let {
            conditions += "p.period_month = :month"
            params["month"] = YearMonth.parse(it).atDay(1)
        }
        request.filter(KIND).takeIf { it.isNotEmpty() }?.let {
            conditions += "p.kind = ANY(:kind)"
            params["kind"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(STATUS).takeIf { it.isNotEmpty() }?.let {
            conditions += "p.novelty_status = ANY(:status)"
            params["status"] = SqlArrayValue("text", *it.toTypedArray())
        }
        val where = conditions.joinToString(" AND ")
        // -startDate by default; kind breaks a tie (Q1 and MES start on the same day), then the id.
        val order = (request.sort.map { orderOf(it) } + listOf("p.kind", "p.id")).joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_period p WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM payroll_period p WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> storedOf(rs) }
                .list()
        val page = rows.take(request.size)
        val counts = counts(page.map { it.id })
        val names = names(page)
        return PayrollPeriodListResponse(
            items = page.map { responseOf(it, session, counts[it.id], names) },
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "startDate" -> "p.start_date"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- UC-PRL-015 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun validate(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollPeriodResponse {
        val period = locked(id, expectedVersion)
        if (period.status == NoveltyStatus.VALIDADO) throw statusInvalid(period) // E3
        if (session.userId in period.contributors) throw ApiException(PrlErrorCode.PRL_VALIDATOR_IS_CONTRIBUTOR) // E4
        val now = clock.instant()
        update(
            period,
            "novelty_status = 'VALIDADO', validated_by = :user, validated_at = :at",
            mapOf("user" to session.userId, "at" to now.toSqlTimestamp()),
            session,
        )
        val counts = counts(listOf(id))[id] ?: Counts(0, 0)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_period.validate",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to period.status.name),
                after =
                    mapOf(
                        "status" to NoveltyStatus.VALIDADO.name,
                        "kind" to period.kind.name,
                        "month" to period.month.toString(),
                        "attendanceRows" to counts.rows,
                        "novelties" to counts.novelties,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PRL-016 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun reopen(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PayrollPeriodResponse {
        val period = locked(id, expectedVersion)
        if (period.status != NoveltyStatus.VALIDADO) throw statusInvalid(period) // E3
        // E4: a run past its draft (20d, `RUN`; the database refuses it too, `payroll_period_reopen_guard`); a live pre-invoice over
        // the period's days, from 21a (`BILL`).
        val running =
            jdbc
                .sql(
                    "SELECT count(*) FROM payroll_run WHERE tenant_id = :tenant AND period_id = :id " +
                        "AND status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query(Long::class.java)
                .single()
        if (running > 0) throw ApiException(PrlErrorCode.PRL_NOVELTIES_IN_USE, mapOf("reason" to "RUN"))
        if (holds.orderedStream().anyMatch { it.holds(period.startDate, period.endDate) }) {
            throw ApiException(PrlErrorCode.PRL_NOVELTIES_IN_USE, mapOf("reason" to "BILL"))
        }
        update(
            period,
            "novelty_status = 'REABIERTO', validated_by = NULL, validated_at = NULL, reopen_reason = :reason, reopened_by = :user, " +
                "reopened_at = :at",
            mapOf("reason" to reason, "user" to session.userId, "at" to clock.instant().toSqlTimestamp()),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_period.reopen",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to period.status.name, "validatedBy" to period.validatedBy?.toString()),
                after =
                    mapOf(
                        "status" to NoveltyStatus.REABIERTO.name,
                        "kind" to period.kind.name,
                        "month" to period.month.toString(),
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- shared with AttendanceService --------------------------------------------------------------------------------------

    fun get(
        id: UUID,
        session: CurrentSession,
    ): PayrollPeriodResponse {
        val stored = stored(id, lock = false) ?: throw notFound()
        return response(stored, session)
    }

    /** The period locked `FOR NO KEY UPDATE` at [expectedVersion], or 404 / 412. */
    fun locked(
        id: UUID,
        expectedVersion: Long?,
    ): Stored {
        val period = stored(id, lock = true) ?: throw notFound()
        if (expectedVersion != null && period.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to period.version))
        }
        return period
    }

    /** UC-PRL-011, 013, 014: refused while `VALIDADO` (E3). */
    fun requireWritable(period: Stored) {
        if (period.status == NoveltyStatus.VALIDADO) throw statusInvalid(period)
    }

    /** The writer joins the contributors and the version rises, before the write that its guard checks against them. */
    fun addContributor(
        period: Stored,
        session: CurrentSession,
    ): Long {
        update(
            period,
            "contributors = CASE WHEN :user = ANY(contributors) THEN contributors ELSE array_append(contributors, :user) END",
            mapOf("user" to session.userId),
            session,
        )
        return period.version + 1
    }

    fun stored(
        id: UUID,
        lock: Boolean,
    ): Stored? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM payroll_period p WHERE p.tenant_id = :tenant AND p.id = :id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> storedOf(rs) }
            .optional()
            .orElse(null)

    /**
     * One period's answer with its counts and names. No default arguments: another bean calls it through the transactional proxy,
     * whose `$default` bridge would run on the proxy itself, with no fields.
     */
    fun response(
        stored: Stored,
        session: CurrentSession,
    ): PayrollPeriodResponse = responseOf(stored, session, counts(listOf(stored.id))[stored.id], names(listOf(stored)))

    private fun responseOf(
        stored: Stored,
        session: CurrentSession,
        counts: Counts?,
        names: Map<UUID, String>,
    ): PayrollPeriodResponse =
        PayrollPeriodResponse(
            id = stored.id,
            kind = stored.kind,
            month = stored.month.toString(),
            startDate = stored.startDate,
            endDate = stored.endDate,
            noveltyStatus = stored.status,
            validatedBy = stored.validatedBy,
            validatedByName = stored.validatedBy?.let(names::get),
            validatedAt = stored.validatedAt,
            reopenReason = stored.reopenReason,
            reopenedBy = stored.reopenedBy,
            reopenedByName = stored.reopenedBy?.let(names::get),
            reopenedAt = stored.reopenedAt,
            contributed = session.userId in stored.contributors,
            attendanceRows = counts?.rows ?: 0,
            novelties = counts?.novelties ?: 0,
            documentDays = documentDaysOf(stored),
            version = stored.version,
        )

    /** UC-PRL-015 (T-PRL P3): the approved absence documents' days inside the period, by employee, in the order of their codes. */
    private fun documentDaysOf(stored: Stored): List<PeriodDocumentDays> {
        val rows = documents.approvedDays(stored.startDate, stored.endDate)
        if (rows.isEmpty()) return emptyList()
        val codes =
            jdbc
                .sql("SELECT id, employee_code FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:ids)")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rows.map { it.fileId }.distinct().toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("employee_code") }
                .list()
                .toMap()
        return rows
            .groupBy { it.fileId }
            .map { (fileId, own) -> PeriodDocumentDays(fileId, codes.getValue(fileId), own.sumOf { it.days }, own.map { it.documentId }) }
            .sortedBy { it.employeeCode }
    }

    /** UC-PRL-010, UC-PRL-012: one of [codes], else 403 naming the first. */
    fun mayRead(
        session: CurrentSession,
        vararg codes: String,
    ) {
        if (codes.none { it in session.permissions }) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to codes.first()))
        }
    }

    internal data class Counts(
        val rows: Long,
        val novelties: Long,
    )

    /**
     * The rows of each period, the sum of its imports' `row_count` (proved at commit, the migration's header), and its novedades by
     * `COUNT` on their period index (UC-PRL-010 "Counts": a `COUNT` of the rows measured 98.9 ms for a page at volume).
     */
    private fun counts(ids: List<UUID>): Map<UUID, Counts> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT p.id, " +
                        "(SELECT coalesce(sum(i.row_count), 0) FROM attendance_import i " +
                        "WHERE i.tenant_id = p.tenant_id AND i.period_id = p.id) AS row_count, " +
                        "(SELECT count(*) FROM payroll_novelty n WHERE n.tenant_id = p.tenant_id AND n.period_id = p.id) AS novelties " +
                        "FROM payroll_period p WHERE p.tenant_id = :tenant AND p.id = ANY(:ids) ORDER BY p.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to Counts(rs.getLong("row_count"), rs.getLong("novelties")) }
                .list()
                .toMap()
        }

    private fun names(periods: List<Stored>): Map<UUID, String> =
        actors.namesOf(periods.flatMap { listOfNotNull(it.validatedBy, it.reopenedBy) }.toSet())

    private fun update(
        period: Stored,
        set: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_period SET $set, updated_at = :updatedAt, updated_by = :updatedBy, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(params)
                .param("updatedAt", clock.instant().toSqlTimestamp())
                .param("updatedBy", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", period.id)
                .param("version", period.version)
                .update()
        check(updated == 1) { "the period is locked, so its version is the one read" }
    }

    private fun statusInvalid(period: Stored) = ApiException(PrlErrorCode.PRL_PERIOD_STATUS_INVALID, mapOf("status" to period.status.name))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun storedOf(rs: ResultSet): Stored =
        Stored(
            id = rs.getObject("id", UUID::class.java),
            kind = PayrollPeriodKind.valueOf(rs.getString("kind")),
            month = YearMonth.from(rs.getObject("period_month", LocalDate::class.java)),
            startDate = rs.getObject("start_date", LocalDate::class.java),
            endDate = rs.getObject("end_date", LocalDate::class.java),
            status = NoveltyStatus.valueOf(rs.getString("novelty_status")),
            validatedBy = rs.getObject("validated_by", UUID::class.java),
            validatedAt = rs.instantOrNull("validated_at"),
            reopenReason = rs.getString("reopen_reason"),
            reopenedBy = rs.getObject("reopened_by", UUID::class.java),
            reopenedAt = rs.instantOrNull("reopened_at"),
            contributors = (rs.getArray("contributors").array as Array<*>).map { it as UUID }.toSet(),
            version = rs.getLong("version"),
        )

    companion object {
        const val ENTITY = "payroll_period"
        const val MONTH = "month"
        const val KIND = "kind"
        const val STATUS = "noveltyStatus"
        private const val QUINCENA = 15
        private const val COLUMNS =
            "p.id, p.kind, p.period_month, p.start_date, p.end_date, p.novelty_status, p.validated_by, p.validated_at, " +
                "p.reopen_reason, p.reopened_by, p.reopened_at, p.contributors, p.version"
    }
}
