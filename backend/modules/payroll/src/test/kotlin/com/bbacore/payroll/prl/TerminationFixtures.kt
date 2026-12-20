package com.bbacore.payroll.prl

import com.bbacore.testsupport.TestTenants
import java.util.UUID

/**
 * V338 HR-1 stage 3: a labour file ends only with a Baja movement authorised by an approved run (UC-PRL-022); the direct termination
 * (UC-PRL-009) is retired. A test that needs a file ENDED as setup (not a test of the Baja itself: those are `MovementApiTest`,
 * `MovementAuthorisationApiTest` and the held-case tests of `PayrollRunApiTest`) ends it here as the owner role would after a data fix:
 * the file's guard is off for that one statement, the open post assignment ends on the same date first, as the authorisation does.
 */
internal object TerminationFixtures {
    /** Ends the labour file [file] of [tenant] on [date] (`YYYY-MM-DD`) with [reason]: `BAJA`, its version one up. */
    fun terminate(
        tenant: UUID,
        file: String,
        date: String,
        reason: String = "Renuncia",
    ) {
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { st ->
                st.executeUpdate(
                    "UPDATE payroll_post_assignment SET valid_to = '$date', ended_at = now(), ended_by = gen_random_uuid() " +
                        "WHERE payroll_employee_id = '$file' AND valid_to IS NULL",
                )
                st.execute("ALTER TABLE payroll_employee DISABLE TRIGGER payroll_employee_guard_tg")
                try {
                    st.executeUpdate(
                        "UPDATE payroll_employee SET status = 'BAJA', termination_date = '$date', termination_reason = '$reason', " +
                            "version = version + 1 WHERE id = '$file'",
                    )
                } finally {
                    st.execute("ALTER TABLE payroll_employee ENABLE TRIGGER payroll_employee_guard_tg")
                }
            }
        }
    }
}
