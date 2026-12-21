package com.bbacore.association.aso

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The body of UC-ASO-081 as the OpenAPI document shows it: **accounts only**, never an amount or a date (BR-ASO-029: the amounts come
 * from the movement's own record). Every field is optional: an account left out is the default of its operation
 * (`association_account_default`), and a line with neither is refused with `REQUIRED`. The capital line of a payment or a lot credits each
 * loan's stored receivable account and has no field here. A field the movement does not use is refused as unknown.
 */
internal data class AssociationPostingRequest(
    @field:Schema(
        description = "The other side of the entry: a record's against `EMPLOYER_RECEIVABLE` when payroll, a lot's likewise",
    )
    val counterpartAccountId: UUID?,
    @field:Schema(description = "Savings only: the ordinary savings' account (default `SAVINGS_ORDINARY`)")
    val ordinaryAccountId: UUID?,
    @field:Schema(description = "Savings only: the extraordinary savings' account (default `SAVINGS_EXTRAORDINARY`)")
    val extraordinaryAccountId: UUID?,
    @field:Schema(description = "Savings only: the employer's contribution's account (default `EMPLOYER_CONTRIBUTION`)")
    val employerAccountId: UUID?,
    @field:Schema(description = "A payment or a lot only: the interest's account (default `INTEREST_INCOME`)")
    val interestAccountId: UUID?,
)

/** The body of UC-ASO-082. */
internal data class AssociationPostingVoidRequest(
    @field:Schema(description = "1 to 200 characters; kept in the entry's void only")
    val reason: String,
)

/**
 * One line of an entry: the one proposed for an unposted movement (UC-ASO-080), or the one an entry holds. [role] names what the line
 * is for; it is null on a posted entry's line.
 */
internal data class AssociationPostingLine(
    @field:Schema(
        description = "What the line is for; null on a posted entry's line",
        allowableValues = ["SAVINGS_ORDINARY", "SAVINGS_EXTRAORDINARY", "EMPLOYER_CONTRIBUTION", "CAPITAL", "INTEREST", "COUNTERPART"],
    )
    val role: String?,
    @field:Schema(allowableValues = ["DEBIT", "CREDIT"])
    val side: String,
    @field:Schema(description = "Cents, above zero")
    val amount: Long,
    @field:Schema(description = "Null when no default is set and the poster has not chosen: the post answers `REQUIRED` until one is")
    val accountId: UUID?,
    val accountCode: String?,
    val accountName: String?,
    @field:Schema(description = "True for a capital line: the loan's stored receivable account, which the poster cannot change")
    val fixed: Boolean,
)

/** The entry of a posted movement. */
internal data class AssociationPostingEntry(
    val id: UUID,
    @field:Schema(description = "`DI-YYYY-NNNNNN`")
    val number: String,
    val date: LocalDate,
)

/** One movement of UC-ASO-080, UC-ASO-081 and UC-ASO-082: a savings record, a manual payment or an applied lot. */
internal data class AssociationPostingResponse(
    @field:Schema(allowableValues = ["SAVING", "PAYMENT", "LOT"])
    val kind: String,
    val id: UUID,
    @field:Schema(description = "`AH-YYYY-NNNNNN`, `CB-YYYY-NNNNNN` or `RH-YYYY-NNNNNN`")
    val number: String,
    @field:Schema(description = "`AS-` and the number: the entry's reference")
    val reference: String,
    @field:Schema(description = "The movement's date: a saving's, a payment's `paidOn`, a lot's applied return's payroll entry date")
    val date: LocalDate,
    @field:Schema(description = "Cents: the entry's total")
    val total: Long,
    @field:Schema(allowableValues = ["UNPOSTED", "POSTED"])
    val state: String,
    val memberId: UUID?,
    val memberNumber: String?,
    val memberName: String?,
    @field:Schema(description = "`PR-YYYY-NNNNNN`, with a payment")
    val loanNumber: String?,
    @field:Schema(description = "`YYYY-MM`, with a lot")
    val month: String?,
    @field:Schema(description = "The movement's version: the `If-Match` of the void")
    val version: Long,
    val entry: AssociationPostingEntry?,
    val postedBy: UUID?,
    val postedAt: Instant?,
    @field:Schema(description = "The lines proposed from the defaults while unposted; the entry's own lines once posted")
    val lines: List<AssociationPostingLine>,
)

/** UC-ASO-080's answer: a page of movements, with `hasNext` and no total. */
internal data class AssociationPostingListResponse(
    val items: List<AssociationPostingResponse>,
    val page: PageInfo,
)
