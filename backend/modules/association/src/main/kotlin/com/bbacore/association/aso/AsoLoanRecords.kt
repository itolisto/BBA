package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.LoanProduct
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.NamedPerson
import com.bbacore.audit.api.namedPerson
import com.bbacore.audit.api.namedPersonOrNull
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.FileStorage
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
    @field:Schema(description = "`PG-YYYY-NNNNNN`")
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
    @field:Schema(description = "Who took the step, named (BR-AUD-005)")
    val actor: NamedPerson,
    val at: Instant,
)

/** The credit's approval round (BR-ASO-017), read; null before the reception. */
internal data class LoanRoundResponse(
    val id: UUID,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED", "WITHDRAWN"])
    val status: String,
    val steps: List<LoanRoundStep>,
)

/** The signed pagaré of a loan from `EN_LIBERACION` on (BR-ASO-019); `url` and `expiresAt` only for a caller holding `association_loan.read`. */
internal data class SignedPromissoryResponse(
    @field:Schema(description = "A presigned `GET` link, fresh at each read; null when the caller lacks `association_loan.read`")
    val url: String?,
    val expiresAt: Instant?,
    val contentType: String,
    @field:Schema(description = "Bytes")
    val size: Long,
    @field:Schema(description = "Lowercase hexadecimal SHA-256 of the file, computed by the service at the filing")
    val sha256: String,
    val signedOn: LocalDate,
    val contractSignedReference: String,
    val uploadedBy: UUID,
    val uploadedAt: Instant,
)

/** One signature of a loan's release (BR-ASO-020), in the order given. */
internal data class ReleaseSignatureResponse(
    @field:Schema(allowableValues = ["PRESIDENCIA", "VICEPRESIDENCIA", "TESORERIA"])
    val seat: String,
    val signerId: UUID,
    val signedAt: Instant,
    val actReference: String?,
)

/** One row of the association's log about the loan: codes, numbers, dates and amounts only. */
internal data class LoanHistoryRow(
    val action: String,
    val at: Instant,
    @field:Schema(description = "Who did it, named (BR-AUD-005); null for a row no user made")
    val actor: NamedPerson?,
    val flagged: Boolean,
    val detail: JsonNode,
)

/** UC-ASO-043: a loan. The writes answer it without `plan`, `round` and `history`. */
internal data class AssociationLoanResponse(
    val id: UUID,
    @field:Schema(description = "`SC-YYYY-NNNNNN`")
    val folio: String,
    @field:Schema(allowableValues = ["COTIZACION", "EN_APROBACION", "APROBADO", "EN_LIBERACION", "AUTORIZADO", "RECHAZADO", "DESCARTADO"])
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
    @field:Schema(description = "`CT-YYYY-NNNNNN`; from the approval")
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
    @field:Schema(description = "For a loan `RECHAZADO`, at the credit or at the release")
    val rejectedBy: UUID?,
    val rejectedAt: Instant?,
    @field:Schema(description = "The reason of the rejection; a loan `RECHAZADO` only")
    val rejectionReason: String?,
    @field:Schema(description = "`PR-YYYY-NNNNNN`; from the release's second signature")
    val loanNumber: String?,
    @field:Schema(description = "`SD-YYYY-NNNNNN`, the disbursement order; from the release's second signature")
    val orderNumber: String?,
    @field:Schema(description = "The second signature's time; the loan's authorisation")
    val releasedAt: Instant?,
    @field:Schema(description = "Only in UC-ASO-043 and the release's answers; null until the signed pagaré is filed")
    val signedPromissory: SignedPromissoryResponse?,
    @field:Schema(description = "The `ASOC_RELEASE` round; only in UC-ASO-043 and the release's answers; null before the filing")
    val releaseRound: LoanRoundResponse?,
    @field:Schema(description = "The release's signatures in order; only in UC-ASO-043 and the release's answers")
    val signatures: List<ReleaseSignatureResponse>?,
    @field:Schema(description = "Only in UC-ASO-043: the live disbursement; null until one is recorded and after its void")
    val disbursement: LoanDisbursementResponse? = null,
    @field:Schema(description = "Only in UC-ASO-043, for a loan `VIGENTE` or `PAGADO`: the loan's own counters")
    val standing: AssociationLoanStandingResponse? = null,
    @field:Schema(description = "Only in UC-ASO-043, for a loan `VIGENTE` or `PAGADO`; newest first, voided ones marked `ANULADO`")
    val payments: List<AssociationLoanPaymentRow>? = null,
    @field:Schema(description = "Only in UC-ASO-043, for a loan `VIGENTE` or `PAGADO`; newest first")
    val exceptions: List<AssociationExceptionResponse>? = null,
    @field:Schema(description = "Only in UC-ASO-043: the open lot (`EMITIDO` or `ENVIADO`) that holds the loan; null when none")
    val openLot: AssociationLotOpenResponse? = null,
    @field:Schema(allowableValues = ["ORIGINAL", "REVISED"], description = "Only in UC-ASO-043, for a loan `VIGENTE` or `PAGADO`")
    val planSource: String? = null,
)

/** UC-ASO-043: the loan's live disbursement and its standing. The member's account number is never in it. */
internal data class LoanDisbursementResponse(
    val id: UUID,
    @field:Schema(description = "`DS-YYYY-NNNNNN`")
    val number: String,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"])
    val method: String,
    val bankAccountId: UUID,
    val reference: String,
    val disbursedOn: LocalDate,
    @field:Schema(description = "Cents")
    val amount: Long,
    val receivableAccountId: UUID,
    val entryId: UUID,
    @field:Schema(allowableValues = ["REGISTRADO"])
    val status: String,
    val createdBy: UUID,
    val createdAt: Instant,
    @field:Schema(description = "The disbursement's version: the `If-Match` of its void (UC-ASO-054)")
    val version: Long,
    @field:Schema(description = "Cents; from `VIGENTE` on")
    val balance: Long?,
    @field:Schema(description = "Cents; from `VIGENTE` on")
    val interestDue: Long?,
    @field:Schema(description = "Cents; from `VIGENTE` on")
    val arrears: Long?,
    val paymentsApplied: Int,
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
    val promissoryIssuedBy: UUID?,
    val promissoryFileId: UUID?,
    val promissorySha256: String?,
    val promissoryUploadedBy: UUID?,
    val promissoryUploadedAt: Instant?,
    val signedOn: LocalDate?,
    val contractSignedReference: String?,
    val releaseRoundId: UUID?,
    val loanNumber: String?,
    val orderNumber: String?,
    val releasedAt: Instant?,
    val rejectedBy: UUID?,
    val rejectedAt: Instant?,
    val rejectionReason: String?,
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

/**
 * The numbered series of a company's loans (BR-ASO-015, BR-ASO-018, BR-ASO-020, BR-ASO-021, BR-ASO-022, BR-ASO-028): the type each takes
 * from `numbering` (BR-NUM-002), so a number is `TIPO-YYYY-NNNNNN`. The year each takes is the date the number is given on: see
 * [LoanNumbers].
 */
internal enum class LoanSeries(
    val prefix: String,
) {
    /** The quote's folio, the quote's date. */
    FOLIO("SC"),

    /** The contract's number, the credit's approval. */
    CONTRACT("CT"),

    /** The pagaré's number, its issue. */
    PROMISSORY("PG"),

    /** From the release's second signature (BR-ASO-020): the loan's number and its disbursement order's. */
    LOAN_NUMBER("PR"),
    ORDER("SD"),

    /** From the disbursement (BR-ASO-021): the disbursement's date; a voided one's number is never reused. */
    DISBURSEMENT("DS"),

    /** A payment, manual or a lot's row (BR-ASO-022): the payment's date; a voided one's number is never reused. */
    PAYMENT("CB"),

    /** An instalment exception (BR-ASO-028): the request's date. */
    EXCEPTION("EX"),
}

/**
 * The numbers of the association's series (BR-NUM-002, V338:Q17, 2026-12-21): `SC`, `CT`, `PG`, `PR`, `SD`, `DS`, `CB`, `EX` and the HR
 * lots' `RH` are `TIPO-YYYY-NNNNNN` from `NumberSequences`, the counter of the company, type and year, locked by its own row until the
 * caller's transaction ends (the advisory lock of the company and the `max + 1` reads are gone). The caller gives the year
 * of the date the series is counted on and takes its row locks first (the member, then the loan), the counter after.
 */
@Component
internal class LoanNumbers(
    private val sequences: NumberSequences,
) {
    fun next(
        series: LoanSeries,
        date: LocalDate,
    ): String = sequences.next(series.prefix, date.year)

    /**
     * The number of an HR lot of [month] (`YYYY-MM`), `RH-YYYY-NNNNNN` of the month's year (BR-ASO-024): a cancelled lot's number is never
     * reused. The month is its own column, no longer read from the number.
     */
    fun nextLot(month: String): String = sequences.next(LOT_TYPE, yearOf(month))

    /**
     * The number [nextLot] would give now, with no lock: step 1 of an issue, which `nextLot` repeats in the issue's own transaction and
     * compares (another lot of the year taking the number first refuses the issue, nothing written: the file is released).
     */
    fun peekLot(month: String): String = sequences.peek(LOT_TYPE, yearOf(month))

    private fun yearOf(month: String): Int = month.substring(0, YEAR_DIGITS).toInt()

    private companion object {
        const val LOT_TYPE = "RH"
        const val YEAR_DIGITS = 4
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
    private val files: FileStorage,
    private val actors: ActorDirectory,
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
        // A loan rejected at the release was approved: its plan stays stored as history (BR-ASO-018, UC-ASO-051).
        val stored = row.status in STORED_PLAN_STATUSES || (row.status == "RECHAZADO" && row.approvedBy != null)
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

    /** A round of the loan, the credit's by default, with its steps in order (read through the engine), or null. */
    fun round(
        loanId: UUID,
        roundId: UUID?,
        type: SubjectType = SubjectType.ASOC_CREDIT,
    ): LoanRoundResponse? {
        if (roundId == null) return null
        val round = approvals.history(Subject(type, loanId)).firstOrNull { it.id == roundId } ?: return null
        val names = actors.namesOf(round.steps.map { it.actorId }.toSet())
        return LoanRoundResponse(
            roundId,
            round.status.name,
            round.steps.map { LoanRoundStep(it.kind.name, namedPerson(it.actorId, names), it.occurredAt) },
        )
    }

    /** The loan's rows of the association's log, newest first. */
    fun history(id: UUID): List<LoanHistoryRow> {
        val rows =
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
                        rs.getObject("actor", UUID::class.java)?.let { NamedPerson(it, null) },
                        rs.getBoolean("flag"),
                        json.readTree(rs.getString("detail")),
                    )
                }.list()
        val names = actors.namesOf(rows.mapNotNull { it.actor?.id }.toSet())
        return rows.map { it.copy(actor = namedPersonOrNull(it.actor?.id, names)) }
    }

    /** The loan's file as the API shows it (BR-ASO-019), with its presigned link when [link] (the caller holds `association_loan.read`). */
    fun signedPromissory(
        row: LoanRow,
        link: Boolean,
    ): SignedPromissoryResponse? {
        val fileId = row.promissoryFileId ?: return null
        val file =
            jdbc
                .sql("SELECT content_type, size FROM stored_file WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", fileId)
                .query { rs, _ -> rs.getString("content_type") to rs.getLong("size") }
                .single()
        val download = if (link) files.downloadLinks(listOf(fileId))[fileId] else null
        return SignedPromissoryResponse(
            url = download?.url,
            expiresAt = download?.expiresAt,
            contentType = file.first,
            size = file.second,
            sha256 = checkNotNull(row.promissorySha256),
            signedOn = checkNotNull(row.signedOn),
            contractSignedReference = checkNotNull(row.contractSignedReference),
            uploadedBy = checkNotNull(row.promissoryUploadedBy),
            uploadedAt = checkNotNull(row.promissoryUploadedAt),
        )
    }

    /** The release's signatures, in the order they were given (UC-ASO-043). */
    fun signatures(loanId: UUID): List<ReleaseSignatureResponse> =
        jdbc
            .sql(
                "SELECT seat, signer, signed_at, act_reference FROM association_release_signature " +
                    "WHERE tenant_id = :tenant AND loan_id = :loan ORDER BY signed_at, id",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ ->
                ReleaseSignatureResponse(
                    rs.getString("seat"),
                    rs.getObject("signer", UUID::class.java),
                    checkNotNull(rs.instantOrNull("signed_at")),
                    rs.getString("act_reference"),
                )
            }.list()

    /** The member's bank details as they are now, whose SHA-256 the second signature freezes (UC-ASO-050; BR-PAY-041's idea). */
    fun payeeFingerprint(memberId: UUID): String {
        val bank =
            jdbc
                .sql(
                    "SELECT bank_code, bank_account_type, bank_account_number FROM association_member " +
                        "WHERE tenant_id = :tenant AND id = :id",
                ).param("tenant", TenantContext.require())
                .param("id", memberId)
                .query {
                    rs,
                    _,
                    ->
                    Triple(rs.getString("bank_code"), rs.getString("bank_account_type"), rs.getString("bank_account_number"))
                }.single()
        return payeeFingerprintOf(bank.first, bank.second, bank.third)
    }

    /** The identity fingerprint the credit froze at its reception (BR-ASO-017, UC-ASO-044); null before it. */
    fun identityFingerprint(loanId: UUID): String? =
        jdbc
            .sql("SELECT member_fingerprint FROM association_loan WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", loanId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** The payee fingerprint the second signature froze on the loan (BR-ASO-020); null before it. */
    fun frozenPayee(loanId: UUID): String? =
        jdbc
            .sql("SELECT payee_fingerprint FROM association_loan WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", loanId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** Everyone who wrote the quote: the loan's `authors`, which the database's guard keeps (the creator first). */
    fun authors(loanId: UUID): List<UUID> =
        jdbc
            .sql("SELECT unnest(authors) AS actor FROM association_loan WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", loanId)
            .query { rs, _ -> rs.getObject("actor", UUID::class.java) }
            .list()

    /**
     * The loan as the API answers it; [detailed] adds the plan, the rounds, the signatures, the signed pagaré and the history
     * (UC-ASO-043). [links] gives the signed pagaré's presigned link: the caller holds `association_loan.read`.
     */
    fun response(
        row: LoanRow,
        detailed: Boolean = false,
        links: Boolean = false,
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
            rejectedBy = row.rejectedBy,
            rejectedAt = row.rejectedAt,
            rejectionReason = row.rejectionReason,
            loanNumber = row.loanNumber,
            orderNumber = row.orderNumber,
            releasedAt = row.releasedAt,
            signedPromissory = if (detailed) signedPromissory(row, links) else null,
            releaseRound = if (detailed) round(row.id, row.releaseRoundId, SubjectType.ASOC_RELEASE) else null,
            signatures =
                if (detailed && row.releaseRoundId != null) {
                    signatures(row.id)
                } else if (detailed) {
                    emptyList()
                } else {
                    null
                },
            disbursement = if (detailed) disbursement(row.id) else null,
        )

    /** The loan's live disbursement (UC-ASO-043), with the loan's standing; null when none is live. */
    fun disbursement(loanId: UUID): LoanDisbursementResponse? =
        jdbc
            .sql(
                "SELECT d.id, d.number, d.method, d.bank_account_id, d.reference, d.disbursement_date, d.amount, " +
                    "d.receivable_account_id, d.entry_id, d.status, d.created_by, d.created_at, d.version, " +
                    "l.balance, l.interest_due, l.arrears, l.payments_applied " +
                    "FROM association_disbursement d JOIN association_loan l ON l.tenant_id = d.tenant_id AND l.id = d.loan_id " +
                    "WHERE d.tenant_id = :tenant AND d.loan_id = :loan AND d.status = 'REGISTRADO'",
            ).param("tenant", TenantContext.require())
            .param("loan", loanId)
            .query { rs, _ ->
                LoanDisbursementResponse(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    method = rs.getString("method"),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                    reference = rs.getString("reference"),
                    disbursedOn = rs.getObject("disbursement_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    receivableAccountId = rs.getObject("receivable_account_id", UUID::class.java),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    status = rs.getString("status"),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                    createdAt = checkNotNull(rs.instantOrNull("created_at")),
                    version = rs.getLong("version"),
                    balance = rs.getObject("balance") as Long?,
                    interestDue = rs.getObject("interest_due") as Long?,
                    arrears = rs.getObject("arrears") as Long?,
                    paymentsApplied = rs.getInt("payments_applied"),
                )
            }.optional()
            .orElse(null)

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
            promissoryIssuedBy = rs.getObject("promissory_issued_by", UUID::class.java),
            promissoryFileId = rs.getObject("promissory_file_id", UUID::class.java),
            promissorySha256 = rs.getString("promissory_sha256"),
            promissoryUploadedBy = rs.getObject("promissory_uploaded_by", UUID::class.java),
            promissoryUploadedAt = rs.instantOrNull("promissory_uploaded_at"),
            signedOn = rs.getObject("signed_on", LocalDate::class.java),
            contractSignedReference = rs.getString("contract_signed_reference"),
            releaseRoundId = rs.getObject("release_round_id", UUID::class.java),
            loanNumber = rs.getString("loan_number"),
            orderNumber = rs.getString("order_number"),
            releasedAt = rs.instantOrNull("released_at"),
            rejectedBy = rs.getObject("rejected_by", UUID::class.java),
            rejectedAt = rs.instantOrNull("rejected_at"),
            rejectionReason = rs.getString("rejection_reason"),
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
                "l.promissory_issue_place, l.promissory_payment_place, l.promissory_issued_on, l.promissory_issued_by, " +
                "l.promissory_file_id, " +
                "l.promissory_sha256, " +
                "l.promissory_uploaded_by, l.promissory_uploaded_at, l.signed_on, l.contract_signed_reference, l.release_round_id, " +
                "l.loan_number, l.order_number, l.released_at, l.rejected_by, l.rejected_at, l.rejection_reason, " +
                "l.created_by, l.created_at, l.version"
        const val FROM =
            "FROM association_loan l JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id"
    }
}

/**
 * The payee fingerprint (BR-ASO-020, BR-PAY-041's idea): the SHA-256 of the canonical compact JSON of the bank code, the account type
 * and the account number, keys in alphabetical order, an unset field being `null`. The one function the release freezes, the orders
 * compare and the disbursement checks with: a hash, never the number.
 */
internal fun payeeFingerprintOf(
    bankCode: String?,
    accountType: String?,
    accountNumber: String?,
): String {
    val text = Json.write(linkedMapOf("accountNumber" to accountNumber, "accountType" to accountType, "bankCode" to bankCode))
    return MessageDigest
        .getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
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
