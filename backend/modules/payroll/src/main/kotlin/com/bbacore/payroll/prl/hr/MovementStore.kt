package com.bbacore.payroll.prl.hr

import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One `payroll_personnel_movement` row (`V20261219060300__prl_personnel_movements`). */
internal class MovementRow(
    val id: UUID,
    val number: String,
    val kind: MovementKind,
    val status: MovementStatus,
    val periodId: UUID?,
    val frequency: PayFrequency?,
    val employeeId: UUID?,
    val effectiveFrom: LocalDate?,
    val effectiveTo: LocalDate?,
    val reference: String?,
    val reason: String?,
    val employerIgssNumber: String?,
    val salaryAdjustment: Long?,
    val proof: MovementProof?,
    val proofKey: String?,
    val draft: Map<String, Any?>?,
    val revision: Int,
    val runId: UUID?,
    val authorisedBy: UUID?,
    val authorisedAt: Instant?,
    val withdrawnBy: UUID?,
    val withdrawnAt: Instant?,
    val withdrawReason: String?,
    val recordedBy: UUID,
    val createdAt: Instant,
    val version: Long,
)

/** The facts of a run that decide whether it may authorise movements (UC-PRL-022). */
internal class RunFacts(
    val status: String,
    val kind: String,
    val periodId: UUID,
    val frequency: PayFrequency,
)

/** UC-PRL-106's filters: each list empty when not asked. */
internal class MovementFilter(
    val periodId: UUID?,
    val employeeId: UUID?,
    val frequencies: List<String>,
    val kinds: List<String>,
    val statuses: List<String>,
)

/**
 * The plain SQL of `payroll_personnel_movement` and its revisions (`payroll_request_revision`, kind `MOVEMENT`): every method runs in
 * the caller's transaction, with the tenant bound, and the table's guard keeps what the application writes legal again.
 */
@Component
internal class MovementStore(
    private val jdbc: JdbcClient,
    private val mapper: JsonMapper,
    private val clock: Clock,
) {
    fun find(
        id: UUID,
        lock: Boolean,
    ): MovementRow? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM payroll_personnel_movement m WHERE m.tenant_id = :tenant AND m.id = :id" +
                    if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rowOf(rs) }
            .optional()
            .orElse(null)

    /** The id of the employee's live movement (a draft or a registered one), or null. */
    fun liveOf(employeeId: UUID): UUID? =
        jdbc
            .sql(
                "SELECT id FROM payroll_personnel_movement WHERE tenant_id = :tenant AND payroll_employee_id = :employee " +
                    "AND status IN ('BORRADOR', 'REGISTRADA') ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("employee", employeeId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /** The employer IGSS number a registered Alta proposes, other than the movement [except]'s own; null when none does. */
    fun proposedEmployerIgss(except: UUID?): String? =
        jdbc
            .sql(
                "SELECT employer_igss_number FROM payroll_personnel_movement WHERE tenant_id = :tenant AND kind = 'ALTA' " +
                    "AND status = 'REGISTRADA' AND employer_igss_number IS NOT NULL AND id IS DISTINCT FROM :except " +
                    "ORDER BY created_at, id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("except", except)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** Inserts a movement; [values] is by column (the id, tenant, number, kind, status, recorder and stamps among them). */
    fun insert(values: Map<String, Any?>) {
        val columns = values.keys.toList()
        jdbc
            .sql(
                "INSERT INTO payroll_personnel_movement (${columns.joinToString()}) VALUES " +
                    columns.joinToString(prefix = "(", postfix = ")") { if (it == DRAFT) "CAST(:$it AS jsonb)" else ":$it" },
            ).params(values.mapValues { (column, value) -> if (column == DRAFT) value?.let { mapper.writeValueAsString(it) } else value })
            .update()
    }

    /**
     * Updates the locked [row] with [values] by column, the version going up by one. The update holds only while the row is still as it
     * was read, at its version and in its status (defence in depth behind the lock: a withdrawal or a correction racing an
     * authorisation is never overwritten); a miss answers `PRL_MOVEMENT_STATUS_INVALID` with the status now stored and rolls the caller back.
     */
    fun update(
        row: MovementRow,
        values: Map<String, Any?>,
        actor: UUID,
    ) {
        val sets = values.keys.map { if (it == DRAFT) "$it = CAST(:$it AS jsonb)" else "$it = :$it" }
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_personnel_movement SET ${sets.joinToString()}, updated_at = :updatedAt, updated_by = :updatedBy, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :wasStatus",
                ).params(
                    values.mapValues { (column, value) ->
                        if (column ==
                            DRAFT
                        ) {
                            value?.let { mapper.writeValueAsString(it) }
                        } else {
                            value
                        }
                    },
                ).param("updatedAt", clock.instant().toSqlTimestamp())
                .param("updatedBy", actor)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .param("wasStatus", row.status.name)
                .update()
        if (updated != 1) {
            val now =
                jdbc
                    .sql("SELECT status FROM payroll_personnel_movement WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", TenantContext.require())
                    .param("id", row.id)
                    .query(String::class.java)
                    .optional()
                    .orElse(null)
            throw ApiException(PrlErrorCode.PRL_MOVEMENT_STATUS_INVALID, mapOf("status" to (now ?: "UNKNOWN")))
        }
    }

    /** BR-PRL-078: [snapshot] kept as the revision [row] leaves, before a correction takes the next one. */
    fun keepRevision(
        row: MovementRow,
        snapshot: Map<String, Any?>,
        actor: UUID,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO payroll_request_revision (id, tenant_id, subject_kind, subject_id, revision, snapshot, note, recorded_by, " +
                    "recorded_at) VALUES (:id, :tenant, 'MOVEMENT', :subject, :revision, CAST(:snapshot AS jsonb), NULL, :user, :now)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("subject", row.id)
            .param("revision", row.revision)
            .param("snapshot", mapper.writeValueAsString(snapshot))
            .param("user", actor)
            .param("now", now.toSqlTimestamp())
            .update()
    }

    fun revisions(id: UUID): List<MovementRevision> =
        jdbc
            .sql(
                "SELECT revision, snapshot::text AS snapshot, recorded_by, recorded_at FROM payroll_request_revision " +
                    "WHERE tenant_id = :tenant AND subject_kind = 'MOVEMENT' AND subject_id = :id ORDER BY revision",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                MovementRevision(
                    revision = rs.getInt("revision"),
                    snapshot = mapper.readValue(rs.getString("snapshot"), MAP),
                    recordedBy = rs.getObject("recorded_by", UUID::class.java),
                    recordedAt = rs.instant("recorded_at"),
                )
            }.list()

    /** UC-PRL-106: the page and the total of the movements matching [filter], in [request]'s order and then by id. */
    fun list(
        request: ListRequest,
        filter: MovementFilter,
    ): Pair<List<MovementRow>, Long> {
        val conditions = mutableListOf("m.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.periodId?.let {
            conditions += "m.period_id = :period"
            params["period"] = it
        }
        filter.employeeId?.let {
            conditions += "m.payroll_employee_id = :employee"
            params["employee"] = it
        }
        for (
        (name, column, values) in
        listOf(
            Triple("frequency", "m.frequency", filter.frequencies),
            Triple("kind", "m.kind", filter.kinds),
            Triple("status", "m.status", filter.statuses),
        )
        ) {
            if (values.isNotEmpty()) {
                conditions += "$column = ANY(:$name)"
                params[name] = SqlArrayValue("text", *values.toTypedArray())
            }
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "m.id DESC").joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_personnel_movement m WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("SELECT $COLUMNS FROM payroll_personnel_movement m WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rowOf(rs) }
                .list()
        return rows to total
    }

    /** `PersonnelMovements.registered`: the `REGISTRADA` movements of the fortnight, oldest first. */
    fun registered(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<MovementRow> =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM payroll_personnel_movement m WHERE m.tenant_id = :tenant AND m.period_id = :period " +
                    "AND m.frequency = :frequency AND m.status = 'REGISTRADA' ORDER BY m.created_at, m.id",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("frequency", frequency.name)
            .query { rs, _ -> rowOf(rs) }
            .list()

    /**
     * `PersonnelMovements.changedSince`: the numbers of the fortnight's movements changed after [since], oldest number first. Two ways in,
     * each movement counted once: a `REGISTRADA` or `RETIRADA` movement now in the fortnight whose last change is later; and a movement
     * corrected after [since] OUT of it (moved to another fortnight, or another frequency), which the kept revision shows: its snapshot
     * (written by the Alta's, the Baja's and the suspension's corrections alike) holds the `periodId` and `frequency` the correction left.
     */
    fun changedSince(
        periodId: UUID,
        frequency: PayFrequency,
        since: Instant,
    ): List<String> =
        jdbc
            .sql(
                "SELECT m.number FROM payroll_personnel_movement m WHERE m.tenant_id = :tenant AND m.period_id = :period " +
                    "AND m.frequency = :frequency AND m.status IN ('REGISTRADA', 'RETIRADA') AND m.updated_at > :since " +
                    "UNION SELECT m.number FROM payroll_request_revision r JOIN payroll_personnel_movement m " +
                    "ON m.tenant_id = r.tenant_id AND m.id = r.subject_id WHERE r.tenant_id = :tenant AND r.subject_kind = 'MOVEMENT' " +
                    "AND r.snapshot ->> 'periodId' = :periodText AND r.snapshot ->> 'frequency' = :frequency AND r.recorded_at > :since " +
                    "ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("periodText", periodId.toString())
            .param("frequency", frequency.name)
            .param("since", since.toSqlTimestamp())
            .query(String::class.java)
            .list()
            .filterNotNull()

    /**
     * The recorders of the fortnight's movements that take effect: `REGISTRADA` and `AUTORIZADA`, never a withdrawn (`RETIRADA`) or a
     * discarded draft (BR-PRL-053). A movement's recorder is the first author, whoever corrected it later.
     */
    fun recorders(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<UUID> =
        jdbc
            .sql(
                "SELECT DISTINCT m.recorded_by FROM payroll_personnel_movement m WHERE m.tenant_id = :tenant AND m.period_id = :period " +
                    "AND m.frequency = :frequency AND m.status IN ('REGISTRADA', 'AUTORIZADA') ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .param("frequency", frequency.name)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    /** The run that authorises, as the authorisation reads it (the caller holds the run's lock): its status, kind, period and frequency. */
    fun runFacts(runId: UUID): RunFacts? =
        jdbc
            .sql("SELECT status, kind, period_id, frequency FROM payroll_run WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", runId)
            .query { rs, _ ->
                RunFacts(
                    status = rs.getString("status"),
                    kind = rs.getString("kind"),
                    periodId = rs.getObject("period_id", UUID::class.java),
                    frequency = PayFrequency.valueOf(rs.getString("frequency")),
                )
            }.optional()
            .orElse(null)

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "createdAt" -> "m.created_at"
                "number" -> "m.number"
                "effectiveFrom" -> "m.effective_from"
                else -> error("whitelisted by the list's spec")
            }
        // A draft has no effective date: its null sorts last in either direction, so the dated rows stay together.
        return if (key.descending) "$column DESC NULLS LAST" else "$column NULLS LAST"
    }

    private fun rowOf(rs: ResultSet): MovementRow {
        val proofName = rs.getString("proof_name")
        return MovementRow(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            kind = MovementKind.valueOf(rs.getString("kind")),
            status = MovementStatus.valueOf(rs.getString("status")),
            periodId = rs.getObject("period_id", UUID::class.java),
            frequency = rs.getString("frequency")?.let { PayFrequency.valueOf(it) },
            employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
            effectiveFrom = rs.getObject("effective_from", LocalDate::class.java),
            effectiveTo = rs.getObject("effective_to", LocalDate::class.java),
            reference = rs.getString("reference"),
            reason = rs.getString("reason"),
            employerIgssNumber = rs.getString("employer_igss_number"),
            salaryAdjustment = rs.getLong("salary_adjustment").takeUnless { rs.wasNull() },
            proof =
                proofName?.let { MovementProof(it, rs.getString("proof_mime"), rs.getLong("proof_size")) },
            proofKey = rs.getString("proof_key"),
            draft = rs.getString("draft_data")?.let { mapper.readValue(it, MAP) },
            revision = rs.getInt("revision"),
            runId = rs.getObject("run_id", UUID::class.java),
            authorisedBy = rs.getObject("authorised_by", UUID::class.java),
            authorisedAt = rs.instantOrNull("authorised_at"),
            withdrawnBy = rs.getObject("withdrawn_by", UUID::class.java),
            withdrawnAt = rs.instantOrNull("withdrawn_at"),
            withdrawReason = rs.getString("withdraw_reason"),
            recordedBy = rs.getObject("recorded_by", UUID::class.java),
            createdAt = rs.instant("created_at"),
            version = rs.getLong("version"),
        )
    }

    companion object {
        private const val DRAFT = "draft_data"
        private val MAP = object : tools.jackson.core.type.TypeReference<Map<String, Any?>>() {}
        const val COLUMNS =
            "m.id, m.number, m.kind, m.status, m.period_id, m.frequency, m.payroll_employee_id, m.effective_from, m.effective_to, " +
                "m.reference, m.reason, m.employer_igss_number, m.salary_adjustment, m.proof_key, m.proof_name, m.proof_mime, " +
                "m.proof_size, m.draft_data::text AS draft_data, m.revision, m.run_id, m.authorised_by, m.authorised_at, m.withdrawn_by, " +
                "m.withdrawn_at, m.withdraw_reason, m.recorded_by, m.created_at, m.version"
    }
}
