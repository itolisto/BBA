package com.bbacore.reporting.rep

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

// V270 (T-BUD B1): a fiscal year's budget settings, the warning threshold (UC-REP-029, UC-REP-030; BR-REP-029).

@Schema(description = "UC-REP-029: the warning percentage in force")
internal data class BudgetThresholdInForce(
    @field:Schema(description = "1 to 100") val percent: Int,
    @field:Schema(description = "True when none was ever set: the 80 of BR-REP-029") val default: Boolean,
)

@Schema(description = "UC-REP-029: one change of the threshold")
internal data class BudgetThresholdChange(
    val percent: Int,
    val setBy: BudgetPersonRef,
    val setAt: Instant,
)

@Schema(description = "UC-REP-029: a year's budget settings")
internal data class BudgetYearResponse(
    val year: Int,
    val threshold: BudgetThresholdInForce,
    @field:Schema(description = "Every change, newest first") val history: List<BudgetThresholdChange>,
)

@Schema(description = "UC-REP-030: the year's warning percentage")
internal data class SetBudgetThresholdRequest(
    @field:Schema(description = "An integer from 1 to 100", example = "85") val percent: Int,
)

/**
 * UC-REP-029 and UC-REP-030: the year's warning threshold (BR-REP-029). Append-only: a change inserts a row (`budget_warning_threshold`,
 * migration `rep_budget_cells`), the newest is in force and none means [DEFAULT_PERCENT]. A change takes the year's advisory lock of the
 * threshold, so two at once leave two rows in a defined order, and a percentage equal to the one in force writes nothing.
 */
@Service
internal class BudgetYearService(
    private val jdbc: JdbcClient,
    private val budgets: BudgetService,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun get(year: Int): BudgetYearResponse = response(year)

    /** The percentage in force for [year] (UC-REP-016's alert state reads it too), [DEFAULT_PERCENT] when none was set. */
    @Transactional(readOnly = true)
    fun percentIn(year: Int): Int = history(year).firstOrNull()?.percent ?: DEFAULT_PERCENT

    @Transactional
    fun set(
        year: Int,
        percent: Int,
        session: CurrentSession,
    ): BudgetYearResponse {
        budgets.checkYear(year) // E2
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "SELECT pg_advisory_xact_lock(hashtextextended('reporting.budget-threshold:' || CAST(:tenant AS text) || ':' || :year, 0))",
            ).param("tenant", tenant)
            .param("year", year.toString())
            .query { _, _ -> 1 }
            .single()
        val current = history(year).firstOrNull()
        if (current?.percent == percent) return response(year) // A1
        val id = UuidV7.generate(clock.instant())
        jdbc
            .sql(
                "INSERT INTO budget_warning_threshold (id, tenant_id, fiscal_year, percent, set_by, set_at) " +
                    "VALUES (:id, :tenant, :year, :percent, :user, :now)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("year", year)
            .param("percent", percent)
            .param("user", session.userId)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_threshold.set",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to year, "percent" to (current?.percent ?: DEFAULT_PERCENT)),
                after = mapOf("year" to year, "percent" to percent),
            ),
        )
        return response(year)
    }

    private fun response(year: Int): BudgetYearResponse {
        val rows = history(year)
        val names = actors.namesOf(rows.map { it.setBy }.toSet())
        return BudgetYearResponse(
            year = year,
            threshold = BudgetThresholdInForce(rows.firstOrNull()?.percent ?: DEFAULT_PERCENT, rows.isEmpty()),
            history = rows.map { BudgetThresholdChange(it.percent, BudgetPersonRef(it.setBy, names[it.setBy]), it.setAt) },
        )
    }

    /** `budget_warning_threshold_year_idx`: the year's changes, the newest first. */
    private fun history(year: Int): List<ThresholdRow> =
        jdbc
            .sql(
                "SELECT percent, set_by, set_at FROM budget_warning_threshold WHERE tenant_id = :tenant AND fiscal_year = :year " +
                    "ORDER BY set_at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> ThresholdRow(rs.getInt("percent"), rs.getObject("set_by", UUID::class.java), rs.instant("set_at")) }
            .list()

    private data class ThresholdRow(
        val percent: Int,
        val setBy: UUID,
        val setAt: Instant,
    )

    internal companion object {
        const val ENTITY = "budget_warning_threshold"

        /** BR-REP-029: the percentage of a year nobody set. */
        const val DEFAULT_PERCENT = 80
    }
}

/** UC-REP-029 and UC-REP-030. */
@RestController
@Tag(name = "REP")
internal class BudgetYearController(
    private val years: BudgetYearService,
) {
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH)
    @Operation(operationId = "getBudgetYear", summary = "UC-REP-029: A year's budget settings: the warning threshold and its history")
    fun get(
        @Parameter(schema = Schema(type = "integer")) @PathVariable year: String,
    ): BudgetYearResponse = years.get(year(year))

    @RequiresPermission(RepPermissions.BUDGET_CONFIGURE)
    @PutMapping("$PATH/threshold")
    @Operation(operationId = "setBudgetThreshold", summary = "UC-REP-030: Set the year's warning threshold")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SetBudgetThresholdRequest::class))])
    fun set(
        @Parameter(schema = Schema(type = "integer")) @PathVariable year: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetYearResponse {
        val fiscalYear = year(year)
        val fields = JsonBody.of(body, PERCENT)
        val percent = fields.integer(PERCENT, 1, 100)
        fields.validate()
        return years.set(fiscalYear, checkNotNull(percent).toInt(), session)
    }

    /** E2 of UC-REP-029: a path that is not a year of 2000 to 2999 names no resource. */
    private fun year(text: String): Int =
        text.takeIf { YEAR.matches(it) }?.toInt()?.takeIf { it in 2000..2999 } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val PATH = "/api/v1/budget-years/{year}"
        const val PERCENT = "percent"
        val YEAR = Regex("^[0-9]{4}$")
    }
}
