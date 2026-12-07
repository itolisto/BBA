package com.bbacore.audit

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * UC-AUD-003: the audit log as a CSV (BR-AUD-004). The rows and the export's own event `audit.export` (WARNING: bank and personal
 * data leave the system) are one REPEATABLE READ transaction, so the event's count is the file's. The headers and fixed labels are
 * Spanish, as the books' files (`backend/CLAUDE.md`, the open point on server-produced documents); actions and record types stay
 * codes, the values the list filters by. Nothing is redacted: the file holds what UC-AUD-002 shows to `audit.read`, and secrets
 * never enter an event (ADR-0010).
 */
@Service
internal class AuditExportService(
    private val log: AuditLogService,
    private val audit: AuditWriter,
    private val json: JsonMapper,
    @param:Value("\${bba.audit.csv-max-events:50000}") private val max: Int,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun export(
        filter: AuditFilter,
        descending: Boolean,
        session: CurrentSession,
    ): Csv {
        val rows = log.matching(filter, descending, max) ?: throw ApiException(AuditErrorCode.AUD_EXPORT_TOO_LARGE, mapOf("max" to max))
        val csv = Csv().row(*HEADERS)
        rows.forEach {
            csv.row(
                TIME.format(it.occurredAt.atZone(GUATEMALA)),
                actorName(it.actor),
                it.action,
                it.entityType,
                it.entityId?.toString(),
                SEVERITY.getValue(it.severity),
                compact(it.before),
                compact(it.after),
                it.ip,
                it.userAgent,
                it.traceId,
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "audit.export",
                entityType = "audit_log",
                entityId = null,
                after = filter.described(descending) + mapOf("format" to "csv", "events" to rows.size),
                severity = AuditSeverity.WARNING,
            ),
        )
        return csv
    }

    /** The JSON of a change on one line, without the spaces PostgreSQL's `jsonb` text puts in. */
    private fun compact(text: String?): String? = text?.let { json.writeValueAsString(json.readTree(it)) }

    private fun actorName(actor: ActorView): String =
        when (actor.type) {
            ActorType.SYSTEM -> "Sistema"
            ActorType.PLATFORM_STAFF -> "Soporte de la plataforma"
            ActorType.USER -> actor.name ?: actor.id?.toString() ?: ""
        }

    /** The filters as the export's event records them: only those given, as the query spelled them. */
    private fun AuditFilter.described(descending: Boolean): Map<String, Any?> =
        listOfNotNull(
            "dateFrom" to dateFrom?.toString(),
            "dateTo" to dateTo?.toString(),
            ("severity" to severities.map { it.name }.sorted()).takeIf { severities.isNotEmpty() },
            ("actorId" to actorId?.toString()).takeIf { actorId != null },
            ("action" to actions.sorted()).takeIf { actions.isNotEmpty() },
            ("entityType" to entityType).takeIf { entityType != null },
            ("entityId" to entityId?.toString()).takeIf { entityId != null },
            "sort" to (if (descending) "-occurredAt" else "occurredAt"),
        ).toMap()

    private companion object {
        val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val HEADERS =
            arrayOf<Any?>(
                "Fecha y hora (Guatemala)",
                "Usuario",
                "Acción",
                "Tipo de registro",
                "Id del registro",
                "Severidad",
                "Antes",
                "Después",
                "Dirección IP",
                "Navegador",
                "Traza",
            )
        val SEVERITY =
            mapOf(AuditSeverity.INFO to "Información", AuditSeverity.WARNING to "Alerta", AuditSeverity.CRITICAL to "Crítico")
    }
}
