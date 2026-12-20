package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.LoanProduct
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** The statuses of a loan (BR-ASO-015) a plan is stored for: the approval writes it, and it is never changed afterwards (BR-ASO-018). */
internal val STORED_PLAN_STATUSES = setOf("APROBADO", "EN_LIBERACION", "AUTORIZADO", "VIGENTE", "PAGADO")

/** Every status of BR-ASO-015, for UC-ASO-042's filter. */
internal val LOAN_STATUSES =
    listOf(
        "COTIZACION",
        "EN_APROBACION",
        "APROBADO",
        "EN_LIBERACION",
        "AUTORIZADO",
        "VIGENTE",
        "PAGADO",
        "RECHAZADO",
        "DESCARTADO",
    )

/** One instalment an override replaces (BR-ASO-013), as the loan stores it and answers it. */
internal data class LoanOverride(
    val number: Int,
    @field:Schema(description = "Cents")
    val payment: Long,
)

/** The pagaré of an approved loan (BR-ASO-018); null on the loan while it is not issued. */
internal data class LoanPromissory(
    @field:Schema(description = "`PG-NNNNNN`")
    val number: String,
    val issuePlace: String,
    val paymentPlace: String,
    val issuedOn: LocalDate,
)

/** A loan's plan: the stored one from `APROBADO` on, the one computed from the stored terms before (BR-ASO-013, BR-ASO-018). */
internal data class LoanPlanResponse(
    @field:Schema(allowableValues = ["STORED", "COMPUTED"])
    val source: String,
    val instalments: List<LoanInstalmentResponse>,
    val totals: LoanTotals,
)

internal data class LoanRoundStep(
    @field:Schema(allowableValues = ["SUBMIT", "EDIT", "VALIDATE", "APPROVE", "REJECT"])
    val kind: String,
    val actorId: UUID,
    val at: Instant,
)

/** The credit's approval round (BR-ASO-017), read; null before the reception. */
internal data class LoanRoundResponse(
    val id: UUID,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED", "WITHDRAWN"])
    val status: String,
    val steps: List<LoanRoundStep>,
)

/** One row of the association's log about the loan: codes, numbers, dates and amounts only. */
internal data class LoanHistoryRow(
    val action: String,
    val at: Instant,
    val actorId: UUID?,
    val flagged: Boolean,
    val detail: JsonNode,
)

/** UC-ASO-043: a loan. The writes answer it without `plan`, `round` and `history`. */
internal data class AssociationLoanResponse(
    val id: UUID,
    @field:Schema(description = "`SC-NNNNNN`")
    val folio: String,
    @field:Schema(allowableValues = ["COTIZACION", "EN_APROBACION", "APROBADO", "RECHAZADO", "DESCARTADO"])
    val status: String,
    val memberId: UUID,
    val memberNumber: String,
    val memberName: String,
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(description = "Cents")
    val amount: Long,
    @field:Schema(description = "Basis points a year, frozen at the quote")
    val rateBps: Int,
    @field:Schema(allowableValues = ["HASTA_100K", "TRAMO_100K_101K", "MAYOR_101K"], description = "The band of the amount")
    val band: String,
    @field:Schema(allowableValues = ["TARIFARIO", "VEHICULO"])
    val policy: String,
    val vehicleNote: String?,
    @field:Schema(allowableValues = ["ANTICIPADA", "VENCIDA", "CAPITAL_UNIFORME", "PLAN_VARIABLE", "UNICO"])
    val method: String,
    @field:Schema(description = "Months; null for a single payment")
    val termMonths: Int?,
    @field:Schema(description = "Cents; the variable plan's")
    val fee: Long?,
    val customInstalments: List<LoanOverride>,
    val disbursedOn: LocalDate,
    @field:Schema(description = "A single payment's maturity; null for an instalment product (its last instalment's date is in the plan)")
    val maturityOn: LocalDate?,
    @field:Schema(description = "A single payment's day base; null for an instalment product")
    val dayBase: Int?,
    val purpose: String,
    val requestReference: String?,
    @field:Schema(allowableValues = ["FAVORABLE", "DESFAVORABLE"])
    val analysisResult: String?,
    val analystId: UUID?,
    val approvedBy: UUID?,
    val approvedAt: Instant?,
    @field:Schema(allowableValues = ["GERENCIA", "JUNTA"])
    val approvalRoute: String?,
    @field:Schema(description = "`CT-NNNNNN`; from the approval")
    val contractNumber: String?,
    val promissory: LoanPromissory?,
    val creditRoundId: UUID?,
    val createdBy: UUID,
    val createdAt: Instant,
    val version: Long,
    @field:Schema(description = "Null before the reception")
    val analysisText: String?,
    @field:Schema(
        allowableValues = ["GERENCIA", "JUNTA"],
        description = "Computed from the limit in force now while the loan is `EN_APROBACION`; null otherwise",
    )
    val route: String?,
    @field:Schema(description = "Only in UC-ASO-043")
    val plan: LoanPlanResponse?,
    @field:Schema(description = "Only in UC-ASO-043; null before the reception")
    val round: LoanRoundResponse?,
    @field:Schema(description = "Only in UC-ASO-043; newest first")
    val history: List<LoanHistoryRow>?,
)

/** One row of UC-ASO-042: the loan without its plan, history and texts. */
internal data class AssociationLoanListItem(
    val id: UUID,
    val folio: String,
    val status: String,
    val memberId: UUID,
    val memberNumber: String,
    val memberName: String,
    val product: String,
    val amount: Long,
    val rateBps: Int,
    val termMonths: Int?,
    val disbursedOn: LocalDate,
    val requestReference: String?,
    val contractNumber: String?,
    val approvalRoute: String?,
    val createdAt: Instant,
    val version: Long,
)

/** UC-ASO-042's answer: the page of loans and its total. */
internal data class AssociationLoanListResponse(
    val items: List<AssociationLoanListItem>,
    val page: com.bbacore.platform.api.list.PageInfo,
)

/** UC-ASO-048: the data of a loan's printable document, never its wording (ADR-0024). */
internal data class LoanDocumentResponse(
    @field:Schema(allowableValues = ["SOLICITUD", "CONTRATO", "PAGARE"])
    val kind: String,
    val loanId: UUID,
    val folio: String,
    val status: String,
    val requestReference: String?,
    val contractNumber: String?,
    val promissoryNumber: String?,
    val issuePlace: String?,
    val paymentPlace: String?,
    @field:Schema(description = "The reception's date (`SOLICITUD`), the approval's (`CONTRATO`) or the pagaré's issue (`PAGARE`)")
    val documentDate: LocalDate?,
    @field:Schema(description = "The company's name as the books hold it")
    val association: String,
    val member: MemberNameRef,
    val product: String,
    val amount: Long,
    val rateBps: Int,
    val band: String,
    val policy: String,
    val method: String,
    val termMonths: Int?,
    val fee: Long?,
    val disbursedOn: LocalDate,
    val maturityOn: LocalDate?,
    val dayBase: Int?,
    val purpose: String,
    val plan: LoanPlanResponse,
    @field:Schema(description = "Lowercase hexadecimal SHA-256 of the canonical approved terms; the same for the three documents of a loan")
    val termsHash: String,
    @field:Schema(allowableValues = ["TEST_MODEL_PENDING_LEGAL_REVIEW"])
    val notice: String,
)

internal data class MemberNameRef(
    val number: String,
    val name: String,
)

/** The body of UC-ASO-040 as the OpenAPI document shows it: UC-ASO-030's plus the member and the purpose. */
internal data class LoanQuoteRequest(
    val memberId: UUID,
    @field:Schema(description = "1 to 200 characters, the use of the credit")
    val purpose: String,
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(description = "Cents, above 0")
    val amount: Long,
    @field:Schema(description = "`YYYY-MM-DD`, the year 2000 to 2100")
    val disbursedOn: LocalDate,
    @field:Schema(
        allowableValues = ["TARIFARIO", "VEHICULO", "LIBRE"],
        description = "`LIBRE` is refused: only a simulation takes a free rate",
    )
    val policy: String,
    val vehicleNote: String?,
    val freeRateBps: Int?,
    val termMonths: Int?,
    val method: String?,
    val fee: Long?,
    val customInstalments: List<CustomInstalmentRequest>?,
    val maturity: LocalDate?,
    val dayBase: Int?,
)

/** The merge patch of UC-ASO-041: any field of the quote's body but `memberId`; `null` clears one. */
internal data class LoanQuotePatchRequest(
    val purpose: String?,
    val product: String?,
    val amount: Long?,
    val disbursedOn: LocalDate?,
    val policy: String?,
    val vehicleNote: String?,
    val freeRateBps: Int?,
    val termMonths: Int?,
    val method: String?,
    val fee: Long?,
    val customInstalments: List<CustomInstalmentRequest>?,
    val maturity: LocalDate?,
    val dayBase: Int?,
)

/** The body of UC-ASO-047. */
internal data class PromissoryRequest(
    @field:Schema(description = "1 to 100 characters")
    val issuePlace: String,
    @field:Schema(description = "1 to 100 characters")
    val paymentPlace: String,
)

/** A loan row as the code reads it: the table's columns with the member's number and name. */
internal class LoanRow(
    val id: UUID,
    val folio: String,
    val status: String,
    val memberId: UUID,
    val memberNumber: String,
    val memberName: String,
    val product: String,
    val amount: Long,
    val rateBps: Int,
    val band: String,
    val policy: String,
    val vehicleNote: String?,
    val method: String,
    val termMonths: Int?,
    val fee: Long?,
    val overrides: List<LoanOverride>,
    val disbursedOn: LocalDate,
    val maturityOn: LocalDate?,
    val dayBase: Int?,
    val purpose: String,
    val requestReference: String?,
    val analysisResult: String?,
    val analysisText: String?,
    val analystId: UUID?,
    val creditRoundId: UUID?,
    val approvedBy: UUID?,
    val approvedAt: Instant?,
    val approvalRoute: String?,
    val contractNumber: String?,
    val promissoryNumber: String?,
    val issuePlace: String?,
    val paymentPlace: String?,
    val promissoryIssuedOn: LocalDate?,
    val createdBy: UUID,
    val createdAt: Instant,
    val version: Long,
) {
    val overrideMap: Map<Int, Long> get() = overrides.associate { it.number to it.payment }

    val singlePayment: Boolean get() = LoanProduct.valueOf(product).singlePayment

    val promissory: LoanPromissory? get() =
        promissoryNumber?.let {
            LoanPromissory(it, checkNotNull(issuePlace), checkNotNull(paymentPlace), checkNotNull(promissoryIssuedOn))
        }
}

/** The three numbered series of a company's loans (BR-ASO-015, BR-ASO-018): the prefix and the column that holds the number. */
internal enum class LoanSeries(
    val prefix: String,
    val column: String,
) {
    FOLIO("SC", "folio"),
    CONTRACT("CT", "contract_number"),
    PROMISSORY("PG", "promissory_number"),
}

/**
 * The numbers `SC-NNNNNN`, `CT-NNNNNN` and `PG-NNNNNN` (BR-ASO-015, BR-ASO-018): one more than the company's highest, no year, under
 * the advisory lock `association.loan:<tenant>` that every series shares (BR-NUM-002's exception, conflict #55). Lock order: the
 * caller's row locks first (the member, then the loan), this one after.
 */
@Component
internal class LoanNumbers(
    private val jdbc: JdbcClient,
) {
    fun next(series: LoanSeries): String {
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "association.loan:" + TenantContext.require())
            .query()
            .singleRow()
        return jdbc
            .sql(
                "SELECT '${series.prefix}-' || lpad((coalesce(max(substring(${series.column} FROM 4)::bigint), 0) + 1)::text, 6, '0') " +
                    "FROM association_loan WHERE tenant_id = :tenant",
            ).param("tenant", TenantContext.require())
            .query(String::class.java)
            .single()
    }
}

/** What the quote's service and the loan's reads need of the member: its row, read `FOR SHARE`. */
internal class MemberHead(
    val id: UUID,
    val number: String,
    val name: String,
    val status: String,
    val affiliatedOn: LocalDate?,
    val employerCode: String,
)

/**
 * Reads of the loans' rows and the building of [AssociationLoanResponse]: shared by the quote side (UC-ASO-040, 041, 047, 058), the reads
 * (UC-ASO-042, 043, 048, 057) and the credit's workflow (stage 1c-B).
 */
@Component
internal class LoanStore(
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val computer: LoanPlanComputer,
    private val approvals: Approvals,
) {
    /** A loan of the company, or null. [lock] takes the loan `FOR NO KEY UPDATE` (the member's row is read, not locked). */
    fun find(
        id: UUID,
        lock: Boolean = false,
    ): LoanRow? =
        jdbc
            .sql("SELECT $COLUMNS $FROM WHERE l.tenant_id = :tenant AND l.id = :id" + if (lock) " FOR NO KEY UPDATE OF l" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    fun require(
        id: UUID,
        lock: Boolean = false,
    ): LoanRow = find(id, lock) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** The member `FOR SHARE`: a loan and a change of the member's status take turns (the guard reads it so too). */
    fun memberShared(id: UUID): MemberHead? =
        jdbc
            .sql(
                "SELECT id, member_number, name, status, affiliated_on, employer_code FROM association_member " +
                    "WHERE tenant_id = :tenant AND id = :id FOR SHARE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                MemberHead(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("member_number"),
                    rs.getString("name"),
                    rs.getString("status"),
                    rs.getObject("affiliated_on", LocalDate::class.java),
                    rs.getString("employer_code"),
                )
            }.optional()
            .orElse(null)

    /** The stored instalments in order, or the plan computed from the stored terms and rate (BR-ASO-013, BR-ASO-018). */
    fun plan(row: LoanRow): LoanPlanResponse {
        val stored = row.status in STORED_PLAN_STATUSES
        val instalments =
            if (stored) {
                jdbc
                    .sql(
                        "SELECT number, due_on, opening, interest, capital, payment, closing FROM association_loan_instalment " +
                            "WHERE tenant_id = :tenant AND loan_id = :loan ORDER BY number",
                    ).param("tenant", TenantContext.require())
                    .param("loan", row.id)
                    .query { rs, _ ->
                        LoanInstalmentResponse(
                            rs.getInt("number"),
                            rs.getObject("due_on", LocalDate::class.java),
                            rs.getLong("opening"),
                            rs.getLong("interest"),
                            rs.getLong("capital"),
                            rs.getLong("payment"),
                            rs.getLong("closing"),
                        )
                    }.list()
            } else {
                computer.fromRow(row).map { it.toResponse() }
            }
        return LoanPlanResponse(
            if (stored) "STORED" else "COMPUTED",
            instalments,
            LoanTotals(instalments.sumOf { it.capital }, instalments.sumOf { it.interest }, instalments.sumOf { it.payment }),
        )
    }

    /** The Gerencia's limit in force now, in cents (BR-ASO-016); 0 sends every credit to the Junta. */
    fun approvalLimit(): Long =
        jdbc
            .sql("SELECT approval_limit FROM association_settings WHERE tenant_id = :tenant")
            .param("tenant", TenantContext.require())
            .query(Long::class.java)
            .optional()
            .orElse(0L)

    /** The route the limit in force now gives a credit of [amount] (BR-ASO-016): up to the limit, inclusive, the Gerencia. */
    fun route(
        amount: Long,
        limit: Long = approvalLimit(),
    ): String = if (amount <= limit) "GERENCIA" else "JUNTA"

    /** The credit's round with its steps in order (read through the engine), or null. */
    fun round(
        loanId: UUID,
        roundId: UUID?,
    ): LoanRoundResponse? {
        if (roundId == null) return null
        val round = approvals.history(Subject(SubjectType.ASOC_CREDIT, loanId)).firstOrNull { it.id == roundId } ?: return null
        return LoanRoundResponse(roundId, round.status.name, round.steps.map { LoanRoundStep(it.kind.name, it.actorId, it.occurredAt) })
    }

    /** The loan's rows of the association's log, newest first. */
    fun history(id: UUID): List<LoanHistoryRow> =
        jdbc
            .sql(
                "SELECT event, at, actor, flag, detail::text AS detail FROM association_log " +
                    "WHERE tenant_id = :tenant AND subject_type = 'ASSOCIATION_LOAN' AND subject_id = :id ORDER BY at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                LoanHistoryRow(
                    rs.getString("event"),
                    checkNotNull(rs.instantOrNull("at")),
                    rs.getObject("actor", UUID::class.java),
                    rs.getBoolean("flag"),
                    json.readTree(rs.getString("detail")),
                )
            }.list()

    /** The loan as the API answers it; [detailed] adds the plan, the round and the history (UC-ASO-043). */
    fun response(
        row: LoanRow,
        detailed: Boolean = false,
    ): AssociationLoanResponse =
        AssociationLoanResponse(
            id = row.id,
            folio = row.folio,
            status = row.status,
            memberId = row.memberId,
            memberNumber = row.memberNumber,
            memberName = row.memberName,
            product = row.product,
            amount = row.amount,
            rateBps = row.rateBps,
            band = row.band,
            policy = row.policy,
            vehicleNote = row.vehicleNote,
            method = row.method,
            termMonths = row.termMonths,
            fee = row.fee,
            customInstalments = row.overrides,
            disbursedOn = row.disbursedOn,
            maturityOn = row.maturityOn,
            dayBase = row.dayBase,
            purpose = row.purpose,
            requestReference = row.requestReference,
            analysisResult = row.analysisResult,
            analystId = row.analystId,
            approvedBy = row.approvedBy,
            approvedAt = row.approvedAt,
            approvalRoute = row.approvalRoute,
            contractNumber = row.contractNumber,
            promissory = row.promissory,
            creditRoundId = row.creditRoundId,
            createdBy = row.createdBy,
            createdAt = row.createdAt,
            version = row.version,
            analysisText = row.analysisText,
            route = if (detailed && row.status == "EN_APROBACION") route(row.amount) else null,
            plan = if (detailed) plan(row) else null,
            round = if (detailed) round(row.id, row.creditRoundId) else null,
            history = if (detailed) history(row.id) else null,
        )

    /** BR-ASO-018: the lowercase hexadecimal SHA-256 of the canonical approved terms (the free texts and the numbers are not in it). */
    fun termsHash(row: LoanRow): String {
        val text =
            buildString {
                append("{\"amount\":").append(row.amount)
                append(",\"band\":").append(quote(row.band))
                append(",\"dayBase\":").append(row.dayBase ?: "null")
                append(",\"disbursedOn\":").append(quote(row.disbursedOn.toString()))
                append(",\"fee\":").append(row.fee ?: "null")
                append(",\"maturityOn\":").append(row.maturityOn?.let { quote(it.toString()) } ?: "null")
                append(",\"memberId\":").append(quote(row.memberId.toString()))
                append(",\"method\":").append(quote(row.method))
                append(",\"overrides\":[")
                append(row.overrides.sortedBy { it.number }.joinToString(",") { "{\"number\":${it.number},\"payment\":${it.payment}}" })
                append("],\"policy\":").append(quote(row.policy))
                append(",\"product\":").append(quote(row.product))
                append(",\"rateBps\":").append(row.rateBps)
                append(",\"termMonths\":").append(row.termMonths ?: "null")
                append('}')
            }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** The date, in the company's time zone, of a moment the database stored (a document's date). */
    fun dayOf(instant: Instant): LocalDate = instant.atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun quote(text: String) = "\"$text\""

    private fun row(rs: ResultSet): LoanRow =
        LoanRow(
            id = rs.getObject("id", UUID::class.java),
            folio = rs.getString("folio"),
            status = rs.getString("status"),
            memberId = rs.getObject("member_id", UUID::class.java),
            memberNumber = rs.getString("member_number"),
            memberName = rs.getString("member_name"),
            product = rs.getString("product"),
            amount = rs.getLong("amount"),
            rateBps = rs.getInt("rate_bps"),
            band = rs.getString("band"),
            policy = rs.getString("policy"),
            vehicleNote = rs.getString("vehicle_note"),
            method = rs.getString("method"),
            termMonths = rs.getObject("term_months", Int::class.javaObjectType),
            fee = rs.getObject("fee", Long::class.javaObjectType),
            overrides =
                json
                    .readTree(rs.getString("overrides"))
                    .map { LoanOverride(it.get("number").asInt(), it.get("payment").asLong()) }
                    .sortedBy { it.number },
            disbursedOn = rs.getObject("disbursement_date", LocalDate::class.java),
            maturityOn = rs.getObject("maturity_date", LocalDate::class.java),
            dayBase = rs.getObject("day_base", Int::class.javaObjectType),
            purpose = rs.getString("purpose"),
            requestReference = rs.getString("request_reference"),
            analysisResult = rs.getString("analysis_result"),
            analysisText = rs.getString("analysis_text"),
            analystId = rs.getObject("analyst_id", UUID::class.java),
            creditRoundId = rs.getObject("credit_round_id", UUID::class.java),
            approvedBy = rs.getObject("approved_by", UUID::class.java),
            approvedAt = rs.instantOrNull("approved_at"),
            approvalRoute = rs.getString("approval_route"),
            contractNumber = rs.getString("contract_number"),
            promissoryNumber = rs.getString("promissory_number"),
            issuePlace = rs.getString("promissory_issue_place"),
            paymentPlace = rs.getString("promissory_payment_place"),
            promissoryIssuedOn = rs.getObject("promissory_issued_on", LocalDate::class.java),
            createdBy = rs.getObject("created_by", UUID::class.java),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            version = rs.getLong("version"),
        )

    companion object {
        const val COLUMNS =
            "l.id, l.folio, l.status, l.member_id, m.member_number, m.name AS member_name, l.product, l.amount, l.rate_bps, l.band, " +
                "l.policy, l.vehicle_note, l.method, l.term_months, l.fee, l.overrides::text AS overrides, l.disbursement_date, " +
                "l.maturity_date, l.day_base, l.purpose, l.request_reference, l.analysis_result, l.analysis_text, l.analyst_id, " +
                "l.credit_round_id, l.approved_by, l.approved_at, l.approval_route, l.contract_number, l.promissory_number, " +
                "l.promissory_issue_place, l.promissory_payment_place, l.promissory_issued_on, l.created_by, l.created_at, l.version"
        const val FROM =
            "FROM association_loan l JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id"
    }
}

/** The plan of a stored loan, computed from its frozen terms and rate (never the table's rate now): what UC-ASO-030 would answer. */
internal fun LoanPlanComputer.fromRow(row: LoanRow) =
    LoanPlans.plan(
        LoanPlans.spec(
            LoanProduct.valueOf(row.product),
            LoanMethod.valueOf(row.method),
            row.amount,
            row.rateBps,
            row.disbursedOn,
            row.termMonths,
            row.fee,
            row.overrideMap,
            row.maturityOn,
            row.dayBase,
        ),
        row.amount,
        row.termMonths,
    )

/** The client's version is the loan's (`If-Match`), or `VERSION_CONFLICT` with the current one. */
internal fun checkLoanVersion(
    row: LoanRow,
    expected: Long,
) {
    if (row.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
}

/** BR-ASO-015: the loan's status does not allow [action]. */
internal fun loanStatusInvalid(
    row: LoanRow,
    action: String,
) = ApiException(AsoErrorCode.ASO_LOAN_STATUS_INVALID, mapOf("status" to row.status, "action" to action))
