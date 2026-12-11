package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** BR-PRL-021: how often a labour file is paid. */
internal enum class PayFrequency { QUINCENAL, MENSUAL }

/** UC-PRL-001, UC-PRL-041: the company's payroll policy (BR-PRL-025, BR-PRL-029). */
internal data class PayrollSettingsResponse(
    @field:Schema(description = "Hours a monthly salary is divided by for the hourly rate (BR-PRL-025)")
    val hourDivisor: Int,
    @field:Schema(description = "Provision rates in basis points of the period's salary (BR-PRL-029)")
    val aguinaldoBp: Int,
    val bono14Bp: Int,
    val severanceBp: Int,
    val vacationBp: Int,
    val defaultFrequency: PayFrequency,
    @field:Schema(description = "0 while the company never changed its settings (the defaults)")
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** UC-PRL-041's body: the whole settings. */
internal data class PayrollSettingsRequest(
    val hourDivisor: Int,
    val aguinaldoBp: Int,
    val bono14Bp: Int,
    val severanceBp: Int,
    val vacationBp: Int,
    val defaultFrequency: PayFrequency,
)

/**
 * UC-PRL-001, UC-PRL-041: one `payroll_settings` row per company, created by its first change; no row means [DEFAULT] at version 0
 * (UC-POS-008's precedent). Plain SQL with a lock and a conditional update; the database's guard keeps the row's invariants.
 */
@Service
internal class PayrollSettingsService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val response: PayrollSettingsResponse,
    )

    /** UC-PRL-001. */
    @Transactional(readOnly = true)
    fun get(): PayrollSettingsResponse = row(lock = null)?.response ?: DEFAULT

    /** UC-PRL-041. */
    @Transactional
    fun set(
        expectedVersion: Long,
        values: PayrollSettingsRequest,
        session: CurrentSession,
    ): PayrollSettingsResponse {
        val current = row(lock = "FOR UPDATE")
        val version = current?.response?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version) // E3
        val before = current?.response ?: DEFAULT
        if (valuesOf(before) == values) return before // nothing changed
        val now = clock.instant().toSqlTimestamp()
        val params =
            mapOf(
                "divisor" to values.hourDivisor,
                "aguinaldo" to values.aguinaldoBp,
                "bono14" to values.bono14Bp,
                "severance" to values.severanceBp,
                "vacation" to values.vacationBp,
                "frequency" to values.defaultFrequency.name,
                "now" to now,
                "user" to session.userId,
                "tenant" to TenantContext.require(),
            )
        val id = current?.id ?: UuidV7.generate(clock.instant())
        if (current == null) {
            // Two first changes at once: the second waits on the unique tenant key, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO payroll_settings (id, tenant_id, hour_divisor, aguinaldo_bp, bono14_bp, severance_bp, vacation_bp, " +
                            "default_frequency, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :divisor, " +
                            ":aguinaldo, :bono14, :severance, :vacation, :frequency, :now, :user, :now, :user) " +
                            "ON CONFLICT (tenant_id) DO NOTHING",
                    ).params(params + ("id" to id))
                    .update()
            if (inserted == 0) throw versionConflict(row(lock = null)?.response?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE payroll_settings SET hour_divisor = :divisor, aguinaldo_bp = :aguinaldo, bono14_bp = :bono14, " +
                            "severance_bp = :severance, vacation_bp = :vacation, default_frequency = :frequency, updated_at = :now, " +
                            "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(params + mapOf("id" to id, "version" to version))
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_settings.update",
                entityType = ENTITY,
                entityId = id,
                before = auditMap(valuesOf(before)),
                after = auditMap(values),
            ),
        )
        return checkNotNull(row(lock = null)).response
    }

    private fun valuesOf(response: PayrollSettingsResponse) =
        PayrollSettingsRequest(
            response.hourDivisor,
            response.aguinaldoBp,
            response.bono14Bp,
            response.severanceBp,
            response.vacationBp,
            response.defaultFrequency,
        )

    private fun auditMap(values: PayrollSettingsRequest) =
        mapOf(
            "hourDivisor" to values.hourDivisor,
            "aguinaldoBp" to values.aguinaldoBp,
            "bono14Bp" to values.bono14Bp,
            "severanceBp" to values.severanceBp,
            "vacationBp" to values.vacationBp,
            "defaultFrequency" to values.defaultFrequency.name,
        )

    private fun row(lock: String?): Row? =
        jdbc
            .sql(
                "SELECT id, hour_divisor, aguinaldo_bp, bono14_bp, severance_bp, vacation_bp, default_frequency, version, updated_at, " +
                    "updated_by FROM payroll_settings WHERE tenant_id = :tenant" + (lock?.let { " $it" } ?: ""),
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                Row(
                    rs.getObject("id", UUID::class.java),
                    PayrollSettingsResponse(
                        hourDivisor = rs.getInt("hour_divisor"),
                        aguinaldoBp = rs.getInt("aguinaldo_bp"),
                        bono14Bp = rs.getInt("bono14_bp"),
                        severanceBp = rs.getInt("severance_bp"),
                        vacationBp = rs.getInt("vacation_bp"),
                        defaultFrequency = PayFrequency.valueOf(rs.getString("default_frequency")),
                        version = rs.getLong("version"),
                        updatedAt = rs.instantOrNull("updated_at"),
                        updatedBy = rs.getObject("updated_by", UUID::class.java),
                    ),
                )
            }.optional()
            .orElse(null)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val ENTITY = "payroll_settings"
        const val MAX_DIVISOR = 744L
        const val MAX_BP = 10_000L

        /** BR-PRL-025 and BR-PRL-029's defaults: 240 hours, 1/12, 1/12, (1 + 1/6) / 12 and 15/30 / 12. */
        val DEFAULT = PayrollSettingsResponse(240, 833, 833, 972, 417, PayFrequency.QUINCENAL, 0, null, null)
    }
}

@RestController
@Tag(name = "PRL")
internal class PayrollSettingsController(
    private val settings: PayrollSettingsService,
) {
    @RequiresPermission(PrlPermissions.READ)
    @GetMapping(PATH)
    @Operation(operationId = "getPayrollSettings", summary = "UC-PRL-001: See the company's payroll settings")
    fun get(request: HttpServletRequest): ResponseEntity<PayrollSettingsResponse> {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it)) }
        val found = settings.get()
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(found.version)).body(found)
    }

    @RequiresPermission(PrlPermissions.SETTINGS)
    @PutMapping(PATH)
    @Operation(operationId = "setPayrollSettings", summary = "UC-PRL-041: Change the company's payroll settings")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollSettingsRequest::class))])
    fun set(
        @Parameter(description = "The settings' version as UC-PRL-001 gave it, quoted; `\"0\"` when never set", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollSettingsResponse> {
        val fields = JsonBody.of(body, DIVISOR, AGUINALDO, BONO14, SEVERANCE, VACATION, FREQUENCY)
        val divisor = fields.integer(DIVISOR, 1, PayrollSettingsService.MAX_DIVISOR)
        val rates = listOf(AGUINALDO, BONO14, SEVERANCE, VACATION).map { fields.integer(it, 0, PayrollSettingsService.MAX_BP) }
        val frequencyText = fields.string(FREQUENCY, required = true, maxLength = MAX_CODE)
        val frequency = frequencyText?.let { text -> PayFrequency.entries.firstOrNull { it.name == text } }
        val extra =
            listOfNotNull(
                FieldError(FREQUENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to PayFrequency.entries.map { it.name }))
                    .takeIf { frequencyText != null && frequency == null },
            )
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E2
        val version = IfMatch.parse(ifMatch) // E3
        val values =
            PayrollSettingsRequest(
                checkNotNull(divisor).toInt(),
                checkNotNull(rates[0]).toInt(),
                checkNotNull(rates[1]).toInt(),
                checkNotNull(rates[2]).toInt(),
                checkNotNull(rates[3]).toInt(),
                checkNotNull(frequency),
            )
        val saved = settings.set(version, values, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    private companion object {
        const val PATH = "/api/v1/payroll/settings"
        const val DIVISOR = "hourDivisor"
        const val AGUINALDO = "aguinaldoBp"
        const val BONO14 = "bono14Bp"
        const val SEVERANCE = "severanceBp"
        const val VACATION = "vacationBp"
        const val FREQUENCY = "defaultFrequency"
        const val MAX_CODE = 20
    }
}
