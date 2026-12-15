package com.bbacore.assets.ast

import com.bbacore.approval.api.SubjectType
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * UC-APR-001, "Drift", on the database: every `SubjectType` the engine runs is admitted by `approval_round_subject_type_ck` and
 * `approval_round_step_count_ck`, and `approval_subject_steps()` answers the single count it allows (NULL when it allows several). A
 * migration that restates them from an older text (two tracks each adding a subject type, db-reviewer 2026-12-08 W1 of slice 19b)
 * drops a type silently; this fails instead. `approval` has no database tests of its own, so it lives with the latest module to add
 * a type.
 */
class ApprovalSubjectTypesTest : AbstractApiTest() {
    @Test
    fun `TC-APR-001-04 every subject type is admitted by the database`() {
        val tenant = TestTenants.create()
        val checks =
            TestTenants
                .query(
                    tenant,
                    "SELECT conname, pg_get_constraintdef(oid) AS def FROM pg_constraint " +
                        "WHERE conrelid = 'approval_round'::regclass " +
                        "AND conname IN ('approval_round_subject_type_ck', 'approval_round_step_count_ck') ORDER BY conname",
                ).associate { it["conname"] as String to it["def"] as String }
        assertTrue(checks.size == 2, "both checks exist: ${checks.keys}")
        for (type in SubjectType.entries) {
            checks.forEach { (name, def) -> assertTrue(def.contains("'${type.name}'"), "$name does not admit ${type.name}") }
            val steps = TestTenants.query(tenant, "SELECT approval_subject_steps(?) AS n", type.name).single()["n"]
            // A type that allows one count has it from the function; one that allows several gets it from its subject module (NULL).
            // PAYROLL allows 1 (rounds closed before V270) and 2 (the new ones, from the function).
            val expected = if (type == SubjectType.PAYROLL) 2 else type.stepCounts.singleOrNull()
            assertEquals(expected, (steps as Number?)?.toInt(), "approval_subject_steps() for ${type.name}")
        }
    }
}
