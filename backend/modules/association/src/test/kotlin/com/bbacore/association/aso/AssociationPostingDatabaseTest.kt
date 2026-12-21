package com.bbacore.association.aso

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the database keeps of the association's postings (T-ASOC S6 stage 1, `aso_posting`; BR-ASO-029, BR-APR-007, BR-JRN-014): the
 * posting is set once with its poster and time, cleared only once the entry is void and never by the poster (fail closed), and the entry must
 * be the record's own. The movements are posted for real through the endpoints; every statement below is written as the owner role.
 */
internal class AssociationPostingDatabaseTest : AssociationPostingApiBase() {
    private fun Org.refused(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

    private fun Org.committed(vararg sql: String): String? = runCatching { exec(*sql) }.exceptionOrNull()?.message

    /** One of each kind, posted for real by [Desk.poster]. */
    private inner class Posted(
        val org: Org,
    ) {
        val desk =
            org.run {
                defaults()
                Desk(this)
            }
        val saving = org.saving(org.member())
        val loan = org.live()
        val payment = org.record(loan, org.operator, loan.plan[0].payment)
        val lot = org.appliedLot(1).first
        val lotPayment: String

        init {
            val counterpart = org.postBody("counterpartAccountId" to org.acc("1110101"))
            org.postIt(desk.poster, "SAVING", saving).ok()
            org.postIt(desk.poster, "PAYMENT", payment, counterpart).ok()
            org.postIt(desk.poster, "LOT", lot).ok()
            lotPayment =
                org.query("SELECT id::text AS id FROM association_loan_payment WHERE lot_id = ?::uuid", lot).first()["id"] as String
        }

        fun clear(
            kind: String,
            id: String,
            by: String?,
        ): String =
            "UPDATE ${table(
                kind,
            )} SET entry_id = NULL, posted_by = NULL, posted_at = NULL, updated_by = ${by?.let { "'$it'" } ?: "NULL"}, " +
                "updated_at = now(), version = version + 1 WHERE id = '$id'"
    }

    @Test
    fun `TC-ASO-082-10 the poster does not clear a posting, nor anyone while the entry stands, nor with no updater`() {
        val org = Org()
        val p = Posted(org)
        val poster = p.desk.poster.id
        val other = p.desk.voider.id
        for ((kind, id) in listOf("SAVING" to p.saving, "PAYMENT" to p.payment, "LOT" to p.lot)) {
            val text = "$kind: "
            // The poster, and nobody at all, are no proof of another person: refused whatever the entry is (fail closed).
            assertTrue(
                org.refused(p.clear(kind, id, poster))!!.contains("voided by another person than whoever posted it"),
                text + "poster",
            )
            assertNotNull(org.refused(p.clear(kind, id, null)), text + "no updater")
            // Another person, but the entry is still live: only the ledger's void frees it.
            assertTrue(org.refused(p.clear(kind, id, other))!!.contains("cleared only once the ledger has voided it"), text + "live entry")
            // The posting moves with nothing else, and is set once.
            assertTrue(
                org
                    .refused(
                        "UPDATE ${table(
                            kind,
                        )} SET entry_id = gen_random_uuid(), updated_by = '$other', version = version + 1 WHERE id = '$id'",
                    )!!
                    .contains("cleared whole, never replaced"),
                text + "replace",
            )
            assertTrue(
                org.refused(
                    "UPDATE ${table(kind)} SET posted_by = '$other', version = version + 1, updated_by = '$other' WHERE id = '$id'",
                ) != null,
                text + "the poster moves with the entry",
            )
        }
        assertNotNull(org.entryOf("SAVING", p.saving))
    }

    @Test
    fun `TC-ASO-082-12 the entry, its poster and its time are set together on all three tables`() {
        val org = Org()
        val p = Posted(org)
        val guards =
            mapOf(
                "SAVING" to listOf("association_saving_guard_tg"),
                "PAYMENT" to listOf("association_loan_payment_guard_tg", "association_loan_payment_check_tg"),
                "LOT" to listOf("association_lot_guard_tg", "association_lot_check_tg"),
            )
        val checks =
            mapOf(
                "SAVING" to "association_saving_posting_ck",
                "PAYMENT" to "association_payment_posting_ck",
                "LOT" to "association_lot_posting_ck",
            )
        for ((kind, id) in listOf("SAVING" to p.saving, "PAYMENT" to p.payment, "LOT" to p.lot)) {
            for (column in listOf("posted_by", "posted_at")) {
                val message =
                    org.refused(
                        *guards.getValue(kind).map { "ALTER TABLE ${table(kind)} DISABLE TRIGGER $it" }.toTypedArray(),
                        "UPDATE ${table(kind)} SET $column = NULL WHERE id = '$id'",
                    )
                assertTrue(message!!.contains(checks.getValue(kind)), "$kind $column: $message")
            }
        }
    }

    @Test
    fun `TC-ASO-082-11 a lot's other columns are frozen and its payment is never posted alone`() {
        val org = Org()
        val p = Posted(org)
        val other = p.desk.voider.id
        assertTrue(
            org
                .refused(
                    "UPDATE association_lot SET row_count = row_count + 1, version = version + 1, updated_by = '$other' WHERE id = '${p.lot}'",
                )!!
                .contains("a APLICADO lot does not change"),
        )
        assertTrue(
            org
                .refused(
                    "UPDATE association_loan_payment SET posted_by = '$other', posted_at = now(), updated_by = '$other', " +
                        "version = version + 1, " +
                        "entry_id = (SELECT entry_id FROM association_loan_payment WHERE id = '${p.payment}') " +
                        "WHERE id = '${p.lotPayment}'",
                )!!
                .contains("posted with its lot, never alone"),
        )
        assertNull(org.entryOf("PAYMENT", p.lotPayment))
    }

    @Test
    fun `TC-ASO-081-10 a record names its own entry, a live one of its own company`() {
        val org = Org()
        val p = Posted(org)
        val other = p.desk.voider.id
        val second = org.saving(org.member())
        val entryOfPayment = org.entryOf("PAYMENT", p.payment)!!

        fun point(
            id: String,
            entry: String,
        ) = "UPDATE association_saving SET entry_id = '$entry', posted_by = '$other', posted_at = now(), updated_by = '$other', " +
            "updated_at = now(), version = version + 1 WHERE id = '$id'"
        // Another document's entry: the guard lets the posting through, the deferred agreement refuses it at commit.
        assertTrue(org.committed(point(second, entryOfPayment))!!.contains("association_posting"))
        assertNull(org.entryOf("SAVING", second))
        // Another company's entry: the composite foreign key.
        val stranger = Org()
        stranger.defaults()
        val strange = stranger.saving(stranger.member())
        val strangerDesk = Desk(stranger)
        stranger.postIt(strangerDesk.poster, "SAVING", strange).ok()
        val foreign = stranger.entryOf("SAVING", strange)!!
        assertTrue(org.refused(point(second, foreign))!!.contains("association_saving_entry_fk"))
        // One record per entry: a second saving cannot point at the first's entry.
        assertTrue(org.refused(point(second, org.entryOf("SAVING", p.saving)!!))!!.contains("association_saving_entry_uq"))
        // A payment of a lot never holds an entry of its own.
        assertTrue(
            org.refused(
                "UPDATE association_loan_payment SET entry_id = '$entryOfPayment', posted_by = '$other', posted_at = now(), " +
                    "updated_by = '$other', version = version + 1 WHERE id = '${p.lotPayment}'",
            ) != null,
        )
    }
}
