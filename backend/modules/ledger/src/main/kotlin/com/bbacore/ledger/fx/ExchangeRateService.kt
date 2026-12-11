package com.bbacore.ledger.fx

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.ExchangeRate
import com.bbacore.ledger.api.ExchangeRates
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The source of a rate (BR-INT-003): Banguat's published reference, or another documented one. */
internal enum class RateSource { BANGUAT, MANUAL }

/** What UC-INT-010 sends, checked by the controller. */
internal class RateValues(
    val currency: String,
    val rateDate: LocalDate,
    val rate: BigDecimal,
    val source: RateSource,
    val sourceNote: String?,
)

/** UC-INT-009's filters, checked by the controller. */
internal class RateFilter(
    val currency: String?,
    val source: RateSource?,
    val from: LocalDate?,
    val to: LocalDate?,
)

/** A rate as the API answers it (UC-INT-009's item); [rate] a decimal string of six places. */
internal data class ExchangeRateResponse(
    val id: UUID,
    val version: Long,
    val currency: String,
    val rateDate: LocalDate,
    val rate: String,
    val source: RateSource,
    val sourceNote: String?,
    val createdAt: Instant,
    val createdBy: UUID?,
    val createdByName: String?,
)

/**
 * UC-INT-009, UC-INT-010 and `ledger.api.ExchangeRates` (slice 16a, BR-INT-003): the company's exchange rates, one per currency and
 * date, written once. Plain SQL over `exchange_rate`, whose unique key serves every read.
 */
@Service
internal class ExchangeRateService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val clock: Clock,
) : ExchangeRates {
    /** UC-INT-009: one page plus one row, the newest date first by default (then the id). */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: RateFilter,
    ): ListResponse<ExchangeRateResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.currency?.let {
            conditions += "currency = :currency"
            params["currency"] = it
        }
        filter.source?.let {
            conditions += "source = :source"
            params["source"] = it.name
        }
        filter.from?.let {
            conditions += "rate_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "rate_date <= :to"
            params["to"] = it
        }
        val key = request.sort.first()
        check(key.field == RATE_DATE) { "not a sortable field: ${key.field}" }
        val direction = if (key.descending) "DESC" else "ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM exchange_rate WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY rate_date $direction, id $direction LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> stored(rs) }
                .list()
        val page = rows.take(request.size)
        val names = actors.namesOf(page.mapNotNull { it.createdBy }.toSet())
        return ListResponse(page.map { it.response(names) }, PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-INT-010: the rate inserted unless its date has one (E3), with its audit event. */
    @Transactional
    fun create(
        values: RateValues,
        session: CurrentSession,
    ): ExchangeRateResponse {
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // A rate of that date stored before, or by a request that committed while this one waited on the unique key, inserts
        // nothing: the stored one is read back for E3, never a 500 at the insert.
        val inserted =
            jdbc
                .sql(
                    "INSERT INTO exchange_rate (id, tenant_id, currency, rate_date, rate, source, source_note, created_at, " +
                        "created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :currency, :date, :rate, :source, :note, :now, :user, :now, :user) " +
                        "ON CONFLICT (tenant_id, currency, rate_date) DO NOTHING",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("currency", values.currency)
                .param("date", values.rateDate)
                .param("rate", values.rate)
                .param("source", values.source.name)
                .param("note", values.sourceNote)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        if (inserted == 0) {
            val stored = checkNotNull(byDate(values.currency, values.rateDate)) { "the unique key refused the insert, so the row is there" }
            throw ApiException(
                FxErrorCode.INT_RATE_EXISTS,
                mapOf(
                    "id" to stored.id,
                    "currency" to stored.currency,
                    "rateDate" to stored.rateDate.toString(),
                    "rate" to text(stored.rate),
                    "source" to stored.source.name,
                ),
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "exchange_rate.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "currency" to values.currency,
                        "rateDate" to values.rateDate.toString(),
                        "rate" to text(values.rate),
                        "source" to values.source.name,
                        "sourceNote" to values.sourceNote,
                    ),
            ),
        )
        val created = checkNotNull(byId(id))
        return created.response(actors.namesOf(setOfNotNull(created.createdBy)))
    }

    /** `ledger.api.ExchangeRates` (BR-INT-003): one backward step of the unique key, within the window. */
    @Transactional(readOnly = true)
    override fun on(
        date: LocalDate,
        currency: String,
    ): ExchangeRate? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM exchange_rate WHERE tenant_id = :tenant AND currency = :currency " +
                    "AND rate_date BETWEEN :earliest AND :date ORDER BY rate_date DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("currency", currency)
            .param("earliest", date.minusDays(ExchangeRates.FALLBACK_DAYS))
            .param("date", date)
            .query { rs, _ -> stored(rs) }
            .optional()
            .map { ExchangeRate(it.id, it.currency, it.rateDate, it.rate, it.source.name) }
            .orElse(null)

    private fun byDate(
        currency: String,
        date: LocalDate,
    ): StoredRate? =
        jdbc
            .sql("SELECT $COLUMNS FROM exchange_rate WHERE tenant_id = :tenant AND currency = :currency AND rate_date = :date")
            .param("tenant", TenantContext.require())
            .param("currency", currency)
            .param("date", date)
            .query { rs, _ -> stored(rs) }
            .optional()
            .orElse(null)

    private fun byId(id: UUID): StoredRate? =
        jdbc
            .sql("SELECT $COLUMNS FROM exchange_rate WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> stored(rs) }
            .optional()
            .orElse(null)

    private class StoredRate(
        val id: UUID,
        val version: Long,
        val currency: String,
        val rateDate: LocalDate,
        val rate: BigDecimal,
        val source: RateSource,
        val sourceNote: String?,
        val createdAt: Instant,
        val createdBy: UUID?,
    ) {
        fun response(names: Map<UUID, String>) =
            ExchangeRateResponse(
                id = id,
                version = version,
                currency = currency,
                rateDate = rateDate,
                rate = text(rate),
                source = source,
                sourceNote = sourceNote,
                createdAt = createdAt,
                createdBy = createdBy,
                createdByName = createdBy?.let(names::get),
            )
    }

    private fun stored(rs: ResultSet) =
        StoredRate(
            id = rs.getObject("id", UUID::class.java),
            version = rs.getLong("version"),
            currency = rs.getString("currency"),
            rateDate = rs.getObject("rate_date", LocalDate::class.java),
            rate = rs.getBigDecimal("rate"),
            source = RateSource.valueOf(rs.getString("source")),
            sourceNote = rs.getString("source_note"),
            createdAt = rs.instant("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )

    companion object {
        const val RATE_DATE = "rateDate"
        const val ENTITY = "exchange_rate"
        private const val COLUMNS = "id, version, currency, rate_date, rate, source, source_note, created_at, created_by"

        /** The wire's form of a rate: six places, as stored (API_CONVENTIONS.md, section 3). */
        fun text(rate: BigDecimal): String = rate.setScale(SCALE).toPlainString()

        const val SCALE = 6
    }
}
