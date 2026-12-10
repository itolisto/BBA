package com.bbacore.assets.ast

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.FixedAssetSales
import com.bbacore.sales.api.SaleAsset
import com.bbacore.sales.api.SaleAssetLine
import com.bbacore.sales.api.SoldAssets
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * `sales.api.FixedAssetSales` (slice 19c stage 1; UC-SAL-003 and UC-SAL-004 as revised, BR-AST-017, BR-AST-018): the sale of a fixed
 * asset on a sale invoice, in the sale's own transaction. A sale is possible only with an authorisation of this module (a movement of
 * kind `VENTA`, approved by another holder of `fixed_asset.move`, UC-AST-011/013); the sale applies it, posts the asset's disposal
 * (entry `BAJ`, document `FIXED_ASSET_MOVEMENT`) and sets the asset `VENDIDO`; the sale's void reverses the disposal and gives the
 * asset back. Plain SQL over `fixed_asset` and `fixed_asset_movement`, whose guards and deferred agreement
 * (`V20261209004100__ast_fixed_asset_sale`) refuse what these refuse, whoever writes.
 *
 * Lock order (the 19c list): the caller's customer; the company's depreciation advisory lock (as a write-off's approval and a run
 * take it, before any asset); the assets in id order `FOR NO KEY UPDATE`; their authorisations `FOR UPDATE`; then the caller's `VTA`
 * counter and the ledger (the sale's entry `VE` first, then each disposal's `BAJ`).
 */
@Component
internal class AssetSales(
    private val jdbc: JdbcClient,
    private val queue: DepreciationQueue,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val audit: AuditWriter,
    private val clock: Clock,
) : FixedAssetSales {
    override fun prepare(
        lines: List<SaleAssetLine>,
        saleDate: LocalDate,
    ): List<SaleAsset> = verify(lines, saleDate).map { it.fact }

    override fun sold(
        sale: SoldAssets,
        actor: UUID,
    ) {
        val checked = verify(sale.lines.map { SaleAssetLine(it.assetId, it.unitPrice) }, sale.saleDate)
        val tenant = TenantContext.require()
        val now = clock.instant().toSqlTimestamp()
        checked.forEachIndexed { index, line ->
            val sold = sale.lines[index]
            val asset = line.asset
            val figures = figures(asset.id)
            val bookValue = figures.cost - figures.accumulated
            // BR-AST-017: the book value a sale's disposal debits, on the role's account (E11: it names none).
            val loss =
                if (bookValue > 0) {
                    systemAccounts.accountFor(ASSET_SALE_COST)
                        ?: throw ApiException(AstErrorCode.AST_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ASSET_SALE_COST))
                } else {
                    null
                }
            val row = { debit: Long, credit: Long, account: UUID ->
                PostingLine(
                    accountId = account,
                    debit = debit,
                    credit = credit,
                    branchId = asset.branchId,
                    costCenterId = asset.costCenterId,
                    businessLineId = figures.businessLineId,
                )
            }
            val entry =
                postings.post(
                    PostingCommand(
                        document = DocumentRef(DocumentType.FIXED_ASSET_MOVEMENT, line.movementId),
                        purpose = PostingPurpose.MAIN,
                        type = BAJ,
                        date = sale.saleDate,
                        concept = "Venta de activo fijo ${asset.code}",
                        reference = sale.number,
                        lines =
                            listOfNotNull(
                                figures.accumulated.takeIf { it > 0 }?.let { row(it, 0, figures.accumulatedAccountId) },
                                loss?.let { row(bookValue, 0, it) },
                                row(0, figures.cost, figures.assetAccountId),
                            ),
                        actor = actor,
                    ),
                )
            val applied =
                jdbc
                    .sql(
                        "UPDATE fixed_asset_movement SET status = 'APLICADO', sale_id = :sale, sale_line_no = :line, " +
                            "sale_number = :number, sale_date = :date, cost = :cost, accumulated = :accumulated, " +
                            "book_value = :bookValue, entry_id = :entry, updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND status = 'APROBADO'",
                    ).param("sale", sale.saleId)
                    .param("line", sold.lineNo)
                    .param("number", sale.number)
                    .param("date", sale.saleDate)
                    .param("cost", figures.cost)
                    .param("accumulated", figures.accumulated)
                    .param("bookValue", bookValue)
                    .param("entry", entry.id)
                    .param("now", now)
                    .param("user", actor)
                    .param("tenant", tenant)
                    .param("id", line.movementId)
                    .update()
            check(applied == 1) { "the authorisation was locked by prepare, so the conditional update must find it" }
            val updated =
                jdbc
                    .sql(
                        "UPDATE fixed_asset SET status = 'VENDIDO', disposed_on = :date, last_movement_id = :movement, " +
                            "updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("date", sale.saleDate)
                    .param("movement", line.movementId)
                    .param("now", now)
                    .param("user", actor)
                    .param("tenant", tenant)
                    .param("id", asset.id)
                    .param("version", asset.version)
                    .update()
            check(updated == 1) { "the asset was locked by prepare, so the conditional update must find it" }
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(actor),
                    action = "fixed_asset_movement.apply",
                    entityType = AssetMovementService.ENTITY,
                    entityId = line.movementId,
                    severity = AuditSeverity.WARNING,
                    before = mapOf("code" to line.movementCode, "status" to APROBADO, "assetStatus" to ACTIVO),
                    after =
                        mapOf(
                            "code" to line.movementCode,
                            "status" to APLICADO,
                            "assetId" to asset.id.toString(),
                            "assetCode" to asset.code,
                            "assetStatus" to VENDIDO,
                            "saleId" to sale.saleId.toString(),
                            "saleNumber" to sale.number,
                            "saleLineNo" to sold.lineNo,
                            "saleDate" to sale.saleDate.toString(),
                            "unitPrice" to sold.unitPrice,
                            "cost" to figures.cost,
                            "accumulated" to figures.accumulated,
                            "bookValue" to bookValue,
                            "entry" to entry.number,
                        ),
                ),
            )
        }
    }

    override fun checkVoid(
        saleId: UUID,
        keepDate: Boolean,
    ) {
        lockDepreciation(jdbc) // BR-AST-019: before any asset, the order of `prepare`
        val applied = lockApplied(saleId)
        // The person's void request, UC-SAL-004 E17 (BR-AST-019): not while a later month's run skipped an asset it sold. The
        // certifier's rejection and a certified sale's cancellation reach `voided` without this check and pass: the asset returns
        // `ACTIVO` and the close's check AST_DEPRECIATION_MISSING flags the months it missed (user, 2026-12-10).
        applied.forEach { row ->
            queue.skippedRun(row.assetId)?.let { (year, month) ->
                throw ApiException(AstErrorCode.AST_LATER_RUN_SKIPPED, mapOf("year" to year, "month" to month, "movement" to row.code))
            }
        }
        applied.forEach { postings.checkVoid(DocumentRef(DocumentType.FIXED_ASSET_MOVEMENT, it.movementId), keepDate) }
    }

    override fun voided(
        saleId: UUID,
        reason: String,
        actor: UUID,
    ) {
        val tenant = TenantContext.require()
        val now = clock.instant().toSqlTimestamp()
        lockDepreciation(jdbc) // the order of `prepare`, before any asset (the cancellation runs in a transaction of its own)
        lockApplied(saleId).forEach { applied ->
            val reversal =
                postings.voidFor(DocumentRef(DocumentType.FIXED_ASSET_MOVEMENT, applied.movementId), reason, actor).firstOrNull()
            jdbc
                .sql(
                    "UPDATE fixed_asset_movement SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND status = 'APLICADO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", actor)
                .param("tenant", tenant)
                .param("id", applied.movementId)
                .update()
                .let { check(it == 1) { "the movement was locked, so the conditional update must find it" } }
            jdbc
                .sql(
                    "UPDATE fixed_asset SET status = 'ACTIVO', disposed_on = NULL, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", now)
                .param("user", actor)
                .param("tenant", tenant)
                .param("id", applied.assetId)
                .param("version", applied.assetVersion)
                .update()
                .let { check(it == 1) { "the asset was locked, so the conditional update must find it" } }
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(actor),
                    action = "fixed_asset_movement.void",
                    entityType = AssetMovementService.ENTITY,
                    entityId = applied.movementId,
                    severity = AuditSeverity.WARNING,
                    before = mapOf("code" to applied.code, "status" to APLICADO, "assetStatus" to VENDIDO),
                    after =
                        mapOf(
                            "code" to applied.code,
                            "status" to ANULADO,
                            "assetId" to applied.assetId.toString(),
                            "assetStatus" to ACTIVO,
                            "saleId" to saleId.toString(),
                            "reason" to reason,
                            "reversal" to reversal?.reversalNumber,
                        ),
                ),
            )
        }
    }

    /** One asset line, checked: the asset locked, the authorisation locked. */
    private class Checked(
        val asset: LockedSaleAsset,
        val movementId: UUID,
        val movementCode: String,
        val fact: SaleAsset,
    )

    private class LockedSaleAsset(
        val id: UUID,
        val code: String,
        val description: String,
        val status: String,
        val branchId: UUID,
        val costCenterId: UUID,
        val businessLineId: UUID?,
        val version: Long,
    )

    private class Authorisation(
        val id: UUID,
        val code: String,
        val price: Long,
    )

    /**
     * BR-AST-017, BR-AST-018 for each of [lines] on [saleDate], the locks in the order above held to the end of the transaction. A
     * field error (an asset of no company, one named twice) is answered with every other of its kind at once; the first line to
     * fail any other check decides the refusal.
     */
    private fun verify(
        lines: List<SaleAssetLine>,
        saleDate: LocalDate,
    ): List<Checked> {
        require(lines.isNotEmpty()) { "a sale of assets has an asset line" }
        lockDepreciation(jdbc)
        val ids = lines.map { it.assetId }.distinct().sorted()
        val found =
            jdbc
                .sql(
                    "SELECT id, code, description, status, branch_id, cost_center_id, business_line_id, version FROM fixed_asset " +
                        "WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("ids", ids)
                .query { rs, _ ->
                    LockedSaleAsset(
                        id = rs.getObject("id", UUID::class.java),
                        code = rs.getString("code"),
                        description = rs.getString("description"),
                        status = rs.getString("status"),
                        branchId = rs.getObject("branch_id", UUID::class.java),
                        costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                        businessLineId = rs.getObject("business_line_id", UUID::class.java),
                        version = rs.getLong("version"),
                    )
                }.list()
                .associateBy { it.id }
        val seen = mutableSetOf<UUID>()
        val errors = mutableListOf<FieldError>()
        lines.forEachIndexed { index, line ->
            when {
                line.assetId !in found -> errors += FieldError("lines[$index].fixedAssetId", FieldErrorCode.REFERENCE_NOT_FOUND)
                !seen.add(line.assetId) -> errors += FieldError("lines[$index].fixedAssetId", FieldErrorCode.NOT_UNIQUE)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val month = YearMonth.from(saleDate)
        return lines.map { line ->
            val asset = found.getValue(line.assetId)
            if (asset.status != ACTIVO) {
                throw ApiException(AstErrorCode.AST_ASSET_STATUS_INVALID, mapOf("status" to asset.status, "assetId" to asset.id.toString()))
            }
            waiting(asset.id)?.let {
                throw ApiException(AstErrorCode.AST_MOVEMENT_PENDING, mapOf("movementId" to it.first.toString(), "code" to it.second))
            }
            val authorisation = authorisation(asset, saleDate, line.unitPrice)
            // BR-AST-018: every open month through the sale's has its depreciation, and none after it (a live later month would
            // depreciate an asset the sale has already taken out).
            queue.firstWaiting(asset.id, month)?.let { (year, m) ->
                throw ApiException(AstErrorCode.AST_DEPRECIATION_INCOMPLETE, mapOf("year" to year, "month" to m))
            }
            laterDepreciation(asset.id, month)?.let { (year, m) ->
                throw ApiException(AstErrorCode.AST_ASSET_DEPRECIATED, mapOf("code" to asset.code, "year" to year, "month" to m))
            }
            Checked(
                asset = asset,
                movementId = authorisation.id,
                movementCode = authorisation.code,
                fact =
                    SaleAsset(
                        assetId = asset.id,
                        code = asset.code,
                        description = asset.description,
                        branchId = asset.branchId,
                        costCenterId = asset.costCenterId,
                        businessLineId = asset.businessLineId,
                    ),
            )
        }
    }

    /** A movement of the asset that waits (BR-AST-016): the asset is neither sold nor moved until it is decided. */
    private fun waiting(assetId: UUID): Pair<UUID, String>? =
        jdbc
            .sql(
                "SELECT id, code FROM fixed_asset_movement WHERE tenant_id = :tenant AND asset_id = :asset AND status = 'PENDIENTE'",
            ).param("tenant", TenantContext.require())
            .param("asset", assetId)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
            .optional()
            .orElse(null)

    /**
     * The authorisation in force on [saleDate] (approved and unused, its approval's date on or before it, its last day on or after
     * it and on or after today: a sale cannot be back-dated onto an authorisation that has lapsed meanwhile, across a transfer made
     * after it), locked `FOR UPDATE`, whose price [unitPrice] reaches: else `AST_SALE_NOT_AUTHORIZED` (BR-AST-017). Today is the
     * business date of the clock, as the sale's own stock date is.
     */
    private fun authorisation(
        asset: LockedSaleAsset,
        saleDate: LocalDate,
        unitPrice: Long,
    ): Authorisation {
        val found =
            jdbc
                .sql(
                    "SELECT id, code, price FROM fixed_asset_movement WHERE tenant_id = :tenant AND asset_id = :asset " +
                        "AND kind = 'VENTA' AND status = 'APROBADO' AND effective_date <= :date AND authorized_until >= :date " +
                        "AND authorized_until >= :today " +
                        "ORDER BY effective_date DESC, id DESC LIMIT 1 FOR UPDATE",
                ).param("tenant", TenantContext.require())
                .param("asset", asset.id)
                .param("date", saleDate)
                .param("today", BusinessDate.today(clock))
                .query { rs, _ -> Authorisation(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getLong("price")) }
                .optional()
                .orElse(null)
        val params = mapOf("assetId" to asset.id.toString(), "code" to asset.code)
        if (found == null) throw ApiException(AstErrorCode.AST_SALE_NOT_AUTHORIZED, params + mapOf("reason" to "NONE"))
        if (unitPrice < found.price) {
            throw ApiException(AstErrorCode.AST_SALE_NOT_AUTHORIZED, params + mapOf("reason" to "PRICE", "minimum" to found.price))
        }
        return found
    }

    /** The first live depreciation of the asset in a month after [month], as (year, month), or null. */
    private fun laterDepreciation(
        assetId: UUID,
        month: YearMonth,
    ): Pair<Int, Int>? =
        jdbc
            .sql(
                "SELECT l.year, l.month FROM depreciation_line l WHERE l.tenant_id = :tenant AND l.asset_id = :asset AND l.live " +
                    "AND make_date(l.year, l.month, 1) > :month ORDER BY l.year, l.month LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("asset", assetId)
            .param("month", month.atDay(1))
            .query { rs, _ -> rs.getInt("year") to rs.getInt("month") }
            .optional()
            .orElse(null)

    private class Figures(
        val cost: Long,
        val accumulated: Long,
        val assetAccountId: UUID,
        val accumulatedAccountId: UUID,
        val businessLineId: UUID?,
    )

    /** What the disposal posts (BR-AST-017), read under the asset's lock: the cost and the opening amount plus the live depreciation. */
    private fun figures(assetId: UUID): Figures =
        jdbc
            .sql(
                "SELECT a.cost, a.opening_accumulated + ${DepreciationQueue.LIVE} AS accumulated, a.asset_account_id, " +
                    "k.accumulated_account_id, a.business_line_id FROM fixed_asset a " +
                    "JOIN fixed_asset_class k ON k.tenant_id = a.tenant_id AND k.id = a.class_id WHERE a.tenant_id = :tenant AND a.id = :id",
            ).param("tenant", TenantContext.require())
            .param("id", assetId)
            .query { rs, _ ->
                Figures(
                    cost = rs.getLong("cost"),
                    accumulated = rs.getLong("accumulated"),
                    assetAccountId = rs.getObject("asset_account_id", UUID::class.java),
                    accumulatedAccountId = rs.getObject("accumulated_account_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                )
            }.single()

    private class Applied(
        val movementId: UUID,
        val code: String,
        val assetId: UUID,
        var assetVersion: Long,
    )

    /**
     * The movements the sale applied (a handful: one per asset line), their assets locked `FOR NO KEY UPDATE` in id order and then the
     * movements `FOR UPDATE` (the asset before its movement, UC-AST "Lock order"); empty for a sale with no asset line.
     */
    private fun lockApplied(saleId: UUID): List<Applied> {
        val tenant = TenantContext.require()
        val rows =
            jdbc
                .sql(
                    "SELECT id, code, asset_id FROM fixed_asset_movement WHERE tenant_id = :tenant AND sale_id = :sale " +
                        "AND status = 'APLICADO' ORDER BY asset_id, id",
                ).param("tenant", tenant)
                .param("sale", saleId)
                .query { rs, _ ->
                    Applied(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getObject("asset_id", UUID::class.java), 0)
                }.list()
        if (rows.isEmpty()) return rows
        val versions =
            jdbc
                .sql("SELECT id, version FROM fixed_asset WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR NO KEY UPDATE")
                .param("tenant", tenant)
                .param("ids", rows.map { it.assetId })
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getLong("version") }
                .list()
                .toMap()
        rows.forEach { it.assetVersion = versions.getValue(it.assetId) }
        jdbc
            .sql("SELECT id FROM fixed_asset_movement WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR UPDATE")
            .param("tenant", tenant)
            .param("ids", rows.map { it.movementId })
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
        return rows
    }

    private companion object {
        const val BAJ = "BAJ"
        const val ASSET_SALE_COST = "ASSET_SALE_COST"
        const val ACTIVO = "ACTIVO"
        const val VENDIDO = "VENDIDO"
        const val APROBADO = "APROBADO"
        const val APLICADO = "APLICADO"
        const val ANULADO = "ANULADO"
    }
}
