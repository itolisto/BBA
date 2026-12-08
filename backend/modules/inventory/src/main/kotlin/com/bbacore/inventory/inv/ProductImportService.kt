package com.bbacore.inventory.inv

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * UC-INV-035 and UC-INV-036: the item import (slice 12g, BR-INV-033). A chunk of 1 to 499 rows is read in a fixed number of
 * statements (the products holding its codes and barcodes, the nodes on its paths), each row given its outcome, and, for an
 * import, written whole: the missing families, then the missing subfamilies, then the products with their tiers and the
 * creation's history rows, each set in one statement. Two imports of one company serialise on a transaction-level advisory lock
 * (as UC-INT-002), so the rows one skips are exact; a product or a node typed by hand meanwhile is the unique indexes' to refuse.
 */
@Service
internal class ProductImportService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Node(
        val id: UUID,
        val path: String,
        val name: String,
        val level: Int,
        val active: Boolean,
    )

    /** A family or subfamily to create, and the first row that asks for it (whose code a duplicate refusal names). */
    private class Planned(
        val path: String,
        val code: String,
        val name: String,
        val level: Int,
        val parentPath: String,
        val row: Int,
    )

    private class Analysis(
        val results: List<ImportRowResult>,
        val planned: List<Planned>,
        val nodes: Map<String, Node>,
    )

    /** UC-INV-035: nothing is written. */
    @Transactional(readOnly = true)
    fun check(rows: List<ImportRow>): ProductImportCheckResponse {
        val analysis = analyse(rows, lock = false)
        return ProductImportCheckResponse(
            rows = analysis.results,
            counts =
                ImportCounts(
                    new = analysis.results.count { it.outcome == ImportOutcome.NEW },
                    exists = analysis.results.count { it.outcome == ImportOutcome.EXISTS },
                    refused = analysis.results.count { it.outcome == ImportOutcome.REFUSED },
                ),
            newNodes = analysis.planned.map { ImportNode(null, it.path, it.level, it.name) },
        )
    }

    /** UC-INV-036: the chunk whole or nothing. */
    @Transactional
    fun import(
        rows: List<ImportRow>,
        session: CurrentSession,
    ): ProductImportResponse {
        // Step 4: one import of the company at a time (the advisory lock is released with the transaction).
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('inventory.product-import:' || CAST(:tenant AS text), 0))")
            .param("tenant", TenantContext.require())
            .query { _, _ -> }
            .list()
        val analysis = analyse(rows, lock = true)
        analysis.results.firstOrNull { it.outcome == ImportOutcome.REFUSED }?.let { throw refusal(it) } // E3..E6
        val now = clock.instant()
        val created = createNodes(analysis, now, session)
        val nodes = analysis.nodes + created.associateBy { it.path }
        val fresh = analysis.results.filter { it.outcome == ImportOutcome.NEW }.map { it.row to rows[it.row - 1] }
        val ids = fresh.map { UuidV7.generate(now) }
        if (fresh.isNotEmpty()) insertProducts(fresh.map { it.second }, ids, nodes, now, session.userId)
        val skipped = analysis.results.filter { it.outcome == ImportOutcome.EXISTS }.map { SkippedRow(it.row, it.code) }
        val createdNodes =
            analysis.planned.map { plan ->
                checkNotNull(nodes[plan.path]).let { ImportNode(it.id, it.path, it.level, it.name) }
            }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "product_import.chunk",
                entityType = ENTITY,
                entityId = null,
                after =
                    mapOf(
                        "created" to fresh.map { it.second.code },
                        "skipped" to skipped.map { it.code },
                        "nodes" to createdNodes.map { it.path },
                    ),
            ),
        )
        return ProductImportResponse(
            created = fresh.mapIndexed { index, (row, data) -> ImportedProduct(row, ids[index], data.code) },
            skipped = skipped,
            newNodes = createdNodes,
        )
    }

    private fun analyse(
        rows: List<ImportRow>,
        lock: Boolean,
    ): Analysis {
        val tenant = TenantContext.require()
        val existing =
            jdbc
                .sql("SELECT code FROM product WHERE tenant_id = :tenant AND code = ANY(:codes) ORDER BY code")
                .param("tenant", tenant)
                .param("codes", SqlArrayValue("text", *rows.map { it.code }.toTypedArray()))
                .query(String::class.java)
                .set()
        val fresh = rows.filter { it.code !in existing }
        val barcodes = fresh.mapNotNull { it.barcode }
        val holders =
            if (barcodes.isEmpty()) {
                emptyMap()
            } else {
                // `barcode IS NOT NULL` names the partial unique index's predicate, so the plan never depends on proving it from `= ANY`.
                jdbc
                    .sql(
                        "SELECT barcode, code FROM product " +
                            "WHERE tenant_id = :tenant AND barcode IS NOT NULL AND barcode = ANY(:barcodes) ORDER BY barcode",
                    ).param("tenant", tenant)
                    .param("barcodes", SqlArrayValue("text", *barcodes.toTypedArray()))
                    .query { rs, _ -> rs.getString("barcode") to rs.getString("code") }
                    .list()
                    .toMap()
            }
        val paths = fresh.flatMap { listOf(it.classCode, it.familyPath, it.subfamilyPath) }.distinct()
        // The nodes the new rows name, read in path order and, for an import, held FOR SHARE so none is renamed or deactivated
        // before the chunk commits (BR-INV-014: a node's code and parent never change).
        val nodes =
            if (paths.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT id, path, name, level, active FROM item_class " +
                            "WHERE tenant_id = :tenant AND path = ANY(:paths) ORDER BY path" +
                            if (lock) " FOR SHARE" else "",
                    ).param("tenant", tenant)
                    .param("paths", SqlArrayValue("text", *paths.toTypedArray()))
                    .query { rs, _ ->
                        Node(
                            rs.getObject("id", UUID::class.java),
                            rs.getString("path"),
                            rs.getString("name"),
                            rs.getInt("level"),
                            rs.getBoolean("active"),
                        )
                    }.list()
                    .associateBy { it.path }
            }
        val planned = linkedMapOf<String, Planned>()
        val results =
            rows.mapIndexed { index, row ->
                val number = index + 1
                if (row.code in existing) return@mapIndexed ImportRowResult(number, row.code, ImportOutcome.EXISTS, emptyList())
                val problems = mutableListOf<ImportProblem>()
                val itemClass = nodes[row.classCode]?.takeIf { it.level == 1 }
                when {
                    itemClass == null ->
                        problems +=
                            ImportProblem(CLASS_CODE, InvErrorCode.INV_IMPORT_CLASS_UNKNOWN.name, mapOf(CLASS_CODE to row.classCode))
                    !itemClass.active -> problems += inactive(CLASS_CODE)
                }
                val familyProblems = nodeProblems(row.familyPath, row.familyName, FAMILY_CODE, FAMILY_NAME, nodes, planned)
                val subfamilyProblems = nodeProblems(row.subfamilyPath, row.subfamilyName, SUBFAMILY_CODE, SUBFAMILY_NAME, nodes, planned)
                problems += familyProblems + subfamilyProblems
                // An inactive family has only inactive subfamilies (BR-INV-014), and no subfamily is created under it.
                row.barcode?.let { barcode ->
                    holders[barcode]?.let {
                        problems +=
                            ImportProblem(BARCODE, InvErrorCode.INV_IMPORT_BARCODE_TAKEN.name, mapOf(PRODUCT to it))
                    }
                }
                if (problems.isEmpty()) {
                    // Only a row that would be imported plans its nodes, families before subfamilies.
                    if (row.familyPath !in nodes) {
                        planned.getOrPut(
                            row.familyPath,
                        ) { Planned(row.familyPath, row.familyCode, row.familyName, 2, row.classCode, number) }
                    }
                    if (row.subfamilyPath !in nodes) {
                        planned.getOrPut(row.subfamilyPath) {
                            Planned(row.subfamilyPath, row.subfamilyCode, row.subfamilyName, 3, row.familyPath, number)
                        }
                    }
                    ImportRowResult(number, row.code, ImportOutcome.NEW, emptyList())
                } else {
                    ImportRowResult(number, row.code, ImportOutcome.REFUSED, problems)
                }
            }
        return Analysis(results, planned.values.sortedWith(compareBy({ it.level }, { it.path })), nodes)
    }

    /** E4, E5 for one node: named otherwise (stored or planned by an earlier row), or inactive. */
    private fun nodeProblems(
        path: String,
        name: String,
        codeField: String,
        nameField: String,
        nodes: Map<String, Node>,
        planned: Map<String, Planned>,
    ): List<ImportProblem> {
        val node = nodes[path]
        val otherName = node?.name ?: planned[path]?.name
        return listOfNotNull(
            ImportProblem(nameField, InvErrorCode.INV_IMPORT_NODE_NAME_MISMATCH.name, mapOf(PATH to path)).takeIf {
                otherName != null && otherName != name
            },
            inactive(codeField).takeIf { node != null && !node.active },
        )
    }

    private fun inactive(field: String) = ImportProblem(field, FieldErrorCode.REFERENCE_INACTIVE.name, emptyMap())

    /** UC-INV-036 E3..E6: the first refused row answers, with its first problem. */
    private fun refusal(result: ImportRowResult): ApiException {
        val problem = result.problems.first()
        val row = mapOf(ROW to result.row)
        return when (problem.code) {
            InvErrorCode.INV_IMPORT_CLASS_UNKNOWN.name -> ApiException(InvErrorCode.INV_IMPORT_CLASS_UNKNOWN, row + problem.params)
            InvErrorCode.INV_IMPORT_NODE_NAME_MISMATCH.name ->
                ApiException(
                    InvErrorCode.INV_IMPORT_NODE_NAME_MISMATCH,
                    row + problem.params,
                )
            InvErrorCode.INV_IMPORT_BARCODE_TAKEN.name -> ApiException(InvErrorCode.INV_IMPORT_BARCODE_TAKEN, row + problem.params)
            else ->
                ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors =
                        result.problems
                            .filter { it.code == FieldErrorCode.REFERENCE_INACTIVE.name }
                            .map { FieldError("$ROWS[${result.row - 1}].${it.field}", FieldErrorCode.REFERENCE_INACTIVE) },
                )
        }
    }

    /** Step 6: the families, then the subfamilies (each under a parent stored or just created); the database sets level and path. */
    private fun createNodes(
        analysis: Analysis,
        now: Instant,
        session: CurrentSession,
    ): List<Node> {
        val made = mutableMapOf<String, Node>()
        for (plan in analysis.planned) {
            val parent = checkNotNull(analysis.nodes[plan.parentPath] ?: made[plan.parentPath]) { "a planned node's parent exists" }
            val id = UuidV7.generate(now)
            try {
                jdbc
                    .sql(
                        "INSERT INTO item_class (id, tenant_id, code, name, parent_id, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (:id, :tenant, :code, :name, :parent, :now, :user, :now, :user)",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .param("code", plan.code)
                    .param("name", plan.name)
                    .param("parent", parent.id)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .update()
            } catch (duplicate: DuplicateKeyException) {
                // E7: a node typed by hand (UC-INV-013) since the read; the unique path decides.
                val field = if (plan.level == 2) FAMILY_CODE else SUBFAMILY_CODE
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("$ROWS[${plan.row - 1}].$field", FieldErrorCode.NOT_UNIQUE)),
                )
            }
            made[plan.path] = Node(id, plan.path, plan.name, plan.level, true)
        }
        return made.values.toList()
    }

    /** Step 7: the products, their tiers from 0 at 0 and their creation's history rows (BR-INV-025), one statement each. */
    private fun insertProducts(
        rows: List<ImportRow>,
        ids: List<UUID>,
        nodes: Map<String, Node>,
        now: Instant,
        user: UUID,
    ) {
        val tenant = TenantContext.require()
        try {
            jdbc
                .sql(
                    "INSERT INTO product (id, tenant_id, code, name, barcode, kind, unit, minimum, class_id, review_note, purchasable, " +
                        "sellable, consumable, purchase_presentation, units_per_presentation, created_at, created_by, updated_at, " +
                        "updated_by) " +
                        "SELECT r.id, :tenant, r.code, r.name, r.barcode, 'PRODUCTO', r.unit, 0, r.class_id, r.note, true, false, false, " +
                        "'UNIDAD', 1, :now, :user, :now, :user " +
                        "FROM unnest(:ids, :codes, :names, :barcodes, :units, :classes, :notes) " +
                        "AS r(id, code, name, barcode, unit, class_id, note)",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .param("codes", SqlArrayValue("text", *rows.map { it.code }.toTypedArray()))
                .param("names", SqlArrayValue("text", *rows.map { it.name }.toTypedArray()))
                .param("barcodes", SqlArrayValue("text", *nullable(rows.map { it.barcode })))
                .param("units", SqlArrayValue("text", *rows.map { it.unit }.toTypedArray()))
                .param("classes", SqlArrayValue("uuid", *rows.map { checkNotNull(nodes[it.subfamilyPath]).id }.toTypedArray()))
                .param("notes", SqlArrayValue("text", *nullable(rows.map { it.reviewNote })))
                .param("now", now.toSqlTimestamp())
                .param("user", user)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            // E7: a product typed by hand (UC-INV-004) since the read; the unique index decides. The row is not known here.
            val field = if (duplicate.message.orEmpty().contains("product_barcode_uq")) BARCODE else CODE
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(ROWS, FieldErrorCode.NOT_UNIQUE, mapOf("field" to field))),
            )
        }
        jdbc
            .sql(
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) " +
                    "SELECT :tenant, r.id, 0, 0 FROM unnest(:ids) AS r(id)",
            ).param("tenant", tenant)
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .update()
        val historyIds = ids.map { UuidV7.generate(now) }
        jdbc
            .sql(
                "INSERT INTO product_price_change (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, " +
                    "below_cost, avg_cost, changed_by, changed_at) " +
                    "SELECT r.id, :tenant, r.product, NULL, '[]'::jsonb, CAST(:after AS jsonb), NULL, false, NULL, :user, :now " +
                    "FROM unnest(:ids, :products) AS r(id, product)",
            ).param("tenant", tenant)
            .param("ids", SqlArrayValue("uuid", *historyIds.toTypedArray()))
            .param("products", SqlArrayValue("uuid", *ids.toTypedArray()))
            .param("after", FIRST_PRICES)
            .param("user", user)
            .param("now", now.toSqlTimestamp())
            .update()
    }

    /** `SqlArrayValue` is declared for non-null elements, but a SQL array holds nulls: the driver takes the Java array as is. */
    @Suppress("UNCHECKED_CAST")
    private fun nullable(values: List<Any?>): Array<Any> = values.toTypedArray() as Array<Any>

    companion object {
        const val ENTITY = "product_import"
        const val ROWS = "rows"
        const val ROW = "row"
        const val CODE = "code"
        const val BARCODE = "barcode"
        const val CLASS_CODE = "classCode"
        const val FAMILY_CODE = "familyCode"
        const val FAMILY_NAME = "familyName"
        const val SUBFAMILY_CODE = "subfamilyCode"
        const val SUBFAMILY_NAME = "subfamilyName"
        const val PATH = "path"
        const val PRODUCT = "product"

        /** The tier from 0 at 0 ("Sin precio", BR-INV-024), as the history writes a price list (`PricingService.insertChange`). */
        const val FIRST_PRICES = """[{"fromQuantity":0,"unitPrice":0}]"""
    }
}
