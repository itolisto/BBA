package com.bbacore.assets.ast

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.AssetInvoice
import com.bbacore.purchasing.api.FixedAssetIntake
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * `purchasing.api.FixedAssetIntake` (slice 19a stage 2): the pending assets of a supplier invoice's `ACTIVO_FIJO` lines, in the
 * transaction that posts or voids the invoice (BR-AST-005, BR-AST-007, BR-AST-013). Plain SQL over `fixed_asset`, whose guard and
 * deferred invoice check (`V20261208140000__ast_fixed_asset_invoice`) refuse what these rules refuse, whoever writes.
 */
@Component
internal class InvoiceAssets(
    private val jdbc: JdbcClient,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) : FixedAssetIntake {
    /** BR-AST-007: an active class's asset account (one class per asset account, BR-AST-001). */
    override fun assetAccountsAmong(accountIds: Collection<UUID>): Set<UUID> =
        if (accountIds.isEmpty()) {
            emptySet()
        } else {
            jdbc
                .sql(
                    "SELECT asset_account_id FROM fixed_asset_class WHERE tenant_id = :tenant AND active AND asset_account_id IN (:ids) " +
                        "ORDER BY asset_account_id",
                ).param("tenant", TenantContext.require())
                .param("ids", accountIds.distinct())
                .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                .list()
                .toSet()
        }

    /**
     * BR-AST-005: one `PENDIENTE` asset per unit, in line order, each with its AF code from the counter of the business date's year
     * (BR-NUM-002), taken after the invoice's own counters and its entry (the posting's lock order); its class is the one whose asset
     * account is the line's, at that class's rate (BR-AST-002). One `fixed_asset.create` audit event per asset.
     */
    override fun created(
        invoice: AssetInvoice,
        actor: UUID,
    ) {
        val tenant = TenantContext.require()
        val now = clock.instant()
        val year = BusinessDate.today(clock).year
        val classes =
            jdbc
                .sql(
                    "SELECT asset_account_id, id, rate_bp, code FROM fixed_asset_class WHERE tenant_id = :tenant " +
                        "AND asset_account_id IN (:ids) ORDER BY asset_account_id",
                ).param("tenant", tenant)
                .param("ids", invoice.lines.map { it.accountId }.distinct())
                .query { rs, _ ->
                    rs.getObject("asset_account_id", UUID::class.java) to
                        Triple(rs.getObject("id", UUID::class.java), rs.getInt("rate_bp"), rs.getString("code"))
                }.list()
                .toMap()
        invoice.lines.forEach { line ->
            val (classId, rate, classCode) =
                checkNotNull(classes[line.accountId]) { "purchasing asked assetAccountsAmong under the same transaction (BR-AST-007)" }
            val share = line.base / line.units
            (1..line.units).forEach { unit ->
                // BR-AST-003, BR-AST-005: the base divided by the units, the last unit taking the remaining cents.
                val cost = if (unit == line.units) line.base - share * (line.units - 1) else share
                val id = UuidV7.generate(now)
                val code = numbers.next(AF, year)
                jdbc
                    .sql(
                        "INSERT INTO fixed_asset (id, tenant_id, code, description, origin, invoice_id, invoice_line_no, status, " +
                            "acquisition_date, cost, asset_account_id, class_id, rate_bp, created_at, created_by, updated_at, " +
                            "updated_by) VALUES (:id, :tenant, :code, :description, 'FACTURA', :invoice, :lineNo, 'PENDIENTE', " +
                            ":date, :cost, :account, :class, :rate, :at, :user, :at, :user)",
                    ).param("id", id)
                    .param("tenant", tenant)
                    .param("code", code)
                    .param("description", line.description)
                    .param("invoice", invoice.id)
                    .param("lineNo", line.lineNo)
                    .param("date", invoice.invoiceDate)
                    .param("cost", cost)
                    .param("account", line.accountId)
                    .param("class", classId)
                    .param("rate", rate)
                    .param("at", now.toSqlTimestamp())
                    .param("user", actor)
                    .update()
                audit.write(
                    AuditEvent(
                        actor = AuditActor.User(actor),
                        action = "fixed_asset.create",
                        entityType = FixedAssetService.ENTITY,
                        entityId = id,
                        after =
                            mapOf(
                                "code" to code,
                                "status" to PENDIENTE,
                                "invoice" to invoice.number,
                                "line" to line.lineNo,
                                "unit" to unit,
                                "units" to line.units,
                                "classCode" to classCode,
                                "cost" to cost,
                                "acquisitionDate" to invoice.invoiceDate.toString(),
                            ),
                    ),
                )
            }
        }
    }

    /**
     * UC-PAY-004 E14 (BR-AST-013): the invoice's live assets locked in id order; one with a live depreciation refuses the void,
     * `AST_ASSET_DEPRECIATED` with its code (slice 19a stage 4; its runs are voided first, UC-AST-009); one with a movement waiting,
     * `AST_MOVEMENT_PENDING` (UC-PAY-004 E16, slice 19b); one written off, `AST_ASSET_DISPOSED` (E17, slice 19b stage 2).
     */
    override fun checkVoid(invoiceId: UUID) {
        val ids = lockLive(invoiceId).map { it.first }
        if (ids.isEmpty()) return
        // UC-PAY-004 E16 (slice 19b, BR-AST-013 as revised, BR-AST-016): not while a movement of one of them waits; its movement is
        // decided first.
        jdbc
            .sql(
                "SELECT m.id, m.code FROM fixed_asset_movement m WHERE m.tenant_id = :tenant AND m.asset_id IN (:ids) " +
                    "AND (m.status = 'PENDIENTE' OR (m.kind = 'VENTA' AND m.status = 'APROBADO' AND m.authorized_until >= :today)) " +
                    "ORDER BY m.code LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("ids", ids)
            .param("today", BusinessDate.today(clock))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
            .optional()
            .ifPresent { (id, code) ->
                throw ApiException(AstErrorCode.AST_MOVEMENT_PENDING, mapOf("movementId" to id.toString(), "code" to code))
            }
        // UC-PAY-004 E17 (slice 19b stage 2, slice 19c, BR-AST-013 as revised): not while one of them is written off or sold; its
        // write-off or its sale is voided first (UC-AST-015, UC-SAL-004).
        jdbc
            .sql(
                "SELECT a.code FROM fixed_asset a WHERE a.tenant_id = :tenant AND a.id IN (:ids) AND a.status IN ('BAJA', 'VENDIDO') " +
                    "ORDER BY a.code LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("ids", ids)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(AstErrorCode.AST_ASSET_DISPOSED, mapOf("code" to it)) }
        jdbc
            .sql(
                "SELECT a.code FROM fixed_asset a WHERE a.tenant_id = :tenant AND a.id IN (:ids) AND EXISTS (SELECT 1 FROM " +
                    "depreciation_line l WHERE l.tenant_id = a.tenant_id AND l.asset_id = a.id AND l.live) ORDER BY a.code LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("ids", ids)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(AstErrorCode.AST_ASSET_DEPRECIATED, mapOf("code" to it)) }
    }

    /** BR-AST-013: the invoice's live assets (locked by [checkVoid] in this transaction) set `ANULADO` with the invoice's reason. */
    override fun voided(
        invoiceId: UUID,
        reason: String,
        actor: UUID,
        at: Instant,
    ) {
        lockLive(invoiceId).forEach { (id, code, status) ->
            val updated =
                jdbc
                    .sql(
                        "UPDATE fixed_asset SET status = 'ANULADO', void_reason = :reason, voided_at = :at, voided_by = :user, " +
                            "updated_at = :at, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND status <> 'ANULADO'",
                    ).param("reason", reason)
                    .param("at", at.toSqlTimestamp())
                    .param("user", actor)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .update()
            check(updated == 1) { "the asset was locked, so the conditional update must find it" }
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(actor),
                    action = "fixed_asset.void",
                    entityType = FixedAssetService.ENTITY,
                    entityId = id,
                    before = mapOf("code" to code, "status" to status),
                    after = mapOf("code" to code, "status" to ANULADO, "reason" to reason, "invoiceVoided" to true),
                    severity = AuditSeverity.WARNING,
                ),
            )
        }
    }

    /** The invoice's assets not `ANULADO`, locked `FOR NO KEY UPDATE` in id order: id, code, status. */
    private fun lockLive(invoiceId: UUID): List<Triple<UUID, String, String>> =
        jdbc
            .sql(
                "SELECT id, code, status FROM fixed_asset WHERE tenant_id = :tenant AND invoice_id = :invoice AND status <> 'ANULADO' " +
                    "ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("invoice", invoiceId)
            .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("status")) }
            .list()

    private companion object {
        const val AF = "AF"
        const val PENDIENTE = "PENDIENTE"
        const val ANULADO = "ANULADO"
    }
}
