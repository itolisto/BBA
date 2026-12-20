package com.bbacore.association.aso

import com.bbacore.association.api.AssociationPendingCount
import com.bbacore.association.api.AssociationPendingWork
import com.bbacore.platform.api.tenant.TenantTransaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

/**
 * UC-REP-004's association lines (T-ASOC S5; BR-REP-008, BR-REP-009), read through `association.api.AssociationPendingWork` as
 * `reporting` reads them: the count each line gives a person, against the loans, releases, lots and exceptions the real flow leaves
 * in each stage, and the bars of the action each line counts. The lines' visibility by code and the lot cancellations (the engine's
 * own count) are `PendingApiTest`'s, TC-REP-004-25. Every member and person is invented.
 */
internal class AssociationPendingWorkApiTest : AssociationLotApiBase() {
    @Autowired private lateinit var tenants: TenantTransaction

    @Autowired private lateinit var pending: AssociationPendingWork

    private fun Org.loans(count: Int) = List(count) { live() }

    private fun <T> Org.read(block: AssociationPendingWork.() -> T): T = tenants.execute(tenant) { pending.block() }

    private fun count(
        count: Long,
        waiting: Long?,
    ) = AssociationPendingCount(count, waiting)

    private fun Org.actor(
        loan: Loan,
        kind: String,
    ): UUID =
        UUID.fromString(
            query(
                "SELECT s.actor_id::text AS actor FROM approval_step s JOIN approval_round r ON r.tenant_id = s.tenant_id AND " +
                    "r.id = s.round_id WHERE r.subject_id = ?::uuid AND s.kind = ? ORDER BY s.id LIMIT 1",
                loan.id,
                kind,
            ).single()["actor"] as String,
        )

    @Test
    fun `TC-REP-004-26 the credits to decide, by the route of the limit and the engine's bars`() {
        val org = Org()
        org.settings("approval_limit = 2000000")
        val gerencia = setOf(AsoPermissions.CREDIT_APPROVE)
        val junta = setOf(AsoPermissions.CREDIT_APPROVE, AsoPermissions.CREDIT_APPROVE_UNLIMITED)
        val someone = UUID.randomUUID()
        assertEquals(count(0, 0), org.read { creditsToDecide(someone, junta) })
        val small = org.loanAt("EN_APROBACION", amount = 1_200_000)
        val large = org.loanAt("EN_APROBACION", amount = 3_000_000)
        assertEquals(count(1, 2), org.read { creditsToDecide(someone, gerencia) }, "the Gerencia takes the credit under the limit")
        assertEquals(count(2, 2), org.read { creditsToDecide(someone, junta) })
        // The analyst who submitted a credit and its creator never decide it, the Junta included; the other credit is theirs.
        assertEquals(count(1, 2), org.read { creditsToDecide(org.actor(small, "SUBMIT"), junta) })
        assertEquals(count(1, 2), org.read { creditsToDecide(org.actor(large, "EDIT"), junta) })
        assertEquals(count(0, 0), Org().read { creditsToDecide(someone, junta) }, "another company's credits")
    }

    @Test
    fun `TC-REP-004-27 the releases to sign, by seat and by the engine's bars`() {
        val org = Org()
        val treasury = setOf(AsoPermissions.RELEASE_SIGN_TREASURY)
        val someone = UUID.randomUUID()
        assertEquals(count(0, 0), org.read { releasesToSign(someone, treasury) })
        val first = org.loanAt("EN_LIBERACION")
        assertEquals(count(1, 1), org.read { releasesToSign(someone, treasury) })
        assertEquals(count(0, 1), org.read { releasesToSign(someone, emptySet()) }, "no seat held")
        assertEquals(count(0, 1), org.read { releasesToSign(org.actor(first, "SUBMIT"), treasury) }, "who filed the pagaré")
        assertEquals(count(0, 1), org.read { releasesToSign(org.actor(first, "EDIT"), treasury) }, "an author of the credit")
        // After the Presidencia's signature on the second loan: its seat is taken, and its signer, the validator, never gives the second.
        org.loanAt("EN_LIBERACION_FIRMADA")
        val presidency = setOf(AsoPermissions.RELEASE_SIGN_PRESIDENCY)
        val signer = UUID.fromString(org.s1.id)
        assertEquals(count(1, 2), org.read { releasesToSign(someone, presidency) }, "only the first loan has the seat free")
        assertEquals(count(2, 2), org.read { releasesToSign(someone, treasury) })
        assertEquals(count(1, 2), org.read { releasesToSign(signer, treasury) }, "the validator is barred from the second signature")
        assertEquals(count(0, 0), Org().read { releasesToSign(someone, treasury) }, "another company's releases")
    }

    @Test
    fun `TC-REP-004-28 the disbursement orders to record, never by a signer of the release`() {
        val org = Org()
        val someone = UUID.randomUUID()
        assertEquals(count(0, 0), org.read { disbursementsToRecord(someone) })
        org.authorisedLoan()
        org.authorisedLoan()
        assertEquals(count(2, 2), org.read { disbursementsToRecord(someone) })
        assertEquals(count(0, 2), org.read { disbursementsToRecord(UUID.fromString(org.s1.id)) }, "the first signer")
        assertEquals(count(0, 2), org.read { disbursementsToRecord(UUID.fromString(org.s2.id)) }, "the second signer")
        // A loan already disbursed is no order; the new `live` loan is disbursed through the endpoint.
        org.live()
        assertEquals(count(2, 2), org.read { disbursementsToRecord(someone) })
        assertEquals(count(0, 0), Org().read { disbursementsToRecord(someone) }, "another company's orders")
    }

    @Test
    fun `TC-REP-004-29 the lots to apply, with a clean last return and nothing waiting`() {
        val org = Org()
        val loans = org.loans(2)
        assertEquals(count(0, null), org.read { lotsToApply() })
        val id = org.sent(monthOf(loans[0]))
        assertEquals(count(0, null), org.read { lotsToApply() }, "sent, no return")
        // A return that cannot be read is recorded with its error: the lot is not ready.
        val upload = org.sendFile(id, notAWorkbook())
        org.confirm(id, org.confirmBody(upload, 1)).code(422, "ASO_LOT_RETURN_INVALID")
        assertEquals(count(0, null), org.read { lotsToApply() }, "the last return has errors")
        val (_, total) = org.returned(id)
        assertEquals(count(1, null), org.read { lotsToApply() }, "the last return is clean")
        org.requestCancel(id).ok()
        assertEquals(count(0, null), org.read { lotsToApply() }, "a cancellation waits")
        org.rejectCancel(id).ok()
        assertEquals(count(1, null), org.read { lotsToApply() })
        org.apply(id, total).ok()
        assertEquals(count(0, null), org.read { lotsToApply() }, "applied")
        assertEquals(count(0, null), Org().read { lotsToApply() }, "another company's lots")
    }

    @Test
    fun `TC-REP-004-30 the exceptions to decide, by route and requester`() {
        val org = Org()
        val loan = org.live()
        val gerencia = setOf(AsoPermissions.EXCEPTION_APPROVE)
        val junta = setOf(AsoPermissions.EXCEPTION_APPROVE_UNLIMITED)
        val someone = UUID.randomUUID()
        assertEquals(count(0, 0), org.read { exceptionsToDecide(someone, junta) })
        org.askFor(loan, org.operator)
        // The limit is 0: every loan goes to the Junta (BR-ASO-016, BR-ASO-028).
        assertEquals(count(0, 1), org.read { exceptionsToDecide(someone, gerencia) })
        assertEquals(count(1, 1), org.read { exceptionsToDecide(someone, junta) })
        assertEquals(count(0, 1), org.read { exceptionsToDecide(UUID.fromString(org.operator.id), junta) }, "the requester")
        org.settings("approval_limit = 10000000")
        assertEquals(count(1, 1), org.read { exceptionsToDecide(someone, gerencia) })
        // No endpoint pays the instalment while the exception is open (ASO_EXCEPTION_OPEN), so the loan's counter is moved as the owner:
        // an exception for an instalment already taken waits for no one.
        org.exec(
            "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
            "ALTER TABLE association_loan DISABLE TRIGGER association_loan_standing_check_tg",
            "UPDATE association_loan SET instalments_taken = 1 WHERE id = '${loan.id}'",
            "ALTER TABLE association_loan ENABLE TRIGGER association_loan_standing_check_tg",
            "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
        )
        assertEquals(count(0, 0), org.read { exceptionsToDecide(someone, gerencia) }, "an exception for an instalment already taken")
        assertEquals(count(0, 0), Org().read { exceptionsToDecide(someone, junta) }, "another company's exceptions")
    }
}
