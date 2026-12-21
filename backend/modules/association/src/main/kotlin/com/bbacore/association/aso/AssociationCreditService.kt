package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.OpenRound
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.association.loan.LoanBands
import com.bbacore.association.loan.LoanProduct
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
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
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-ASO-044, UC-ASO-045, UC-ASO-046 and UC-ASO-055 (BR-ASO-015..018, BR-APR-002; ADR-0017 amendment 25): the reception of the signed
 * request and its analysis, the credit's approval and rejection, and the list of the credits a caller may decide. Plain SQL.
 *
 * Lock order: the loan `FOR NO KEY UPDATE` first, then the member `FOR SHARE`, then the approval engine's round and step, then the
 * plan's instalments (the database's guard reads the loan and the round), then the counters of the contract and
 * the pagaré (`LoanNumbers`; each counter's own row), then the loan's own update. The engine bars the analyst and the creator (BR-APR-002): this class never
 * repeats it; it decides only the route's permission, which depends on the limit in force (BR-ASO-016, BR-ASO-017).
 */
@Service
internal class AssociationCreditService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: LoanStore,
    private val numbers: LoanNumbers,
    private val computer: LoanPlanComputer,
    private val rates: AssociationRateService,
    private val approvals: Approvals,
    private val clock: Clock,
) {
    /** UC-ASO-044: the signed request's reference and the analysis; a favourable one opens the credit's round. */
    @Transactional
    fun receive(
        id: UUID,
        expectedVersion: Long,
        reference: String,
        result: String,
        text: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        checkLoanVersion(row, expectedVersion)
        if (row.status != "COTIZACION") throw loanStatusInvalid(row, "RECEIVE")
        // Three distinct people (BR-ASO-017, BR-APR-007): whoever created or changed the quote may not analyse it, whatever the result
        // (an unfavourable analysis opens no round, so this and the database's guard are its only bars).
        if (session.userId == row.createdBy || session.userId in quoteAuthors(id)) {
            throw segregationOfDuties(StepKind.VALIDATE, RoundRole.EDITOR)
        }
        val favourable = result == FAVORABLE
        val member = if (favourable) checkTermsStillHold(row) else null
        if (referenceTaken(reference, id)) throw ApiException(AsoErrorCode.ASO_REQUEST_REFERENCE_DUPLICATE)
        val now = clock.instant()
        val roundId =
            if (favourable) {
                val round = approvals.submit(Subject(SubjectType.ASOC_CREDIT, id), session.userId)
                // Whoever created the quote and whoever changed it are the round's editors, so the engine bars each of them from the
                // decision (BR-ASO-017); the analyst is none of them (checked above). The authors are the loan's `authors`, which its guard keeps.
                (listOf(row.createdBy) + quoteAuthors(id)).distinct().forEach { approvals.recordEdit(round.id, it) }
                round.id
            } else {
                null
            }
        try {
            val updated =
                jdbc
                    .sql(
                        "UPDATE association_loan SET status = :status, request_reference = :reference, analysis_result = :result, " +
                            "analysis_text = :text, analyst_id = :by, member_fingerprint = :fingerprint, credit_round_id = :round, " +
                            "updated_at = :at, updated_by = :by, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'COTIZACION'",
                    ).param("status", if (favourable) "EN_APROBACION" else "RECHAZADO")
                    .param("reference", reference)
                    .param("result", result)
                    .param("text", text)
                    .param("by", session.userId)
                    .param("fingerprint", member?.let { fingerprint(it) })
                    .param("round", roundId)
                    .param("at", now.toSqlTimestamp())
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", expectedVersion)
                    .update()
            check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        } catch (_: DuplicateKeyException) {
            // The unique index of the request reference is the backstop of the check above (a concurrent reception of another loan).
            throw ApiException(AsoErrorCode.ASO_REQUEST_REFERENCE_DUPLICATE)
        }
        journal.record(
            session.userId,
            "association_loan.receive",
            SUBJECT,
            id,
            mapOf(
                "folio" to row.folio,
                "member" to row.memberNumber,
                "result" to result,
                "requestReference" to reference,
                "route" to store.route(row.amount),
            ),
            flag = !favourable,
        )
        return store.response(store.require(id))
    }

    /** UC-ASO-045: the approval stores the plan, numbers the contract and, with the places, the pagaré. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        disbursementDate: LocalDate,
        places: Pair<String, String>?,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        checkLoanVersion(row, expectedVersion)
        if (row.status != "EN_APROBACION") throw loanStatusInvalid(row, "APPROVE")
        val route = store.route(row.amount)
        checkRoute(session, route)
        val today = clock.today()
        if (disbursementDate != row.disbursedOn) {
            throw ApiException(AsoErrorCode.ASO_TERMS_CHANGED, mapOf("reason" to "DATE", "disbursedOn" to row.disbursedOn.toString()))
        }
        if (row.disbursedOn.isBefore(today)) {
            throw ApiException(AsoErrorCode.ASO_DATE_PASSED, mapOf("date" to row.disbursedOn.toString(), "today" to today.toString()))
        }
        val member = store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (fingerprint(member) != storedFingerprint(id)) throw ApiException(AsoErrorCode.ASO_MEMBER_CHANGED)
        val roundId = checkNotNull(row.creditRoundId) { "a loan in approval has its round" }
        // The engine bars the analyst and the creator: APR_SEGREGATION_OF_DUTIES, an administrator holding every code included.
        approvals.approve(roundId, session.userId)
        val now = clock.instant()
        val plan = computer.fromRow(row)
        plan.forEach {
            jdbc
                .sql(
                    "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, capital, payment, " +
                        "closing, created_at, created_by) VALUES (:tenant, :loan, :number, :due, :opening, :interest, :capital, " +
                        ":payment, :closing, :at, :by)",
                ).param("tenant", TenantContext.require())
                .param("loan", id)
                .param("number", it.number)
                .param("due", it.dueOn)
                .param("opening", it.opening)
                .param("interest", it.interest)
                .param("capital", it.capital)
                .param("payment", it.payment)
                .param("closing", it.closing)
                .param("at", now.toSqlTimestamp())
                .param("by", session.userId)
                .update()
        }
        val contract = numbers.next(LoanSeries.CONTRACT, clock.today())
        val promissory = places?.let { numbers.next(LoanSeries.PROMISSORY, clock.today()) }
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = 'APROBADO', approved_by = :by, approved_at = :at, approval_route = :route, " +
                        "contract_number = :contract, promissory_number = :promissory, promissory_issue_place = :issue, " +
                        "promissory_payment_place = :payment, promissory_issued_on = :issuedOn, promissory_issued_by = :issuedBy, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("by", session.userId)
                .param("at", now.toSqlTimestamp())
                .param("route", route)
                .param("contract", contract)
                .param("promissory", promissory)
                .param("issue", places?.first)
                .param("payment", places?.second)
                .param("issuedOn", places?.let { today })
                .param("issuedBy", places?.let { session.userId })
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_loan.approve",
            SUBJECT,
            id,
            mapOf(
                "folio" to row.folio,
                "member" to row.memberNumber,
                "contractNumber" to contract,
                "route" to route,
                "amount" to row.amount,
                "disbursedOn" to row.disbursedOn,
                "maturityOn" to plan.last().dueOn,
            ),
        )
        if (promissory != null) {
            journal.record(
                session.userId,
                "association_loan.promissory_issue",
                SUBJECT,
                id,
                mapOf("folio" to row.folio, "contractNumber" to contract, "promissoryNumber" to promissory, "issuedOn" to today),
            )
        }
        return store.response(store.require(id), detailed = true)
    }

    /** UC-ASO-046: the rejection closes the round with its reason and ends the loan; no plan is stored. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationLoanResponse {
        gate.require()
        val row = store.require(id, lock = true)
        checkLoanVersion(row, expectedVersion)
        if (row.status != "EN_APROBACION") throw loanStatusInvalid(row, "REJECT")
        val route = store.route(row.amount)
        checkRoute(session, route)
        val roundId = checkNotNull(row.creditRoundId) { "a loan in approval has its round" }
        approvals.reject(roundId, session.userId, reason)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE association_loan SET status = 'RECHAZADO', rejected_by = :by, rejected_at = :at, rejection_reason = :reason, " +
                        "updated_at = :at, updated_by = :by, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("by", session.userId)
                .param("at", now)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the loan was locked, so the conditional update must find it" }
        journal.record(
            session.userId,
            "association_loan.reject",
            SUBJECT,
            id,
            mapOf("folio" to row.folio, "member" to row.memberNumber, "route" to route, "amount" to row.amount),
            flag = true,
        )
        return store.response(store.require(id))
    }

    /**
     * UC-ASO-055: the open credits as the caller sees them, each with the route from the limit in force now, the bar the engine would
     * apply to the caller and whether they may decide. Every open round is read whole (tens of them) and the page is cut here.
     */
    @Transactional(readOnly = true)
    fun openCredits(
        request: ListRequest,
        kind: String?,
        mayDecideFilter: Boolean?,
        session: CurrentSession,
    ): CreditApprovalListResponse {
        requireViewer(session)
        gate.require()
        // The kinds follow the caller's codes (UC-ASO-055): a credit code shows the credits, a seat code shows the releases.
        val credits = (kind == null || kind == CREDIT) && holdsCreditCode(session)
        val releases = (kind == null || kind == RELEASE) && AssociationReleaseService.RELEASE_SEATS.any { it.second in session.permissions }
        val items = (if (credits) creditItems(session) else emptyList()) + (if (releases) releaseItems(session) else emptyList())
        val filtered = items.filter { mayDecideFilter == null || it.mayDecide == mayDecideFilter }
        val sorted = filtered.sortedWith(comparator(request))
        val page = sorted.drop(request.offset).take(request.size + 1)
        return CreditApprovalListResponse(page.take(request.size), PageInfo(size = request.size, hasNext = page.size > request.size))
    }

    private fun creditItems(session: CurrentSession): List<CreditApprovalItem> {
        val open = approvals.open(setOf(SubjectType.ASOC_CREDIT), session.userId).associateBy { it.roundId }
        val limit = store.approvalLimit()
        return if (open.isEmpty()) emptyList() else rows(open).map { item(it, open.getValue(it.roundId), limit, session) }
    }

    /** The open releases: each loan `EN_LIBERACION` with its round's next step, the seats signed and the seats the caller may sign as. */
    private fun releaseItems(session: CurrentSession): List<CreditApprovalItem> {
        val open = approvals.open(setOf(SubjectType.ASOC_RELEASE), session.userId).associateBy { it.roundId }
        if (open.isEmpty()) return emptyList()
        val signed =
            jdbc
                .sql(
                    "SELECT round_id, seat FROM association_release_signature WHERE tenant_id = :tenant AND round_id IN (:rounds) " +
                        "ORDER BY signed_at, id",
                ).param("tenant", TenantContext.require())
                .param("rounds", open.keys)
                .query { rs, _ -> rs.getObject("round_id", UUID::class.java) to rs.getString("seat") }
                .list()
                .groupBy({ it.first }, { it.second })
        return jdbc
            .sql(
                "SELECT l.id, l.release_round_id, l.folio, m.member_number, m.name AS member_name, l.product, l.amount, l.analyst_id, " +
                    "u.name AS analyst_name, l.version, l.promissory_uploaded_at FROM association_loan l " +
                    "JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id " +
                    "LEFT JOIN app_user u ON u.tenant_id = l.tenant_id AND u.id = l.analyst_id " +
                    "WHERE l.tenant_id = :tenant AND l.status = 'EN_LIBERACION' AND l.release_round_id IN (:rounds) ORDER BY l.id",
            ).param("tenant", TenantContext.require())
            .param("rounds", open.keys)
            .query { rs, _ ->
                val round = open.getValue(rs.getObject("release_round_id", UUID::class.java))
                val done = signed[round.roundId].orEmpty()
                val mine =
                    AssociationReleaseService.RELEASE_SEATS
                        .filter { it.second in session.permissions && it.first !in done }
                        .map { it.first }
                CreditApprovalItem(
                    kind = RELEASE,
                    loanId = rs.getObject("id", UUID::class.java),
                    folio = rs.getString("folio"),
                    memberNumber = rs.getString("member_number"),
                    memberName = rs.getString("member_name"),
                    product = rs.getString("product"),
                    amount = rs.getLong("amount"),
                    route = null,
                    analystId = rs.getObject("analyst_id", UUID::class.java),
                    analystName = rs.getString("analyst_name"),
                    openedAt = store.dayOf(checkNotNull(rs.instantOrNull("promissory_uploaded_at"))),
                    version = rs.getLong("version"),
                    barredAs = round.barredAs?.name,
                    mayDecide = round.barredAs == null && mine.isNotEmpty(),
                    nextStep = round.next.name,
                    signedSeats = done,
                    seats = mine,
                )
            }.list()
    }

    // ---------------------------------------------------------------------------------------------------------------

    private fun holdsCreditCode(session: CurrentSession) =
        AsoPermissions.CREDIT_APPROVE in session.permissions || AsoPermissions.CREDIT_APPROVE_UNLIMITED in session.permissions

    /**
     * UC-ASO-055 E1: the caller holds one of the five deciding codes, the two credit codes or the three seat codes. A separate check
     * from [requireDecider], which the credit's own decisions use: a seat holder must not pass a credit's route check.
     */
    fun requireViewer(session: CurrentSession) {
        if (!holdsCreditCode(session) && AssociationReleaseService.RELEASE_SEATS.none { it.second in session.permissions }) {
            throw forbidden(AsoPermissions.CREDIT_APPROVE)
        }
    }

    /** The caller holds one of the two credit codes (UC-ASO-045 E1, UC-ASO-046 E1, UC-ASO-055 E1); the controller asks before reading. */
    fun requireDecider(session: CurrentSession) {
        if (AsoPermissions.CREDIT_APPROVE !in session.permissions && AsoPermissions.CREDIT_APPROVE_UNLIMITED !in session.permissions) {
            throw forbidden(AsoPermissions.CREDIT_APPROVE)
        }
    }

    /** BR-ASO-017: a Gerencia credit takes either code; a Junta credit only `approve_unlimited` (its holder may decide any amount). */
    private fun checkRoute(
        session: CurrentSession,
        route: String,
    ) {
        requireDecider(session)
        if (!mayTakeRoute(session, route)) throw forbidden(AsoPermissions.CREDIT_APPROVE_UNLIMITED)
    }

    private fun mayTakeRoute(
        session: CurrentSession,
        route: String,
    ): Boolean = route == GERENCIA || AsoPermissions.CREDIT_APPROVE_UNLIMITED in session.permissions

    private fun forbidden(permission: String) = ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to permission))

    /**
     * UC-ASO-044 step 4, for a favourable analysis only: the planned date is not before today, the season holds, the rate is still the
     * table's at that date and the member (locked `FOR SHARE`) is still `ACTIVO`. Answers the member.
     */
    private fun checkTermsStillHold(row: LoanRow): MemberHead {
        val member = store.memberShared(row.memberId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val today = clock.today()
        if (row.disbursedOn.isBefore(today)) {
            throw ApiException(AsoErrorCode.ASO_DATE_PASSED, mapOf("date" to row.disbursedOn.toString(), "today" to today.toString()))
        }
        // The season is a function of the stored date, which the quote checked: this holds again as a second line of defence.
        if (row.singlePayment) LoanPlans.checkTermOrSeason(LoanProduct.valueOf(row.product), null, row.disbursedOn)
        val band = if (row.policy == "VEHICULO") LoanBands.VEHICLE else row.band
        val now = rates.rateOn(band, row.disbursedOn)
        if (now != row.rateBps) {
            throw ApiException(
                AsoErrorCode.ASO_TERMS_CHANGED,
                listOfNotNull("reason" to "RATE", now?.let { "rateBps" to it }).toMap(),
            )
        }
        if (member.status != "ACTIVO") throw ApiException(AsoErrorCode.ASO_MEMBER_NOT_ACTIVE, mapOf("status" to member.status))
        return member
    }

    /** Everyone who wrote the quote before its reception: the loan's `authors`, which the database's guard keeps (creator first). */
    private fun quoteAuthors(loanId: UUID): List<UUID> = store.authors(loanId)

    private fun referenceTaken(
        reference: String,
        id: UUID,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM association_loan WHERE tenant_id = :tenant AND request_reference = :reference AND id <> :id)",
            ).param("tenant", TenantContext.require())
            .param("reference", reference)
            .param("id", id)
            .query(Boolean::class.java)
            .single()

    private fun storedFingerprint(id: UUID): String? =
        jdbc
            .sql("SELECT member_fingerprint FROM association_loan WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** A loan of the list: the columns UC-ASO-055 shows, with the analyst's name. */
    private class Credit(
        val loanId: UUID,
        val roundId: UUID,
        val folio: String,
        val memberNumber: String,
        val memberName: String,
        val product: String,
        val amount: Long,
        val analystId: UUID?,
        val analystName: String?,
        val version: Long,
    )

    private fun rows(open: Map<UUID, OpenRound>): List<Credit> =
        jdbc
            .sql(
                "SELECT l.id, l.credit_round_id, l.folio, m.member_number, m.name AS member_name, l.product, l.amount, l.analyst_id, " +
                    "u.name AS analyst_name, l.version FROM association_loan l " +
                    "JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id " +
                    "LEFT JOIN app_user u ON u.tenant_id = l.tenant_id AND u.id = l.analyst_id " +
                    "WHERE l.tenant_id = :tenant AND l.status = 'EN_APROBACION' AND l.credit_round_id IN (:rounds) ORDER BY l.id",
            ).param("tenant", TenantContext.require())
            .param("rounds", open.keys)
            .query { rs, _ ->
                Credit(
                    loanId = rs.getObject("id", UUID::class.java),
                    roundId = rs.getObject("credit_round_id", UUID::class.java),
                    folio = rs.getString("folio"),
                    memberNumber = rs.getString("member_number"),
                    memberName = rs.getString("member_name"),
                    product = rs.getString("product"),
                    amount = rs.getLong("amount"),
                    analystId = rs.getObject("analyst_id", UUID::class.java),
                    analystName = rs.getString("analyst_name"),
                    version = rs.getLong("version"),
                )
            }.list()

    private fun item(
        credit: Credit,
        round: OpenRound,
        limit: Long,
        session: CurrentSession,
    ): CreditApprovalItem {
        val route = store.route(credit.amount, limit)
        return CreditApprovalItem(
            kind = CREDIT,
            loanId = credit.loanId,
            folio = credit.folio,
            memberNumber = credit.memberNumber,
            memberName = credit.memberName,
            product = credit.product,
            amount = credit.amount,
            route = route,
            analystId = credit.analystId,
            analystName = credit.analystName,
            openedAt = store.dayOf(round.openedAt),
            version = credit.version,
            barredAs = round.barredAs?.name,
            mayDecide = round.barredAs == null && mayTakeRoute(session, route),
            nextStep = null,
            signedSeats = emptyList(),
            seats = emptyList(),
        )
    }

    /** The requested keys, then the loan's id ascending (UC-ASO-055's default: oldest opened first). */
    private fun comparator(request: ListRequest): Comparator<CreditApprovalItem> =
        request.sort
            .map { key ->
                val base: Comparator<CreditApprovalItem> =
                    when (key.field) {
                        "openedAt" -> compareBy { it.openedAt }
                        "folio" -> compareBy { it.folio }
                        "amount" -> compareBy { it.amount }
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                if (key.descending) base.reversed() else base
            }.fold(Comparator<CreditApprovalItem> { _, _ -> 0 }) { all, next -> all.thenComparing(next) }
            .thenComparing(compareBy { it.loanId.toString() })

    private companion object {
        const val SUBJECT = "ASSOCIATION_LOAN"
        const val FAVORABLE = "FAVORABLE"
        const val GERENCIA = "GERENCIA"
        const val CREDIT = "CREDIT"
        const val RELEASE = "RELEASE"
    }
}

/** BR-ASO-017: a SHA-256 of the member's identity (name and employer code) at the reception, hexadecimal; a hash and never the data. */
internal fun fingerprint(member: MemberHead): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest("${member.name}\u0000${member.employerCode}".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
