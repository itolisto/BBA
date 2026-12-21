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

/**
 * BR-PRL-021: how often a labour file is paid. `MENSUAL_ANTICIPO` (T-PRL P2, R-44; a `SALARIO_FIJO` file only) is paid a fortnight
 * advance in `Q1` and the whole month, less the advance, in `MES`.
 */
internal enum class PayFrequency {
    QUINCENAL,
    MENSUAL,
    MENSUAL_ANTICIPO,
    ;

    companion object {
        /** The frequencies a company can default to (UC-PRL-041): a file is given `MENSUAL_ANTICIPO` by its own file (UC-PRL-003). */
        val DEFAULTS: List<PayFrequency> = listOf(QUINCENAL, MENSUAL)
    }
}

/**
 * UC-PRL-001, UC-PRL-041: the company's payroll policy (BR-PRL-025). From T-PRL P2 (R-45) the four provision rates are not part of it:
 * the provisions are V270's exact fractions (BR-PRL-029) and the `*_bp` columns of `payroll_settings` stay in the table, unread.
 */
internal data class PayrollSettingsResponse(
    @field:Schema(description = "Hours a monthly salary is divided by for the hourly rate (BR-PRL-025)")
    val hourDivisor: Int,
    @field:Schema(allowableValues = ["QUINCENAL", "MENSUAL"])
    val defaultFrequency: PayFrequency,
    @field:Schema(
        description = "T-PRL P4, N-44: the company's employer number at IGSS, 1 to 20 digits; null until the first change sets it",
    )
    val employerIgssNumber: String?,
    @field:Schema(description = "0 while the company never changed its settings (the defaults)")
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** UC-PRL-041's body: the whole settings. */
internal data class PayrollSettingsRequest(
    val hourDivisor: Int,
    @field:Schema(allowableValues = ["QUINCENAL", "MENSUAL"])
    val defaultFrequency: PayFrequency,
    @field:Schema(description = "1 to 20 digits, or null to clear it (the whole body replaces the settings)")
    val employerIgssNumber: String?,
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

    /**
     * UC-PRL-041. The employer's IGSS number is set here only while the settings hold none: a number held is never changed or cleared
     * by this write, whatever else it changes (BR-PRL-072; it changes through an authorised `IDENTIDAD` request, UC-PRL-117).
     */
    @Transactional
    fun set(
        expectedVersion: Long,
        values: PayrollSettingsRequest,
        session: CurrentSession,
    ): PayrollSettingsResponse = set(expectedVersion, values, session.userId, numberIsHeld = true)

    private fun set(
        expectedVersion: Long,
        values: PayrollSettingsRequest,
        actor: UUID,
        numberIsHeld: Boolean = false,
    ): PayrollSettingsResponse {
        val current = row(lock = "FOR UPDATE")
        val version = current?.response?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version) // E3
        val before = current?.response ?: DEFAULT
        if (numberIsHeld && before.employerIgssNumber != null && values.employerIgssNumber != before.employerIgssNumber) {
            // E4: nothing is written.
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(EMPLOYER_IGSS, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("reason" to "HELD"))),
            )
        }
        if (valuesOf(before) == values) return before // nothing changed
        val now = clock.instant().toSqlTimestamp()
        val params =
            mapOf(
                "divisor" to values.hourDivisor,
                "aguinaldo" to UNUSED_AGUINALDO_BP,
                "bono14" to UNUSED_BONO14_BP,
                "severance" to UNUSED_SEVERANCE_BP,
                "vacation" to UNUSED_VACATION_BP,
                "frequency" to values.defaultFrequency.name,
                "igss" to values.employerIgssNumber,
                "now" to now,
                "user" to actor,
                "tenant" to TenantContext.require(),
            )
        val id = current?.id ?: UuidV7.generate(clock.instant())
        if (current == null) {
            // Two first changes at once: the second waits on the unique tenant key, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO payroll_settings (id, tenant_id, hour_divisor, aguinaldo_bp, bono14_bp, severance_bp, vacation_bp, " +
                            "default_frequency, employer_igss_number, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (:id, :tenant, :divisor, :aguinaldo, :bono14, :severance, :vacation, :frequency, :igss, " +
                            ":now, :user, :now, :user) " +
                            "ON CONFLICT (tenant_id) DO NOTHING",
                    ).params(params + ("id" to id))
                    .update()
            if (inserted == 0) throw versionConflict(row(lock = null)?.response?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE payroll_settings SET hour_divisor = :divisor, default_frequency = :frequency, " +
                            "employer_igss_number = :igss, updated_at = :now, " +
                            "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).params(params.filterKeys { it !in RATE_PARAMS } + mapOf("id" to id, "version" to version))
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "payroll_settings.update",
                entityType = ENTITY,
                entityId = id,
                before = auditMap(valuesOf(before)),
                after = auditMap(values),
            ),
        )
        return checkNotNull(row(lock = null)).response
    }

    /**
     * UC-PRL-117 (V338 HR-3): an authorised `IDENTIDAD` change writes the company's employer IGSS number, keeping the other settings
     * as they are; the settings row is locked last, after the request, its round, the file and the employee.
     */
    @Transactional
    fun setEmployerIgss(
        number: String?,
        session: CurrentSession,
    ) = setEmployerIgss(number, session.userId)

    /** UC-PRL-022 (V338 HR-1): the first authorised Alta writes the employer number when the settings hold none; [actor] is the approver. */
    @Transactional
    fun setEmployerIgss(
        number: String?,
        actor: UUID,
    ) {
        val current = row(lock = "FOR UPDATE")?.response ?: DEFAULT
        set(current.version, PayrollSettingsRequest(current.hourDivisor, current.defaultFrequency, number), actor)
    }

    /** The employer IGSS number, read `FOR UPDATE` on the settings row (the last lock of an authorisation), or null when none is set. */
    fun employerIgssLocked(): String? = row(lock = "FOR UPDATE")?.response?.employerIgssNumber

    private fun valuesOf(response: PayrollSettingsResponse) =
        PayrollSettingsRequest(response.hourDivisor, response.defaultFrequency, response.employerIgssNumber)

    private fun auditMap(values: PayrollSettingsRequest) =
        mapOf(
            "hourDivisor" to values.hourDivisor,
            "defaultFrequency" to values.defaultFrequency.name,
            "employerIgssNumber" to values.employerIgssNumber,
        )

    private fun row(lock: String?): Row? =
        jdbc
            .sql(
                "SELECT id, hour_divisor, default_frequency, employer_igss_number, version, updated_at, updated_by FROM payroll_settings " +
                    "WHERE tenant_id = :tenant" +
                    (lock?.let { " $it" } ?: ""),
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                Row(
                    rs.getObject("id", UUID::class.java),
                    PayrollSettingsResponse(
                        hourDivisor = rs.getInt("hour_divisor"),
                        defaultFrequency = PayFrequency.valueOf(rs.getString("default_frequency")),
                        employerIgssNumber = rs.getString("employer_igss_number"),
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
        private const val EMPLOYER_IGSS = "employerIgssNumber"

        /**
         * The four rate columns of `payroll_settings` are NOT NULL and stay in the table, unread, until a-71 is answered (T-PRL P2,
         * R-45): a company's first row gives them the values they held, the provisions being V270's exact fractions now (BR-PRL-029).
         */
        private const val UNUSED_AGUINALDO_BP = 833
        private const val UNUSED_BONO14_BP = 833
        private const val UNUSED_SEVERANCE_BP = 972
        private const val UNUSED_VACATION_BP = 417
        private val RATE_PARAMS = setOf("aguinaldo", "bono14", "severance", "vacation")

        /** BR-PRL-025's default: 240 hours (30 x 8), paid by the fortnight. */
        val DEFAULT = PayrollSettingsResponse(240, PayFrequency.QUINCENAL, null, 0, null, null)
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
        val fields = JsonBody.of(body, DIVISOR, FREQUENCY, EMPLOYER_IGSS)
        val divisor = fields.integer(DIVISOR, 1, PayrollSettingsService.MAX_DIVISOR)
        val frequencyText = fields.string(FREQUENCY, required = true, maxLength = MAX_CODE)
        // T-PRL P4: 1 to 20 digits (TOO_LONG above 20 characters, INVALID_FORMAT otherwise); absent or null clears it.
        val igss = fields.string(EMPLOYER_IGSS, required = false, maxLength = MAX_IGSS, pattern = IGSS_DIGITS)
        val frequency = frequencyText?.let { text -> PayFrequency.DEFAULTS.firstOrNull { it.name == text } }
        val extra =
            listOfNotNull(
                FieldError(FREQUENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to PayFrequency.DEFAULTS.map { it.name }))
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
                checkNotNull(frequency),
                igss,
            )
        val saved = settings.set(version, values, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    private companion object {
        const val PATH = "/api/v1/payroll/settings"
        const val DIVISOR = "hourDivisor"
        const val FREQUENCY = "defaultFrequency"
        const val MAX_CODE = 20
        const val EMPLOYER_IGSS = "employerIgssNumber"
        const val MAX_IGSS = 20
        val IGSS_DIGITS = Regex("^[0-9]{1,20}$")
    }
}
