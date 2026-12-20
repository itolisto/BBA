package com.bbacore.association.aso

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** The association's business "today" (America/Guatemala), as the database's guards read it. */
internal fun Clock.today(): LocalDate = LocalDate.now(withZone(ZoneId.of("America/Guatemala")))

/** BR-ASO-004: at most the last four characters of an account number, never any of the first four: a short number shows nothing. */
internal fun maskedAccountNumber(number: String): String = "****" + number.takeLast(minOf(MASK_TAIL, maxOf(0, number.length - MASK_TAIL)))

private const val MASK_TAIL = 4

/** One cent figure of `base * bps / 10000`, half-up (BR-ASO-006). */
internal fun halfUpBps(
    base: Long,
    bps: Int,
): Long = (base * bps + 5_000) / 10_000

/**
 * The extraordinary deduction of a payroll instruction (BR-ASO-005): a percentage of [base] half-up, a fixed amount, or none. The one
 * place both the instruction's projection and the savings' flags (BR-ASO-007) read it.
 */
internal fun extraAmountOf(
    mode: String,
    base: Long,
    extraBps: Int?,
    extraAmount: Long?,
): Long =
    when (mode) {
        "PORCENTAJE" -> halfUpBps(base, checkNotNull(extraBps))
        "MONTO_FIJO" -> checkNotNull(extraAmount)
        else -> 0L
    }

/** BR-ASO-001: the company is an association when it has association settings; every endpoint but UC-ASO-001 checks it first. */
@Component
internal class AssociationGate(
    private val jdbc: JdbcClient,
) {
    fun enabled(): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM association_settings WHERE tenant_id = :tenant)")
            .param("tenant", TenantContext.require())
            .query(Boolean::class.java)
            .single()

    fun require() {
        if (!enabled()) throw ApiException(AsoErrorCode.ASO_NOT_ENABLED)
    }

    /** The settings row locked `FOR NO KEY UPDATE`, its version checked against the client's (UC-ASO-002, UC-ASO-014). */
    fun lockSettings(expectedVersion: Long): Long {
        val version =
            jdbc
                .sql("SELECT version FROM association_settings WHERE tenant_id = :tenant FOR NO KEY UPDATE")
                .param("tenant", TenantContext.require())
                .query(Long::class.java)
                .optional()
                .orElseThrow { ApiException(AsoErrorCode.ASO_NOT_ENABLED) }
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version))
        return version
    }
}

/** The association's log ("bitacora", append-only) and the audit event of the same change, written together. */
@Component
internal class AssociationJournal(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    fun record(
        actor: UUID,
        event: String,
        subjectType: String,
        subjectId: UUID?,
        detail: Map<String, Any?>,
        flag: Boolean = false,
        severity: AuditSeverity = AuditSeverity.INFO,
    ) {
        log(actor, event, subjectType, subjectId, detail, flag)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = event,
                entityType = subjectType.lowercase(),
                entityId = subjectId,
                after = detail,
                severity = severity,
            ),
        )
    }

    /** A row of the log with no audit event of its own: what one audited change did to each of the loans it touched (UC-ASO-066). */
    fun log(
        actor: UUID,
        event: String,
        subjectType: String,
        subjectId: UUID?,
        detail: Map<String, Any?>,
        flag: Boolean = false,
    ) {
        jdbc
            .sql(
                "INSERT INTO association_log (tenant_id, at, actor, event, subject_type, subject_id, detail, flag) " +
                    "VALUES (:tenant, :at, :actor, :event, :type, :subject, CAST(:detail AS jsonb), :flag)",
            ).param("tenant", TenantContext.require())
            .param("at", clock.instant().toSqlTimestamp())
            .param("actor", actor)
            .param("event", event)
            .param("type", subjectType)
            .param("subject", subjectId)
            .param("detail", Json.write(detail))
            .param("flag", flag)
            .update()
    }
}

/** A tiny writer for the log's `detail`: codes, numbers and dates only, never text meant for a person. */
internal object Json {
    fun write(value: Any?): String =
        when (value) {
            null -> "null"
            is Map<*, *> -> value.entries.joinToString(",", "{", "}") { "${write(it.key.toString())}:${write(it.value)}" }
            is Iterable<*> -> value.joinToString(",", "[", "]") { write(it) }
            is Number, is Boolean -> value.toString()
            else ->
                "\"" +
                    value
                        .toString()
                        .flatMap { c ->
                            when {
                                c == '"' || c == '\\' -> listOf('\\', c)
                                c < ' ' -> "\\u%04x".format(c.code).toList()
                                else -> listOf(c)
                            }
                        }.joinToString("") + "\""
        }
}

internal object AsoHttp {
    const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"

    /** A path id that is not a UUID is a resource that does not exist. */
    fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    /** One answer with JsonBody's errors and [extra], or nothing when there is none. */
    fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }
}
