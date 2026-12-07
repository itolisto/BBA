package com.bbacore.assets.ast

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@Schema(description = "One asset of an opening load (UC-AST-006): codes, not ids")
internal data class OpeningLoadRow(
    @field:Schema(maxLength = 20) val classCode: String,
    @field:Schema(maxLength = 200) val description: String,
    @field:Schema(maxLength = 60, nullable = true) val serial: String?,
    @field:Schema(maxLength = 100, nullable = true) val custodian: String?,
    @field:Schema(maxLength = 40, nullable = true) val previousCode: String?,
    @field:Schema(maxLength = 100, nullable = true) val reference: String?,
    val acquisitionDate: LocalDate,
    @field:Schema(description = "Cents") val cost: Long,
    @field:Schema(description = "Cents") val openingAccumulated: Long,
    @field:Schema(description = "`YYYY-MM`; required when `openingAccumulated` is above 0", nullable = true) val depreciatedThrough:
        String?,
    @field:Schema(description = "`YYYY-MM`") val startMonth: String,
    @field:Schema(description = "Basis points; the class's when absent (BR-AST-002, provisional a-76)", nullable = true) val rateBp: Int?,
    @field:Schema(maxLength = 20) val branchCode: String,
    @field:Schema(maxLength = 20) val costCenterCode: String,
    @field:Schema(maxLength = 20, nullable = true) val businessLineCode: String?,
)

@Schema(description = "The body of UC-AST-006")
internal data class OpeningLoadRequest(
    @field:Schema(maxLength = 200, nullable = true) val fileName: String?,
    @field:Schema(description = "SHA-256 of the file, 64 hexadecimal characters", nullable = true) val fileSha256: String?,
    @field:Schema(minLength = 1, maxLength = 200) val rows: List<OpeningLoadRow>,
)

@Schema(description = "A loaded asset: the row's index, its id and its code")
internal data class LoadedAsset(
    val index: Int,
    val id: UUID,
    val code: String,
)

@Schema(description = "The answer of UC-AST-006")
internal data class OpeningLoadResponse(
    val count: Int,
    val items: List<LoadedAsset>,
)

/** A row as the controller read it: every field valid on its own and the row consistent (BR-AST-008). */
internal class LoadRow(
    val index: Int,
    val classCode: String,
    val description: String,
    val serial: String?,
    val custodian: String?,
    val previousCode: String?,
    val reference: String?,
    val amounts: AssetAmounts,
    val rateBp: Int?,
    val branchCode: String,
    val costCenterCode: String,
    val businessLineCode: String?,
)

internal class OpeningLoad(
    val fileName: String?,
    val fileSha256: String?,
    val rows: List<LoadRow>,
)

/**
 * UC-AST-006: the opening load, all or none (BR-AST-002, BR-AST-006, BR-AST-008; c-120 a: no entry). Lock order: the dimension
 * values named `FOR SHARE` in id order (one statement), then the periods of the first months in month order (`Postings.checkPeriod`),
 * then the AF counter of the business date's year (`NumberSequences`), the last thing taken before the inserts.
 */
@Service
internal class FixedAssetLoadService(
    private val jdbc: JdbcClient,
    private val classes: FixedAssetClassService,
    private val dimensions: Dimensions,
    private val checks: AssetChecks,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    @Transactional
    fun load(
        load: OpeningLoad,
        session: CurrentSession,
    ): OpeningLoadResponse {
        val errors = mutableListOf<FieldError>()
        // E3: the codes, each on its row's path; the classes unlocked (the application cannot change one, UC-AST-005).
        val byCode = classes.byCodes(load.rows.map { it.classCode })
        val values = codes(load.rows)
        val rowClass =
            load.rows.associate { row ->
                row.index to
                    when (val found = byCode[row.classCode]) {
                        null -> null.also { errors += FieldError(path(row, "classCode"), FieldErrorCode.REFERENCE_NOT_FOUND) }
                        else ->
                            if (!found.active) {
                                null.also { errors += FieldError(path(row, "classCode"), FieldErrorCode.REFERENCE_INACTIVE) }
                            } else {
                                found
                            }
                    }
            }

        fun resolve(
            row: LoadRow,
            kind: DimensionKind,
            code: String?,
            field: String,
        ): UUID? {
            if (code == null) return null
            val found = values[kind]?.get(code)
            when {
                found == null -> errors += FieldError(path(row, field), FieldErrorCode.REFERENCE_NOT_FOUND)
                !found.second -> errors += FieldError(path(row, field), FieldErrorCode.REFERENCE_INACTIVE)
                else -> return found.first
            }
            return null
        }
        val resolved =
            load.rows.map { row ->
                Triple(
                    resolve(row, DimensionKind.BRANCH, row.branchCode, "branchCode"),
                    resolve(row, DimensionKind.COST_CENTER, row.costCenterCode, "costCenterCode"),
                    resolve(row, DimensionKind.BUSINESS_LINE, row.businessLineCode, "businessLineCode"),
                )
            }
        // E4: the rate, the class's when absent, never above it (BR-AST-002, provisional a-76).
        load.rows.forEach { row ->
            val assetClass = rowClass[row.index] ?: return@forEach
            if (row.rateBp != null && row.rateBp > assetClass.rateBp) {
                errors += FieldError(path(row, "rateBp"), FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to assetClass.rateBp))
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        // E5: the first row whose class's expense account requires a dimension it lacks (BR-AST-006).
        val required = checks.required(load.rows.map { rowClass.getValue(it.index)!!.expenseAccountId })
        load.rows.forEachIndexed { i, row ->
            val expense = rowClass.getValue(row.index)!!.expenseAccountId
            checks.missingDimension(required[expense].orEmpty(), resolved[i].third)?.let { throw checks.dimensionRequired(it, row.index) }
        }
        // E6: each first month with value left, at or before the current month, held open, the earliest first (BR-AST-008).
        load.rows
            .map { it.amounts }
            .filter { !it.fullyDepreciated }
            .distinctBy { it.firstMonth }
            .sortedBy { it.firstMonth }
            .forEach { checks.holdFirstMonth(it) }

        val now = clock.instant()
        val year = checks.today().year
        val items =
            load.rows.mapIndexed { i, row ->
                val assetClass = rowClass.getValue(row.index)!!
                val (branch, center, line) = resolved[i]
                val id = UuidV7.generate(now)
                val code = numbers.next(AF, year)
                val rate = row.rateBp ?: assetClass.rateBp
                insert(id, code, row, assetClass, rate, branch!!, center!!, line, session)
                audit.write(
                    AuditEvent(
                        actor = AuditActor.User(session.userId),
                        action = "fixed_asset.load",
                        entityType = FixedAssetService.ENTITY,
                        entityId = id,
                        after =
                            mapOf(
                                "code" to code,
                                "classCode" to assetClass.code,
                                "description" to row.description,
                                "previousCode" to row.previousCode,
                                "acquisitionDate" to row.amounts.acquisitionDate.toString(),
                                "cost" to row.amounts.cost,
                                "openingAccumulated" to row.amounts.openingAccumulated,
                                "depreciatedThrough" to row.amounts.depreciatedThrough?.toString(),
                                "startMonth" to row.amounts.startMonth.toString(),
                                "rateBp" to rate,
                                "branchCode" to row.branchCode,
                                "costCenterCode" to row.costCenterCode,
                                "businessLineCode" to row.businessLineCode,
                                "fileName" to load.fileName,
                                "fileSha256" to load.fileSha256,
                                "index" to row.index,
                                "rows" to load.rows.size,
                            ),
                    ),
                )
                LoadedAsset(row.index, id, code)
            }
        return OpeningLoadResponse(items.size, items)
    }

    /**
     * The branches, cost centres and business lines the rows name, by code: each kind's values read by code, then the ones named
     * locked `FOR SHARE` in id order in one statement and read again under the lock (their id and whether they are active).
     */
    private fun codes(rows: List<LoadRow>): Map<DimensionKind, Map<String, Pair<UUID, Boolean>>> {
        val named =
            mapOf(
                DimensionKind.BRANCH to rows.map { it.branchCode }.toSet(),
                DimensionKind.COST_CENTER to rows.map { it.costCenterCode }.toSet(),
                DimensionKind.BUSINESS_LINE to rows.mapNotNull { it.businessLineCode }.toSet(),
            )
        val ids =
            named.mapValues { (kind, codes) ->
                if (codes.isEmpty()) emptyList() else dimensions.all(kind).filter { it.code in codes }.map { it.id }
            }
        val locked = dimensions.findAll(ids, forShare = true)
        return locked.mapValues { (_, values) -> values.values.associate { it.code to (it.id to it.active) } }
    }

    private fun insert(
        id: UUID,
        code: String,
        row: LoadRow,
        assetClass: AssetClass,
        rate: Int,
        branch: UUID,
        center: UUID,
        line: UUID?,
        session: CurrentSession,
    ) {
        val at = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO fixed_asset (id, tenant_id, code, previous_code, description, serial, custodian, origin, reference, " +
                    "acquisition_date, cost, asset_account_id, class_id, rate_bp, branch_id, cost_center_id, business_line_id, " +
                    "start_month, opening_accumulated, depreciated_through, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :code, :previousCode, :description, :serial, :custodian, 'CARGA_INICIAL', :reference, " +
                    ":acquired, :cost, :account, :class, :rate, :branch, :center, :line, :start, :accumulated, :through, :at, :user, " +
                    ":at, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("code", code)
            .param("previousCode", row.previousCode)
            .param("description", row.description)
            .param("serial", row.serial)
            .param("custodian", row.custodian)
            .param("reference", row.reference)
            .param("acquired", row.amounts.acquisitionDate)
            .param("cost", row.amounts.cost)
            .param("account", assetClass.assetAccountId)
            .param("class", assetClass.id)
            .param("rate", rate)
            .param("branch", branch)
            .param("center", center)
            .param("line", line)
            .param("start", row.amounts.startMonth.atDay(1))
            .param("accumulated", row.amounts.openingAccumulated)
            .param("through", row.amounts.depreciatedThrough?.atDay(1))
            .param("at", at)
            .param("user", session.userId)
            .update()
    }

    private fun path(
        row: LoadRow,
        field: String,
    ) = "rows[${row.index}].$field"

    private companion object {
        const val AF = "AF"
    }
}

/** UC-AST-006. */
@RestController
@Tag(name = "AST")
internal class FixedAssetLoadController(
    private val loads: FixedAssetLoadService,
    private val checks: AssetChecks,
    private val idempotency: Idempotency,
) {
    @RequiresPermission(AstPermissions.FIXED_ASSET_IMPORT)
    @PostMapping(PATH)
    @Operation(
        operationId = "loadFixedAssets",
        summary = "UC-AST-006: Load existing assets",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The loaded assets",
                content = [Content(schema = Schema(implementation = OpeningLoadResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = OpeningLoadRequest::class))])
    fun load(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val load = read(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) { Created(CREATED, emptyMap(), loads.load(load, session)) }
            .toResponseEntity()
    }

    /** E2: every field error of the body, each on its row's path, in one answer. */
    private fun read(body: JsonNode?): OpeningLoad {
        val fields = JsonBody.of(body, FILE_NAME, FILE_SHA, ROWS)
        val extra = mutableListOf<FieldError>()
        val fileName = fields.string(FILE_NAME, required = false, maxLength = 200, trim = true, singleLine = true)
        val sha = fields.string(FILE_SHA, required = false, maxLength = 64, pattern = SHA_FORMAT)?.lowercase()
        val items = fields.objects(ROWS, MAX_ROWS, *ROW_FIELDS)
        if (items != null && items.isEmpty()) extra += FieldError(ROWS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_ROWS))
        val nodes = body?.get(ROWS)
        val rows =
            items.orEmpty().mapIndexedNotNull { index, r ->
                fun text(
                    field: String,
                    max: Int,
                ) = r.string(field, required = false, maxLength = max, trim = true, singleLine = true)

                fun code(field: String) = r.string(field, required = true, maxLength = MAX_CODE, trim = true, singleLine = true)

                fun month(
                    field: String,
                    required: Boolean,
                ) = r.string(field, required = required, maxLength = 7, pattern = AssetChecks.MONTH_FORMAT)?.let(YearMonth::parse)
                val classCode = code(CLASS_CODE)
                val description = r.string(DESCRIPTION, required = true, maxLength = 200, trim = true, singleLine = true)
                val serial = text(SERIAL, 60)
                val custodian = text(CUSTODIAN, 100)
                val previousCode = text(PREVIOUS_CODE, 40)
                val reference = text(REFERENCE, 100)
                val acquired = r.date(ACQUISITION_DATE)
                val cost = r.integer(COST, 1, MAX_AMOUNT)
                val accumulated = r.integer(OPENING_ACCUMULATED, 0, MAX_AMOUNT)
                val through = month(DEPRECIATED_THROUGH, required = false)
                val start = month(START_MONTH, required = true)
                val rateNode = nodes?.get(index)?.get(RATE_BP)
                val rate = if (rateNode == null || rateNode.isNull) null else r.integer(RATE_BP, 1, MAX_RATE)?.toInt()
                val branch = code(BRANCH_CODE)
                val center = code(COST_CENTER_CODE)
                val line = r.string(BUSINESS_LINE_CODE, required = false, maxLength = MAX_CODE, trim = true, singleLine = true)
                if (classCode == null ||
                    description == null ||
                    acquired == null ||
                    cost == null ||
                    accumulated == null ||
                    start == null ||
                    branch == null ||
                    center == null
                ) {
                    return@mapIndexedNotNull null
                }
                val amounts = AssetAmounts(acquired, cost, accumulated, through, start)
                extra += checks.problems(amounts).map { FieldError("$ROWS[$index].${it.field}", it.code, it.params) }
                LoadRow(index, classCode, description, serial, custodian, previousCode, reference, amounts, rate, branch, center, line)
            }
        try {
            fields.validate()
        } catch (e: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = e.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return OpeningLoad(fileName, sha, rows)
    }

    private companion object {
        const val PATH = "/api/v1/fixed-assets/opening-load"
        const val CREATED = 201
        const val FILE_NAME = "fileName"
        const val FILE_SHA = "fileSha256"
        const val ROWS = "rows"
        const val CLASS_CODE = "classCode"
        const val DESCRIPTION = "description"
        const val SERIAL = "serial"
        const val CUSTODIAN = "custodian"
        const val PREVIOUS_CODE = "previousCode"
        const val REFERENCE = "reference"
        const val ACQUISITION_DATE = "acquisitionDate"
        const val COST = "cost"
        const val OPENING_ACCUMULATED = "openingAccumulated"
        const val DEPRECIATED_THROUGH = "depreciatedThrough"
        const val START_MONTH = "startMonth"
        const val RATE_BP = "rateBp"
        const val BRANCH_CODE = "branchCode"
        const val COST_CENTER_CODE = "costCenterCode"
        const val BUSINESS_LINE_CODE = "businessLineCode"
        const val MAX_ROWS = 200
        const val MAX_CODE = 20
        const val MAX_RATE = 10_000L
        const val MAX_AMOUNT = 100_000_000_000_000L
        val SHA_FORMAT = Regex("^[0-9a-fA-F]{64}$")
        val ROW_FIELDS =
            arrayOf(
                CLASS_CODE,
                DESCRIPTION,
                SERIAL,
                CUSTODIAN,
                PREVIOUS_CODE,
                REFERENCE,
                ACQUISITION_DATE,
                COST,
                OPENING_ACCUMULATED,
                DEPRECIATED_THROUGH,
                START_MONTH,
                RATE_BP,
                BRANCH_CODE,
                COST_CENTER_CODE,
                BUSINESS_LINE_CODE,
            )
    }
}
