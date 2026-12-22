package com.bbacore.association.aso

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.NamedPerson
import com.bbacore.audit.api.namedPersonOrNull
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * The reads of the association's log (BR-ASO-032), shared by the log's list (UC-ASO-087) and the Board report (UC-ASO-085). Plain reads in
 * the caller's transaction; the table is append-only and the application role only reads and inserts. The one index is
 * `(tenant_id, at DESC, id DESC)`, so every order here is by `at` then `id`.
 */
@Component
internal class AsoLogReader(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val actors: ActorDirectory,
) {
    /** The rows that match [where] (a fragment over `association_log l`, never a client's text), newest first or oldest first. */
    fun rows(
        where: String,
        params: Map<String, Any>,
        descending: Boolean,
        limit: Int,
        offset: Int = 0,
    ): List<LogRowResponse> {
        val direction = if (descending) "DESC" else "ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT l.id, l.at, l.actor, l.seat, l.event, l.subject_type, l.subject_id, l.flag, l.detail::text AS detail " +
                        "FROM association_log l WHERE l.tenant_id = :tenant$where ORDER BY l.at $direction, l.id $direction " +
                        "LIMIT :limit OFFSET :offset",
                ).param("tenant", TenantContext.require())
                .params(params + mapOf("limit" to limit, "offset" to offset))
                .query { rs, _ ->
                    LogRowResponse(
                        rs.getObject("id", UUID::class.java),
                        checkNotNull(rs.instantOrNull("at")),
                        rs.getObject("actor", UUID::class.java),
                        rs.getObject("actor", UUID::class.java)?.let { NamedPerson(it, null) },
                        rs.getString("seat"),
                        rs.getString("event"),
                        rs.getString("subject_type"),
                        rs.getObject("subject_id", UUID::class.java),
                        null,
                        rs.getBoolean("flag"),
                        json.readValue(rs.getString("detail"), MAP),
                    )
                }.list()
        val names = actors.namesOf(rows.mapNotNull { it.actorId }.toSet())
        val numbers = subjectNumbers(rows)
        return rows.map { it.copy(actor = namedPersonOrNull(it.actorId, names), subjectNumber = it.subjectId?.let { id -> numbers[id] }) }
    }

    /**
     * The numbers of the subjects the [rows] name, one query per kind of subject the log numbers (a loan's folio, a member's number, a
     * lot's and a saving's), by the subject's id; a subject of another kind, or a missing one, has none (BR-AUD-005).
     */
    private fun subjectNumbers(rows: List<LogRowResponse>): Map<UUID, String> {
        val numbers = mutableMapOf<UUID, String>()
        for ((type, source) in SUBJECT_NUMBERS) {
            val ids = rows.filter { it.subjectType == type }.mapNotNull { it.subjectId }.toSet()
            if (ids.isEmpty()) continue
            jdbc
                .sql("SELECT id, ${source.column} AS number FROM ${source.table} WHERE tenant_id = :tenant AND id IN (:ids)")
                .param("tenant", TenantContext.require())
                .param("ids", ids.toList())
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
                .list()
                .forEach { (id, number) -> numbers[id] = number }
        }
        return numbers
    }

    private class NumberSource(
        val table: String,
        val column: String,
    )

    private companion object {
        val SUBJECT_NUMBERS =
            mapOf(
                "ASSOCIATION_LOAN" to NumberSource("association_loan", "folio"),
                "ASSOCIATION_MEMBER" to NumberSource("association_member", "member_number"),
                "ASSOCIATION_LOT" to NumberSource("association_lot", "number"),
                "ASSOCIATION_SAVING" to NumberSource("association_saving", "saving_number"),
            )

        val MAP = object : TypeReference<Map<String, Any?>>() {}
    }
}

/** UC-ASO-087 (BR-ASO-032): the association's log, paged. */
@Service
internal class AssociationLogService(
    private val gate: AssociationGate,
    private val reader: AsoLogReader,
) {
    /** The log by subject: newest first by default; no total (`hasNext` only). */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: LogFilter,
    ): LogListResponse {
        gate.require()
        val conditions = StringBuilder()
        val params = mutableMapOf<String, Any>()
        filter.subjectType?.let {
            conditions.append(" AND l.subject_type = :subjectType")
            params["subjectType"] = it
        }
        filter.subjectId?.let {
            conditions.append(" AND l.subject_id = :subjectId")
            params["subjectId"] = it
        }
        filter.flagged?.let {
            conditions.append(" AND l.flag = :flagged")
            params["flagged"] = it
        }
        val descending = request.sort.first().descending
        val rows = reader.rows(conditions.toString(), params, descending, request.size + 1, request.offset)
        return LogListResponse(rows.take(request.size), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }
}
