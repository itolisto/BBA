package com.bbacore.partners.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * UC-CLI-028 and UC-CLI-030 (V270 build, track T-AR slice A1; BR-CLI-019, BR-CLI-020, ADR-0017 amendment 21): what the database refuses
 * whoever writes, broken as the owner role. Every transition the application makes passes the same guards (the API tests of this
 * module drive them).
 */
class StoreCreditMatrixDatabaseApiTest : StoreCreditMatrixTestBase() {
    private fun Company.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = attempt(*sql)
        assertNotNull(message, "refused: ${sql.last()}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    private fun Company.roundOf(id: String): String = row(id, "current_round_id")["current_round_id"].toString()

    @Test
    fun `TC-CLI-028-06 the database guards the ranges and the versions`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val first = c.inForce(u, a)
        val inApproval = c.submitted(u, c.draft(u))
        val frozen = "its ranges change only while it is BORRADOR"

        // A range inserted, updated or deleted on a version that is not BORRADOR.
        c.refused(
            frozen,
            "INSERT INTO store_credit_matrix_range (tenant_id, matrix_id, row_no, ceiling, first_purchase, second_purchase) VALUES ('${c.tenant}', '$first', 5, 900000, 3, 2)",
        )
        c.refused(frozen, "UPDATE store_credit_matrix_range SET first_purchase = 7 WHERE matrix_id = '$first' AND row_no = 1")
        c.refused(frozen, "DELETE FROM store_credit_matrix_range WHERE matrix_id = '$first' AND row_no = 4")
        c.refused(frozen, "UPDATE store_credit_matrix_range SET second_purchase = 7 WHERE matrix_id = '$inApproval' AND row_no = 1")
        // The columns' bounds and the row number.
        c.act(a, inApproval, "approve").ok()
        val open = c.draft(u)

        fun insert(
            row: Int,
            ceiling: Long,
            first: Int,
            second: Int,
        ) = "INSERT INTO store_credit_matrix_range (tenant_id, matrix_id, row_no, ceiling, first_purchase, second_purchase) " +
            "VALUES ('${c.tenant}', '$open', $row, $ceiling, $first, $second)"
        c.owner("DELETE FROM store_credit_matrix_range WHERE matrix_id = '$open'")
        c.refused("store_credit_matrix_range_ceiling_ck", insert(1, 0, 4, 2))
        c.refused("store_credit_matrix_range_ceiling_ck", insert(1, 1_000_000_000_001, 4, 2))
        c.refused("store_credit_matrix_range_first_ck", insert(1, 100, 0, 2))
        c.refused("store_credit_matrix_range_first_ck", insert(1, 100, 121, 2))
        c.refused("store_credit_matrix_range_second_ck", insert(1, 100, 4, 0))
        c.refused("store_credit_matrix_range_second_ck", insert(1, 100, 4, 121))
        c.refused("store_credit_matrix_range_row_ck", insert(0, 100, 4, 2))
        c.refused("store_credit_matrix_range_row_ck", insert(31, 100, 4, 2))
        // Ceilings equal or decreasing, and a gap in the rows, are refused at the commit.
        val now = "SET CONSTRAINTS ALL IMMEDIATE" // the attempt rolls back, so the deferred checks are asked for at once
        c.refused("strictly increase", insert(1, 100, 4, 2), insert(2, 100, 4, 2), now)
        c.refused("strictly increase", insert(1, 100, 4, 2), insert(2, 50, 4, 2), now)
        c.refused("without gaps", insert(1, 100, 4, 2), insert(3, 200, 4, 2), now)
        // A version inserted other than BORRADOR, a number out of order, a copy of a version that is not the one in force.
        val id = UUID.randomUUID()
        c.refused(
            "inserted BORRADOR",
            "INSERT INTO store_credit_matrix (id, tenant_id, number, status, created_by) VALUES ('$id', '${c.tenant}', 4, 'APROBADA', '${u.id}')",
        )
        c.act(u, open, "discard").ok()
        c.refused(
            "the next version must be number 4",
            "INSERT INTO store_credit_matrix (id, tenant_id, number, based_on_id, created_by) VALUES ('$id', '${c.tenant}', 9, '$inApproval', '${u.id}')",
        )
        c.refused(
            "so a new one copies it",
            "INSERT INTO store_credit_matrix (id, tenant_id, number, created_by) VALUES ('$id', '${c.tenant}', 4, '${u.id}')",
        )
        // A change of the number, the copy or the creator; a discard by a user who is neither the creator nor an approver.
        val next = c.draft(u)
        c.refused("touches a column it may not", "UPDATE store_credit_matrix SET number = 8, version = version + 1 WHERE id = '$next'")
        c.refused(
            "touches a column it may not",
            "UPDATE store_credit_matrix SET based_on_id = NULL, version = version + 1 WHERE id = '$next'",
        )
        c.refused(
            "touches a column it may not",
            "UPDATE store_credit_matrix SET created_by = '${a.id}', version = version + 1 WHERE id = '$next'",
        )
        val stranger = c.person("store_credit.read")
        c.refused(
            "discarded only by its creator",
            "UPDATE store_credit_matrix SET status = 'DESCARTADA', discarded_by = '${stranger.id}', discarded_at = now(), version = version + 1 WHERE id = '$next'",
        )
        c.refused(
            "cannot go",
            "UPDATE store_credit_matrix SET status = 'REEMPLAZADA', superseded_at = now(), version = version + 1 WHERE id = '$next'",
        )
        // Two drafts, or a draft and a version in approval; two versions in force.
        c.refused(
            "store_credit_matrix_open_uq",
            "INSERT INTO store_credit_matrix (id, tenant_id, number, based_on_id, created_by) VALUES ('$id', '${c.tenant}', 5, '$inApproval', '${u.id}')",
        )
        c.refused("never changes", "UPDATE store_credit_matrix SET status = 'APROBADA', version = version + 1 WHERE id = '$first'")
        assertEquals("DESCARTADA", c.status(open))
    }

    @Test
    fun `TC-CLI-030-06 the status tied to the round, and the engine's STORE_CREDIT_MATRIX breaks`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val first = c.inForce(u, a)
        val v2 = c.draft(u)
        val tooMany = UUID.randomUUID()
        c.refused(
            "approval_round_step_count_ck",
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                "VALUES ('$tooMany', '${c.tenant}', 'STORE_CREDIT_MATRIX', '$v2', 1, now(), 2)",
        )
        c.submitted(u, v2)
        val round = c.roundOf(v2)
        c.refused(
            "has no validation",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'VALIDATE', '${a.id}', now())",
        )
        c.refused(
            "is not withdrawn",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', 'WITHDRAW', '${u.id}', now())",
        )
        val rejectedRound = UUID.randomUUID()
        // A version set EN_APROBACION naming no round, another version's round, a round no longer open, or a round another user submitted.
        c.act(a, v2, "reject", "{\"reason\":\"Revisar los rangos\"}").ok()
        val submitted = "in a new open STORE_CREDIT_MATRIX round of its own"
        c.refused(submitted, "UPDATE store_credit_matrix SET status = 'EN_APROBACION', version = version + 1 WHERE id = '$v2'")
        c.refused(
            submitted,
            "UPDATE store_credit_matrix SET status = 'EN_APROBACION', current_round_id = '${c.roundOf(
                first,
            )}', version = version + 1 WHERE id = '$v2'",
        )
        c.refused(
            submitted,
            "UPDATE store_credit_matrix SET status = 'EN_APROBACION', current_round_id = '$round', version = version + 1 WHERE id = '$v2'",
        )
        c.refused(
            submitted,
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$rejectedRound', '${c.tenant}', 'STORE_CREDIT_MATRIX', '$v2', 2, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$rejectedRound', 'SUBMIT', '${a.id}', now())",
            "UPDATE store_credit_matrix SET status = 'EN_APROBACION', current_round_id = '$rejectedRound', version = version + 1 WHERE id = '$v2'",
        )
        // APROBADA while its round is open; BORRADOR from EN_APROBACION while the round is not rejected.
        c.submitted(u, v2)
        c.refused(
            "APROBADA only with its round approved",
            "UPDATE store_credit_matrix SET status = 'APROBADA', approved_at = now(), version = version + 1 WHERE id = '$v2'",
        )
        c.refused(
            "back to BORRADOR only with its round rejected",
            "UPDATE store_credit_matrix SET status = 'BORRADOR', version = version + 1 WHERE id = '$v2'",
        )
        // REEMPLAZADA with no newer version in force, refused at the commit.
        c.refused(
            "REEMPLAZADA only by a newer version in force",
            "UPDATE store_credit_matrix SET status = 'REEMPLAZADA', superseded_at = now(), version = version + 1 WHERE id = '$first'",
            "SET CONSTRAINTS ALL IMMEDIATE",
        )
        // Every transition of the API passes the same guards.
        c.act(a, v2, "approve").ok()
        assertEquals("APROBADA", c.status(v2))
        assertEquals("REEMPLAZADA", c.status(first))
    }
}
