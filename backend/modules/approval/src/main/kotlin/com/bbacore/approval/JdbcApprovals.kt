package com.bbacore.approval

import com.bbacore.approval.api.ApprovalRound
import com.bbacore.approval.api.ApprovalStep
import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.OpenRound
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * ADR-0017 in plain SQL: two small tables, a lock on the round before each step, and the checks of the step trigger made first
 * here so a refusal carries its reason. Every method joins the caller's transaction (MANDATORY: a step outside the subject's
 * transaction could survive a rollback of the subject).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcApprovals(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : Approvals {
    override fun submit(
        subject: Subject,
        actor: UUID,
    ): RoundSummary {
        val tenant = TenantContext.require()
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE approval_round SET status = 'SUPERSEDED', closed_at = :now " +
                    "WHERE tenant_id = :tenant AND subject_type = :type AND subject_id = :subject AND status = 'OPEN'",
            ).param("now", now.toSqlTimestamp())
            .param("tenant", tenant)
            .param("type", subject.type.name)
            .param("subject", subject.id)
            .update()
        val number =
            jdbc
                .sql(
                    "SELECT coalesce(max(number), 0) + 1 FROM approval_round " +
                        "WHERE tenant_id = :tenant AND subject_type = :type AND subject_id = :subject",
                ).param("tenant", tenant)
                .param("type", subject.type.name)
                .param("subject", subject.id)
                .query(Int::class.java)
                .single()
        val id = UuidV7.generate(now)
        // The step count is the database's (ADR-0017, amendment 2): the caller cannot send it, so it is read back.
        val steps =
            jdbc
                .sql(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES (:id, :tenant, :type, :subject, :number, :now) RETURNING step_count",
                ).param("id", id)
                .param("tenant", tenant)
                .param("type", subject.type.name)
                .param("subject", subject.id)
                .param("number", number)
                .param("now", now.toSqlTimestamp())
                .query(Int::class.java)
                .single()
        check(steps in subject.type.stepCounts) { "a ${subject.type} round of $steps steps" }
        insertStep(id, StepKind.SUBMIT, actor, null)
        return RoundSummary(id, number, RoundStatus.OPEN, steps, actor, null, openedAt = now)
    }

    override fun recordEdit(
        roundId: UUID,
        actor: UUID,
    ) {
        open(roundId)
        insertStep(roundId, StepKind.EDIT, actor, null)
    }

    override fun validate(
        roundId: UUID,
        actor: UUID,
    ): RoundSummary {
        val round = open(roundId)
        check(round.steps == 2) { "a one-step round has no validation" }
        check(round.validator == null) { "round $roundId is already validated" }
        round.roleOf(actor)?.let { throw segregation(StepKind.VALIDATE, it) }
        insertStep(roundId, StepKind.VALIDATE, actor, null)
        return checkNotNull(summaries(listOf(roundId))[roundId])
    }

    override fun approve(
        roundId: UUID,
        actor: UUID,
    ): RoundSummary {
        val round = open(roundId)
        check(round.steps == 1 || round.validator != null) { "round $roundId is not validated" }
        round.roleOf(actor, validatorBarred = true)?.let { throw segregation(StepKind.APPROVE, it) }
        insertStep(roundId, StepKind.APPROVE, actor, null)
        return checkNotNull(summaries(listOf(roundId))[roundId])
    }

    override fun reject(
        roundId: UUID,
        actor: UUID,
        reason: String,
    ): RoundSummary {
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "a rejection's reason is 1 to $MAX_REASON characters" }
        val round = open(roundId)
        round.roleOf(actor)?.let { throw segregation(StepKind.REJECT, it) }
        insertStep(roundId, StepKind.REJECT, actor, reason)
        return checkNotNull(summaries(listOf(roundId))[roundId])
    }

    override fun withdraw(
        roundId: UUID,
        actor: UUID,
    ): RoundSummary {
        open(roundId)
        val type =
            jdbc
                .sql("SELECT subject_type FROM approval_round WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", roundId)
                .query(String::class.java)
                .single()
        check(SubjectType.valueOf(type) in WITHDRAWABLE) { "a $type round is not withdrawn" }
        insertStep(roundId, StepKind.WITHDRAW, actor, null)
        return checkNotNull(summaries(listOf(roundId))[roundId])
    }

    override fun summaries(ids: Collection<UUID>): Map<UUID, RoundSummary> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT r.id, r.number, r.status, r.step_count, r.opened_at, " +
                    "(SELECT s.actor_id FROM approval_step s " +
                    "WHERE s.tenant_id = r.tenant_id AND s.round_id = r.id AND s.kind = 'SUBMIT') AS submitted_by, " +
                    "(SELECT s.actor_id FROM approval_step s " +
                    "WHERE s.tenant_id = r.tenant_id AND s.round_id = r.id AND s.kind = 'VALIDATE') AS validated_by, " +
                    "c.actor_id AS closed_by, c.occurred_at AS closed_at, c.reason " +
                    "FROM approval_round r LEFT JOIN approval_step c " +
                    "ON c.tenant_id = r.tenant_id AND c.round_id = r.id AND c.kind IN ('APPROVE', 'REJECT', 'WITHDRAW') " +
                    "WHERE r.tenant_id = :tenant AND r.id IN (:ids) ORDER BY r.id",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                RoundSummary(
                    rs.getObject("id", UUID::class.java),
                    rs.getInt("number"),
                    RoundStatus.valueOf(rs.getString("status")),
                    rs.getInt("step_count"),
                    rs.getObject("submitted_by", UUID::class.java),
                    rs.getObject("validated_by", UUID::class.java),
                    rs.getObject("closed_by", UUID::class.java),
                    rs.instantOrNull("closed_at"),
                    rs.getString("reason"),
                    rs.instantOrNull("opened_at"),
                )
            }.list()
            .associateBy { it.id }
    }

    override fun history(subject: Subject): List<ApprovalRound> {
        val tenant = TenantContext.require()
        val steps =
            jdbc
                .sql(
                    "SELECT s.round_id, s.kind, s.actor_id, s.occurred_at, s.reason FROM approval_step s " +
                        "JOIN approval_round r ON r.tenant_id = s.tenant_id AND r.id = s.round_id " +
                        "WHERE r.tenant_id = :tenant AND r.subject_type = :type AND r.subject_id = :subject " +
                        "ORDER BY s.round_id, s.occurred_at, s.id",
                ).param("tenant", tenant)
                .param("type", subject.type.name)
                .param("subject", subject.id)
                .query { rs, _ ->
                    rs.getObject("round_id", UUID::class.java) to
                        ApprovalStep(
                            StepKind.valueOf(rs.getString("kind")),
                            rs.getObject("actor_id", UUID::class.java),
                            checkNotNull(rs.instantOrNull("occurred_at")),
                            rs.getString("reason"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return jdbc
            .sql(
                "SELECT id, number, status, step_count, opened_at, closed_at FROM approval_round " +
                    "WHERE tenant_id = :tenant AND subject_type = :type AND subject_id = :subject ORDER BY number DESC",
            ).param("tenant", tenant)
            .param("type", subject.type.name)
            .param("subject", subject.id)
            .query { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                ApprovalRound(
                    id,
                    rs.getInt("number"),
                    RoundStatus.valueOf(rs.getString("status")),
                    rs.getInt("step_count"),
                    checkNotNull(rs.instantOrNull("opened_at")),
                    rs.instantOrNull("closed_at"),
                    steps[id] ?: emptyList(),
                )
            }.list()
    }

    override fun open(
        types: Set<SubjectType>,
        actor: UUID,
    ): List<OpenRound> {
        if (types.isEmpty()) return emptyList()
        return openRounds(
            "r.subject_type = ANY(:types)",
            actor,
        ) { it.param("types", SqlArrayValue("text", *types.map { type -> type.name }.toTypedArray())) }
    }

    override fun openAmong(
        roundIds: Collection<UUID>,
        actor: UUID,
    ): Map<UUID, OpenRound> {
        if (roundIds.isEmpty()) return emptyMap()
        return openRounds("r.id = ANY(:ids)", actor) { it.param("ids", SqlArrayValue("uuid", *roundIds.distinct().toTypedArray())) }
            .associateBy { it.roundId }
    }

    /**
     * The open rounds [condition] picks (on `approval_round` aliased `r`), each at its next step with whether segregation bars [actor]:
     * the one read behind [open] and [openAmong], so a list's mark and the action's refusal come from the same rule.
     */
    private fun openRounds(
        condition: String,
        actor: UUID,
        bind: (JdbcClient.StatementSpec) -> JdbcClient.StatementSpec,
    ): List<OpenRound> {
        class Row(
            val id: UUID,
            val subject: Subject,
            val stepCount: Int,
            val openedAt: java.time.Instant,
            val step: Pair<StepKind, UUID>?,
        )
        val rows =
            bind(
                jdbc
                    .sql(
                        "SELECT r.id, r.subject_type, r.subject_id, r.step_count, r.opened_at, s.kind, s.actor_id " +
                            "FROM approval_round r LEFT JOIN approval_step s " +
                            "ON s.tenant_id = r.tenant_id AND s.round_id = r.id AND s.kind IN ('SUBMIT', 'EDIT', 'VALIDATE') " +
                            "WHERE r.tenant_id = :tenant AND r.status = 'OPEN' AND $condition " +
                            "ORDER BY r.subject_type, r.opened_at, r.id, s.occurred_at, s.id",
                    ).param("tenant", TenantContext.require()),
            ).query { rs, _ ->
                Row(
                    id = rs.getObject("id", UUID::class.java),
                    subject = Subject(SubjectType.valueOf(rs.getString("subject_type")), rs.getObject("subject_id", UUID::class.java)),
                    stepCount = rs.getInt("step_count"),
                    openedAt = checkNotNull(rs.instantOrNull("opened_at")),
                    step = rs.getString("kind")?.let { StepKind.valueOf(it) to rs.getObject("actor_id", UUID::class.java) },
                )
            }.list()
        // The rows come grouped by round in the statement's order; LinkedHashMap keeps it.
        return rows.groupBy { it.id }.values.map { steps ->
            val round = steps.first()
            val people = RoundPeople.of(round.stepCount, steps.mapNotNull { it.step })
            val next = if (round.stepCount == 2 && people.validator == null) StepKind.VALIDATE else StepKind.APPROVE
            OpenRound(
                subject = round.subject,
                roundId = round.id,
                stepCount = round.stepCount,
                next = next,
                openedAt = round.openedAt,
                barredAs = people.roleOf(actor, validatorBarred = next == StepKind.APPROVE),
            )
        }
    }

    /** The open round [roundId], locked, with the people of its steps. */
    private fun open(roundId: UUID): RoundPeople {
        val tenant = TenantContext.require()
        val (status, stepCount) =
            jdbc
                .sql("SELECT status, step_count FROM approval_round WHERE tenant_id = :tenant AND id = :id FOR UPDATE")
                .param("tenant", tenant)
                .param("id", roundId)
                .query { rs, _ -> rs.getString("status") to rs.getInt("step_count") }
                .optional()
                .orElseThrow { IllegalStateException("no round $roundId") }
        check(status == RoundStatus.OPEN.name) { "round $roundId is $status" }
        val steps =
            jdbc
                .sql("SELECT kind, actor_id FROM approval_step WHERE tenant_id = :tenant AND round_id = :id ORDER BY occurred_at, id")
                .param("tenant", tenant)
                .param("id", roundId)
                .query { rs, _ -> StepKind.valueOf(rs.getString("kind")) to rs.getObject("actor_id", UUID::class.java) }
                .list()
        return RoundPeople.of(stepCount, steps)
    }

    private fun insertStep(
        roundId: UUID,
        kind: StepKind,
        actor: UUID,
        reason: String?,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO approval_step (id, tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
                    "VALUES (:id, :tenant, :round, :kind, :actor, :now, :reason)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("round", roundId)
            .param("kind", kind.name)
            .param("actor", actor)
            .param("now", now.toSqlTimestamp())
            .param("reason", reason)
            .update()
    }

    private fun segregation(
        step: StepKind,
        role: RoundRole,
    ) = segregationOfDuties(step, role)

    /**
     * The people of a round's steps and who segregation bars (BR-APR-002): the one rule both the steps ([validate], [approve],
     * [reject]) and the read of the open rounds ([open]) apply.
     */
    private class RoundPeople(
        val steps: Int,
        val submitter: UUID?,
        val editors: Set<UUID>,
        val validator: UUID?,
    ) {
        fun roleOf(
            actor: UUID,
            validatorBarred: Boolean = false,
        ): RoundRole? =
            when {
                actor == submitter -> RoundRole.SUBMITTER
                actor in editors -> RoundRole.EDITOR
                validatorBarred && actor == validator -> RoundRole.VALIDATOR
                else -> null
            }

        companion object {
            /** From a round's step count and its steps (kind and actor) in the order they happened. */
            fun of(
                stepCount: Int,
                steps: List<Pair<StepKind, UUID>>,
            ) = RoundPeople(
                steps = stepCount,
                submitter = steps.firstOrNull { it.first == StepKind.SUBMIT }?.second,
                editors = steps.filter { it.first == StepKind.EDIT }.map { it.second }.toSet(),
                validator = steps.firstOrNull { it.first == StepKind.VALIDATE }?.second,
            )
        }
    }

    private companion object {
        const val MAX_REASON = 500

        /** The subject types whose rounds may be withdrawn (`approval_round_withdrawn_ck`). */
        val WITHDRAWABLE =
            setOf(
                SubjectType.SUPPLIER_INVOICE,
                SubjectType.PURCHASE_ORDER_REVISION,
                SubjectType.CUSTOMER_NOTE,
                SubjectType.SALE_NOTE,
                SubjectType.PAYROLL,
                SubjectType.CUSTOMER_REFUND,
            )
    }
}
