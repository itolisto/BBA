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
 * The disbursement's table and the loan's two new moves (`V20261219060200__aso_disbursement`, T-ASOC S4 stage 3) broken at the database, as
 * the owner role, where the application's own checks do not reach: what the insert needs (an AUTORIZADO loan, the approved amount on the
 * planned date to the frozen payee, a verified account for a transfer, an active member and bank account, a recorder who signed neither side
 * of the release), the agreement of the disbursement with its entry, its bank-reference claim and its loan at commit, the loan's move to
 * VIGENTE and back, the void (another person, while no payment is applied), isolation and grants. Every person here is invented; the
 * time of the loan's changes is fixed (2026-12-18, the disbursement's 2026-12-20) so the planned date has a "today".
 */
class AssociationDisbursementDatabaseTest : AbstractApiTest() {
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

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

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
                    "'EXTRAFINANCIAMIENTO', 300000, 1200, 'HASTA_100K', 'TARIFARIO', 'VENCIDA', 3, '[]'::jsonb, '2026-12-20', 'Compra', " +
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

    /** The statements of a disbursement up to its row, without the loan's move: the guard's tests. */
    private fun Org.upToRow(
        loan: String,
        number: Int,
        by: String = recorder,
        method: String = "CHEQUE",
        reference: String = "R-$number",
        date: String = "2026-12-20",
        amount: Long = 300_000,
        receivable: UUID = account("112"),
        payee: String = "b".repeat(64),
        bankAccount: String = bank,
        at: String = "2026-12-20T15:00:00Z",
    ): Array<String> {
        val id = UUID.randomUUID().toString()
        return (
            entry(id, number, by, amount = amount, date = date, debit = receivable) +
                row(
                    id,
                    loan,
                    number,
                    by = by,
                    method = method,
                    reference = reference,
                    date = date,
                    amount = amount,
                    receivable = receivable,
                    payee = payee,
                    bankAccount = bankAccount,
                    at = at,
                )
        ).toTypedArray()
    }

    @Test
    fun `TC-ASO-053-12 the database writes a disbursement for an AUTORIZADO loan, once live, whole, by who signed neither side`() {
        val org = Org()
        val loan = org.authorised(1)
        val other = org.authorised(2)
        val third = org.authorised(3)

        // The approved amount, on the planned date, to the order's payee; not before the signing date nor after today.
        org.bad("the approved amount, on the planned date, to the order's payee", *org.upToRow(loan, 1, amount = 299_999))
        org.bad("the approved amount, on the planned date, to the order's payee", *org.upToRow(loan, 1, date = "2026-12-19"))
        org.bad("the approved amount, on the planned date, to the order's payee", *org.upToRow(loan, 1, payee = "c".repeat(64)))
        org.bad("not before the pagaré's signing date nor after today", *org.upToRow(loan, 1, at = "2026-12-19T15:00:00Z"))
        // The recorder signed neither side of the release, whatever profile they hold.
        org.bad("whoever signed the release does not record", *org.upToRow(loan, 1, by = org.first))
        org.bad("whoever signed the release does not record", *org.upToRow(loan, 1, by = org.second))
        // Shapes.
        org.bad("association_disbursement_method_ck", *org.upToRow(loan, 1, method = "EFECTIVO"))
        org.bad("association_disbursement_reference_ck", *org.upToRow(loan, 1, reference = " x"))
        org.bad("association_disbursement_reference_ck", *org.upToRow(loan, 1, reference = "x".repeat(41)))
        // A transfer goes to verified bank details; a cheque needs none.
        org.bad("a transfer goes to verified bank details", *org.upToRow(loan, 1, method = "ACH"))
        org.bad("a transfer goes to verified bank details", *org.upToRow(loan, 1, method = "ELECTRONICO"))
        org.bankDetails(verified = false)
        org.bad("a transfer goes to verified bank details", *org.upToRow(loan, 1, method = "ACH"))
        assertNull(org.refused(*org.upToRow(loan, 1)))
        org.bankDetails(verified = true)
        assertNull(org.refused(*org.upToRow(loan, 1, method = "ACH")))
        assertNull(org.refused(*org.upToRow(loan, 1, method = "ELECTRONICO")))
        // Paid from an active bank account to another account than its own.
        org.bad("paid from an active bank account", *org.upToRow(loan, 1, receivable = org.account("1110101")))
        org.exec("UPDATE bank_account SET active = false, version = version + 1 WHERE id = '${org.bank}'")
        org.bad("paid from an active bank account", *org.upToRow(loan, 1))
        org.exec("UPDATE bank_account SET active = true, version = version + 1 WHERE id = '${org.bank}'")
        // Only for an AUTORIZADO loan whose member is ACTIVO.
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '2026-01-01', version = version + 1 WHERE id = '${org.member}'",
        )
        org.bad("the member is not ACTIVO", *org.upToRow(loan, 1))
        org.exec("UPDATE association_member SET status = 'ACTIVO', left_on = NULL, version = version + 1 WHERE id = '${org.member}'")
        val ghost = UUID.randomUUID().toString()
        org.bad("its loan does not exist", *org.upToRow(ghost, 1))
        // The loan's move closes the circuit; the whole disbursement commits.
        val (id, whole) = org.disburse(loan, 1)
        assertNull(org.refused(*whole.toTypedArray()))
        assertNull(org.committed(*whole.toTypedArray()))
        assertEquals("VIGENTE", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE id = '$id' AND status = 'REGISTRADO'"))
        // One live disbursement per loan: the loan is VIGENTE, so a second is refused as the loan's status; with the loan still AUTORIZADO
        // (the loan's move not yet made) the live one is refused as such.
        org.bad("a disbursement is written for an AUTORIZADO loan", *org.upToRow(loan, 2))
        org.bad("has a live disbursement already", *(org.upToRow(other, 2, reference = "R-A") + org.upToRow(other, 3, reference = "R-B")))
        // Another loan is another row; the number is unique per company.
        assertNull(org.refused(*org.upToRow(other, 2)))
        org.bad(
            "association_disbursement_number_uq",
            *(org.upToRow(other, 2, reference = "R-A") + org.upToRow(third, 2, reference = "R-B")),
        )
        // Append-only: the application never deletes, nor does the owner.
        assertTrue(org.refused("DELETE FROM association_disbursement WHERE id = '$id'")!!.contains("never deleted"))
        assertNotNull(org.refused("TRUNCATE association_disbursement"))
    }

    @Test
    fun `TC-ASO-053-13 the database keeps the disbursement, its entry, its bank reference and its loan in agreement at commit`() {
        val org = Org()
        val loan = org.authorised(1)

        /** A disbursement whose parts the caller shapes: the entry, the claim, the row and the loan's move. */
        fun parts(
            number: Int,
            entry: (String) -> List<String> = { org.entry(it, number, org.recorder) },
            claim: String? = "CHEQUE",
            move: Boolean = true,
            method: String = "CHEQUE",
        ): Array<String> {
            val id = UUID.randomUUID().toString()
            return (
                entry(id) +
                    listOfNotNull(
                        claim?.let { org.claim(id, it, "R-$number") },
                        org.row(id, loan, number, method = method, reference = "R-$number"),
                        if (move) org.vigente(loan) else null,
                    )
            ).toTypedArray()
        }
        // The entry is the disbursement's own EG, of the amount, on its date, referencing its number.
        org.badAtCommit("its entry must be its own EG", *parts(1, entry = { org.entry(it, 1, org.recorder, amount = 299_000) }))
        org.badAtCommit("its entry must be its own EG", *parts(1, entry = { org.entry(it, 1, org.recorder, date = "2026-12-19") }))
        org.badAtCommit(
            "its entry must be its own EG",
            *parts(1, entry = { org.entry(it, 1, org.recorder, reference = "DS-$NUM_YEAR-000099") }),
        )
        // One debit on the receivable account and one credit on the bank account's ledger account.
        org.badAtCommit(
            "one debit on the receivable account and one credit",
            *parts(1, entry = { org.entry(it, 1, org.recorder, debit = org.account("21")) }),
        )
        org.badAtCommit(
            "one debit on the receivable account and one credit",
            *parts(1, entry = { org.entry(it, 1, org.recorder, credit = org.account("21")) }),
        )
        // The reference is claimed, as the method's kind.
        org.badAtCommit("holds its bank reference", *parts(1, claim = null))
        org.badAtCommit("holds its bank reference", *parts(1, claim = "ACH"))
        // The loan is VIGENTE exactly while a live disbursement stands.
        org.badAtCommit("VIGENTE exactly while a live disbursement stands", *parts(1, move = false))
        // An entry of a disbursement that has no row is refused from the journal's side.
        org.badAtCommit("is that disbursement's entry", *org.entry(UUID.randomUUID().toString(), 1, org.recorder).toTypedArray())
        // Nothing of those stayed; the whole one commits.
        assertEquals(0L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry"))
        assertNull(org.committed(*parts(1)))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE status = 'REGISTRADO'"))
        // The journal entry of a live disbursement cannot be reversed alone.
        val live = org.text("SELECT id::text FROM association_disbursement")
        val entry = org.text("SELECT entry_id::text FROM association_disbursement")
        org.badAtCommit(
            "its entry must be its own EG",
            *org
                .voidIt(live, loan, entry = entry)
                .drop(1)
                .dropLast(1)
                .toTypedArray(),
        )
    }

    @Test
    fun `TC-ASO-053-14 the database moves a loan to VIGENTE only with its live disbursement and the opening standing`() {
        val org = Org()
        val loan = org.authorised(1)
        val id = UUID.randomUUID().toString()
        val head = org.entry(id, 1, org.recorder) + listOf(org.claim(id, "CHEQUE", "R-1"), org.row(id, loan, 1, reference = "R-1"))

        // No live disbursement, no VIGENTE.
        org.bad("VIGENTE follows a live REGISTRADO disbursement", org.vigente(loan))
        // By the person who recorded it, with the opening standing, and nothing else.
        org.bad("recorded by the person who updates", *(head + org.vigente(loan, by = org.voider)).toTypedArray())
        org.bad(
            "balance the approved amount",
            *(head + org.vigente(loan, set = "balance = 299999, interest_due = 0, arrears = 0")).toTypedArray(),
        )
        org.bad(
            "balance the approved amount",
            *(head + org.vigente(loan, set = "balance = 300000, interest_due = 1, arrears = 0")).toTypedArray(),
        )
        org.bad(
            "balance the approved amount",
            *(head + org.vigente(loan, set = "balance = 300000, interest_due = 0, arrears = 5")).toTypedArray(),
        )
        org.bad(
            "touches a column it may not",
            *(head + org.vigente(loan, set = "balance = 300000, interest_due = 0, arrears = 0, payments_applied = 1")).toTypedArray(),
        )
        org.bad(
            "touches a column it may not",
            *(head + org.vigente(loan, set = "balance = 300000, interest_due = 0, arrears = 0, purpose = 'Otro'")).toTypedArray(),
        )
        org.bad("every change raises the version by one", *(head + org.vigente(loan, version = 9)).toTypedArray())
        assertNull(org.refused(*(head + org.vigente(loan)).toTypedArray()))
        // A standing never exists before VIGENTE, nor exceeds the amount lent (by the checks, the guard off).
        val off = "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg"
        val standing = "association_loan_standing_ck"
        assertTrue(
            org
                .refused(
                    off,
                    "UPDATE association_loan SET balance = 5, interest_due = 0, arrears = 0 WHERE id = '$loan'",
                )!!
                .contains(standing),
        )
        assertTrue(org.refused(off, "UPDATE association_loan SET payments_applied = 1 WHERE id = '$loan'")!!.contains(standing))
        assertTrue(
            org
                .refused(
                    off,
                    "UPDATE association_loan SET status = 'VIGENTE', balance = 300001, interest_due = 0, arrears = 0 WHERE id = '$loan'",
                )!!
                .contains(standing),
        )
        assertTrue(org.refused(off, "UPDATE association_loan SET status = 'VIGENTE', balance = 5 WHERE id = '$loan'")!!.contains(standing))
        assertTrue(
            org.refused(off, "UPDATE association_loan SET balance = -1 WHERE id = '$loan'")!!.contains("association_loan_balance_ck"),
        )
        // The old refusals stand: nothing else leaves AUTORIZADO, and PAGADO stays S5's.
        org.bad("cannot go PAGADO", *(head + org.up(loan, "status = 'PAGADO'", 7, org.recorder)).toTypedArray())
        org.bad("cannot go AUTORIZADO", org.up(loan, "purpose = 'Otro'", 7, org.second))
        org.bad("cannot go RECHAZADO", org.up(loan, "status = 'RECHAZADO'", 7, org.second))
        // Committed, VIGENTE changes by no move but the void's.
        assertNull(org.committed(*(head + org.vigente(loan)).toTypedArray()))
        org.bad("cannot go PAGADO", org.up(loan, "status = 'PAGADO'", 8, org.recorder))
        org.bad("cannot go VIGENTE", org.up(loan, "status = 'VIGENTE'", 8, org.recorder))
    }

    @Test
    fun `TC-ASO-054-10 the database voids a disbursement by another person, while no payment is applied, and sends the loan back`() {
        val org = Org()
        org.bankDetails(verified = true)
        val loan = org.authorised(1)
        val (id, whole) = org.disburse(loan, 1, method = "ACH")
        org.exec(*whole.toTypedArray())

        // Never by whoever recorded it (the administrator, who holds both codes, is one person), nor by someone else's name.
        org.bad("whoever recorded a disbursement cannot void it", *org.voidIt(id, loan, by = org.recorder).toTypedArray())
        org.bad(
            "voider is the person who updates",
            "UPDATE association_disbursement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${org.voider}', " +
                "updated_by = '${org.first}', updated_at = now(), version = version + 1 WHERE id = '$id'",
        )
        val off = "ALTER TABLE association_disbursement DISABLE TRIGGER association_disbursement_guard_tg"
        assertTrue(
            org
                .refused(
                    off,
                    "UPDATE association_disbursement SET status = 'ANULADO', void_reason = 'x', voided_at = now()," +
                        "voided_by = '${org.recorder}', " +
                        "updated_by = '${org.voider}', version = version + 1 WHERE id = '$id'",
                )!!
                .contains("association_disbursement_void_author_ck"),
        )
        // Only the void changes it: nothing else, not by a version jump, not back to REGISTRADO.
        for (set in listOf(
            "amount = 1",
            "reference = 'X'",
            "number = 'DS-$NUM_YEAR-000099'",
            "method = 'CHEQUE'",
            "bank_account_id = '${UUID.randomUUID()}'",
            "disbursement_date = '2026-12-19'",
            "payee_fingerprint = '${"c".repeat(64)}'",
            "entry_id = '${UUID.randomUUID()}'",
            "created_by = '${org.voider}'",
            "loan_id = '${org.authorised(2)}'",
            "receivable_account_id = '${org.account("21")}'",
        )) {
            org.bad(
                "only the void changes a disbursement",
                "UPDATE association_disbursement SET $set, version = version + 1 WHERE id = '$id'",
            )
        }
        org.bad(
            "every change raises the version by one",
            "UPDATE association_disbursement SET updated_by = '${org.voider}' WHERE id = '$id'",
        )
        org.bad(
            "its only change is the void",
            "UPDATE association_disbursement SET version = version + 1, updated_by = '${org.voider}' WHERE id = '$id'",
        )
        // The loan does not go back alone, nor with the wrong person, nor with a standing.
        org.bad(
            "back to AUTORIZADO only once its disbursement is voided",
            org.up(loan, "status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL", 8, org.voider),
        )
        org.bad(
            "back to AUTORIZADO only once its disbursement is voided",
            *(
                org.voidIt(id, loan, by = org.voider).dropLast(1) +
                    org.up(loan, "status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL", 8, org.first)
            ).toTypedArray(),
        )
        org.bad(
            "AUTORIZADO has no balance",
            *(
                org.voidIt(
                    id,
                    loan,
                    by = org.voider,
                    loanSet = "status = 'AUTORIZADO', balance = 300000, interest_due = NULL, arrears = NULL",
                )
            ).toTypedArray(),
        )
        // A payment applied stops both: the disbursement's void and the loan's return.
        val paid =
            arrayOf(
                "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
                "ALTER TABLE association_loan DISABLE TRIGGER association_loan_standing_check_tg",
                "UPDATE association_loan SET payments_applied = 1 WHERE id = '$loan'",
                "ALTER TABLE association_loan ENABLE TRIGGER association_loan_standing_check_tg",
                "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
            )
        org.bad(
            "voided while its loan is VIGENTE and no payment is applied",
            *(paid.toList() + org.voidIt(id, loan, by = org.voider)).toTypedArray(),
        )
        org.bad(
            "not sent back to AUTORIZADO",
            *(
                paid.toList() +
                    org.up(
                        loan,
                        "status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL",
                        8,
                        org.voider,
                    )
            ).toTypedArray(),
        )
        // Voided at commit: the entry reversed and voided, the transfer's reference released, the loan back at AUTORIZADO.
        org.badAtCommit("VIGENTE exactly while a live disbursement stands", *org.voidIt(id, loan).dropLast(1).toTypedArray())
        org.badAtCommit(
            "its entry must be its own EG",
            "UPDATE association_disbursement SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${org.voider}', " +
                "updated_by = '${org.voider}', updated_at = now(), version = version + 1 WHERE id = '$id'",
            org.up(loan, "status = 'AUTORIZADO', balance = NULL, interest_due = NULL, arrears = NULL", 8, org.voider),
        )
        assertNull(org.committed(*org.voidIt(id, loan, by = org.voider, release = true).toTypedArray()))
        assertEquals("AUTORIZADO", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertEquals("ANULADO", org.text("SELECT status FROM association_disbursement WHERE id = '$id'"))
        assertEquals(1L, org.count("SELECT count(*) FROM bank_reference WHERE document_id = '$id' AND released_at IS NOT NULL"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_loan WHERE id = '$loan' AND balance IS NULL AND payments_applied = 0"))
        // A voided disbursement never changes again, and the loan takes a new one: a second live row, another number and reference.
        org.bad(
            "its only change is the void",
            "UPDATE association_disbursement SET status = 'REGISTRADO', version = version + 1, updated_by = '${org.voider}' WHERE id = '$id'",
        )
        val (again, second) = org.disburse(loan, 2, method = "ACH")
        assertNull(org.committed(*second.map { it.replace("version = 7", "version = 9") }.toTypedArray()))
        assertEquals("VIGENTE", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertEquals(2L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '$loan'"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '$loan' AND status = 'REGISTRADO'"))
        assertNotNull(again)
    }

    @Test
    fun `TC-ASO-054-11 the database lets the administrator record or void, but never both on one disbursement`() {
        val org = Org()
        val administrator = UUID.randomUUID().toString()
        val loan = org.authorised(1)
        val (id, whole) = org.disburse(loan, 1, by = administrator)
        org.exec(*whole.toTypedArray())
        // The same person holds both codes and is one user: the recorder's void is refused, another's is not.
        org.bad("whoever recorded a disbursement cannot void it", *org.voidIt(id, loan, by = administrator).toTypedArray())
        assertNull(org.refused(*org.voidIt(id, loan, by = org.voider).toTypedArray()))
        // An administrator who signed the release does not record (the signer is barred whatever the profile).
        val signer = org.authorised(2)
        org.bad("whoever signed the release does not record", *org.upToRow(signer, 2, by = org.first))
    }

    @Test
    fun `TC-ASO-053-15 the database isolates the disbursements by company and grants the application only its columns`() {
        val org = Org()
        val loan = org.authorised(1)
        val (id, whole) = org.disburse(loan, 1)
        org.exec(*whole.toTypedArray())
        val stranger = Org()
        assertEquals(
            0L,
            TestTenants
                .query(stranger.tenant, "SELECT count(*) FROM association_disbursement")
                .single()
                .values
                .single(),
        )
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement"))
        assertNotNull(TestTenants.ownerAttempt(stranger.tenant, org.row(UUID.randomUUID().toString(), loan, 5)))

        // The row's own checks, the guard off.
        val off = "ALTER TABLE association_disbursement DISABLE TRIGGER association_disbursement_guard_tg"

        fun checked(
            check: String,
            set: String,
        ) = assertTrue(org.refused(off, "UPDATE association_disbursement SET $set WHERE id = '$id'")!!.contains(check), check)
        checked("association_disbursement_number_ck", "number = 'DS-1'")
        checked("association_disbursement_amount_ck", "amount = 0")
        checked("association_disbursement_amount_ck", "amount = 1000000000001")
        checked("association_disbursement_payee_fingerprint_ck", "payee_fingerprint = 'ABC'")
        checked("association_disbursement_void_ck", "status = 'ANULADO'")
        checked("association_disbursement_void_ck", "void_reason = 'x'")
        checked(
            "association_disbursement_void_reason_ck",
            "status = 'ANULADO', void_reason = '${"x".repeat(201)}', voided_at = now(), voided_by = '${UUID.randomUUID()}'",
        )
        checked(
            "association_disbursement_void_reason_ck",
            "status = 'ANULADO', void_reason = '', voided_at = now(), voided_by = '${UUID.randomUUID()}'",
        )
        // Exactly 200 characters is within the cap: whatever else refuses this update, it is not the reason's check.
        assertTrue(
            org
                .refused(
                    off,
                    "UPDATE association_disbursement SET status = 'ANULADO', void_reason = '${"x".repeat(200)}', voided_at = now(), " +
                        "voided_by = '${UUID.randomUUID()}' WHERE id = '$id'",
                )?.contains("association_disbursement_void_reason_ck") != true,
        )
        checked("association_disbursement_status_ck", "status = 'PENDIENTE'")
        // No row leaves the tenant: the foreign keys are composite.
        assertNotNull(org.refused(off, "UPDATE association_disbursement SET loan_id = '${UUID.randomUUID()}' WHERE id = '$id'"))
        assertTrue(org.refused("DELETE FROM association_disbursement WHERE id = '$id'")!!.contains("never deleted"))

        fun privilege(
            table: String,
            column: String,
            kind: String,
        ) = TestTenants
            .query(org.tenant, "SELECT has_column_privilege('bba_app', '$table', '$column', '$kind') AS p")
            .single()["p"] as Boolean
        for (column in listOf(
            "number",
            "loan_id",
            "bank_account_id",
            "method",
            "reference",
            "disbursement_date",
            "amount",
            "receivable_account_id",
            "payee_fingerprint",
            "entry_id",
            "status",
            "created_by",
        )) {
            assertTrue(privilege("association_disbursement", column, "INSERT"), "INSERT $column")
        }
        for (column in listOf("void_reason", "voided_at", "voided_by")) {
            assertFalse(privilege("association_disbursement", column, "INSERT"), "INSERT $column")
        }
        for (column in listOf("status", "void_reason", "voided_at", "voided_by", "updated_by", "version")) {
            assertTrue(privilege("association_disbursement", column, "UPDATE"), "UPDATE $column")
        }
        for (column in listOf(
            "number",
            "loan_id",
            "bank_account_id",
            "method",
            "reference",
            "amount",
            "payee_fingerprint",
            "entry_id",
            "created_by",
        )) {
            assertFalse(privilege("association_disbursement", column, "UPDATE"), "UPDATE $column")
        }
        for (column in listOf("balance", "interest_due", "arrears")) {
            assertTrue(privilege("association_loan", column, "UPDATE"), "UPDATE $column")
            assertFalse(privilege("association_loan", column, "INSERT"), "INSERT $column")
        }
        // The payments' counter is S5's (`V20261219061000__aso_collections` grants its update); the quote never writes it.
        assertTrue(privilege("association_loan", "payments_applied", "UPDATE"))
        assertFalse(privilege("association_loan", "payments_applied", "INSERT"))
        val tables =
            TestTenants
                .query(
                    org.tenant,
                    "SELECT has_table_privilege('bba_app', 'association_disbursement', 'DELETE') AS d, " +
                        "has_table_privilege('bba_app', 'association_disbursement', 'SELECT') AS s",
                ).single()
        assertEquals(false, tables["d"])
        assertEquals(true, tables["s"])
        // The orders' index and the live one's.
        assertEquals(
            2L,
            org.count(
                "SELECT count(*) FROM pg_indexes WHERE indexname IN ('association_loan_orders_ix', 'association_disbursement_live_uq')",
            ),
        )
    }
}
