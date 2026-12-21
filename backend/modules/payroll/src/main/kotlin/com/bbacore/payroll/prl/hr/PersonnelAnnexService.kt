package com.bbacore.payroll.prl.hr

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.payroll.prl.RunKind
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * UC-PRL-126, UC-PRL-021, UC-PRL-048, UC-PRL-022 (V338 HR-4 stage 1; BR-PRL-081): the personnel annex of an `ORDINARIA` run or an `ANTICIPO`
 * is frozen when the run is submitted, compared with the annex rebuilt today before the review and the approval, and read back as it was
 * frozen. Neither [freeze] nor [requireUnchanged] takes a lock of its own: the run's services call them inside their transaction after
 * the run's lock (the period, then the run), so no movement or declaration is recorded meanwhile (those take the period `FOR SHARE`).
 */
@Service
internal class PersonnelAnnexService(
    private val store: PersonnelAnnexStore,
    private val builder: PersonnelAnnexBuilder,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val mapper: JsonMapper,
) : PersonnelAnnexes {
    // ---- UC-PRL-021: the submission freezes the annex --------------------------------------------------------------------------

    @Transactional
    override fun freeze(runId: UUID) {
        val run = checkNotNull(store.run(runId)) { "a run being submitted exists" }
        if (!covers(run.kind)) return
        val submitter = checkNotNull(run.submittedBy) { "the submission's status update has set submitted_by" }
        val built = builder.build(run)
        val submission = store.highestSubmission(runId) + 1
        val folio = "${run.number}-R$submission"
        val id = store.insert(runId, submission, folio, built.text, built.fingerprint, submitter)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(submitter),
                action = "payroll_run.annex_freeze",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "runId" to runId.toString(),
                        "folio" to folio,
                        "submission" to submission,
                        "fingerprint" to built.fingerprint,
                    ),
            ),
        )
    }

    // ---- UC-PRL-048, UC-PRL-022: the review and the approval compare ------------------------------------------------------------

    @Transactional
    override fun requireUnchanged(runId: UUID) {
        val run = checkNotNull(store.run(runId)) { "a run being reviewed exists" }
        if (!covers(run.kind)) return
        val frozen =
            store.latest(runId)
                ?: throw ApiException(PrlErrorCode.PRL_ANNEX_CHANGED, mapOf("reason" to NO_ANNEX, "employees" to emptyList<String>()))
        val now = builder.build(run)
        if (now.fingerprint == frozen.fingerprint) return
        throw ApiException(
            PrlErrorCode.PRL_ANNEX_CHANGED,
            mapOf("reason" to CHANGED, "employees" to differing(mapper.readTree(frozen.annex), now.tree)),
        )
    }

    /** The codes of the employees whose records or pay changes differ between two annexes, sorted, at most [MAX_LISTED]. */
    private fun differing(
        before: JsonNode,
        after: JsonNode,
    ): List<String> {
        fun codes(
            field: String,
            line: (JsonNode) -> String,
        ): Set<String> {
            val a = before[field].associateBy(line)
            val b = after[field].associateBy(line)
            return (
                (a.keys - b.keys).map {
                    a.getValue(
                        it,
                    )
                } + (b.keys - a.keys).map { b.getValue(it) }
            ).map { it["code"].asString() }.toSet()
        }
        return (codes("records", PersonnelAnnexLines::recordLine) + codes("payChanges", PersonnelAnnexLines::changeLine))
            .sorted()
            .take(MAX_LISTED)
    }

    // ---- UC-PRL-126: the stored row, read back ----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(runId: UUID): PersonnelAnnexResponse {
        val run = store.run(runId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val row = store.latest(runId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val annex = mapper.readValue(row.annex, PersonnelAnnexBody::class.java)
        val signers = PersonnelAnnexSigners(run.preparedBy, run.reviewedBy, run.approvedBy)
        val users =
            buildSet {
                add(row.createdBy)
                add(signers.preparedBy)
                signers.reviewedBy?.let { add(it) }
                signers.approvedBy?.let { add(it) }
                annex.declarations.forEach { d -> d.by?.let { add(it) } }
                annex.records.forEach { r -> r.recordedBy?.let { add(it) } }
                annex.payChanges.forEach { c ->
                    add(c.proposedBy)
                    c.approvedBy?.let { add(it) }
                }
            }
        val names = actors.namesOf(users)
        return PersonnelAnnexResponse(
            runId = run.id,
            runNumber = run.number,
            runStatus = run.status,
            submission = row.submission,
            folio = row.folio,
            fingerprint = row.fingerprint,
            frozenBy = row.createdBy,
            frozenAt = row.createdAt,
            annex = annex,
            signers = signers,
            actors = users.sorted().associateWith { names[it] },
        )
    }

    /** BR-PRL-081: only an ordinary run and an advance have an annex; a benefit or complementary run has none and is never checked. */
    private fun covers(kind: RunKind): Boolean = kind == RunKind.ORDINARIA || kind == RunKind.ANTICIPO

    companion object {
        const val ENTITY = "payroll_run_annex"
        const val CHANGED = "CHANGED"
        const val NO_ANNEX = "NO_ANNEX"
        const val MAX_LISTED = 10
    }
}
