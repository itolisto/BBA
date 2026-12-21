package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * The collections' tables and the loan's standing (`V20261219061000__aso_collections`, T-ASOC S5 stage 1) broken at the database, as the owner
 * role, where the application's own checks do not reach: the payments (their chain of standings, the split by instalment, interest first and
 * oldest first, the plan after an extra capital payment, the void by another person), the loan's moves VIGENTE -> VIGENTE and PAGADO and the
 * standing's agreement at commit, a disbursement's void with a payment, the lot (its insert, its return, its application, its cancellation by
 * one person and decision by another), the exceptions (their request, their decision by another person, by the credit's route), isolation and
 * grants. Every person here is invented; the fixture is the disbursement test's, with the plan of an equal-capital loan of three instalments.
 */
class AssociationCollectionsDatabaseTest : AbstractApiTest() {
    private inner class Org(
        val tenant: UUID = TestTenants.create(),
    ) {
        val creator = UUID.randomUUID().toString()
        val analyst = UUID.randomUUID().toString()
        val approver = UUID.randomUUID().toString()
        val uploader = UUID.randomUUID().toString()

        /** The release's two signers. */
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()

        /** The treasurer who records the disbursements, and another person who voids them. */
        val recorder = UUID.randomUUID().toString()
        val voider = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        val bank = UUID.randomUUID().toString()
        val accounts: Map<String, UUID> = LedgerSeed.ownChart(tenant)
        private var sequence = 0
        private var entries = 0

        init {
            LedgerSeed.openYear(tenant, 2026)
            exec("INSERT INTO association_settings (tenant_id) VALUES ('$tenant')")
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, " +
                    "hired_on, affiliated_on, created_by) " +
                    "VALUES ('$member', '$tenant', 'ASO-$NUM_YEAR-000001', 'E-1', 'Asociado demo 1', 'ACTIVO', '2019-01-10', '2020-02-15', '$creator')",
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id) " +
                    "VALUES ('$bank', '$tenant', 'Cuenta de prueba', 'Banco de prueba', 'MONETARIA', '1000000001', '${account(
                        "1110101",
                    )}')",
            )
        }

        fun account(code: String): UUID = accounts.getValue(code)

        fun exec(vararg sql: String) =
            TestTenants.asOwner(tenant) { c ->
                c.createStatement().use { st ->
                    sql.forEach { s ->
                        runCatching { st.execute(s) }.onFailure { e ->
                            throw IllegalStateException(
                                "SQL: " + s.take(300) + " :: " + e.message,
                                e,
                            )
                        }
                    }
                }
            }

        /** Runs in a transaction rolled back after the statements: what the guards and checks refuse at once. */
        fun refused(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

        /** Runs and commits: what the deferred checks refuse at commit (answers the message, the work discarded) or null. */
        fun committed(vararg sql: String): String? = runCatching { exec(*sql) }.exceptionOrNull()?.message

        fun text(sql: String): String =
            TestTenants
                .query(tenant, sql)
                .single()
                .values
                .single() as String

        fun count(sql: String): Long =
            TestTenants
                .query(tenant, sql)
                .single()
                .values
                .single() as Long

        fun number() = "SC-$NUM_YEAR-" + (++sequence).toString().padStart(6, '0')

        fun hash(seed: Int) =
            seed
                .toString(16)
                .padStart(64, 'a')
                .takeLast(64)
                .replace('g', 'a')

        fun up(
            id: String,
            set: String,
            version: Int,
            by: String,
            at: String = "2026-12-18T12:00:00Z",
        ) = "UPDATE association_loan SET $set, version = $version, updated_by = '$by', updated_at = '$at' WHERE id = '$id'"

        fun step(
            round: String,
            kind: String,
            actor: String,
        ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
            "VALUES ('$tenant', '$round', '$kind', '$actor', now(), NULL)"

        fun round(
            id: String,
            type: String,
            loan: String,
        ) = "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
            "VALUES ('$id', '$tenant', '$type', '$loan', 1, now())"

        private fun plan(
            loan: String,
            number: Int,
            due: String,
            opening: Long,
            interest: Long,
            capital: Long,
            closing: Long,
        ) = "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, " +
            "capital, payment, closing, created_by) " +
            "VALUES ('$tenant', '$loan', $number, '$due', $opening, $interest, $capital, ${interest + capital}, $closing, '$creator')"

        /** The member's bank details, set by the creator and (when [verified]) verified by another person. */
        fun bankDetails(verified: Boolean) {
            exec(
                "UPDATE association_member SET bank_code = 'BANCO_PRUEBA', bank_name = 'Banco de prueba', bank_account_type = 'AHORRO', " +
                    "bank_account_number = '1234567890', updated_by = '$creator', version = version + 1 WHERE id = '$member'",
            )
            if (verified) {
                exec(
                    "UPDATE association_member SET bank_verified_by = '$approver', bank_verified_at = now(), updated_by = '$approver', " +
                        "version = version + 1 WHERE id = '$member'",
                )
            }
        }

        /** A loan AUTORIZADO (version 6) by two signatures of two seats: the order SD-nnnnnn, the payee's fingerprint all `b`. */
        fun authorised(seed: Int): String {
            val loan = UUID.randomUUID().toString()
            val credit = UUID.randomUUID().toString()
            val release = UUID.randomUUID().toString()
            val file = UUID.randomUUID().toString()
            val contract = "CT-$NUM_YEAR-%06d".format(seed)
            exec(
                "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, band," +
                    "policy, method, term_months, " +
                    "overrides, disbursement_date, purpose, created_by, updated_by) VALUES ('$loan', '$tenant'," +
                    "'${number()}', '$member', " +
                    "'EXTRAFINANCIAMIENTO', 300000, 1200, 'HASTA_100K', 'TARIFARIO', 'CAPITAL_UNIFORME', 3, '[]'::jsonb, " +
                    "'2026-12-20', 'Compra', " +
                    "'$creator', '$creator')",
                round(credit, "ASOC_CREDIT", loan),
                step(credit, "SUBMIT", analyst),
                step(credit, "EDIT", creator),
                up(
                    loan,
                    "status = 'EN_APROBACION', request_reference = 'SOL-$contract', analysis_result = 'FAVORABLE'," +
                        "analysis_text = 'Cumple', " +
                        "analyst_id = '$analyst', member_fingerprint = '${"a".repeat(64)}', credit_round_id = '$credit'",
                    2,
                    analyst,
                ),
                step(credit, "APPROVE", approver),
                plan(loan, 1, "2027-01-20", 300_000, 3_000, 100_000, 200_000),
                plan(loan, 2, "2027-02-20", 200_000, 2_000, 100_000, 100_000),
                plan(loan, 3, "2027-03-20", 100_000, 1_000, 100_000, 0),
                up(
                    loan,
                    "status = 'APROBADO', approved_by = '$approver', approved_at = now(), approval_route = 'GERENCIA', contract_number = '$contract'",
                    3,
                    approver,
                ),
                up(
                    loan,
                    "promissory_number = 'PG-$NUM_YEAR-${contract.takeLast(
                        6,
                    )}', promissory_issue_place = 'Ciudad', promissory_payment_place = 'Ciudad', " +
                        "promissory_issued_on = '2026-12-15', promissory_issued_by = '$approver'",
                    4,
                    approver,
                ),
                "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, status, " +
                    "expires_at, created_by) VALUES ('$file', '$tenant', '${UUID.randomUUID()}', 'pagare-copia'," +
                    "'association-promissory-note', " +
                    "'$loan', 't/$tenant/association-promissory-note/$loan/$file', 'application/pdf', 1000, 'PENDING', now() + interval '15 minutes', '$uploader')",
                "UPDATE stored_file SET status = 'ATTACHED', version = 2, updated_at = now() WHERE id = '$file'",
                round(release, "ASOC_RELEASE", loan),
                step(release, "SUBMIT", uploader),
                step(release, "EDIT", creator),
                step(release, "EDIT", analyst),
                step(release, "EDIT", approver),
                up(
                    loan,
                    "status = 'EN_LIBERACION', promissory_file_id = '$file', promissory_sha256 = '${hash(
                        seed,
                    )}', promissory_uploaded_by = '$uploader', " +
                        "promissory_uploaded_at = '2026-12-18T12:00:00Z', signed_on = '2026-12-17'," +
                        "contract_signed_reference = 'FIRMA-$seed', " +
                        "release_round_id = '$release'",
                    5,
                    uploader,
                ),
                signature(loan, release, "PRESIDENCIA", first, "2026-12-18T13:00:00Z"),
                step(release, "VALIDATE", first),
                signature(loan, release, "TESORERIA", second, "2026-12-18T14:00:00Z"),
                step(release, "APPROVE", second),
                up(
                    loan,
                    "status = 'AUTORIZADO', loan_number = 'PR-$NUM_YEAR-${"%06d".format(
                        seed,
                    )}', order_number = 'SD-$NUM_YEAR-${"%06d".format(seed)}', " +
                        "payee_fingerprint = '${"b".repeat(64)}', released_at = '2026-12-18T14:00:00Z'",
                    6,
                    second,
                    at = "2026-12-18T14:00:00Z",
                ),
            )
            return loan
        }

        private fun signature(
            loan: String,
            round: String,
            seat: String,
            signer: String,
            at: String,
        ) = "INSERT INTO association_release_signature (tenant_id, loan_id, round_id, seat, signer, signed_at) " +
            "VALUES ('$tenant', '$loan', '$round', '$seat', '$signer', '$at')"

        /** The posted EG of a disbursement: its number's counter, the entry and its two lines. */
        fun entry(
            disbursement: String,
            number: Int,
            by: String,
            amount: Long = 300_000,
            debit: UUID = account("112"),
            credit: UUID = account("1110101"),
            date: String = "2026-12-20",
            reference: String = "DS-$NUM_YEAR-%06d".format(number),
            origin: String = "ASSOCIATION",
            lines: Int = 2,
        ): List<String> =
            listOf(
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$tenant', 'EG', 2026, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, document_date, period_id, status, currency, " +
                    "total, line_count, reference, created_at, created_by, updated_at, updated_by, document_type, document_id, " +
                    "document_purpose) SELECT '${entryId(disbursement)}', '$tenant', 'EG-2026-' || lpad(last_value::text, 6, '0'), 'EG', " +
                    "'$origin', '$date', '$date', (SELECT id FROM accounting_period WHERE tenant_id = '$tenant' AND year = 2026 AND " +
                    "month = 12), 'POSTED', 'GTQ', $amount, $lines, '$reference', now(), '$by', now(), '$by', " +
                    "'ASSOCIATION_DISBURSEMENT', '$disbursement'," +
                    "'MAIN' FROM number_sequence WHERE tenant_id = '$tenant' AND type = 'EG' " +
                    "AND year = 2026",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                    "VALUES ('$tenant', '${entryId(disbursement)}', 1, '$debit', $amount, 0)",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                    "VALUES ('$tenant', '${entryId(disbursement)}', 2, '$credit', 0, $amount)",
            )

        private val entryIds = mutableMapOf<String, String>()

        fun entryId(disbursement: String) = entryIds.getOrPut(disbursement) { UUID.randomUUID().toString() }

        fun claim(
            disbursement: String,
            kind: String,
            reference: String,
        ) = "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key," +
            "document_type, document_id, created_by) " +
            "VALUES ('${UUID.randomUUID()}', '$tenant', '$bank', '$kind', '$reference', 'ASSOCIATION_DISBURSEMENT', '$disbursement', '$recorder')"

        fun row(
            disbursement: String,
            loan: String,
            number: Int,
            by: String = recorder,
            method: String = "CHEQUE",
            reference: String = "CH-$number",
            date: String = "2026-12-20",
            amount: Long = 300_000,
            receivable: UUID = account("112"),
            payee: String = "b".repeat(64),
            bankAccount: String = bank,
            at: String = "2026-12-20T15:00:00Z",
        ) = "INSERT INTO association_disbursement (id, tenant_id, number, loan_id, bank_account_id, method," +
            "reference, disbursement_date, " +
            "amount, receivable_account_id, payee_fingerprint, entry_id, status, created_at, created_by," +
            "updated_at, updated_by) VALUES " +
            "('$disbursement', '$tenant', 'DS-$NUM_YEAR-${"%06d".format(
                number,
            )}', '$loan', '$bankAccount', '$method', '$reference', '$date', $amount, '$receivable', " +
            "'$payee', '${entryId(disbursement)}', 'REGISTRADO', '$at', '$by', '$at', '$by')"

        fun vigente(
            loan: String,
            by: String = recorder,
            set: String = "balance = 300000, interest_due = 0, arrears = 0",
            version: Int = 7,
        ) = up(loan, "status = 'VIGENTE', $set", version, by, at = "2026-12-20T15:00:00Z")

        /** A whole disbursement of the loan: the entry, the claim, the row and the loan's move to VIGENTE. Answers (id, statements). */
        fun disburse(
            loan: String,
            number: Int,
            by: String = recorder,
            method: String = "CHEQUE",
        ): Pair<String, List<String>> {
            val id = UUID.randomUUID().toString()
            return id to
                (
                    entry(id, number, by) +
                        listOf(
                            claim(id, method, "R-$number"),
                            row(id, loan, number, by = by, method = method, reference = "R-$number"),
                            vigente(loan, by = by),
                        )
                )
        }

        /** The void of a live disbursement by [by]: the reversal, the entry voided, the claim of a transfer released, the loan back. */
        fun voidIt(
            disbursement: String,
            loan: String,
            by: String = voider,
            release: Boolean = false,
            loanSet: String = "status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL",
            entry: String = entryId(disbursement),
        ): List<String> {
            val reversal = UUID.randomUUID().toString()
            return listOf(
                "UPDATE association_disbursement SET status = 'ANULADO', void_reason = 'Error', voided_at = now(), voided_by = '$by', " +
                    "updated_by = '$by', updated_at = now(), version = version + 1 WHERE id = '$disbursement'",
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('$tenant', 'RV', 2026, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status," +
                    "currency, total, line_count, " +
                    "reference, reversal_of, created_at, created_by, updated_at, updated_by) SELECT '$reversal', e.tenant_id, " +
                    "'RV-2026-' || lpad(s.last_value::text, 6, '0'), 'RV', 'REVERSAL', e.entry_date, e.period_id," +
                    "'POSTED', 'GTQ', e.total, " +
                    "e.line_count, e.number, e.id, now(), '$by', now(), '$by' FROM journal_entry e, number_sequence s " +
                    "WHERE e.id = '$entry' AND s.tenant_id = e.tenant_id AND s.type = 'RV' AND s.year = 2026",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, '$reversal', " +
                    "line_no, account_id, credit, debit FROM journal_entry_line WHERE entry_id = '$entry'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'Error', reversed_by = '$reversal', version = version + 1 " +
                    "WHERE id = '$entry'",
            ) +
                (
                    if (release) {
                        listOf(
                            "UPDATE bank_reference SET released_at = now(), released_by = '$by' WHERE document_id = '$disbursement' " +
                                "AND released_at IS NULL",
                        )
                    } else {
                        emptyList()
                    }
                ) + up(loan, loanSet, 8, by, at = "2026-12-21T12:00:00Z")
        }
    }

    private fun Org.bad(
        text: String,
        vararg sql: String,
    ) {
        val answer = refused(*sql)
        assertTrue(answer != null && answer.contains(text), "expected '$text' for ${sql.last()}, got $answer")
    }

    private fun Org.badAtCommit(
        text: String,
        vararg sql: String,
    ) {
        val answer = committed(*sql)
        assertTrue(answer != null && answer.contains(text), "expected '$text' at commit, got $answer")
    }

    // ---- What S5 stage 1 adds ------------------------------------------------------------------------------------------------------

    /** One payment of a loan with the standing before and after it: the defaults are the loan's first instalment paid whole. */
    private data class Pay(
        val number: Int,
        val seq: Int,
        val id: String = UUID.randomUUID().toString(),
        val kind: String = "CUOTA",
        val paidOn: String = "2027-01-20",
        val reference: String = "COB-$number",
        val instalment: Int? = 1,
        val takenInterest: Long = 3_000,
        val takenCapital: Long = 100_000,
        val planned: Long = 103_000,
        val requested: Long = planned,
        val amount: Long = 103_000,
        val interest: Long = 3_000,
        val capital: Long = 100_000,
        val reason: String? = null,
        val lines: String = """[{"instalment":1,"interest":3000,"capital":100000}]""",
        val bb: Long = 300_000,
        val idb: Long = 0,
        val ab: Long = 0,
        val tb: Int = 0,
        val ba: Long = 200_000,
        val ida: Long = 0,
        val aa: Long = 0,
        val ta: Int = 1,
        val carry: String = "[]",
        val by: String? = null,
        val lot: String? = null,
        val exception: String? = null,
        val at: String = "$paidOn" + "T15:00:00Z",
    )

    private fun Org.payRow(
        loan: String,
        p: Pay,
    ): String {
        val by = p.by ?: recorder

        fun txt(v: String?) = if (v == null) "NULL" else "'$v'"
        return "INSERT INTO association_loan_payment (id, tenant_id, number, loan_id, seq, kind, lot_id, exception_id, " +
            "paid_on, reference, " +
            "instalment, taken_interest, taken_capital, planned, requested, amount, interest, capital, reason, lines, balance_before, " +
            "interest_due_before, arrears_before, taken_before, balance_after, interest_due_after, arrears_after, " +
            "taken_after, carry_after, " +
            "status, created_at, created_by, updated_at, updated_by) VALUES ('${p.id}', '$tenant', 'CB-$NUM_YEAR-${"%06d".format(
                p.number,
            )}', '$loan', " +
            "${p.seq}, '${p.kind}', ${txt(p.lot)}, ${txt(p.exception)}, '${p.paidOn}', '${p.reference}', ${p.instalment ?: "NULL"}, " +
            "${p.takenInterest}, ${p.takenCapital}, ${p.planned}, ${p.requested}, ${p.amount}, ${p.interest}, ${p.capital}, ${txt(
                p.reason,
            )}, " +
            "'${p.lines}'::jsonb, ${p.bb}, ${p.idb}, ${p.ab}, ${p.tb}, ${p.ba}, ${p.ida}, ${p.aa}, ${p.ta}, '${p.carry}'::jsonb, " +
            "'REGISTRADO', '${p.at}', '$by', '${p.at}', '$by')"
    }

    /** The loan's own move that follows a payment (or its void): the standing, the counters, PAGADO at zero. */
    private fun Org.settle(
        loan: String,
        count: Int,
        balance: Long,
        due: Long,
        arrears: Long,
        taken: Int,
        by: String = recorder,
        at: String = "2027-01-20T15:00:00Z",
        status: String = if (balance == 0L && due == 0L) "PAGADO" else "VIGENTE",
    ) = "UPDATE association_loan SET status = '$status', balance = $balance, interest_due = $due, arrears = $arrears, " +
        "payments_applied = $count, instalments_taken = $taken, version = version + 1, updated_by = '$by', updated_at = '$at' WHERE id = '$loan'"

    private fun Org.whole(
        loan: String,
        p: Pay,
        count: Int,
    ): List<String> = listOf(payRow(loan, p), settle(loan, count, p.ba, p.ida, p.aa, p.ta, by = p.by ?: recorder, at = p.at))

    /** The void of a manual payment by [by] and the loan's return to [standing] (balance, due, arrears, taken, count). */
    private fun Org.voidPay(
        loan: String,
        p: Pay,
        standing: List<Long>,
        by: String = voider,
        at: String = "2027-01-25T12:00:00Z",
    ): List<String> =
        listOf(
            "UPDATE association_loan_payment SET status = 'ANULADO', void_reason = 'Error', voided_at = '$at', voided_by = '$by', " +
                "updated_by = '$by', updated_at = '$at', version = version + 1 WHERE id = '${p.id}'",
            settle(loan, standing[4].toInt(), standing[0], standing[1], standing[2], standing[3].toInt(), by = by, at = at),
        )

    private val partialFirst =
        Pay(
            number = 1,
            seq = 1,
            amount = 60_000,
            interest = 3_000,
            capital = 57_000,
            reason = "Descuento parcial",
            lines = """[{"instalment":1,"interest":3000,"capital":57000}]""",
            ba = 243_000,
            aa = 43_000,
            carry = """[{"instalment":1,"dueOn":"2027-01-20","interest":0,"capital":43000}]""",
        )

    private fun secondAfterPartial(seq: Int = 2) =
        Pay(
            number = 2,
            seq = seq,
            paidOn = "2027-02-20",
            instalment = 2,
            takenInterest = 2_000,
            planned = 102_000,
            amount = 102_000,
            interest = 2_000,
            lines = """[{"instalment":1,"interest":0,"capital":43000},{"instalment":2,"interest":2000,"capital":57000}]""",
            bb = 243_000,
            ab = 43_000,
            tb = 1,
            ba = 143_000,
            aa = 43_000,
            ta = 2,
            carry = """[{"instalment":2,"dueOn":"2027-02-20","interest":0,"capital":43000}]""",
        )

    private fun secondFull(seq: Int = 2) =
        Pay(
            number = 2,
            seq = seq,
            paidOn = "2027-02-20",
            instalment = 2,
            takenInterest = 2_000,
            planned = 102_000,
            amount = 102_000,
            interest = 2_000,
            lines = """[{"instalment":2,"interest":2000,"capital":100000}]""",
            bb = 200_000,
            tb = 1,
            ba = 100_000,
            ta = 2,
        )

    private fun thirdFull() =
        Pay(
            number = 3,
            seq = 3,
            paidOn = "2027-03-20",
            instalment = 3,
            takenInterest = 1_000,
            planned = 101_000,
            amount = 101_000,
            interest = 1_000,
            lines = """[{"instalment":3,"interest":1000,"capital":100000}]""",
            bb = 100_000,
            tb = 2,
            ba = 0,
            ta = 3,
        )

    private fun extra(
        number: Int,
        seq: Int,
        amount: Long,
        balance: Long = 200_000,
        taken: Int = 1,
    ) = Pay(
        number = number,
        seq = seq,
        kind = "ABONO_CAPITAL",
        paidOn = "2027-01-25",
        instalment = null,
        takenInterest = 0,
        takenCapital = 0,
        planned = 0,
        amount = amount,
        interest = 0,
        capital = amount,
        lines = """[{"instalment":null,"interest":0,"capital":$amount}]""",
        bb = balance,
        tb = taken,
        ba = balance - amount,
        ta = taken,
        reference = "ABO-$number",
    )

    private fun Org.revision(
        loan: String,
        payment: String,
        number: Int,
        due: String,
        opening: Long,
        interest: Long,
        payment2: Long,
    ) = "INSERT INTO association_loan_plan_revision (tenant_id, loan_id, payment_id, number, due_on, opening, interest, " +
        "capital, payment, " +
        "closing, created_by) VALUES ('$tenant', '$loan', '$payment', $number, '$due', $opening, $interest, ${payment2 - interest}, " +
        "$payment2, ${opening + interest - payment2}, '$recorder')"

    /** A VIGENTE loan (CAPITAL_UNIFORME, 3 instalments of 100 000 capital) and its first disbursement. */
    private fun Org.live(seed: Int): String {
        val loan = authorised(seed)
        exec(*disburse(loan, seed).second.toTypedArray())
        return loan
    }

    @Test
    fun `TC-ASO-069-10 the database writes a payment only for a VIGENTE loan, from the standing the last payment left, in its shape`() {
        val org = Org()
        val loan = org.live(1)
        val p1 = Pay(number = 1, seq = 1)
        assertNull(org.refused(org.payRow(loan, p1)))
        // The shape of each kind and the split.
        org.bad("association_payment_kind_shape_ck", org.payRow(loan, p1.copy(amount = 103_001)))
        org.bad("association_payment_kind_shape_ck", org.payRow(loan, p1.copy(lot = UUID.randomUUID().toString())))
        org.bad("it takes the loan's next instalment", org.payRow(loan, p1.copy(instalment = null)))
        // A payment of zero is a lot's alone (BR-ASO-026): the table's check refuses it for every other kind, whatever else the guard says.
        org.exec("ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_guard_tg")
        try {
            for (kind in listOf("CUOTA", "RECUPERACION", "ABONO_CAPITAL")) {
                val zero = p1.copy(kind = kind, amount = 0, interest = 0, capital = 0, lines = "[]")
                val message = org.refused(org.payRow(loan, zero))
                assertTrue(message != null && message.contains("association_payment_amount_ck"), "$kind: $message")
            }
        } finally {
            org.exec("ALTER TABLE association_loan_payment ENABLE TRIGGER association_loan_payment_guard_tg")
        }
        org.bad("association_payment_reason_shape_ck", org.payRow(loan, p1.copy(reason = "Sin motivo real")))
        org.bad("association_payment_reason_shape_ck", org.payRow(loan, partialFirst.copy(reason = null)))
        org.bad("association_payment_reason_ck", org.payRow(loan, partialFirst.copy(reason = "no")))
        org.bad("association_payment_reference_ck", org.payRow(loan, p1.copy(reference = " COB")))
        // BR-ASO-023: capital is paid only once every owed interest is.
        org.bad(
            "association_payment_chain_ck",
            org.payRow(
                loan,
                p1.copy(
                    amount = 50_000,
                    interest = 2_000,
                    capital = 48_000,
                    reason = "Descuento parcial",
                    lines = """[{"instalment":1,"interest":2000,"capital":48000}]""",
                    ba = 252_000,
                    ida = 1_000,
                    aa = 53_000,
                    carry = """[{"instalment":1,"dueOn":"2027-01-20","interest":1000,"capital":52000}]""",
                ),
            ),
        )
        // The chain: seq, standing before, dates, the disbursement's reference.
        org.bad("it follows the loan's last live payment", org.payRow(loan, p1.copy(seq = 2)))
        org.bad("it follows the loan's last live payment", org.payRow(loan, p1.copy(bb = 299_999, ba = 199_999)))
        org.bad(
            "dated from the loan's last movement to today",
            org.payRow(loan, p1.copy(paidOn = "2026-12-19", at = "2027-01-20T15:00:00Z")),
        )
        org.bad(
            "dated from the loan's last movement to today",
            org.payRow(loan, p1.copy(paidOn = "2027-01-21", at = "2027-01-20T15:00:00Z")),
        )
        org.bad("not the loan's disbursement reference", org.payRow(loan, p1.copy(reference = "r-1")))
        // The instalment taken is the next one of the live plan.
        org.bad(
            "it takes the loan's next instalment, as the live plan has it",
            org.payRow(
                loan,
                p1.copy(
                    takenInterest = 3_001,
                    planned = 103_001,
                    amount = 103_001,
                    interest = 3_001,
                    requested = 103_001,
                    lines = """[{"instalment":1,"interest":3001,"capital":100000}]""",
                ),
            ),
        )
        org.bad(
            "it takes the loan's next instalment, as the live plan has it",
            org.payRow(loan, secondFull(1).copy(bb = 300_000, tb = 0, ta = 1, ba = 200_000)),
        )
        // What is owed after is what was owed, plus the instalment taken, less what was paid.
        org.bad(
            "the lines add up to the interest and the capital paid",
            org.payRow(loan, p1.copy(lines = """[{"instalment":1,"interest":3000,"capital":99999}]""")),
        )
        org.bad(
            "what is owed after is what was owed",
            org.payRow(loan, p1.copy(carry = """[{"instalment":1,"dueOn":"2027-01-20","interest":0,"capital":5}]""")),
        )
        org.bad(
            "what is owed after is what was owed",
            org.payRow(loan, p1.copy(lines = """[{"instalment":2,"interest":3000,"capital":100000}]""")),
        )
        // A recovery needs arrears; an extra payment is never the whole balance while interest is due.
        org.bad(
            "a recovery needs arrears",
            org.payRow(
                loan,
                p1.copy(kind = "RECUPERACION", instalment = null, takenInterest = 0, takenCapital = 0, planned = 0, requested = 0),
            ),
        )
        org.bad(
            "the lines add up to the interest and the capital paid",
            org.payRow(loan, extra(1, 1, 50_000, balance = 300_000, taken = 0).copy(interest = 10, amount = 50_010)),
        )
        // Only a VIGENTE loan takes a payment.
        val order = org.authorised(2)
        org.bad("a payment is applied to a VIGENTE loan", org.payRow(order, p1.copy(number = 9)))
        org.bad("its loan does not exist", org.payRow(UUID.randomUUID().toString(), p1.copy(number = 9)))
        // Append-only: no delete, no truncate; the payment's other columns never change.
        org.exec(org.payRow(loan, p1), org.settle(loan, 1, 200_000, 0, 0, 1))
        assertTrue(org.refused("DELETE FROM association_loan_payment WHERE id = '${p1.id}'")!!.contains("never deleted"))
        assertNotNull(org.refused("TRUNCATE association_loan_payment"))
        org.bad(
            "only the void changes a payment",
            "UPDATE association_loan_payment SET amount = 1, version = version + 1 WHERE id = '${p1.id}'",
        )
        // The number and the reference are unique (the reference among live payments of the loan, normalised).
        org.bad("association_payment_number_uq", org.payRow(loan, secondFull().copy(number = 1)))
        org.bad("association_payment_reference_uq", org.payRow(loan, secondFull().copy(reference = "cob-1")))
    }

    @Test
    fun `TC-ASO-069-11 the database splits a payment by instalment, interest first, oldest first, carrying the unpaid as arrears`() {
        val org = Org()
        val loan = org.live(1)
        // An unpaid part becomes arrears, with no penalty, and does not raise the next instalment.
        assertNull(org.committed(*org.whole(loan, partialFirst, 1).toTypedArray()))
        assertEquals(43_000L, org.count("SELECT arrears FROM association_loan WHERE id = '$loan'"))
        assertEquals(243_000L, org.count("SELECT balance FROM association_loan WHERE id = '$loan'"))
        // The next payment pays the oldest owed capital first, then its own instalment.
        val second = secondAfterPartial()
        org.bad(
            "a payment goes to the oldest owed instalment first",
            org.payRow(
                loan,
                second.copy(
                    lines = """[{"instalment":2,"interest":2000,"capital":100000}]""",
                    carry = """[{"instalment":1,"dueOn":"2027-01-20","interest":0,"capital":43000}]""",
                ),
            ),
        )
        org.bad("what is owed after is what was owed", org.payRow(loan, second.copy(carry = "[]")))
        org.bad(
            "the interest due and the arrears are the owed instalments' sums",
            org.payRow(loan, second.copy(aa = 44_000)),
        )
        assertNull(org.committed(*org.whole(loan, second, 2).toTypedArray()))
        // Unpaid interest: interest first, no capital while it stands.
        val org2 = Org()
        val l2 = org2.live(1)
        val short =
            Pay(
                number = 1,
                seq = 1,
                amount = 2_000,
                interest = 2_000,
                capital = 0,
                reason = "Descuento parcial",
                lines = """[{"instalment":1,"interest":2000,"capital":0}]""",
                ba = 300_000,
                ida = 1_000,
                aa = 101_000,
                carry = """[{"instalment":1,"dueOn":"2027-01-20","interest":1000,"capital":100000}]""",
            )
        assertNull(org2.committed(*org2.whole(l2, short, 1).toTypedArray()))
        // An extra payment never settles the balance while interest is due; a recovery pays the interest first.
        org2.bad(
            "an extra payment is less than the balance while interest is due",
            org2.payRow(
                l2,
                extra(2, 2, 300_000, balance = 300_000, taken = 1).copy(ab = 101_000, idb = 1_000, ba = 0, ida = 1_000, aa = 101_000),
            ),
        )
        val recovery =
            Pay(
                number = 2,
                seq = 2,
                kind = "RECUPERACION",
                paidOn = "2027-01-25",
                instalment = null,
                takenInterest = 0,
                takenCapital = 0,
                planned = 101_000,
                amount = 51_000,
                interest = 1_000,
                capital = 50_000,
                reason = null,
                lines = """[{"instalment":1,"interest":1000,"capital":50000}]""",
                bb = 300_000,
                idb = 1_000,
                ab = 101_000,
                tb = 1,
                ba = 250_000,
                ida = 0,
                aa = 50_000,
                ta = 1,
                carry = """[{"instalment":1,"dueOn":"2027-01-20","interest":0,"capital":50000}]""",
            )
        // A partial recovery takes no reason (UC-ASO-069 E3): one that carries a reason is refused, an exact one too.
        org2.bad("association_payment_reason_shape_ck", org2.payRow(l2, recovery.copy(reason = "Pago parcial de la mora")))
        assertNull(org2.committed(*org2.whole(l2, recovery, 2).toTypedArray()))
    }

    @Test
    fun `TC-ASO-069-12 the database keeps the loan's standing, its counters and PAGADO in agreement with its live payments`() {
        val org = Org()
        val loan = org.live(1)
        val p1 = Pay(number = 1, seq = 1)
        // The payment alone leaves the loan as it was: refused at commit. The loan alone is refused at once.
        org.badAtCommit("its standing is what its live payments imply", org.payRow(loan, p1))
        org.bad("the standing is what the live payments imply", org.settle(loan, 1, 200_000, 0, 0, 1))
        org.bad("the standing is what the live payments imply", org.payRow(loan, p1), org.settle(loan, 1, 199_000, 0, 0, 1))
        org.bad("the standing is what the live payments imply", org.payRow(loan, p1), org.settle(loan, 1, 200_000, 0, 0, 0))
        // Only the person who recorded the payment applies it.
        org.bad(
            "a payment is applied by the person who recorded it",
            org.payRow(loan, p1),
            org.settle(loan, 1, 200_000, 0, 0, 1, by = org.voider),
        )
        // PAGADO exactly when the balance and the interest due are both zero.
        org.bad(
            "PAGADO exactly when the balance and the interest due are both zero",
            org.payRow(loan, p1),
            org.settle(loan, 1, 200_000, 0, 0, 1, status = "PAGADO"),
        )
        // A VIGENTE move that does not count a payment is not a move.
        org.bad("a VIGENTE loan cannot go VIGENTE", org.up(loan, "balance = 299999", 8, org.recorder))
        org.bad("a VIGENTE loan cannot go PAGADO", org.up(loan, "status = 'PAGADO'", 8, org.recorder))
        // The whole loan paid in three instalments ends PAGADO, and PAGADO is final.
        assertNull(org.committed(*org.whole(loan, p1, 1).toTypedArray()))
        assertNull(org.committed(*org.whole(loan, org.run { secondFull() }, 2).toTypedArray()))
        assertEquals("VIGENTE", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertNull(org.committed(*org.whole(loan, thirdFull(), 3).toTypedArray()))
        assertEquals("PAGADO", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertEquals(3, org.text("SELECT payments_applied::text FROM association_loan WHERE id = '$loan'").toInt())
        org.bad("a PAGADO loan does not change", org.up(loan, "balance = 1", 12, org.recorder))
        org.bad("a payment is applied to a VIGENTE loan", org.payRow(loan, Pay(number = 4, seq = 4, bb = 0)))
        // A void restores the previous payment's standing; the loan's counters follow.
        val other = org.live(2)
        val q1 = Pay(number = 11, seq = 1, reference = "COB-11")
        val q2 =
            Pay(
                number = 12,
                seq = 2,
                reference = "COB-12",
                paidOn = "2027-02-20",
                instalment = 2,
                takenInterest = 2_000,
                planned = 102_000,
                amount = 102_000,
                interest = 2_000,
                lines = """[{"instalment":2,"interest":2000,"capital":100000}]""",
                bb = 200_000,
                tb = 1,
                ba = 100_000,
                ta = 2,
            )
        assertNull(org.committed(*org.whole(other, q1, 1).toTypedArray()))
        assertNull(org.committed(*org.whole(other, q2, 2).toTypedArray()))
        org.bad(
            "a void is applied by the person who voided the loan's last payment",
            *org.voidPay(other, q2, listOf(200_000, 0, 0, 1, 1), by = org.voider).dropLast(1).toTypedArray(),
            org.settle(other, 1, 200_000, 0, 0, 1, by = org.first),
        )
        assertNull(org.committed(*org.voidPay(other, q2, listOf(200_000, 0, 0, 1, 1)).toTypedArray()))
        assertEquals(1, org.text("SELECT payments_applied::text FROM association_loan WHERE id = '$other'").toInt())
        // The void leaves its row; the next payment takes the next seq and may reuse the voided one's reference.
        assertNull(org.committed(*org.whole(other, q2.copy(number = 13, seq = 3, id = UUID.randomUUID().toString()), 2).toTypedArray()))
        assertEquals(1L, org.count("SELECT count(*) FROM association_loan_payment WHERE loan_id = '$other' AND status = 'ANULADO'"))
        // A counter moved behind the guard's back is refused at commit.
        org.badAtCommit(
            "its standing is what its live payments imply",
            "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
            "UPDATE association_loan SET payments_applied = 5 WHERE id = '$other'",
        )
    }

    @Test
    fun `TC-ASO-069-13 the database proves the plan after an extra capital payment, its revision rows whole, the instalment kept`() {
        val org = Org()
        val loan = org.live(1)
        val p1 = Pay(number = 1, seq = 1)
        assertNull(org.committed(*org.whole(loan, p1, 1).toTypedArray()))
        val abono = extra(2, 2, 30_000)
        val rev2 = { org.revision(loan, abono.id, 2, "2027-02-20", 170_000, 1_700, 101_700) }
        val rev3 = { org.revision(loan, abono.id, 3, "2027-03-20", 70_000, 700, 70_700) }
        // A payment that paid the plan down has its revised plan; one that paid it off has none.
        org.badAtCommit("has its revised plan", *org.whole(loan, abono, 2).toTypedArray())
        assertNull(org.refused(org.payRow(loan, abono), rev2()))
        // The revision's rows: numbering, dates, the chain, the interest of each period, the instalment kept, the end at zero.
        org.bad(
            "the first row is the next instalment, opening at the capital not yet due",
            org.payRow(loan, abono),
            org.revision(loan, abono.id, 3, "2027-03-20", 170_000, 1_700, 101_700),
        )
        org.bad(
            "the first row is the next instalment, opening at the capital not yet due",
            org.payRow(loan, abono),
            org.revision(loan, abono.id, 2, "2027-02-20", 170_001, 1_700, 101_700),
        )
        org.bad(
            "keeps its number and its date",
            org.payRow(loan, abono),
            org.revision(loan, abono.id, 2, "2027-02-21", 170_000, 1_700, 101_700),
        )
        org.bad(
            "has the interest of its period and the instalment kept",
            org.payRow(loan, abono),
            org.revision(loan, abono.id, 2, "2027-02-20", 170_000, 1_699, 101_699),
        )
        org.bad(
            "has the interest of its period and the instalment kept",
            org.payRow(loan, abono),
            org.revision(loan, abono.id, 2, "2027-02-20", 170_000, 1_700, 90_000),
        )
        org.bad(
            "each row follows the previous one",
            org.payRow(loan, abono),
            rev2(),
            org.revision(loan, abono.id, 4, "2027-03-20", 70_000, 700, 70_700),
        )
        org.bad("a revision belongs to a live extra capital payment", org.revision(loan, p1.id, 2, "2027-02-20", 170_000, 1_700, 101_700))
        org.badAtCommit(
            "has its revised plan, from the next instalment to the last, closing at zero",
            *(listOf(org.payRow(loan, abono), rev2(), org.settle(loan, 2, 170_000, 0, 0, 1))).toTypedArray(),
        )
        assertNull(org.committed(org.payRow(loan, abono), rev2(), rev3(), org.settle(loan, 2, 170_000, 0, 0, 1, at = abono.at)))
        assertEquals(2L, org.count("SELECT count(*) FROM association_loan_plan_revision WHERE loan_id = '$loan'"))
        assertTrue(
            org
                .refused(
                    "UPDATE association_loan_plan_revision SET interest = 1 WHERE loan_id = '$loan'",
                )!!
                .contains("never changed or removed"),
        )
        assertTrue(org.refused("DELETE FROM association_loan_plan_revision WHERE loan_id = '$loan'")!!.contains("never deleted"))
        // The next instalment is the revised one; the original row no longer is.
        val next =
            Pay(
                number = 3,
                seq = 3,
                paidOn = "2027-02-20",
                instalment = 2,
                takenInterest = 1_700,
                planned = 101_700,
                amount = 101_700,
                interest = 1_700,
                lines = """[{"instalment":2,"interest":1700,"capital":100000}]""",
                bb = 170_000,
                tb = 1,
                ba = 70_000,
                ta = 2,
            )
        org.bad(
            "it takes the loan's next instalment, as the live plan has it",
            org.payRow(
                loan,
                next.copy(
                    takenInterest = 2_000,
                    planned = 102_000,
                    amount = 102_000,
                    interest = 2_000,
                    lines = """[{"instalment":2,"interest":2000,"capital":100000}]""",
                ),
            ),
        )
        assertNull(org.refused(org.payRow(loan, next)))
        // A void of the extra payment brings the original plan back.
        org.bad(
            "only the loan's last live payment is voided",
            org.payRow(loan, next),
            "UPDATE association_loan_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${org.voider}', updated_by = '${org.voider}', version = version + 1 WHERE id = '${abono.id}'",
        )
        assertNull(org.committed(*org.voidPay(loan, abono, listOf(200_000, 0, 0, 1, 1)).toTypedArray()))
        assertNull(
            org.refused(
                org.payRow(
                    loan,
                    Pay(
                        number = 4,
                        seq = 3,
                        paidOn = "2027-02-20",
                        instalment = 2,
                        takenInterest = 2_000,
                        planned = 102_000,
                        amount = 102_000,
                        interest = 2_000,
                        lines = """[{"instalment":2,"interest":2000,"capital":100000}]""",
                        bb = 200_000,
                        tb = 1,
                        ba = 100_000,
                        ta = 2,
                    ),
                ),
            ),
        )
        // An extra payment that shortens the plan: the revision ends where the balance does.
        val big = extra(5, 3, 150_000)
        assertNull(
            org.committed(
                org.payRow(loan, big),
                org.revision(loan, big.id, 2, "2027-02-20", 50_000, 500, 50_500),
                org.settle(loan, 2, 50_000, 0, 0, 1, at = big.at),
            ),
        )
        // An extra payment of the whole balance settles the loan and has no revision.
        val org2 = Org()
        val l2 = org2.live(1)
        val all = extra(1, 1, 300_000, balance = 300_000, taken = 0)
        assertNull(org2.committed(org2.payRow(l2, all), org2.settle(l2, 1, 0, 0, 0, 0, at = all.at)))
        assertEquals("PAGADO", org2.text("SELECT status FROM association_loan WHERE id = '$l2'"))
    }

    @Test
    fun `TC-ASO-070-10 the database voids a manual payment only by another person, unposted, its loan's last, while the loan is VIGENTE`() {
        val org = Org()
        val loan = org.live(1)
        val p1 = Pay(number = 1, seq = 1)
        val p2 = org.run { secondFull() }
        assertNull(org.committed(*org.whole(loan, p1, 1).toTypedArray()))
        assertNull(org.committed(*org.whole(loan, p2, 2).toTypedArray()))

        fun void(
            id: String,
            by: String,
            extra: String = "",
        ) = "UPDATE association_loan_payment SET status = 'ANULADO', void_reason = 'Error', voided_at = now(), voided_by = " +
            "'$by', updated_by = '$by', " +
            "version = version + 1$extra WHERE id = '$id'"
        // Whoever recorded it cannot void it: the check and the guard, whatever profile they hold.
        org.bad("whoever recorded a payment cannot void it", void(p2.id, org.recorder))
        org.bad(
            "association_payment_void_author_ck",
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_guard_tg",
            void(p2.id, org.recorder),
        )
        // Only the loan's last live payment.
        org.bad("only the loan's last live payment is voided", void(p1.id, org.voider))
        org.bad(
            "its only change is the void",
            "UPDATE association_loan_payment SET version = version + 1, updated_by = '${org.voider}' WHERE id = '${p2.id}'",
        )
        org.bad("its only change is the void", void(p2.id, org.voider).replace("version = version + 1", "version = version + 2"))
        // An unposted manual payment only.
        org.bad(
            "a lot's payment, or a posted one, is not voided",
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_guard_tg",
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_check_tg",
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_payment_posting_tg",
            // Any live entry of the company will do: the void's guard reads only that the payment names one (the disbursement's own here).
            "UPDATE association_loan_payment SET entry_id = (SELECT entry_id FROM association_disbursement WHERE loan_id = '$loan'), " +
                "posted_by = '${org.voider}', posted_at = now() WHERE id = '${p2.id}'",
            "ALTER TABLE association_loan_payment ENABLE TRIGGER association_loan_payment_guard_tg",
            "ALTER TABLE association_loan_payment ENABLE TRIGGER association_loan_payment_check_tg",
            "ALTER TABLE association_loan_payment ENABLE TRIGGER association_payment_posting_tg",
            void(p2.id, org.voider),
        )
        // The void and the loan's return, by another person, commit; a payment that settled the loan is not voided.
        assertNull(org.committed(*org.voidPay(loan, p2, listOf(200_000, 0, 0, 1, 1)).toTypedArray()))
        assertNull(org.committed(*org.voidPay(loan, p1, listOf(300_000, 0, 0, 0, 0), by = org.first).toTypedArray()))
        assertEquals(0, org.text("SELECT payments_applied::text FROM association_loan WHERE id = '$loan'").toInt())
        val paid = org.live(2)
        val settled =
            org.run {
                listOf(
                    Pay(number = 21, seq = 1, reference = "A-1"),
                    secondFull().copy(number = 22, reference = "A-2"),
                    thirdFull().copy(number = 23, reference = "A-3"),
                )
            }
        settled.forEachIndexed { i, p -> assertNull(org.committed(*org.whole(paid, p, i + 1).toTypedArray())) }
        org.bad("a payment of a loan that is not VIGENTE is not voided", void(settled[2].id, org.voider))
    }

    @Test
    fun `TC-ASO-070-11 the database keeps a disbursement from being voided once a payment moved the loan's standing`() {
        val org = Org()
        val loan = org.authorised(1)
        val (id, whole) = org.disburse(loan, 1)
        org.exec(*whole.toTypedArray())
        // A payment applied stops the void, and so does a standing other than the disbursement's even with no payment counted.
        val p1 = Pay(number = 1, seq = 1)
        org.exec(*org.whole(loan, p1, 1).toTypedArray())
        org.bad("voided while its loan is VIGENTE and no payment is applied", *org.voidIt(id, loan, by = org.voider).toTypedArray())
        org.exec(*org.voidPay(loan, p1, listOf(300_000, 0, 0, 0, 0)).toTypedArray())
        val tweak =
            arrayOf(
                "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
                "ALTER TABLE association_loan DISABLE TRIGGER association_loan_standing_check_tg",
                "UPDATE association_loan SET interest_due = 5, arrears = 5 WHERE id = '$loan'",
                "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
            )
        org.bad(
            "voided while its loan is VIGENTE and no payment is applied",
            *(tweak.toList() + org.voidIt(id, loan, by = org.voider)).toTypedArray(),
        )
        org.bad(
            "not sent back to AUTORIZADO",
            *(
                tweak.toList() +
                    org.up(
                        loan,
                        "status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL",
                        10,
                        org.voider,
                    )
            ).toTypedArray(),
        )
        // With the standing as the disbursement left it, the void goes through.
        assertNull(org.refused(*org.voidIt(id, loan, by = org.voider).dropLast(1).toTypedArray()))
    }

    private fun Org.exception(
        id: String,
        loan: String,
        number: Int,
        instalment: Int = 1,
        due: String = "2027-01-20",
        planned: Long = 103_000,
        amount: Long = 50_000,
        reference: String = "CARTA-$number",
        by: String = recorder,
    ) = "INSERT INTO association_instalment_exception (id, tenant_id, number, loan_id, instalment, due_on, planned, amount, reason, " +
        "reference, status, created_at, created_by, updated_at, updated_by) VALUES ('$id', '$tenant', 'EX-$NUM_YEAR-${"%06d".format(
            number,
        )}', '$loan', " +
        "$instalment, '$due', $planned, $amount, 'EMERGENCIA_FAMILIAR', '$reference', 'PENDIENTE', '2027-01-05T12:00:00Z', '$by', " +
        "'2027-01-05T12:00:00Z', '$by')"

    private fun decide(
        id: String,
        by: String,
        with: String = "APPROVE",
        status: String = "AUTORIZADA",
    ) = "UPDATE association_instalment_exception SET status = '$status', decided_by = '$by', decided_at = '2027-01-06T12:00:00Z', " +
        "decided_with = '$with', decision_reference = 'ACTA-1', updated_by = '$by', updated_at = '2027-01-06T12:00:00Z', " +
        "version = version + 1 " +
        "WHERE id = '$id'"

    private fun revoke(
        id: String,
        by: String,
    ) = "UPDATE association_instalment_exception SET status = 'REVOCADA', revoked_by = '$by', revoked_at = '2027-01-07T12:00:00Z', " +
        "revoke_reason = 'Ya pagó', updated_by = '$by', updated_at = '2027-01-07T12:00:00Z', version = version + 1 WHERE id = '$id'"

    @Test
    fun `TC-ASO-071-10 the database writes an exception for the next instalment, below the planned amount, one open per instalment`() {
        val org = Org()
        val loan = org.live(1)
        val id = UUID.randomUUID().toString()
        assertNull(org.refused(org.exception(id, loan, 1)))
        org.bad("association_exception_amount_ck", org.exception(id, loan, 1, amount = 103_000))
        org.bad("association_exception_amount_ck", org.exception(id, loan, 1, amount = -1))
        assertNull(org.refused(org.exception(id, loan, 1, amount = 0)))
        org.bad(
            "for the next instalment of a VIGENTE loan",
            org.exception(id, loan, 1, instalment = 2, due = "2027-02-20", planned = 102_000),
        )
        org.bad("the instalment and its amount are the live plan's", org.exception(id, loan, 1, planned = 100_000, amount = 50_000))
        org.bad("the instalment and its amount are the live plan's", org.exception(id, loan, 1, due = "2027-01-21"))
        org.bad("inserted PENDIENTE at version 1", org.exception(id, loan, 1).replace("'PENDIENTE'", "'AUTORIZADA'"))
        org.bad("for the next instalment of a VIGENTE loan", org.exception(id, org.authorised(2), 1))
        org.exec(org.exception(id, loan, 1))
        // One open exception per instalment; the reference is unique, whatever its case and spacing.
        val other = UUID.randomUUID().toString()
        org.bad("association_exception_open_uq", org.exception(other, loan, 2, reference = "OTRA"))
        org.exec(decide(id, org.approver, with = "APPROVE_UNLIMITED", status = "RECHAZADA"))
        assertNull(org.refused(org.exception(other, loan, 2, reference = "OTRA")))
        org.bad("association_exception_reference_uq", org.exception(other, loan, 2, reference = "carta-1"))
        org.bad("association_exception_reference_uq", org.exception(other, loan, 2, reference = "CARTA-1"))
        // The exception's other columns never change, nor does it leave the table.
        org.bad(
            "only the decision and the revocation change an exception",
            "UPDATE association_instalment_exception SET amount = 1, version = version + 1 WHERE id = '$id'",
        )
        assertTrue(org.refused("DELETE FROM association_instalment_exception WHERE id = '$id'")!!.contains("never deleted"))
        assertNotNull(org.refused("TRUNCATE association_instalment_exception"))
    }

    @Test
    fun `TC-ASO-072-10 the database lets another person than the requester decide an exception, by the credit's route`() {
        val org = Org()
        val loan = org.live(1)
        val id = UUID.randomUUID().toString()
        org.exec(org.exception(id, loan, 1))
        // The requester neither decides nor rejects it: the guard and the check.
        org.bad("decided by the person who updates, who did not request it", decide(id, org.recorder, with = "APPROVE_UNLIMITED"))
        org.bad(
            "decided by the person who updates, who did not request it",
            decide(id, org.recorder, with = "APPROVE_UNLIMITED", status = "RECHAZADA"),
        )
        org.bad(
            "decided by the person who updates, who did not request it",
            decide(id, org.approver, with = "APPROVE_UNLIMITED").replace("updated_by = '${org.approver}'", "updated_by = '${org.first}'"),
        )
        org.bad(
            "association_exception_decider_ck",
            "ALTER TABLE association_instalment_exception DISABLE TRIGGER association_exception_guard_tg",
            decide(id, org.recorder, with = "APPROVE_UNLIMITED"),
        )
        // The route by the loan's amount: the Gerencia's permission only up to the limit (a limit of 0 sends every credit to the Junta).
        org.bad("above the Gerencia's limit the Junta decides", decide(id, org.approver, with = "APPROVE"))
        org.exec("UPDATE association_settings SET approval_limit = 299999, version = version + 1 WHERE tenant_id = '${org.tenant}'")
        org.bad("above the Gerencia's limit the Junta decides", decide(id, org.approver, with = "APPROVE"))
        assertNull(org.refused(decide(id, org.approver, with = "APPROVE_UNLIMITED")))
        org.exec("UPDATE association_settings SET approval_limit = 300000, version = version + 1 WHERE tenant_id = '${org.tenant}'")
        assertNull(org.refused(decide(id, org.approver, with = "APPROVE")))
        org.bad("association_exception_decided_with_ck", decide(id, org.approver, with = "ADMIN"))
        // A decision is final: no second decision, and a rejection is not authorised later.
        org.exec(decide(id, org.approver))
        org.bad("a AUTORIZADA exception cannot go RECHAZADA", decide(id, org.first, status = "RECHAZADA"))
        org.bad("a AUTORIZADA exception cannot go AUTORIZADA", decide(id, org.first))
    }

    @Test
    fun `TC-ASO-077-10 the database lets another person than the requester revoke an authorised exception`() {
        val org = Org()
        val loan = org.live(1)
        val id = UUID.randomUUID().toString()
        org.exec(org.exception(id, loan, 1), decide(id, org.approver, with = "APPROVE_UNLIMITED"))
        org.bad("revoked by the person who updates, who did not request it", revoke(id, org.recorder))
        org.bad(
            "association_exception_revoker_ck",
            "ALTER TABLE association_instalment_exception DISABLE TRIGGER association_exception_guard_tg",
            revoke(id, org.recorder),
        )
        assertNull(org.committed(revoke(id, org.first)))
        assertEquals("REVOCADA", org.text("SELECT status FROM association_instalment_exception WHERE id = '$id'"))
        // A revoked exception frees the instalment and nothing else changes it.
        org.bad("a REVOCADA exception cannot go AUTORIZADA", decide(id, org.approver, with = "APPROVE_UNLIMITED"))
        val fresh = UUID.randomUUID().toString()
        assertNull(org.refused(org.exception(fresh, loan, 2, reference = "NUEVA")))
        // The decision's six columns are whole or none.
        org.bad(
            "association_exception_decision_ck",
            "ALTER TABLE association_instalment_exception DISABLE TRIGGER association_exception_guard_tg",
            "UPDATE association_instalment_exception SET decided_by = NULL WHERE id = '$id'",
        )
    }

    // ---- The lot ------------------------------------------------------------------------------------------------------------------

    private fun Org.stored(
        owner: String,
        purpose: String,
        part: String,
        status: String = "ATTACHED",
        type: String = "application/octet-stream",
    ): Pair<String, List<String>> {
        val file = UUID.randomUUID().toString()
        return file to
            listOf(
                "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, " +
                    "status, expires_at, " +
                    "created_by) VALUES ('$file', '$tenant', '${UUID.randomUUID()}', '$part', '$purpose', '$owner', " +
                    "'t/$tenant/$purpose/$owner/$file', '$type', 1000, 'PENDING', now() + interval '15 minutes', '$recorder')",
            ) +
            (
                if (status ==
                    "ATTACHED"
                ) {
                    listOf("UPDATE stored_file SET status = 'ATTACHED', version = 2, updated_at = now() WHERE id = '$file'")
                } else {
                    emptyList()
                }
            )
    }

    private fun Org.lotRow(
        loan: String,
        instalment: Int = 1,
        due: String = "2027-01-20",
        planned: Long = 103_000,
        expected: Long = planned,
        exception: String? = null,
        opening: Long = 300_000,
        interest: Long = 3_000,
        version: Int = 7,
    ): String {
        val exceptionId = if (exception == null) "null" else "\"$exception\""
        val who =
            """"loanNumber":"PR-$NUM_YEAR-000001","memberCode":"ASO-$NUM_YEAR-000001","memberName":"Asociado demo 1","product":"EXTRAFINANCIAMIENTO""""
        val plan = """"instalment":$instalment,"dueOn":"$due","planned":$planned,"expected":$expected,"exceptionId":$exceptionId"""
        return """{"loanId":"$loan",$who,$plan,"opening":$opening,"interest":$interest,"loanVersion":$version}"""
    }

    /** The lot's insert with its file; answers the lot's id and the statements. */
    private fun Org.lot(
        rows: List<String>,
        total: Long,
        number: String = "RH-2027-000001",
        month: String = "2027-01",
        status: String = "EMITIDO",
        purpose: String = "association-lot-file",
        part: String = "lote",
        id: String = UUID.randomUUID().toString(),
    ): Pair<String, List<String>> {
        val (file, files) = stored(id, purpose, part)
        val json = rows.joinToString(",")
        return id to
            (
                files +
                    (
                        "INSERT INTO association_lot (id, tenant_id, number, month, status, rows, row_count, expected_total, " +
                            "file_id, created_at, " +
                            "created_by, updated_at, updated_by) VALUES ('$id', '$tenant', '$number', '$month', '$status', " +
                            "'[$json]'::jsonb, " +
                            "${rows.size}, $total, '$file', '2027-01-10T12:00:00Z', '$recorder', '2027-01-10T12:00:00Z', '$recorder')"
                    )
            )
    }

    private fun lotUp(
        id: String,
        set: String,
        by: String,
        at: String = "2027-01-21T10:00:00Z",
    ) = "UPDATE association_lot SET $set, version = version + 1, updated_by = '$by', updated_at = '$at' WHERE id = '$id'"

    private fun send(
        id: String,
        by: String,
    ) = lotUp(id, "status = 'ENVIADO', sent_reference = 'OF-1', sent_by = '$by', sent_at = '2027-01-21T10:00:00Z'", by)

    private fun Org.returnRow(
        lot: String,
        loan: String,
        deducted: Long = 103_000,
        sha: String = "a".repeat(64),
        reference: String = "PL-2027-01",
        total: Long = deducted,
        errors: String = "[]",
        deductions: String? = null,
        reason: String? = null,
        id: String = UUID.randomUUID().toString(),
        at: String = "2027-01-28T12:00:00Z",
    ): Pair<String, List<String>> {
        val (file, files) = stored(lot, "association-lot-return", "retorno-copia")
        val ded = deductions ?: """[{"loanId":"$loan","deducted":$deducted,"reason":${if (reason == null) "null" else "\"$reason\""}}]"""
        val actual = if (errors == "[]") "$deducted" else "NULL"
        return id to
            (
                files +
                    (
                        "INSERT INTO association_lot_return (id, tenant_id, lot_id, file_id, sha256, " +
                            "payroll_entry_reference, payroll_entry_date, " +
                            "payroll_entry_total, errors, deductions, actual_total, created_at, created_by) VALUES ('$id', " +
                            "'$tenant', '$lot', '$file', " +
                            "'$sha', '$reference', '2027-01-28', $total, '$errors'::jsonb, '$ded'::jsonb, $actual, '$at', '$recorder')"
                    )
            )
    }

    private fun applyLot(
        lot: String,
        ret: String,
        sha: String = "a".repeat(64),
        by: String,
    ) = lotUp(
        lot,
        "status = 'APLICADO', applied_return_id = '$ret', applied_sha256 = '$sha', applied_by = '$by', applied_at = '2027-01-28T13:00:00Z'",
        by,
        "2027-01-28T13:00:00Z",
    )

    private fun Org.lotePay(
        loan: String,
        lot: String,
        number: Int = 31,
        amount: Long = 103_000,
        reason: String? = null,
        by: String? = null,
    ) = Pay(
        number = number,
        seq = 1,
        kind = "LOTE",
        paidOn = "2027-01-28",
        reference = "PL-2027-01",
        amount = amount,
        interest = 3_000L.coerceAtMost(amount),
        capital = amount - 3_000L.coerceAtMost(amount),
        reason = reason,
        lines = """[{"instalment":1,"interest":${3_000L.coerceAtMost(amount)},"capital":${amount - 3_000L.coerceAtMost(amount)}}]""",
        ba = 300_000L - (amount - 3_000L.coerceAtMost(amount)),
        aa = 103_000L - amount,
        carry =
            if (amount ==
                103_000L
            ) {
                "[]"
            } else {
                """[{"instalment":1,"dueOn":"2027-01-20","interest":${3_000L -
                    3_000L.coerceAtMost(
                        amount,
                    )
                },"capital":${100_000L - (amount - 3_000L.coerceAtMost(amount))}}]"""
            },
        lot = lot,
        by = by ?: recorder,
        at = "2027-01-28T13:00:00Z",
    )

    @Test
    fun `TC-ASO-061-10 the database issues a lot only for loans that are VIGENTE and due in its month, one open lot per month`() {
        val org = Org()
        val loan = org.live(1)
        val other = org.live(2)
        val row = org.lotRow(loan)
        val (lot, stmts) = org.lot(listOf(row), 103_000)
        assertNull(org.refused(*stmts.toTypedArray()))

        fun bad(
            text: String,
            rows: List<String>,
            total: Long = rows.size * 103_000L,
            number: String = "RH-2027-000001",
            month: String = "2027-01",
            purpose: String = "association-lot-file",
            part: String = "lote",
        ) = org.bad(text, *org.lot(rows, total, number = number, month = month, purpose = purpose, part = part).second.toTypedArray())
        // The rows are the loans as they stand now, taking their next instalment of the month in the live plan.
        bad("every row is a VIGENTE loan as it stands now", listOf(org.lotRow(loan, version = 6)))
        bad("every row is a VIGENTE loan as it stands now", listOf(org.lotRow(loan, opening = 299_999)))
        bad(
            "every row is a VIGENTE loan as it stands now",
            listOf(org.lotRow(loan, instalment = 2, due = "2027-02-20", planned = 102_000, interest = 2_000)),
            total = 102_000,
        )
        bad(
            "a row is the loan's next instalment of the month in the live plan",
            listOf(org.lotRow(loan, due = "2027-02-20")),
            month = "2027-02",
            number = "RH-2027-000001",
        )
        bad(
            "a row is the loan's next instalment of the month in the live plan",
            listOf(org.lotRow(loan, planned = 100_000)),
            total = 100_000,
        )
        bad("its rows are one per loan and add up to the expected total", listOf(row), total = 103_001)
        bad("its rows are one per loan and add up to the expected total", listOf(row, row), total = 206_000)
        bad("association_lot_number_ck", listOf(row), number = "RH-202701-001")
        bad("the file is the lot's own attached XLSX", listOf(row), purpose = "association-lot-return")
        bad("the file is the lot's own attached XLSX", listOf(row), part = "retorno")
        bad(
            "a row asks the planned amount unless an authorised exception lowers it",
            listOf(org.lotRow(loan, expected = 50_000)),
            total = 50_000,
        )
        bad("every row is a VIGENTE loan as it stands now", listOf(org.lotRow(org.authorised(3))))
        // The member is ACTIVO and affiliated by the due date.
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '2026-06-01', version = version + 1 WHERE id = '${org.member}'",
        )
        bad("the member of every row is ACTIVO", listOf(row))
        org.exec("UPDATE association_member SET status = 'ACTIVO', left_on = NULL, version = version + 1 WHERE id = '${org.member}'")
        // A pending exception due in the month blocks the issue; an authorised one lowers the row; a row names it exactly.
        val ex = UUID.randomUUID().toString()
        org.exec(org.exception(ex, loan, 1))
        bad("an exception due in the month is still pending", listOf(row))
        org.exec(decide(ex, org.approver, with = "APPROVE_UNLIMITED"))
        bad("a row asks the planned amount unless an authorised exception lowers it", listOf(row))
        bad(
            "a row's exception is the loan's authorised one for that instalment and amount",
            listOf(org.lotRow(loan, expected = 50_001, exception = ex)),
            total = 50_001,
        )
        val lowered = org.lotRow(loan, expected = 50_000, exception = ex)
        assertNull(org.refused(*org.lot(listOf(lowered), 50_000).second.toTypedArray()))
        // One open lot per month and per loan; an issued lot holds its loans.
        org.exec(*org.lot(listOf(lowered), 50_000, id = lot).second.toTypedArray())
        org.bad("a loan is in one open lot only", *org.lot(listOf(lowered), 50_000, number = "RH-2027-000002").second.toTypedArray())
        org.bad(
            "association_lot_live_month_uq",
            *org.lot(listOf(org.lotRow(other)), 103_000, number = "RH-2027-000002").second.toTypedArray(),
        )
        // The loan takes payments from the lot only; no request, no decision, no revocation while the lot holds it.
        org.bad("the loan is in an open lot", org.payRow(loan, Pay(number = 5, seq = 1)))
        org.bad("the loan is in an open lot", org.exception(UUID.randomUUID().toString(), loan, 9, instalment = 1, reference = "OTRA-9"))
        org.bad("the loan is in an open lot", revoke(ex, org.first))
        // The lot is frozen: its rows, totals and number never change; the sending needs its own person; nothing deletes.
        org.bad("a EMITIDO lot cannot go EMITIDO", lotUp(lot, "expected_total = 1", org.recorder))
        org.bad(
            "the sending is recorded by the person who updates",
            lotUp(lot, "status = 'ENVIADO', sent_reference = 'OF-1', sent_by = '${org.first}', sent_at = now()", org.recorder),
        )
        org.bad(
            "touches a column it may not",
            lotUp(
                lot,
                "status = 'ENVIADO', sent_reference = 'OF-1', sent_by = '${org.recorder}', sent_at = now(), row_count = 7",
                org.recorder,
            ),
        )
        org.bad(
            "every change raises the version by one",
            "UPDATE association_lot SET status = 'ENVIADO', sent_reference = 'OF-1', sent_by = '${org.recorder}', sent_at = now() WHERE id = '$lot'",
        )
        assertTrue(org.refused("DELETE FROM association_lot WHERE id = '$lot'")!!.contains("never deleted"))
        assertNotNull(org.refused("TRUNCATE association_lot"))
        assertNull(org.refused(send(lot, org.recorder)))
    }

    @Test
    fun `TC-ASO-065-10 the database accepts a return only for a sent lot as its own copy, clean and covering its loans`() {
        val org = Org()
        val loan = org.live(1)
        val (lot, stmts) = org.lot(listOf(org.lotRow(loan)), 103_000)
        org.exec(*stmts.toTypedArray())
        // Not before the lot is sent, nor while a cancellation waits.
        org.bad("a return is accepted for a sent lot", *org.returnRow(lot, loan).second.toTypedArray())
        org.exec(send(lot, org.recorder))
        assertNull(org.refused(*org.returnRow(lot, loan).second.toTypedArray()))

        // A clean return: one deduction per loan, at most what was asked, a reason when lower, adding up to its total.
        fun bad(
            text: String,
            vararg ret: Pair<String, List<String>>,
        ) = org.bad(text, *ret.flatMap { it.second }.toTypedArray())
        bad("a clean return has one deduction per loan of the lot", org.returnRow(lot, loan, deductions = "[]"))
        bad("a clean return has one deduction per loan of the lot", org.returnRow(lot, loan, deducted = 103_001, total = 103_001))
        // A deduction below the request with no reason (NULL) is refused, never passed by a comparison with NULL.
        bad(
            "a clean return has one deduction per loan of the lot",
            org.returnRow(lot, loan, deducted = 100_000, total = 100_000, reason = null),
        )
        bad(
            "a clean return has one deduction per loan of the lot",
            org.returnRow(lot, loan, deducted = 100_000, total = 100_000, reason = "no"),
        )
        // The reason's shape is the payment's own: trimmed and with no control character (an apply never meets a reason it refuses).
        bad(
            "a clean return has one deduction per loan of the lot",
            org.returnRow(lot, loan, deducted = 100_000, total = 100_000, reason = " Descuento parcial"),
        )
        bad(
            "a clean return has one deduction per loan of the lot",
            org.returnRow(lot, loan, deducted = 100_000, total = 100_000, reason = "Descuento\\u0007parcial"),
        )
        assertNull(
            org.refused(*org.returnRow(lot, loan, deducted = 100_000, total = 100_000, reason = "Descuento parcial").second.toTypedArray()),
        )
        assertNull(org.refused(*org.returnRow(lot, loan, deducted = 0, total = 0, reason = "Sin descuento este mes").second.toTypedArray()))
        bad("association_lot_return_clean_ck", org.returnRow(lot, loan, total = 103_001))
        bad(
            "a clean return has one deduction per loan of the lot",
            org.returnRow(lot, loan, deductions = """[{"loanId":"${UUID.randomUUID()}","deducted":103000,"reason":null}]"""),
        )
        // A return with errors keeps them and the cells; it can never be applied.
        val errored = org.returnRow(lot, loan, errors = """[{"cell":"I6","code":"REQUIRED"}]""", deductions = "[]")
        assertNull(org.refused(*errored.second.toTypedArray()))
        // The file is the lot's own attached copy, part `retorno-copia`.
        val wrong = org.stored(lot, "association-lot-return", "retorno")
        org.bad(
            "the file is the lot's own attached copy of the upload, part retorno-copia",
            *(
                wrong.second +
                    (
                        "INSERT INTO association_lot_return (id, tenant_id, lot_id, file_id, sha256, " +
                            "payroll_entry_reference, payroll_entry_date, payroll_entry_total, errors, deductions, actual_total, " +
                            "created_by) " +
                            "VALUES ('${UUID.randomUUID()}', '${org.tenant}', '$lot', '${wrong.first}', '${"a".repeat(
                                64,
                            )}', 'PL', '2027-01-28', 1, '[{\"cell\":\"A1\",\"code\":\"X\"}]'::jsonb, '[]'::jsonb, NULL, '${org.recorder}')"
                    )
            ).toTypedArray(),
        )
        // Written once: no update, no delete.
        val kept = org.returnRow(lot, loan)
        org.exec(*kept.second.toTypedArray())
        assertTrue(
            org
                .refused(
                    "UPDATE association_lot_return SET sha256 = '${"b".repeat(64)}' WHERE id = '${kept.first}'",
                )!!
                .contains("never changed or removed"),
        )
        assertTrue(org.refused("DELETE FROM association_lot_return WHERE id = '${kept.first}'")!!.contains("never deleted"))
        assertNotNull(org.refused("TRUNCATE association_lot_return"))
    }

    @Test
    fun `TC-ASO-066-10 the database applies a lot once, by its last clean return, one payment per loan adding up to the payroll entry`() {
        val org = Org()
        val loan = org.live(1)
        val (lot, stmts) = org.lot(listOf(org.lotRow(loan)), 103_000)
        org.exec(*stmts.toTypedArray())
        org.exec(send(lot, org.recorder))
        val (ret, retStmts) = org.returnRow(lot, loan)
        val (_, badStmts) =
            org.returnRow(
                lot,
                loan,
                errors = """[{"cell":"I6","code":"REQUIRED"}]""",
                deductions = "[]",
                sha = "c".repeat(64),
                at = "2027-01-28T12:30:00Z",
            )
        // Only the last return, clean, applies; an errored last return stops it.
        org.exec(*retStmts.toTypedArray())
        org.exec(*badStmts.toTypedArray())
        org.bad("only the last return is applied, and it is clean", applyLot(lot, ret, by = org.recorder))
        // After an applied-by other than the updater, a wrong hash, a missing return.
        val clean = Org()
        val l2 = clean.live(1)
        val (lot2, s2) = clean.lot(listOf(clean.lotRow(l2)), 103_000)
        clean.exec(*s2.toTypedArray())
        // An EMITIDO lot is not applied: it must be sent first.
        clean.bad("a EMITIDO lot cannot go APLICADO", lotUp(lot2, "status = 'APLICADO'", clean.recorder))
        clean.exec(send(lot2, clean.recorder))
        val (ret2, r2) = clean.returnRow(lot2, l2)
        clean.exec(*r2.toTypedArray())
        clean.bad("only the last return is applied", applyLot(lot2, ret2, sha = "d".repeat(64), by = clean.recorder))
        clean.bad(
            "the lot is applied by the person who updates",
            applyLot(lot2, ret2, by = clean.recorder).replace("applied_by = '${clean.recorder}'", "applied_by = '${clean.first}'"),
        )
        clean.bad("only the last return is applied", applyLot(lot2, UUID.randomUUID().toString(), by = clean.recorder))
        // The application without its payments is refused at commit; with them, the lot is APLICADO and the loan paid.
        clean.badAtCommit("an applied lot has one payment per loan", applyLot(lot2, ret2, by = clean.recorder))
        val pay = clean.lotePay(l2, lot2)
        clean.bad("a lot's payment is written by whoever applied the lot", clean.payRow(l2, pay))
        clean.bad(
            "it is what the applied return says",
            applyLot(lot2, ret2, by = clean.recorder),
            clean.payRow(l2, pay.copy(paidOn = "2027-01-29", at = "2027-01-29T13:00:00Z")),
        )
        clean.bad(
            "it is what the applied return says",
            applyLot(lot2, ret2, by = clean.recorder),
            clean.payRow(l2, clean.lotePay(l2, lot2, amount = 100_000, reason = "Otro motivo")),
        )
        clean.bad(
            "a lot's payment is written by whoever applied the lot",
            applyLot(lot2, ret2, by = clean.recorder),
            clean.payRow(l2, pay.copy(by = clean.first)),
        )
        val whole = listOf(applyLot(lot2, ret2, by = clean.recorder)) + clean.whole(l2, pay, 1)
        assertNull(clean.committed(*whole.toTypedArray()))
        assertEquals("APLICADO", clean.text("SELECT status FROM association_lot WHERE id = '$lot2'"))
        // An applied lot never changes; its payment is not voided on its own; the same file is applied once.
        clean.bad("a APLICADO lot does not change", lotUp(lot2, "expected_total = 1", clean.recorder))
        clean.bad(
            "a lot's payment, or a posted one, is not voided",
            "UPDATE association_loan_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${clean.voider}', updated_by = '${clean.voider}', version = version + 1 WHERE id = '${pay.id}'",
        )
        val third = clean.live(2)
        val (lot3, s3) = clean.lot(listOf(clean.lotRow(third)), 103_000, number = "RH-2027-000002")
        clean.exec(*s3.toTypedArray())
        clean.exec(send(lot3, clean.recorder))
        val (ret3, r3) = clean.returnRow(lot3, third)
        clean.exec(*r3.toTypedArray())
        clean.bad(
            "association_lot_applied_sha_uq",
            applyLot(lot3, ret3, by = clean.recorder),
            clean.payRow(third, clean.lotePay(third, lot3, number = 32)),
            clean.settle(third, 1, 200_000, 0, 0, 1, at = "2027-01-28T13:00:00Z"),
        )
        // The payments of an applied lot add up to the payroll entry's total: a lower deduction is a lower payment, with its reason.
        val fresh = Org()
        val fourth = fresh.live(1)
        val (lot4, s4) = fresh.lot(listOf(fresh.lotRow(fourth)), 103_000, number = "RH-2027-000001")
        fresh.exec(*s4.toTypedArray())
        fresh.exec(send(lot4, fresh.recorder))
        val (ret4, r4) =
            fresh.returnRow(
                lot4,
                fourth,
                deducted = 60_000,
                total = 60_000,
                reason = "Descuento parcial",
                sha = "e".repeat(64),
            )
        fresh.exec(*r4.toTypedArray())
        val partial = fresh.lotePay(fourth, lot4, number = 33, amount = 60_000, reason = "Descuento parcial")
        fresh.badAtCommit("an applied lot has one payment per loan", applyLot(lot4, ret4, sha = "e".repeat(64), by = fresh.recorder))
        assertNull(
            fresh.committed(
                applyLot(lot4, ret4, sha = "e".repeat(64), by = fresh.recorder),
                *fresh.whole(fourth, partial, 1).toTypedArray(),
            ),
        )
        assertEquals(43_000L, fresh.count("SELECT arrears FROM association_loan WHERE id = '$fourth'"))
    }

    @Test
    fun `TC-ASO-066-12 the database refuses a lot's payment for a loan that is not in the lot's rows`() {
        val org = Org()
        val loan = org.live(1)
        val absent = org.live(2)
        val (lot, stmts) = org.lot(listOf(org.lotRow(loan)), 103_000)
        org.exec(*stmts.toTypedArray())
        org.exec(send(lot, org.recorder))
        val (ret, retStmts) = org.returnRow(lot, loan)
        org.exec(*retStmts.toTypedArray())
        val pay = org.lotePay(loan, lot)
        // The accepted case: the loan of the lot's row, applied whole.
        val whole = listOf(applyLot(lot, ret, by = org.recorder)) + org.whole(loan, pay, 1)
        assertNull(org.committed(*whole.toTypedArray()))
        // A loan the lot never held: a path that matches nothing is NULL, and it is refused, not passed.
        org.bad("the loan is not in the lot's rows", org.payRow(absent, org.lotePay(absent, lot, number = 32)))
        assertEquals(1L, org.count("SELECT count(*) FROM association_loan_payment WHERE lot_id = '$lot'"))
    }

    @Test
    fun `TC-ASO-066-13 the database refuses a lot's payment the applied return does not state`() {
        // The guards that keep such a lot from being written are off, so the payment's own guard is the one tested; LOAN stands for the loan.
        fun attempt(
            text: String,
            deductions: String,
            cut: Pair<String, String> = "" to "",
        ) {
            val org = Org()
            val loan = org.live(1)
            val (lot, stmts) = org.lot(listOf(org.lotRow(loan).replace(cut.first, cut.second)), 103_000)
            val (ret, retStmts) = org.returnRow(lot, loan, deductions = deductions.replace("LOAN", loan))
            org.bad(
                text,
                "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
                "ALTER TABLE association_lot_return DISABLE TRIGGER association_lot_return_guard_tg",
                *stmts.toTypedArray(),
                send(lot, org.recorder),
                *retStmts.toTypedArray(),
                applyLot(lot, ret, by = org.recorder),
                org.payRow(loan, org.lotePay(loan, lot)),
            )
        }
        val stated = """[{"loanId":"LOAN","deducted":103000,"reason":null}]"""
        val other = """[{"loanId":"${UUID.randomUUID()}","deducted":103000,"reason":null}]"""
        // The accepted case is the whole apply of TC-ASO-066-10; here each statement the return or the row leaves out is refused.
        attempt("the loan is not in the applied return's deductions", other)
        attempt("it is what the applied return says", """[{"loanId":"LOAN","reason":null}]""")
        attempt("it is what the applied return says", """[{"loanId":"LOAN","deducted":103000,"reason":"Otro"}]""")
        attempt("it is the lot's row of this loan", stated, """"instalment":1,""" to "")
        attempt("it is the lot's row of this loan", stated, """"expected":103000""" to """"expected":102000""")
    }

    private fun Org.cancelRound(
        round: String,
        lot: String,
        requester: String,
        number: Int = 1,
    ) = listOf(
        "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) VALUES ('$round', '$tenant', 'ASOC_LOT_CANCEL', '$lot', $number, now())",
        step(round, "SUBMIT", requester),
    )

    private fun cancelRequest(
        lot: String,
        round: String,
        by: String,
    ) = lotUp(
        lot,
        "cancel_round_id = '$round', cancel_reason = 'Mes equivocado', cancel_requested_by = '$by', cancel_requested_at = '2027-01-22T10:00:00Z'",
        by,
        "2027-01-22T10:00:00Z",
    )

    @Test
    fun `TC-ASO-067-10 the database moves a lot to its cancellation round, asked by one person and decided by another`() {
        val org = Org()
        val loan = org.live(1)
        val (lot, stmts) = org.lot(listOf(org.lotRow(loan)), 103_000)
        org.exec(*stmts.toTypedArray())
        val round = UUID.randomUUID().toString()
        // The request: the lot's own OPEN ASOC_LOT_CANCEL round, submitted by the requester; whole or none.
        org.bad("a cancellation names the lot's own OPEN ASOC_LOT_CANCEL round", cancelRequest(lot, round, org.recorder))
        org.bad(
            "a cancellation names the lot's own OPEN ASOC_LOT_CANCEL round",
            *(
                org.cancelRound(round, lot, org.first) +
                    cancelRequest(lot, round, org.recorder)
            ).toTypedArray(),
        )
        org.bad("the cancellation is requested by the person who updates", lotUp(lot, "cancel_round_id = '$round'", org.recorder))
        org.bad(
            "association_lot_cancel_reason_ck",
            *(
                org.cancelRound(round, lot, org.recorder) +
                    cancelRequest(lot, round, org.recorder).replace("Mes equivocado", "No")
            ).toTypedArray(),
        )
        org.exec(*(org.cancelRound(round, lot, org.recorder) + cancelRequest(lot, round, org.recorder)).toTypedArray())
        assertEquals(round, org.text("SELECT cancel_round_id::text FROM association_lot WHERE id = '$lot'"))
        assertEquals("EMITIDO", org.text("SELECT status FROM association_lot WHERE id = '$lot'"))
        // While the request waits the lot is neither sent nor applied.
        org.bad("the sending is recorded by the person who updates, and not while a cancellation waits", send(lot, org.recorder))
        // Whoever asked neither approves nor rejects, whatever profile they hold: the lot's check and its guard.
        org.bad(
            "ANULADO follows a request, approved by the person who updates, who is not the requester",
            lotUp(lot, "status = 'ANULADO', cancelled_by = '${org.recorder}', cancelled_at = now()", org.recorder),
        )
        org.bad(
            "association_lot_cancel_author_ck",
            "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
            lotUp(lot, "status = 'ANULADO', cancelled_by = '${org.recorder}', cancelled_at = now()", org.recorder),
        )
        org.bad(
            "whoever asked for the cancellation does not reject it",
            lotUp(
                lot,
                "cancel_round_id = NULL, cancel_reason = NULL, cancel_requested_by = NULL, cancel_requested_at = NULL",
                org.recorder,
            ),
        )
        // The engine's own bar: the submitter cannot give the decision.
        org.bad("who submitted or changed the round cannot", org.step(round, "APPROVE", org.recorder))
        // Approval: the round APPROVED by the approver, the lot ANULADO by them.
        org.bad(
            "ANULADO names its ASOC_LOT_CANCEL round APPROVED by the approver",
            lotUp(lot, "status = 'ANULADO', cancelled_by = '${org.approver}', cancelled_at = now()", org.approver),
        )
        org.bad(
            "ANULADO follows a request, approved by the person who updates",
            org.step(round, "APPROVE", org.approver),
            lotUp(lot, "status = 'ANULADO', cancelled_by = '${org.approver}', cancelled_at = now()", org.first),
        )
        assertNull(
            org.committed(
                org.step(round, "APPROVE", org.approver),
                lotUp(lot, "status = 'ANULADO', cancelled_by = '${org.approver}', cancelled_at = '2027-01-22T11:00:00Z'", org.approver),
            ),
        )
        assertEquals("ANULADO", org.text("SELECT status FROM association_lot WHERE id = '$lot'"))
        org.bad("a ANULADO lot does not change", lotUp(lot, "expected_total = 1", org.recorder))
        // A cancelled lot frees the month and its loans.
        assertNull(org.refused(*org.lot(listOf(org.lotRow(loan)), 103_000, number = "RH-2027-000002").second.toTypedArray()))
    }

    @Test
    fun `TC-ASO-076-10 the database leaves a lot as it was when its cancellation is rejected, by another person than the requester`() {
        val org = Org()
        val loan = org.live(1)
        val (lot, stmts) = org.lot(listOf(org.lotRow(loan)), 103_000)
        org.exec(*stmts.toTypedArray())
        org.exec(send(lot, org.recorder))
        val round = UUID.randomUUID().toString()
        org.exec(*(org.cancelRound(round, lot, org.recorder) + cancelRequest(lot, round, org.recorder)).toTypedArray())
        val clear = "cancel_round_id = NULL, cancel_reason = NULL, cancel_requested_by = NULL, cancel_requested_at = NULL"
        val reject =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) VALUES " +
                "('${org.tenant}', '$round', 'REJECT', '${org.approver}', now(), 'No procede')"
        org.bad("a rejection follows the round REJECTED by the person who updates", lotUp(lot, clear, org.approver))
        org.bad("a rejection follows the round REJECTED by the person who updates", reject, lotUp(lot, clear, org.first))
        assertNull(org.committed(reject, lotUp(lot, clear, org.approver)))
        assertEquals("ENVIADO", org.text("SELECT status FROM association_lot WHERE id = '$lot'"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_lot WHERE id = '$lot' AND cancel_round_id IS NOT NULL"))
        // A new request follows its own round.
        val second = UUID.randomUUID().toString()
        org.exec(*org.cancelRound(second, lot, org.recorder, number = 2).toTypedArray())
        assertNull(org.refused(cancelRequest(lot, second, org.recorder)))
    }

    @Test
    fun `TC-ASO-073-10 the database isolates the collections by company and grants the application only its columns`() {
        val org = Org()
        val loan = org.live(1)
        val inLot = org.live(2)
        org.exec(*org.whole(loan, Pay(number = 1, seq = 1), 1).toTypedArray())
        val abono = extra(2, 2, 30_000)
        org.exec(
            org.payRow(loan, abono),
            org.revision(loan, abono.id, 2, "2027-02-20", 170_000, 1_700, 101_700),
            org.revision(loan, abono.id, 3, "2027-03-20", 70_000, 700, 70_700),
            org.settle(loan, 2, 170_000, 0, 0, 1, at = abono.at),
        )
        org.exec(
            org.exception(
                UUID.randomUUID().toString(),
                loan,
                1,
                instalment = 2,
                due = "2027-02-20",
                planned = 101_700,
                reference = "AISLA",
            ),
        )
        val (lot, stmts) = org.lot(listOf(org.lotRow(inLot)), 103_000)
        org.exec(*stmts.toTypedArray())
        org.exec(send(lot, org.recorder))
        org.exec(*org.returnRow(lot, inLot).second.toTypedArray())
        // The other company sees none of it and writes none of it.
        val other = Org()
        for (table in listOf(
            "association_lot",
            "association_lot_return",
            "association_loan_payment",
            "association_loan_plan_revision",
            "association_instalment_exception",
        )) {
            assertEquals(0L, TestTenants.query(other.tenant, "SELECT count(*) AS n FROM $table").single()["n"], table)
            assertTrue(TestTenants.query(org.tenant, "SELECT count(*) AS n FROM $table").single()["n"] as Long >= 1L, table)
        }
        assertTrue(other.refused(org.payRow(loan, Pay(number = 90, seq = 3)))!!.contains("its loan does not exist"))

        fun privilege(
            table: String,
            column: String,
            kind: String,
        ) = TestTenants
            .query(org.tenant, "SELECT has_column_privilege('bba_app', '$table', '$column', '$kind') AS p")
            .single()["p"] as Boolean
        for (column in listOf("number", "month", "rows", "row_count", "expected_total", "file_id", "created_by")) {
            assertTrue(privilege("association_lot", column, "INSERT"), "INSERT lot $column")
            assertFalse(privilege("association_lot", column, "UPDATE"), "UPDATE lot $column")
        }
        for (column in listOf(
            "sent_reference",
            "sent_by",
            "cancel_round_id",
            "cancel_reason",
            "cancelled_by",
            "applied_return_id",
            "applied_sha256",
            "applied_by",
            "version",
        )) {
            assertTrue(privilege("association_lot", column, "UPDATE"), "UPDATE lot $column")
        }
        for (column in listOf("applied_sha256", "applied_by", "cancelled_by", "entry_id", "sent_reference")) {
            assertFalse(privilege("association_lot", column, "INSERT"), "INSERT lot $column")
        }
        // S6's posting (`aso_posting`): the application sets and clears the entry with its poster and time, on a lot, a payment and a saving.
        for (column in listOf("entry_id", "posted_by", "posted_at")) {
            assertTrue(privilege("association_lot", column, "UPDATE"), "UPDATE lot $column")
            assertFalse(privilege("association_lot", column, "INSERT"), "INSERT lot $column")
        }
        for (column in listOf("sha256", "payroll_entry_reference", "payroll_entry_total", "errors", "deductions", "actual_total")) {
            assertTrue(privilege("association_lot_return", column, "INSERT"), "INSERT return $column")
            assertFalse(privilege("association_lot_return", column, "UPDATE"), "UPDATE return $column")
        }
        for (column in listOf(
            "number",
            "loan_id",
            "seq",
            "kind",
            "amount",
            "interest",
            "capital",
            "lines",
            "balance_after",
            "carry_after",
            "lot_id",
            "created_by",
        )) {
            assertTrue(privilege("association_loan_payment", column, "INSERT"), "INSERT payment $column")
            assertFalse(privilege("association_loan_payment", column, "UPDATE"), "UPDATE payment $column")
        }
        assertFalse(privilege("association_loan_payment", "entry_id", "INSERT"))
        for (column in listOf("entry_id", "posted_by", "posted_at")) {
            assertTrue(privilege("association_loan_payment", column, "UPDATE"), "UPDATE payment $column")
            assertFalse(privilege("association_loan_payment", column, "INSERT"), "INSERT payment $column")
        }
        for (column in listOf("void_reason", "voided_at", "voided_by")) {
            assertTrue(privilege("association_loan_payment", column, "UPDATE"), "UPDATE payment $column")
            assertFalse(privilege("association_loan_payment", column, "INSERT"), "INSERT payment $column")
        }
        for (column in listOf("payment_id", "opening", "closing")) {
            assertTrue(privilege("association_loan_plan_revision", column, "INSERT"), "INSERT revision $column")
            assertFalse(privilege("association_loan_plan_revision", column, "UPDATE"), "UPDATE revision $column")
        }
        for (column in listOf("instalment", "planned", "amount", "reference", "created_by")) {
            assertTrue(privilege("association_instalment_exception", column, "INSERT"), "INSERT exception $column")
            assertFalse(privilege("association_instalment_exception", column, "UPDATE"), "UPDATE exception $column")
        }
        for (column in listOf("decided_by", "decided_with", "decision_reference", "revoked_by", "revoke_reason", "version")) {
            assertTrue(privilege("association_instalment_exception", column, "UPDATE"), "UPDATE exception $column")
            assertFalse(privilege("association_instalment_exception", column, "INSERT"), "INSERT exception $column")
        }
        // The loan's standing: the two counters join the three; none is written with the quote.
        for (column in listOf("balance", "interest_due", "arrears", "payments_applied", "instalments_taken")) {
            assertTrue(privilege("association_loan", column, "UPDATE"), "UPDATE loan $column")
            assertFalse(privilege("association_loan", column, "INSERT"), "INSERT loan $column")
        }
        val tables =
            TestTenants
                .query(
                    org.tenant,
                    listOf(
                        "association_lot",
                        "association_lot_return",
                        "association_loan_payment",
                        "association_loan_plan_revision",
                        "association_instalment_exception",
                    ).joinToString(" UNION ALL ") {
                        "SELECT has_table_privilege('bba_app', '$it', 'DELETE') AS d, has_table_privilege('bba_app', '$it', 'SELECT') AS s"
                    },
                )
        assertTrue(tables.all { it["d"] == false && it["s"] == true })
        // Row-level security forced, one policy each.
        assertEquals(
            5L,
            org.count(
                "SELECT count(*) FROM pg_class c WHERE c.relname IN ('association_lot', 'association_lot_return', " +
                    "'association_loan_payment', " +
                    "'association_loan_plan_revision', 'association_instalment_exception') AND c.relrowsecurity AND c.relforcerowsecurity",
            ),
        )
    }
}
