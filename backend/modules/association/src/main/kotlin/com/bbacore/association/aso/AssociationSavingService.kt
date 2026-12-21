package com.bbacore.association.aso

import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import java.util.UUID

/**
 * UC-ASO-020..026 (BR-ASO-007, BR-ASO-008, BR-ASO-009): a member's savings. Plain SQL. Every writer takes the member `FOR NO KEY UPDATE`
 * first and reads its savings rows after (a void, which is keyed by the record, reads the member's id unlocked, locks the member and
 * re-reads the record under the lock), so the balance checks see every earlier record; the database's guard (`association_saving_guard`)
 * and checks keep the shape of each row.
 */
@Service
internal class AssociationSavingService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val postings: Postings,
    private val rates: AssociationRateService,
    private val instructions: InstructionsInForce,
    private val clock: Clock,
) {
    private class MemberRow(
        val id: UUID,
        val number: String,
        val name: String,
        val status: String,
        val affiliatedOn: LocalDate?,
    )

    /** UC-ASO-020 (BR-ASO-007, BR-ASO-006). */
    @Transactional
    fun recordPayroll(
        memberId: UUID,
        values: PayrollSavingValues,
        session: CurrentSession,
    ): SavingResponse {
        gate.require()
        val member = lockMember(memberId)
        checkWritable(member, values.date)
        val month = monthOf(values.date)
        val taken =
            jdbc
                .sql(
                    "SELECT EXISTS (SELECT 1 FROM association_saving WHERE tenant_id = :tenant AND member_id = :member " +
                        "AND month = :month AND kind = 'PLANILLA' AND status = 'REGISTRADO')",
                ).param("tenant", TenantContext.require())
                .param("member", memberId)
                .param("month", month)
                .query(Boolean::class.java)
                .single()
        if (taken) throw ApiException(AsoErrorCode.ASO_PAYROLL_SAVING_DUPLICATE, mapOf("month" to month))
        val expectedEmployer = halfUpBps(values.salary, EMPLOYER_BPS)
        if (values.employer > expectedEmployer) {
            throw ApiException(AsoErrorCode.ASO_EMPLOYER_OVER_LIMIT, mapOf("max" to expectedEmployer))
        }
        val differences = differences(values, instructions.of(memberId, month), expectedEmployer)
        if (differences.isNotEmpty() && values.reason == null) {
            throw ApiException(AsoErrorCode.ASO_SAVING_DIFFERENCE_REASON, mapOf("differences" to differences))
        }
        val id =
            insert(
                member,
                "PLANILLA",
                null,
                values.date,
                values.reference,
                values.ordinary,
                values.extraordinary,
                values.employer,
                values.salary,
                differences.isNotEmpty(),
                values.reason,
                session,
            )
        return find(id) ?: error("the record was just written")
    }

    /** UC-ASO-021 (BR-ASO-008). */
    @Transactional
    fun recordMovement(
        memberId: UUID,
        values: MovementValues,
        session: CurrentSession,
    ): SavingResponse {
        gate.require()
        val member = lockMember(memberId)
        checkWritable(member, values.date)
        val sign = if (values.kind == "RETIRO") -1L else 1L
        val ordinary = sign * values.ordinary
        val extraordinary = sign * values.extraordinary
        if (values.kind == "RETIRO") belowZero(memberId, values.date, values.date, ordinary, extraordinary)
        val id =
            insert(
                member,
                values.kind,
                values.channel,
                values.date,
                values.reference,
                ordinary,
                extraordinary,
                0,
                null,
                false,
                null,
                session,
            )
        return find(id) ?: error("the record was just written")
    }

    /** UC-ASO-022: the member's records oldest first with the balances after each, and the closing balances. */
    @Transactional(readOnly = true)
    fun ledger(memberId: UUID): SavingsLedgerResponse {
        gate.require()
        val member = member(memberId) ?: throw notFound()
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM association_saving s WHERE s.tenant_id = :tenant AND s.member_id = :member ORDER BY s.saving_date, s.created_at, s.id",
                ).param("tenant", TenantContext.require())
                .param("member", memberId)
                .query { rs, _ -> saving(rs) }
                .list()
        var ordinary = 0L
        var extraordinary = 0L
        var employer = 0L
        val items =
            rows.map {
                if (it.status == "REGISTRADO") {
                    ordinary += it.ordinary
                    extraordinary += it.extraordinary
                    employer += it.employer
                }
                LedgerRow(it, balances(ordinary, extraordinary, employer))
            }
        return SavingsLedgerResponse(
            MemberRef(member.id, member.number, member.name),
            balances(ordinary, extraordinary, employer),
            items,
        )
    }

    /** UC-ASO-023 (BR-ASO-009): the year's yield on the member's savings, worked out and not stored. */
    @Transactional(readOnly = true)
    fun simulateYield(
        memberId: UUID,
        year: Int,
        scenarioRateBps: Int?,
    ): YieldSimulationResponse {
        gate.require()
        member(memberId) ?: throw notFound()
        val today = clock.today()
        if (year > today.year) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("year", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.year))),
            )
        }
        val first = LocalDate.of(year, 1, 1)
        val through = if (year == today.year) today else LocalDate.of(year, 12, 31)
        val agreed = rates.rateOn(RENDIMIENTO, through)
        val rate = agreed ?: scenarioRateBps ?: throw ApiException(AsoErrorCode.ASO_RATE_UNDEFINED, mapOf("year" to year))
        val perDay = TreeMap<LocalDate, Long>()
        jdbc
            .sql(
                "SELECT saving_date, sum(ordinary + extraordinary + employer) AS delta FROM association_saving " +
                    "WHERE tenant_id = :tenant AND member_id = :member AND status = 'REGISTRADO' AND saving_date <= :through " +
                    "GROUP BY saving_date ORDER BY saving_date",
            ).param("tenant", TenantContext.require())
            .param("member", memberId)
            .param("through", through)
            .query { rs, _ -> rs.getObject("saving_date", LocalDate::class.java) to rs.getLong("delta") }
            .list()
            .forEach { (date, delta) -> perDay[date] = delta }
        // The balance at the end of each day: a record's day already counts it. Days before the year's first record carry the opening balance.
        var balance = perDay.headMap(first).values.sum()
        var cursor = first
        var sum = 0L
        for ((date, delta) in perDay.tailMap(first)) {
            sum += balance * ChronoUnit.DAYS.between(cursor, date)
            balance += delta
            cursor = date
        }
        sum += balance * (ChronoUnit.DAYS.between(cursor, through) + 1)
        val daysInYear = if (first.isLeapYear) LEAP_DAYS else YEAR_DAYS
        val denominator = BigInteger.valueOf(daysInYear.toLong()).multiply(BigInteger.valueOf(BPS_BASE))
        val yieldCents = halfUp(BigInteger.valueOf(sum).multiply(BigInteger.valueOf(rate.toLong())), denominator)
        val reserve = halfUp(yieldCents.multiply(BigInteger.valueOf(RESERVE_PERCENT)), BigInteger.valueOf(PERCENT_BASE))
        return YieldSimulationResponse(
            memberId = memberId,
            year = year,
            through = through,
            daysInYear = daysInYear,
            daysCounted = (ChronoUnit.DAYS.between(first, through) + 1).toInt(),
            sumOfDailyBalances = sum,
            averageBalance = halfUp(BigInteger.valueOf(sum), BigInteger.valueOf(daysInYear.toLong())).toLong(),
            rateBps = rate,
            rateSource = if (agreed != null) "AGREEMENT" else "SCENARIO",
            yieldAmount = yieldCents.toLong(),
            reserve = reserve.toLong(),
            memberShare = yieldCents.subtract(reserve).toLong(),
        )
    }

    /** UC-ASO-024: the month's contributions file for HR: the `ACTIVO` members whose instruction in force for the month is enabled. */
    @Transactional
    fun payrollInstructionsCsv(
        month: String,
        session: CurrentSession,
    ): Csv {
        gate.require()
        val enabled = instructions.forMonth(month).filterValues { it.enabled }
        val members =
            jdbc
                .sql(
                    "SELECT id, member_number, employer_code, name FROM association_member " +
                        "WHERE tenant_id = :tenant AND status = 'ACTIVO' ORDER BY employer_code, id",
                ).param("tenant", TenantContext.require())
                .query { rs, _ ->
                    arrayOf(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("member_number"),
                        rs.getString("employer_code"),
                        rs.getString("name"),
                    )
                }.list()
        val csv =
            Csv().row(
                "Código patronal",
                "Número de asociado",
                "Nombre",
                "Mes",
                "Salario base",
                "Ahorro ordinario",
                "Ahorro extraordinario",
                "Otro descuento",
                "Detalle del otro descuento",
                "Total a descontar",
                "Aporte patronal",
            )
        var count = 0
        for (member in members) {
            val instruction = enabled[member[0] as UUID] ?: continue
            count++
            csv.row(
                member[2],
                member[1],
                member[3],
                month,
                Csv.money(instruction.baseSalary),
                Csv.money(instruction.ordinary),
                Csv.money(instruction.extraordinary),
                Csv.money(instruction.otherAmount),
                instruction.otherLabel,
                Csv.money(instruction.ordinary + instruction.extraordinary + instruction.otherAmount),
                Csv.money(halfUpBps(instruction.baseSalary, EMPLOYER_BPS)),
            )
        }
        journal.record(
            session.userId,
            "association_instruction.export",
            "ASSOCIATION_MEMBER",
            null,
            mapOf("month" to month, "members" to count),
        )
        return csv
    }

    /** UC-ASO-025 (BR-ASO-008, BR-APR-007). */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SavingResponse {
        gate.require()
        // The member's lock comes first, as in every writer: the record's member is read unlocked, then the record again under the lock.
        val memberId =
            jdbc
                .sql("SELECT member_id FROM association_saving WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(UUID::class.java)
                .optional()
                .orElseThrow { notFound() }
        val member = lockMember(memberId)
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.status != "REGISTRADO") throw ApiException(AsoErrorCode.ASO_SAVING_POSTED, mapOf("reason" to "VOIDED"))
        if (row.entryId != null) throw ApiException(AsoErrorCode.ASO_SAVING_POSTED, mapOf("reason" to "POSTED"))
        refuseVoidByAuthor(VOID_DOCUMENT, row.createdBy, session.userId)
        if (row.kind != "RETIRO") belowZero(memberId, row.date, row.date, -row.ordinary, -row.extraordinary)
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_saving SET status = 'ANULADO', voided_by = :by, voided_at = :at, void_reason = :reason, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADO'",
                ).param("by", session.userId)
                .param("at", now.toSqlTimestamp())
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the record was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_saving.void",
            "ASSOCIATION_SAVING",
            id,
            mapOf(
                "number" to row.number,
                "member" to member.number,
                "kind" to row.kind,
                "date" to row.date,
                "ordinary" to row.ordinary,
                "extraordinary" to row.extraordinary,
                "employer" to row.employer,
                "createdBy" to row.createdBy,
            ),
        )
        return find(id) ?: error("the record was just voided")
    }

    /** UC-ASO-026: the records (default: flagged first, then the latest date and number), with the totals of those that match. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SavingFilter,
    ): SavingListResponse {
        gate.require()
        val conditions = mutableListOf("s.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        filter.month?.let {
            conditions += "s.month = :month"
            params["month"] = it
        }
        filter.kind?.let {
            conditions += "s.kind = :kind"
            params["kind"] = it
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "flagged" -> "s.flagged"
                        "date" -> "s.saving_date"
                        "number" -> "s.saving_number"
                        "name" -> "m.name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", s.id"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS, m.member_number, m.name FROM association_saving s " +
                        "JOIN association_member m ON m.tenant_id = s.tenant_id AND m.id = s.member_id " +
                        "WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query {
                    rs,
                    _,
                    ->
                    MonthSavingRow(
                        saving(rs),
                        MemberRef(rs.getObject("member_id", UUID::class.java), rs.getString("member_number"), rs.getString("name")),
                    )
                }.list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM association_saving s WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val totals =
            jdbc
                .sql(
                    "SELECT coalesce(sum(s.ordinary), 0), coalesce(sum(s.extraordinary), 0), coalesce(sum(s.employer), 0) " +
                        "FROM association_saving s WHERE $where AND s.status = 'REGISTRADO'",
                ).params(params)
                .query { rs, _ -> MonthTotals(rs.getLong(1), rs.getLong(2), rs.getLong(3)) }
                .single()
        return SavingListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
            totals,
        )
    }

    // ---------------------------------------------------------------------------------------------------------------

    /** BR-ASO-007's differences (codes), in a fixed order: what the payroll record sends against what the instruction in force expects. */
    private fun differences(
        values: PayrollSavingValues,
        instruction: InstructionInForce?,
        expectedEmployer: Long,
    ): List<String> {
        val enabled = instruction?.takeIf { it.enabled }
        val expectedOrdinary = enabled?.ordinary ?: halfUpBps(values.salary, ORDINARY_BPS)
        return buildList {
            if (values.ordinary != expectedOrdinary) add("ORDINARY")
            if (values.employer != expectedEmployer) add("EMPLOYER")
            if (values.extraordinary > halfUpBps(values.salary, EXTRA_CAP_BPS)) add("EXTRAORDINARY_OVER_CAP")
            if (enabled != null && values.salary != enabled.baseSalary) add("SALARY")
            if (enabled != null && values.extraordinary != enabled.extraordinary) add("EXTRAORDINARY")
        }
    }

    /**
     * BR-ASO-008: the member's `REGISTRADO` records ordered by date, with [ordinary] and [extraordinary] added on [date] (a record
     * written, or a record's amounts taken away), never take the ordinary or the extraordinary balance below zero at the end of any day
     * from [from] on: within one date every record counts before the check. Throws `ASO_SAVING_BELOW_ZERO` at the first such date.
     */
    private fun belowZero(
        memberId: UUID,
        from: LocalDate,
        date: LocalDate,
        ordinary: Long,
        extraordinary: Long,
    ) {
        val perDay = TreeMap<LocalDate, LongArray>()
        jdbc
            .sql(
                "SELECT saving_date, sum(ordinary) AS ordinary, sum(extraordinary) AS extraordinary FROM association_saving " +
                    "WHERE tenant_id = :tenant AND member_id = :member AND status = 'REGISTRADO' GROUP BY saving_date ORDER BY saving_date",
            ).param("tenant", TenantContext.require())
            .param("member", memberId)
            .query {
                rs,
                _,
                ->
                Triple(rs.getObject("saving_date", LocalDate::class.java), rs.getLong("ordinary"), rs.getLong("extraordinary"))
            }.list()
            .forEach { (day, o, e) -> perDay[day] = longArrayOf(o, e) }
        val change = perDay.getOrPut(date) { longArrayOf(0, 0) }
        change[0] += ordinary
        change[1] += extraordinary
        var runningOrdinary = 0L
        var runningExtraordinary = 0L
        for ((day, sums) in perDay) {
            runningOrdinary += sums[0]
            runningExtraordinary += sums[1]
            if (day.isBefore(from)) continue
            val kind =
                when {
                    runningOrdinary < 0 -> "ORDINARY"
                    runningExtraordinary < 0 -> "EXTRAORDINARY"
                    else -> null
                }
            if (kind != null) throw ApiException(AsoErrorCode.ASO_SAVING_BELOW_ZERO, mapOf("kind" to kind, "date" to day.toString()))
        }
    }

    /** The member must be `ACTIVO`; the record's date is not in the future nor before the affiliation. */
    private fun checkWritable(
        member: MemberRow,
        date: LocalDate,
    ) {
        if (member.status != "ACTIVO") throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to member.status))
        val today = clock.today()
        if (date.isAfter(today)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("date", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))),
            )
        }
        val affiliated = member.affiliatedOn
        if (affiliated != null && date.isBefore(affiliated)) {
            throw ApiException(AsoErrorCode.ASO_MEMBER_DATES_INVALID, mapOf("rule" to "SAVING_BEFORE_AFFILIATION"))
        }
        // BR-ASO-029: the month of the date takes the posting (`JRN_PERIOD_CLOSED`, `_MISSING`, `_FUTURE`), else the record would wait in the queue.
        postings.checkPeriod(date)
    }

    private fun insert(
        member: MemberRow,
        kind: String,
        channel: String?,
        date: LocalDate,
        reference: String,
        ordinary: Long,
        extraordinary: Long,
        employer: Long,
        salary: Long?,
        flagged: Boolean,
        reason: String?,
        session: CurrentSession,
    ): UUID {
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // One numbering at a time per company: the next number is one more than the highest (BR-NUM-002's exception, conflict #55).
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "association.saving:" + TenantContext.require())
            .query()
            .singleRow()
        val number =
            jdbc
                .sql(
                    "SELECT 'AH-' || lpad((coalesce(max(substring(saving_number FROM 4)::bigint), 0) + 1)::text, 6, '0') " +
                        "FROM association_saving WHERE tenant_id = :tenant",
                ).param("tenant", TenantContext.require())
                .query(String::class.java)
                .single()
        try {
            jdbc
                .sql(
                    "INSERT INTO association_saving (id, tenant_id, saving_number, member_id, kind, channel, saving_date, month, " +
                        "reference, ordinary, extraordinary, employer, salary, flagged, reason, " +
                        "created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :number, :member, :kind, :channel, :date, :month, :reference, :ordinary, :extraordinary, " +
                        ":employer, :salary, :flagged, :reason, :at, :by, :at, :by)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("number", number)
                .param("member", member.id)
                .param("kind", kind)
                .param("channel", channel)
                .param("date", date)
                .param("month", monthOf(date))
                .param("reference", reference)
                .param("ordinary", ordinary)
                .param("extraordinary", extraordinary)
                .param("employer", employer)
                .param("salary", salary)
                .param("flagged", flagged)
                .param("reason", reason)
                .param("at", now.toSqlTimestamp())
                .param("by", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            if (duplicate.mostSpecificCause.message?.contains("association_saving_payroll_month_uq") == true) {
                throw ApiException(
                    AsoErrorCode.ASO_PAYROLL_SAVING_DUPLICATE,
                    mapOf("month" to monthOf(date)),
                ).also { it.addSuppressed(duplicate) }
            }
            throw duplicate
        }
        journal.record(
            session.userId,
            "association_saving.create",
            "ASSOCIATION_SAVING",
            id,
            mapOf(
                "number" to number,
                "member" to member.number,
                "kind" to kind,
                "channel" to channel,
                "date" to date,
                "reference" to reference,
                "ordinary" to ordinary,
                "extraordinary" to extraordinary,
                "employer" to employer,
                "flagged" to flagged,
            ),
            flag = flagged,
        )
        return id
    }

    private fun lockMember(id: UUID): MemberRow =
        jdbc
            .sql(
                "SELECT id, member_number, name, status, affiliated_on FROM association_member " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> memberRow(rs) }
            .optional()
            .orElseThrow { notFound() }

    private fun member(id: UUID): MemberRow? =
        jdbc
            .sql("SELECT id, member_number, name, status, affiliated_on FROM association_member WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> memberRow(rs) }
            .optional()
            .orElse(null)

    private fun memberRow(rs: ResultSet) =
        MemberRow(
            rs.getObject("id", UUID::class.java),
            rs.getString("member_number"),
            rs.getString("name"),
            rs.getString("status"),
            rs.getObject("affiliated_on", LocalDate::class.java),
        )

    private fun find(
        id: UUID,
        lock: Boolean = false,
    ): SavingResponse? =
        jdbc
            .sql("SELECT $COLUMNS FROM association_saving s WHERE s.tenant_id = :tenant AND s.id = :id" + if (lock) " FOR UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> saving(rs) }
            .optional()
            .orElse(null)

    private fun saving(rs: ResultSet) =
        SavingResponse(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("saving_number"),
            memberId = rs.getObject("member_id", UUID::class.java),
            kind = rs.getString("kind"),
            channel = rs.getString("channel"),
            date = rs.getObject("saving_date", LocalDate::class.java),
            month = rs.getString("month"),
            reference = rs.getString("reference"),
            ordinary = rs.getLong("ordinary"),
            extraordinary = rs.getLong("extraordinary"),
            employer = rs.getLong("employer"),
            salary = rs.getObject("salary") as Long?,
            flagged = rs.getBoolean("flagged"),
            reason = rs.getString("reason"),
            status = rs.getString("status"),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            voidedAt = rs.instantOrNull("voided_at"),
            voidReason = rs.getString("void_reason"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )

    private fun balances(
        ordinary: Long,
        extraordinary: Long,
        employer: Long,
    ) = SavingBalances(ordinary, extraordinary, employer, ordinary + extraordinary, ordinary + extraordinary + employer)

    private fun monthOf(date: LocalDate): String = date.toString().take(MONTH_LENGTH)

    /** [numerator] over [denominator] to the nearest integer, halves up (both non-negative). */
    private fun halfUp(
        numerator: BigInteger,
        denominator: BigInteger,
    ): BigInteger = numerator.multiply(BigInteger.TWO).add(denominator).divide(denominator.multiply(BigInteger.TWO))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val VOID_DOCUMENT = "ASSOCIATION_SAVING"
        const val RENDIMIENTO = "RENDIMIENTO_AHORRO"
        const val ORDINARY_BPS = 300
        const val EMPLOYER_BPS = 300
        const val EXTRA_CAP_BPS = 2_700
        const val MONTH_LENGTH = 7
        const val YEAR_DAYS = 365
        const val LEAP_DAYS = 366
        const val BPS_BASE = 10_000L
        const val RESERVE_PERCENT = 10L
        const val PERCENT_BASE = 100L

        val COLUMNS =
            listOf(
                "id",
                "saving_number",
                "member_id",
                "kind",
                "channel",
                "saving_date",
                "month",
                "reference",
                "ordinary",
                "extraordinary",
                "employer",
                "salary",
                "flagged",
                "reason",
                "status",
                "entry_id",
                "voided_by",
                "voided_at",
                "void_reason",
                "version",
                "created_at",
                "created_by",
            ).joinToString { "s.$it" }
    }
}
