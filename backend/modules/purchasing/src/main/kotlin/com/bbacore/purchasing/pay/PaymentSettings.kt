package com.bbacore.purchasing.pay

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
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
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

/** UC-PAY-038, UC-PAY-039: the company's payment settings (BR-PAY-043). */
@Schema(description = "The payment settings: the account groups an adjustment line may not use")
internal data class PaymentSettingsResponse(
    @field:Schema(
        description = "Account code prefixes, 1 to 9 digits each, at most 20; 111, 112, 113, 211, 221 and 231 by default (c-49 a)",
    )
    val excludedPrefixes: List<String>,
    @field:Schema(description = "0 for a company that never set it; send it as If-Match to change it")
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** The body of UC-PAY-039. */
internal data class PaymentSettingsRequest(
    @field:Schema(description = "Account code prefixes, 1 to 9 digits each, at most 20; each different") val excludedPrefixes: List<String>,
)

/**
 * UC-PAY-038, UC-PAY-039 (BR-PAY-043): one `payment_setting` row per company, created by its first change; no row means
 * [DEFAULT_PREFIXES] and version 0 (the precedent of `cash_setting`). Plain SQL with a lock and a conditional update; the database
 * keeps the row's invariants (`payment_setting_guard`).
 */
@Service
internal class PaymentSettingsService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val response: PaymentSettingsResponse,
    )

    /** UC-PAY-038. */
    @Transactional(readOnly = true)
    fun get(): PaymentSettingsResponse = row(lock = null)?.response ?: DEFAULT

    /**
     * BR-PAY-043: the groups an adjustment line may not use, with the company's row shared until the commit (a change waits for the
     * preparation or the approval that reads it; the default without a row).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun excludedPrefixesShared(): List<String> = row(lock = "FOR SHARE")?.response?.excludedPrefixes ?: DEFAULT_PREFIXES

    /** UC-PAY-039. */
    @Transactional
    fun set(
        expectedVersion: Long,
        prefixes: List<String>,
        session: CurrentSession,
    ): PaymentSettingsResponse {
        val current = row(lock = "FOR UPDATE")
        val version = current?.response?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version) // E2
        val before = current?.response?.excludedPrefixes ?: DEFAULT_PREFIXES
        if (before == prefixes) return current?.response ?: DEFAULT // A1
        val now = clock.instant().toSqlTimestamp()
        val id = current?.id ?: UuidV7.generate(clock.instant())
        if (current == null) {
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO payment_setting (id, tenant_id, excluded_prefixes, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (:id, :tenant, :prefixes, :now, :user, :now, :user) ON CONFLICT (tenant_id) DO NOTHING",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .param("prefixes", SqlArrayValue("text", *prefixes.toTypedArray()))
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(row(lock = null)?.response?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE payment_setting SET excluded_prefixes = :prefixes, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("prefixes", SqlArrayValue("text", *prefixes.toTypedArray()))
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payment_setting.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("excludedPrefixes" to before),
                after = mapOf("excludedPrefixes" to prefixes),
            ),
        )
        return checkNotNull(row(lock = null)).response
    }

    private fun row(lock: String?): Row? =
        jdbc
            .sql(
                "SELECT id, excluded_prefixes, version, updated_at, updated_by FROM payment_setting WHERE tenant_id = :tenant" +
                    (lock?.let { " $it" } ?: ""),
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                Row(
                    rs.getObject("id", UUID::class.java),
                    PaymentSettingsResponse(
                        excludedPrefixes = (rs.getArray("excluded_prefixes").array as Array<*>).map { it as String },
                        version = rs.getLong("version"),
                        updatedAt = rs.instantOrNull("updated_at"),
                        updatedBy = rs.getObject("updated_by", UUID::class.java),
                    ),
                )
            }.optional()
            .orElse(null)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val ENTITY = "payment_setting"

        /** c-49 a: bank and cash (111), receivables (112, 113), payables (211), (221) and provisions (231). */
        val DEFAULT_PREFIXES = listOf("111", "112", "113", "211", "221", "231")
        val DEFAULT = PaymentSettingsResponse(DEFAULT_PREFIXES, 0, null, null)
        const val MAX_PREFIXES = 20
    }
}

@RestController
@Tag(name = "PAY")
internal class PaymentSettingsController(
    private val settings: PaymentSettingsService,
) {
    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping(PATH)
    @Operation(
        operationId = "getPaymentSettings",
        summary = "UC-PAY-038: See the payment settings (the account groups an adjustment may not use)",
    )
    fun get(request: HttpServletRequest): ResponseEntity<PaymentSettingsResponse> {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it)) }
        val found = settings.get()
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(found.version)).body(found)
    }

    @RequiresPermission(PayPermissions.PAYMENT_SETTING_UPDATE)
    @PutMapping(PATH)
    @Operation(operationId = "setPaymentSettings", summary = "UC-PAY-039: Change the payment settings")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PaymentSettingsRequest::class))])
    fun set(
        @Parameter(description = "The settings' version as UC-PAY-038 gave it, quoted; `\"0\"` when never set", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PaymentSettingsResponse> {
        // E3: every fault of the body in one answer.
        val fields = JsonBody.of(body, EXCLUDED_PREFIXES)
        val raw = body?.get(EXCLUDED_PREFIXES)
        val errors = mutableListOf<FieldError>()
        val prefixes = mutableListOf<String>()
        when {
            raw == null || raw.isNull -> errors += FieldError(EXCLUDED_PREFIXES, FieldErrorCode.REQUIRED)
            !raw.isArray || raw.size() > PaymentSettingsService.MAX_PREFIXES ->
                errors +=
                    FieldError(
                        EXCLUDED_PREFIXES,
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf(
                            "min" to 0,
                            "max" to PaymentSettingsService.MAX_PREFIXES,
                        ),
                    )
            else ->
                raw.forEachIndexed { index, item ->
                    val text = if (item.isString) item.stringValue() else null
                    when {
                        text == null || !PREFIX.matches(text) ->
                            errors +=
                                FieldError(
                                    "$EXCLUDED_PREFIXES[$index]",
                                    FieldErrorCode.INVALID_FORMAT,
                                    mapOf(
                                        "format" to "accountCodePrefix",
                                    ),
                                )
                        text in prefixes -> errors += FieldError("$EXCLUDED_PREFIXES[$index]", FieldErrorCode.NOT_UNIQUE)
                        else -> prefixes += text
                    }
                }
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + errors)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val version = IfMatch.parse(ifMatch) // E2
        val saved = settings.set(version, prefixes, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    private companion object {
        const val PATH = "/api/v1/payment-settings"
        const val EXCLUDED_PREFIXES = "excludedPrefixes"
        val PREFIX = Regex("^[0-9]{1,9}$")
    }
}
