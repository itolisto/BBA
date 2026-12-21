package com.bbacore.association.aso

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** UC-ASO-011, UC-ASO-012 (BR-ASO-010): the Board's rate agreements by band, append-only; the rate in force is the latest agreement at a date. */
@Service
internal class AssociationRateService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val clock: Clock,
) {
    /** UC-ASO-011. */
    @Transactional(readOnly = true)
    fun rates(date: LocalDate): RatesResponse {
        gate.require()
        val history = agreements()
        val bands =
            BANDS.map { band ->
                val inForce = history.filter { it.band == band && !it.effectiveOn.isAfter(date) }.maxWithOrNull(order)
                RateInForce(band, inForce?.rateBps, inForce?.effectiveOn, inForce?.actReference, inForce?.rateBps != null)
            }
        return RatesResponse(date, bands, history.sortedWith(order.reversed()))
    }

    /** The rate of [band] in force at [date] (BR-ASO-010): null while the band has no agreement by then or its latest says "Por definir". */
    @Transactional(readOnly = true)
    fun rateOn(
        band: String,
        date: LocalDate,
    ): Int? = agreements().filter { it.band == band && !it.effectiveOn.isAfter(date) }.maxWithOrNull(order)?.rateBps

    /** UC-ASO-012. */
    @Transactional
    fun record(
        request: RateRequest,
        session: CurrentSession,
    ): RateAgreementResponse {
        gate.require()
        if (request.band !in BANDS) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("band", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to BANDS))),
            )
        }
        if (request.effectiveOn.isBefore(clock.today())) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("effectiveOn", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to clock.today().toString()))),
            )
        }
        // One agreement of a company at a time: the settings row is the lock (the lock order of UC-ASO-002).
        jdbc
            .sql("SELECT version FROM association_settings WHERE tenant_id = :tenant FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .query(Long::class.java)
            .single()
        val band = agreements().filter { it.band == request.band }
        band.firstOrNull { it.effectiveOn.isAfter(request.effectiveOn) }?.let {
            throw ApiException(AsoErrorCode.ASO_RATE_LATER_AGREEMENT, mapOf("effectiveOn" to it.effectiveOn.toString()))
        }
        if (band.any { it.actReference == request.actReference && it.effectiveOn == request.effectiveOn }) {
            throw ApiException(AsoErrorCode.ASO_RATE_AGREEMENT_DUPLICATE)
        }
        val previous = band.maxWithOrNull(order)?.rateBps
        if (previous == request.rateBps) throw ApiException(AsoErrorCode.ASO_RATE_UNCHANGED, mapOf("rateBps" to request.rateBps))
        val id = UuidV7.generate(clock.instant())
        try {
            jdbc
                .sql(
                    "INSERT INTO association_rate_agreement (id, tenant_id, band, rate_bps, effective_on, previous_bps, " +
                        "act_reference, reason, " +
                        "recorded_by, recorded_at) VALUES (:id, :tenant, :band, :rate, :on, :previous, :act, :reason, :by, :at)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("band", request.band)
                .param("rate", request.rateBps)
                .param("on", request.effectiveOn)
                .param("previous", previous)
                .param("act", request.actReference)
                .param("reason", request.reason)
                .param("by", session.userId)
                .param("at", clock.instant().toSqlTimestamp())
                .update()
        } catch (duplicate: DuplicateKeyException) {
            throw ApiException(AsoErrorCode.ASO_RATE_AGREEMENT_DUPLICATE).also { it.addSuppressed(duplicate) }
        }
        journal.record(
            session.userId,
            "association_rate.create",
            "ASSOCIATION_RATE",
            id,
            mapOf(
                "band" to request.band,
                "rateBps" to request.rateBps,
                "previousBps" to previous,
                "effectiveOn" to request.effectiveOn,
                "act" to request.actReference,
            ),
            flag = true,
        )
        return agreements().first { it.id == id }
    }

    private val order: Comparator<RateAgreementResponse> =
        compareBy<RateAgreementResponse> { it.effectiveOn }.thenBy { it.recordedAt }.thenBy { it.id }

    private fun agreements(): List<RateAgreementResponse> =
        jdbc
            .sql(
                "SELECT id, band, rate_bps, effective_on, previous_bps, act_reference, reason, recorded_by, recorded_at " +
                    "FROM association_rate_agreement WHERE tenant_id = :tenant ORDER BY band, effective_on, recorded_at, id",
            ).param("tenant", TenantContext.require())
            .query { rs, _ -> agreement(rs) }
            .list()

    private fun agreement(rs: ResultSet) =
        RateAgreementResponse(
            id = rs.getObject("id", UUID::class.java),
            band = rs.getString("band"),
            rateBps = rs.getObject("rate_bps") as Int?,
            effectiveOn = rs.getObject("effective_on", LocalDate::class.java),
            previousBps = rs.getObject("previous_bps") as Int?,
            actReference = rs.getString("act_reference"),
            reason = rs.getString("reason"),
            recordedBy = rs.getObject("recorded_by", UUID::class.java),
            recordedAt = checkNotNull(rs.instantOrNull("recorded_at")),
        )

    companion object {
        val BANDS = listOf("HASTA_100K", "TRAMO_100K_101K", "MAYOR_101K", "VEHICULO", "RENDIMIENTO_AHORRO")
    }
}
