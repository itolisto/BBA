package com.bbacore.payroll.prl

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** BR-PRL-035: what a contribution payment pays. `IGSS` is the worker's and the employer's shares with INTECAP (BR-TAX-019). */
internal enum class ContributionKind { IGSS, IRTRA }

/** BR-PRL-035: a contribution payment's states (the same as a run's payment, BR-PRL-033). */
internal enum class ContributionStatus { PAGADO, ANULADO }

/** UC-PRL-030's body: the kind and month, the bank account paid from and the payment's date. The amount is computed, never typed. */
internal data class ContributionRequest(
    val kind: ContributionKind,
    val month: YearMonth,
    val bankAccountId: UUID,
    val date: LocalDate,
)

/** What one concept of the runs of the month owes (BR-TAX-017, BR-TAX-019). */
internal data class ContributionConcept(
    @field:Schema(description = "`IGSS_LABORAL`, `IGSS_PATRONAL`, `INTECAP` or `IRTRA`")
    val concept: String,
    @field:Schema(description = "Cents")
    val amount: Long,
)

/** A run of the month that carries part of what a payment pays. */
internal data class ContributionRun(
    val runId: UUID,
    val number: String,
    @field:Schema(description = "Cents: this run's lines of the kind's concepts")
    val amount: Long,
)

/** UC-PRL-030's answer and UC-PRL-042: a payment whole. */
internal data class ContributionPaymentResponse(
    val id: UUID,
    val number: String,
    val kind: ContributionKind,
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    @field:Schema(description = "The 20th of the next month (BR-TAX-017): shown, never enforced")
    val dueDate: LocalDate,
    val status: ContributionStatus,
    @field:Schema(description = "Cents: what the month's approved runs owed of the kind when it was paid")
    val amount: Long,
    val bankAccountId: UUID,
    val bankAccountName: String?,
    val paymentDate: LocalDate,
    val entryId: UUID,
    val entryNumber: String?,
    val recordedBy: UUID,
    val recordedByName: String?,
    val recordedAt: Instant,
    val voidReason: String?,
    val voidedBy: UUID?,
    val voidedByName: String?,
    val voidedAt: Instant?,
    @field:Schema(description = "What each concept owes, while the payment stands; empty once voided: the runs may have changed since")
    val concepts: List<ContributionConcept>,
    @field:Schema(description = "The runs it covers, while it stands")
    val runs: List<ContributionRun>,
    val version: Long,
)

/** UC-PRL-031: a payment in the list. */
internal data class ContributionPaymentItem(
    val id: UUID,
    val number: String,
    val kind: ContributionKind,
    val month: String,
    val dueDate: LocalDate,
    val status: ContributionStatus,
    val amount: Long,
    val bankAccountId: UUID,
    val bankAccountName: String?,
    val paymentDate: LocalDate,
    val entryNumber: String?,
    val recordedBy: UUID,
    val recordedByName: String?,
    val version: Long,
)

internal data class ContributionPaymentListResponse(
    val items: List<ContributionPaymentItem>,
    val page: PageInfo,
)

/** UC-PRL-043: one kind of the month: what its approved runs owe, what a live payment covers, and the rest. */
internal data class ContributionDueItem(
    val kind: ContributionKind,
    val dueDate: LocalDate,
    @field:Schema(description = "Cents: what the month's approved runs owe of the kind")
    val owed: Long,
    @field:Schema(description = "Cents: what a live payment covers (its amount), else 0")
    val paid: Long,
    @field:Schema(description = "Cents: owed less paid")
    val left: Long,
    val concepts: List<ContributionConcept>,
    @field:Schema(description = "The live payment, when there is one")
    val paymentId: UUID?,
    val paymentNumber: String?,
)

internal data class ContributionDueResponse(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    val items: List<ContributionDueItem>,
)
