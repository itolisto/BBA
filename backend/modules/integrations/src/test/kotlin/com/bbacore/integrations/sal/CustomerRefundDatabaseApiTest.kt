package com.bbacore.integrations.sal

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.Connection
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * BR-SAL-051, BR-SAL-052 (V344 T-REF part 5b): what the database refuses when a row is written by hand, even by the owner. Each case
 * changes one thing of a state the application made.
 */
class CustomerRefundDatabaseApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private class World(
        val r: RefundDesk,
        val d: RefundDocDesk,
        val sale: String,
        val receipt: String,
        val note: String,
    ) {
        val c = r.c

        fun column(
            name: String,
            id: String,
        ): String =
            c
                .query("SELECT $name AS v FROM customer_refund WHERE id = ?::uuid", id)
                .single()["v"]
                .toString()
    }

    /** A sale of 100 000 paid by a confirmed cheque, then a note of 30 000. */
    private fun world(): World {
        val c = company()
        val r = RefundDesk(c) { p -> signedIn(c.tenant, *p) }
        val d = RefundDocDesk(c) { p -> signedIn(c.tenant, *p) }
        val sale = r.sale()
        val receipt = r.returns.cheque(listOf(sale to 100_000L))
        d.confirmer
            .post("$RECEIPTS/$receipt/confirm-cheque", """{"fundsReleasedOn":"${c.today()}"}""", ifMatch(r.returns.version(receipt)))
            .andExpect(status().isOk)
        val note = r.noted(sale, 30_000)
        return World(r, d, sale, receipt, note)
    }

    private fun World.refused(
        needle: String,
        vararg sql: String,
    ) {
        val message = c.ownerError(*sql)
        assertNotNull(message, "accepted: ${sql.joinToString()}")
        assertTrue(message!!.contains(needle), "refused otherwise: $message")
    }

    /** A step by [actor] on the refund's round, as the engine writes it. */
    private fun World.step(
        id: String,
        kind: String,
        actor: Any,
    ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
        "VALUES ('${c.tenant}', '${column("current_round_id", id)}', '$kind', '$actor', now())"

    private fun World.post(
        id: String,
        actor: Any,
    ) = "UPDATE customer_refund SET status = 'CONTABILIZADO', entry_id = (SELECT entry_id FROM sale WHERE id = '$sale'), " +
        "approved_by = '$actor', approved_at = '2026-11-26T18:00:00Z', updated_at = '2026-11-26T18:00:00Z', updated_by = '$actor', " +
        "version = version + 1 WHERE id = '$id'"

    private fun World.void(
        id: String,
        actor: Any,
    ) = "UPDATE customer_refund SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$actor', " +
        "updated_at = now(), updated_by = '$actor', version = version + 1 WHERE id = '$id'"

    /** An owner transaction of the company at [level], rolled back unless [block] commits it. */
    private fun <T> World.atIsolation(
        level: Int,
        block: (Connection) -> T,
    ): T =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.transactionIsolation = level
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, c.tenant.toString())
                    it.execute()
                }
                block(connection)
            } finally {
                connection.rollback()
            }
        }

    /** The message with which [connection]'s transaction refuses [sql] and its commit, or null when it commits. */
    private fun refusal(
        connection: Connection,
        vararg sql: String,
    ): String? =
        try {
            connection.createStatement().use { st -> sql.forEach { st.execute(it) } }
            connection.commit()
            null
        } catch (e: SQLException) {
            e.message
        }

    /**
     * A race with a fixed interleaving: an owner transaction holds the sale's row; each of [requests] starts once the one before it
     * waits for a lock (seen in `pg_locks`, before the 5 s lock timeout of `bba_app`); then the holder commits and they go on in
     * the order they queued. Answers their results in that order.
     */
    private fun World.queuedOnSale(vararg requests: () -> ResultActions): List<ResultActions> {
        val pool = Executors.newFixedThreadPool(requests.size)
        try {
            return atIsolation(Connection.TRANSACTION_READ_COMMITTED) { connection ->
                connection.createStatement().use { it.execute("SELECT id FROM sale WHERE id = '$sale' FOR NO KEY UPDATE") }

                fun waiting(): Int =
                    connection.createStatement().use { st ->
                        st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted").use { rows ->
                            rows.next()
                            rows.getInt(1)
                        }
                    }
                val futures =
                    requests.map { request ->
                        val before = waiting()
                        val started = CountDownLatch(1)
                        val future =
                            pool.submit<ResultActions> {
                                started.countDown()
                                request()
                            }
                        started.await()
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                        while (waiting() <= before) {
                            check(!future.isDone && System.nanoTime() < deadline) { "the request never waited for the sale's lock" }
                            Thread.sleep(10)
                        }
                        future
                    }
                connection.commit()
                futures.map { it.get(60, TimeUnit.SECONDS) }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun ResultActions.httpStatus(): Int = andReturn().response.status

    @Test
    fun `TC-SAL-067-20 a hand-made approval is refused`() {
        val w = world()
        val id = w.d.prepared(w.sale, 30_000)
        val preparer = w.column("created_by", id)
        val confirmer = w.c.query("SELECT funds_confirmed_by FROM receipt WHERE id = ?::uuid", w.receipt).single()["funds_confirmed_by"]!!
        val third = UUID.randomUUID()
        // By its preparer, by who confirmed its cheque, and with no approved round at all.
        w.refused("BR-APR-002", w.step(id, "APPROVE", third), w.post(id, preparer))
        w.refused("BR-SAL-053", w.step(id, "APPROVE", confirmer), w.post(id, confirmer))
        w.refused("BR-SAL-053", w.post(id, third))
        // Approved by a third person but with no entry of its own and no movement: refused at commit.
        w.refused("BR-SAL-05", w.step(id, "APPROVE", third), w.post(id, third))
        // Its round approved and the refund left pending.
        w.refused("only with it", w.step(id, "APPROVE", third))
        w.refused("BR-SAL-051", w.step(id, "WITHDRAW", preparer))
        // A rejection that also changes the amount.
        w.refused(
            "only the status",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
                "VALUES ('${w.c.tenant}', '${w.column("current_round_id", id)}', 'REJECT', '$third', now(), 'x')",
            "UPDATE customer_refund SET status = 'RECHAZADO', rejection_reason = 'x', amount = 1, updated_at = now(), " +
                "updated_by = '$third', version = version + 1 WHERE id = '$id'",
        )
        w.refused("is not a change", "UPDATE customer_refund SET status = 'ANULADO', version = version + 1 WHERE id = '$id'")
        w.refused("delete", "DELETE FROM customer_refund WHERE id = '$id'")
        assertEquals("42501", w.c.asApp("UPDATE customer_refund SET amount = 1 WHERE id = '$id'"))
        assertEquals("PENDIENTE", w.d.status(id))
    }

    @Test
    fun `TC-SAL-067-21 a hand-made refund above what is owed, or before the money, is refused`() {
        val w = world()
        val id = w.d.prepared(w.sale, 20_000)
        val user = w.column("created_by", id)

        fun insert(
            amount: Long,
            date: String = "2026-11-26",
        ): Array<String> {
            val refund = UUID.randomUUID()
            val round = UUID.randomUUID()
            return arrayOf(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '${w.c.tenant}', 'CUSTOMER_REFUND', '$refund', 1, now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${w.c.tenant}', '$round', 'SUBMIT', '$user', now())",
                "INSERT INTO customer_refund (id, tenant_id, number, customer_id, sale_id, amount, refund_date, method, " +
                    "bank_account_id, bank_ledger_account_id, reference, payable_account_id, payee_name, current_round_id, created_at, " +
                    "created_by, updated_at, updated_by) SELECT '$refund', tenant_id, 'RCL-2026-000099', customer_id, sale_id, $amount, " +
                    "'$date', method, bank_account_id, bank_ledger_account_id, 'H-1', payable_account_id, payee_name, '$round', " +
                    "'2026-11-26T18:00:00Z', created_by, '2026-11-26T18:00:00Z', created_by FROM customer_refund WHERE id = '$id'",
            )
        }
        // 20 000 pending of 30 000 owed: 10 001 is too much; 10 000 passes the amount and stops at the missing bank reference.
        w.refused("more than the sale's confirmed money", *insert(10_001))
        w.refused("BR-TRE-018", *insert(10_000))
        w.refused("funds were released", *insert(1_000, date = "2026-11-25"))
    }

    @Test
    fun `TC-SAL-067-22 a hand-made movement or entry of a refund is refused`() {
        val w = world()
        val id = w.d.prepared(w.sale, 30_000)
        val movement =
            "INSERT INTO customer_refund_movement (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type, " +
                "document_id, entry_id, event_date, created_at, created_by) SELECT gen_random_uuid(), s.tenant_id, s.id, s.customer_id, " +
                "'REEMBOLSO', -30000, m.account_id, 'CUSTOMER_REFUND', '%s', s.entry_id, '2026-11-26', now(), gen_random_uuid() " +
                "FROM sale s JOIN customer_refund_movement m ON m.sale_id = s.id WHERE s.id = '${w.sale}' LIMIT 1"
        w.refused("BR-SAL-051", movement.format(UUID.randomUUID()))
        w.refused("BR-SAL-051", movement.format(id))
        assertEquals("PENDIENTE", w.d.status(id))
    }

    @Test
    fun `TC-SAL-067-23 a posted refund is voided by a third person only, with its reversal`() {
        val w = world()
        val id = w.d.prepared(w.sale, 30_000)
        w.d.approved(id)
        w.refused("BR-APR-007", w.void(id, w.column("created_by", id)))
        w.refused("BR-APR-007", w.void(id, w.column("approved_by", id)))
        // A third person, but with no reversal, movement nor released reference: refused at commit.
        w.refused("BR-TRE-018", w.void(id, UUID.randomUUID()))
        assertEquals("CONTABILIZADO", w.d.status(id))
    }

    @Test
    fun `TC-SAL-067-24 the holds bind every writer`() {
        val w = world()
        val cash = w.r.sale()
        val abonoSale = cash
        w.r.paid(abonoSale, 70_000)
        val abono = w.r.abono(abonoSale, 30_000)
        w.r.noted(abonoSale, 30_000)
        w.d.prepared(w.sale, 30_000)
        w.d.prepared(abonoSale, 30_000)
        val user = UUID.randomUUID()
        val trace = "updated_at = now(), updated_by = '$user', version = version + 1"
        w.refused(
            "BR-SAL-052",
            "UPDATE receipt SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '$user', $trace " +
                "WHERE id = '${w.receipt}'",
        )
        w.refused(
            "BR-SAL-052",
            "UPDATE receipt SET funds_released_on = NULL, funds_confirmed_at = NULL, funds_confirmed_by = NULL, $trace " +
                "WHERE id = '${w.receipt}'",
        )
        w.refused(
            "BR-SAL-052",
            "UPDATE customer_note SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = '$user', $trace " +
                "WHERE id = '$abono'",
        )
        w.refused(
            "BR-SAL-052",
            "UPDATE sale_note SET fel_status = 'ANULACION_PENDIENTE', void_reason = 'x', void_requested_at = now(), " +
                "void_requested_by = '$user', $trace WHERE id = '${w.note}'",
        )
        // Through the API the service asks first (TC-SAL-041-30).
        w.r.notes
            .void(w.note)
            .expectError(409, "SAL_HAS_REFUNDS")
        assertEquals("CERTIFICADO", w.r.notes.felStatus(w.note))
    }

    @Test
    fun `TC-SAL-067-25 the bank reference of a refund that holds it is not released by hand`() {
        val w = world()
        val release =
            "UPDATE bank_reference SET released_at = now(), released_by = '${UUID.randomUUID()}' WHERE released_at IS NULL " +
                "AND document_type = 'CUSTOMER_REFUND' AND document_id = "
        val id = w.d.prepared(w.sale, 10_000)
        w.refused("BR-TRE-018", "$release'$id'")
        w.d.approved(id)
        w.refused("BR-TRE-018", "$release'$id'")
        // A voided cheque keeps its number for good.
        val cheque = w.d.prepared(w.sale, 10_000, method = "CHEQUE")
        w.d.approved(cheque)
        w.d.void(cheque).andExpect(status().isOk)
        w.refused("BR-TRE-018", "$release'$cheque'")
        assertEquals(1L, w.d.claims(id))
        assertEquals(1L, w.d.claims(cheque))
    }

    @Test
    fun `TC-SAL-067-26 the bank reference of a refund is the one the refund names`() {
        val w = world()
        val id = w.d.prepared(w.sale, 30_000)
        val own = "document_type = 'CUSTOMER_REFUND' AND document_id = '$id'"
        w.refused(
            "BR-TRE-018",
            "UPDATE bank_reference SET released_at = now(), released_by = '${UUID.randomUUID()}' WHERE $own",
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id) " +
                "SELECT gen_random_uuid(), tenant_id, bank_account_id, voucher_kind, 'OTRA', document_type, document_id " +
                "FROM bank_reference WHERE $own",
        )

        // A second claim beside its own, while it is pending and once it is posted; and one that names no refund.
        fun added(document: String) =
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id) " +
                "SELECT gen_random_uuid(), tenant_id, bank_account_id, voucher_kind, 'SEGUNDA', document_type, $document " +
                "FROM bank_reference WHERE $own"
        w.refused("BR-TRE-018", added("document_id"))
        w.d.approved(id)
        w.refused("BR-TRE-018", added("document_id"))
        w.refused("BR-JRN-014", added("gen_random_uuid()"))
        assertEquals(1L, w.d.claims(id))
    }

    @Test
    fun `TC-SAL-067-27 a refund is prepared, approved, voided and held only in a read committed transaction`() {
        val w = world()
        val user = UUID.randomUUID()
        val unconfirm =
            "UPDATE receipt SET funds_released_on = NULL, funds_confirmed_at = NULL, funds_confirmed_by = NULL, " +
                "updated_at = now(), updated_by = '$user', version = version + 1 WHERE id = '${w.receipt}'"
        // A snapshot taken before the refund is prepared does not see it: the confirmation would go from under it.
        lateinit var id: String
        w.atIsolation(Connection.TRANSACTION_REPEATABLE_READ) { connection ->
            connection.createStatement().use { it.execute("SELECT count(*) FROM customer_refund") }
            id = w.d.prepared(w.sale, 30_000)
            val message = refusal(connection, unconfirm)
            assertTrue(message?.contains("READ COMMITTED") == true, "refused otherwise: $message")
        }
        val preparer = w.column("created_by", id)
        for (level in listOf(Connection.TRANSACTION_REPEATABLE_READ, Connection.TRANSACTION_SERIALIZABLE)) {
            w.atIsolation(level) { connection ->
                val message = refusal(connection, w.step(id, "APPROVE", user), w.post(id, user))
                assertTrue(message?.contains("READ COMMITTED") == true, "refused otherwise: $message")
            }
            w.atIsolation(level) { connection ->
                val round = UUID.randomUUID()
                val refund = UUID.randomUUID()
                val message =
                    refusal(
                        connection,
                        "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                            "VALUES ('$round', '${w.c.tenant}', 'CUSTOMER_REFUND', '$refund', 1, now())",
                        "INSERT INTO customer_refund (id, tenant_id, number, customer_id, sale_id, amount, refund_date, method, " +
                            "bank_account_id, bank_ledger_account_id, reference, payable_account_id, payee_name, current_round_id, " +
                            "created_by, updated_by) SELECT '$refund', tenant_id, 'RCL-2026-000099', customer_id, sale_id, 1, " +
                            "refund_date, method, bank_account_id, bank_ledger_account_id, 'H-9', payable_account_id, payee_name, " +
                            "'$round', '$preparer', '$preparer' FROM customer_refund WHERE id = '$id'",
                    )
                assertTrue(message?.contains("READ COMMITTED") == true, "refused otherwise: $message")
            }
        }
        assertEquals("PENDIENTE", w.d.status(id))
        w.d.approved(id)
        for (level in listOf(Connection.TRANSACTION_REPEATABLE_READ, Connection.TRANSACTION_SERIALIZABLE)) {
            w.atIsolation(level) { connection ->
                val message = refusal(connection, w.void(id, user))
                assertTrue(message?.contains("READ COMMITTED") == true, "refused otherwise: $message")
            }
        }
        assertEquals("CONTABILIZADO", w.d.status(id))
    }

    @Test
    fun `TC-SAL-067-28 the movement that gives a refund back is dated the day of the reversal`() {
        val w = world()
        val id = w.d.prepared(w.sale, 30_000)
        w.d.approved(id)
        w.d.void(id).andExpect(status().isOk)
        val own = "document_type = 'CUSTOMER_REFUND' AND document_id = '$id' AND kind = 'REEMBOLSO_ANULADO'"

        // The application's movement, taken out and written again dated [days] before; the owner alone can take it out.
        fun rewritten(days: Int): String? =
            w.atIsolation(Connection.TRANSACTION_READ_COMMITTED) { connection ->
                refusal(
                    connection,
                    "CREATE TEMPORARY TABLE given ON COMMIT DROP AS SELECT * FROM customer_refund_movement WHERE $own",
                    "ALTER TABLE customer_refund_movement DISABLE TRIGGER customer_refund_movement_no_delete_tg",
                    "DELETE FROM customer_refund_movement WHERE $own",
                    "ALTER TABLE customer_refund_movement ENABLE TRIGGER customer_refund_movement_no_delete_tg",
                    "UPDATE given SET event_date = event_date - $days",
                    "INSERT INTO customer_refund_movement SELECT * FROM given",
                )
            }
        val message = rewritten(days = 1)
        assertTrue(message?.contains("BR-SAL-051") == true, "refused otherwise: $message")
        // As the application dated it, the same rewrite passes.
        assertEquals(null, rewritten(days = 0))
    }

    @Test
    fun `TC-SAL-067-29 an approval and the return of its cheque, one after the other in either order`() {
        // The return first: it is a fact and is recorded, and the approval then finds nothing owed.
        val w = world()
        val id = w.d.prepared(w.sale, 30_000)
        w.d.approver.hashCode()
        w.r.returns.treasurer
            .hashCode()
        val version = w.d.version(id)
        val (returned, approval) =
            w.queuedOnSale({ w.r.returns.returnOf(w.receipt) }, { w.d.approve(id, version = version) })
        assertEquals(200, returned.httpStatus())
        assertEquals(422, approval.httpStatus())
        assertEquals("PENDIENTE", w.d.status(id))
        w.r.invariants("after the return and the refused approval")

        // The approval first: the refund is paid, and the return then moves what it paid back to the invoice's balance.
        val w2 = world()
        val id2 = w2.d.prepared(w2.sale, 30_000)
        w2.d.approver.hashCode()
        w2.r.returns.treasurer
            .hashCode()
        val version2 = w2.d.version(id2)
        val (approval2, returned2) =
            w2.queuedOnSale({ w2.d.approve(id2, version = version2) }, { w2.r.returns.returnOf(w2.receipt) })
        assertEquals(200, approval2.httpStatus())
        assertEquals(200, returned2.httpStatus())
        assertEquals("CONTABILIZADO", w2.d.status(id2))
        w2.r.invariants("after the approval and the return")
    }

    @Test
    fun `TC-SAL-067-30 an approval and the removal of its cheque's confirmation, in either order`() {
        for (removalFirst in listOf(true, false)) {
            val w = world()
            val id = w.d.prepared(w.sale, 30_000)
            w.d.approver.hashCode()
            w.d.confirmer.hashCode()
            val version = w.d.version(id)
            val receiptVersion = w.r.returns.version(w.receipt)
            val approve = { w.d.approve(id, version = version) }
            val remove = { w.d.confirmer.post("$RECEIPTS/${w.receipt}/unconfirm-cheque", null, ifMatch(receiptVersion)) }
            val answers = if (removalFirst) w.queuedOnSale(remove, approve) else w.queuedOnSale(approve, remove)
            val (approval, removal) = if (removalFirst) answers.reversed() else answers
            assertEquals(200, approval.httpStatus())
            // SAL_HAS_REFUNDS: a pending refund holds the confirmation as a posted one does.
            assertEquals(409, removal.httpStatus())
            assertEquals("CONTABILIZADO", w.d.status(id))
        }
    }

    @Test
    fun `TC-SAL-067-31 an approval and the cancellation of the sale's credit note, in either order`() {
        for (cancellationFirst in listOf(true, false)) {
            val w = world()
            val id = w.d.prepared(w.sale, 30_000)
            w.d.approver.hashCode()
            w.r.notes.voider
                .hashCode()
            val version = w.d.version(id)
            val noteVersion = w.r.notes.version(w.note)
            val approve = { w.d.approve(id, version = version) }
            val cancel = { w.r.notes.void(w.note, version = noteVersion) }
            val answers = if (cancellationFirst) w.queuedOnSale(cancel, approve) else w.queuedOnSale(approve, cancel)
            val (approval, cancellation) = if (cancellationFirst) answers.reversed() else answers
            assertEquals(200, approval.httpStatus())
            // Refused by the database: UC-SAL-041's service does not ask first yet (TC-SAL-067-24).
            assertTrue(cancellation.httpStatus() >= 400, "the note is not cancelled: ${cancellation.httpStatus()}")
            assertEquals("CERTIFICADO", w.r.notes.felStatus(w.note))
            assertEquals("CONTABILIZADO", w.d.status(id))
        }
    }
}
