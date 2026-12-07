package com.bbacore.audit

import com.bbacore.audit.api.AuditSeverity
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** UC-AUD-001 and UC-AUD-002: the company's audit log, newest first, by cursor; UC-AUD-003: the same as a CSV file. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "AUD")
internal class AuditController(
    private val log: AuditLogService,
    private val exports: AuditExportService,
) {
    @RequiresPermission(AuditPermissions.AUDIT_READ)
    @GetMapping("/audit-events")
    @Operation(operationId = "listAuditEvents", summary = "UC-AUD-001: List the audit log")
    @Parameter(
        name = SORT,
        `in` = ParameterIn.QUERY,
        description = "`-occurredAt` (default, newest first) or `occurredAt`",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = SEVERITY,
        `in` = ParameterIn.QUERY,
        description = "Repeatable.",
        array = ArraySchema(schema = Schema(implementation = AuditSeverity::class)),
    )
    @Parameter(
        name = DATE_FROM,
        `in` = ParameterIn.QUERY,
        description = "A day in Guatemala, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = DATE_TO,
        `in` = ParameterIn.QUERY,
        description = "A day in Guatemala, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = ACTOR_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = ACTION,
        `in` = ParameterIn.QUERY,
        description = "Repeatable.",
        array = ArraySchema(schema = Schema(type = "string", maxLength = 64)),
    )
    @Parameter(name = ENTITY_TYPE, `in` = ParameterIn.QUERY, schema = Schema(type = "string", maxLength = 64))
    @Parameter(
        name = ENTITY_ID,
        `in` = ParameterIn.QUERY,
        description = "Needs `entityType`",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = CURSOR, `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun list(request: HttpServletRequest): AuditPage {
        val query = Query(request)
        query.onlyKnown(ACCEPTED)
        val (filter, descending) = filterOf(query, datesRequired = false)
        return log.list(filter, descending, query.one(CURSOR), query.size())
    }

    @RequiresPermission(AuditPermissions.AUDIT_EXPORT)
    @GetMapping("/audit-events/export")
    @Operation(
        operationId = "exportAuditEvents",
        summary = "UC-AUD-003: Export the audit log as CSV",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The events as a CSV file (UTF-8 with a byte order mark)",
                content = [Content(mediaType = Csv.MEDIA_TYPE_VALUE, schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    @Parameter(
        name = SORT,
        `in` = ParameterIn.QUERY,
        description = "`-occurredAt` (default, newest first) or `occurredAt`",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = SEVERITY,
        `in` = ParameterIn.QUERY,
        description = "Repeatable.",
        array = ArraySchema(schema = Schema(implementation = AuditSeverity::class)),
    )
    @Parameter(
        name = DATE_FROM,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "A day in Guatemala, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = DATE_TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "A day in Guatemala, inclusive; at most 366 days after `dateFrom`",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = ACTOR_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = ACTION,
        `in` = ParameterIn.QUERY,
        description = "Repeatable.",
        array = ArraySchema(schema = Schema(type = "string", maxLength = 64)),
    )
    @Parameter(name = ENTITY_TYPE, `in` = ParameterIn.QUERY, schema = Schema(type = "string", maxLength = 64))
    @Parameter(
        name = ENTITY_ID,
        `in` = ParameterIn.QUERY,
        description = "Needs `entityType`",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun export(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request)
        query.onlyKnown(EXPORT_ACCEPTED)
        val (filter, descending) = filterOf(query, datesRequired = true)
        return exports.export(filter, descending, session).toResponse("bitacora-${filter.dateFrom}-${filter.dateTo}.csv")
    }

    /** UC-AUD-001's filters and sort, checked; UC-AUD-003 requires both dates (BR-AUD-004). */
    private fun filterOf(
        query: Query,
        datesRequired: Boolean,
    ): Pair<AuditFilter, Boolean> {
        val descending =
            when (query.one(SORT)) {
                null, "-occurredAt" -> true
                "occurredAt" -> false
                else ->
                    throw ApiException(
                        GenericErrorCode.SORT_FIELD_INVALID,
                        mapOf("field" to query.one(SORT)!!.removePrefix("-"), "allowed" to listOf("occurredAt")),
                    )
            }
        val severities =
            query
                .all(SEVERITY)
                .map { value ->
                    AuditSeverity.entries.firstOrNull { it.name == value }
                        ?: throw invalid(SEVERITY)
                }.toSet()
        val from = query.date(DATE_FROM)
        val to = query.date(DATE_TO)
        if (datesRequired && from == null) throw invalid(DATE_FROM)
        if (datesRequired && to == null) throw invalid(DATE_TO)
        if (from != null && to != null) {
            if (to.isBefore(from)) throw invalid(DATE_TO)
            if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw invalid(DATE_TO)
        }
        // Codes are `resource.verb` and table names: anything else (a separator of the cursor's scope among them) is refused.
        val actions = query.all(ACTION).onEach { if (!CODE.matches(it)) throw invalid(ACTION) }.toSet()
        if (actions.size > MAX_ACTIONS) throw invalid(ACTION)
        val entityType = query.one(ENTITY_TYPE)?.also { if (!CODE.matches(it)) throw invalid(ENTITY_TYPE) }
        val entityId = query.uuid(ENTITY_ID)
        if (entityId != null && entityType == null) throw invalid(ENTITY_ID)
        return AuditFilter(severities, from, to, query.uuid(ACTOR_ID), actions, entityType, entityId) to descending
    }

    @RequiresPermission(AuditPermissions.AUDIT_READ)
    @GetMapping("/audit-events/{id}")
    @Operation(operationId = "getAuditEvent", summary = "UC-AUD-002: Get an audit event")
    fun get(
        @PathVariable id: UUID,
    ): AuditEventDetailResponse = log.get(id)

    /** The query string of UC-AUD-001, read strictly: an unknown or malformed parameter is `QUERY_PARAM_INVALID`. */
    private class Query(
        private val request: HttpServletRequest,
    ) {
        fun onlyKnown(accepted: Set<String>) {
            request.parameterMap.keys
                .sorted()
                .firstOrNull { it !in accepted }
                ?.let { throw invalid(it) }
        }

        fun all(name: String): List<String> =
            (request.parameterMap[name] ?: emptyArray()).toList().onEach { if (JsonBody.hasControlCharacter(it)) throw invalid(name) }

        fun one(name: String): String? {
            val values = all(name)
            if (values.size > 1) throw invalid(name)
            return values.singleOrNull()
        }

        fun date(name: String): LocalDate? =
            one(name)?.let { text ->
                if (!DATE.matches(text)) throw invalid(name)
                runCatching { LocalDate.parse(text) }.getOrElse { throw invalid(name) }
            }

        fun uuid(name: String): UUID? = one(name)?.let { JsonBody.parseUuid(it) ?: throw invalid(name) }

        fun size(): Int =
            one(SIZE)?.let {
                val n = it.toIntOrNull() ?: throw invalid(SIZE)
                if (n !in 1..MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to MAX_SIZE))
                n
            } ?: DEFAULT_SIZE
    }

    private companion object {
        const val SORT = "sort"
        const val SEVERITY = "severity"
        const val DATE_FROM = "dateFrom"
        const val DATE_TO = "dateTo"
        const val ACTOR_ID = "actorId"
        const val ACTION = "action"
        const val ENTITY_TYPE = "entityType"
        const val ENTITY_ID = "entityId"
        const val CURSOR = "cursor"
        const val SIZE = "size"
        const val DEFAULT_SIZE = 50
        const val MAX_SIZE = 200
        const val MAX_ACTIONS = 20
        val CODE = Regex("^[a-z][a-z0-9_]{0,40}(\\.[a-z][a-z0-9_]{0,40})?$")
        const val MAX_DAYS = 366L
        val EXPORT_ACCEPTED = setOf(SORT, SEVERITY, DATE_FROM, DATE_TO, ACTOR_ID, ACTION, ENTITY_TYPE, ENTITY_ID)
        val ACCEPTED = EXPORT_ACCEPTED + setOf(CURSOR, SIZE)
        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
    }
}
