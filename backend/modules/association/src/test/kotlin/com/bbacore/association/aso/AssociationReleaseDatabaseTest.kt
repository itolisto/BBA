package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * The release's tables (`V20261219060100__aso_release`, T-ASOC S4 stage 2) broken at the database, as the owner role, where the application's
 * own checks do not reach: what the move to `EN_LIBERACION` needs (the signed pagaré, its round and the people noted on it), the signatures,
 * the authorisation, a signer's rejection, the unique hash and reference, the append-only log, isolation and grants. Every person here is
 * invented; the time of the loan's changes is fixed (2026-12-18) so the signing date has a "today".
 */
class AssociationReleaseDatabaseTest : AbstractApiTest() {
    private inner class Org(
        val tenant: UUID = TestTenants.create(),
    ) {
        val creator = UUID.randomUUID().toString()
        val analyst = UUID.randomUUID().toString()
        val approver = UUID.randomUUID().toString()
        val uploader = UUID.randomUUID().toString()
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val third = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        private var sequence = 0

        init {
            exec("INSERT INTO association_settings (tenant_id) VALUES ('$tenant')")
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, " +
                    "hired_on, affiliated_on, created_by) " +
                    "VALUES ('$member', '$tenant', 'ASO-$NUM_YEAR-000001', 'E-1', 'Asociado demo 1', 'ACTIVO', '2019-01-10', '2020-02-15', '$creator')",
            )
        }

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        fun refused(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

        /** The same, with the loan's guard off: what the CHECKs alone refuse. */
        fun refusedByChecks(vararg sql: String): String? =
            TestTenants.ownerAttempt(tenant, "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg", *sql)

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

        fun number() = "SC-" + (++sequence).toString().padStart(6, '0')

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
            reason: String? = null,
        ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
            "VALUES ('$tenant', '$round', '$kind', '$actor', now(), ${if (reason == null) "NULL" else "'$reason'"})"

        fun round(
            id: String,
            type: String,
            loan: String,
        ) = "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
            "VALUES ('$id', '$tenant', '$type', '$loan', 1, now())"

        /** An approved loan with its plan, the pagaré issued (on 2026-12-15, the disbursement planned for 2026-12-20). Answers the loan. */
        fun approved(
            contract: String,
            issued: Boolean = true,
            issuer: String = approver,
        ): String {
            val loan = UUID.randomUUID().toString()
            val credit = UUID.randomUUID().toString()
            exec(
                "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, " +
                    "band, policy, method, term_months, " +
                    "overrides, disbursement_date, purpose, created_by, updated_by) VALUES ('$loan', " +
                    "'$tenant', '${number()}', '$member', " +
                    "'EXTRAFINANCIAMIENTO', 300000, 1200, 'HASTA_100K', 'TARIFARIO', 'VENCIDA', 3, '[]'::jsonb, '2026-12-20', 'Compra', " +
                    "'$creator', '$creator')",
                round(credit, "ASOC_CREDIT", loan),
                step(credit, "SUBMIT", analyst),
                step(credit, "EDIT", creator),
                up(
                    loan,
                    "status = 'EN_APROBACION', request_reference = 'SOL-$contract', " +
                        "analysis_result = 'FAVORABLE', analysis_text = 'Cumple', " +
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
            )
            if (issued) {
                exec(
                    up(
                        loan,
                        "promissory_number = 'PG-$NUM_YEAR-${contract.takeLast(
                            6,
                        )}', promissory_issue_place = 'Ciudad', promissory_payment_place = 'Ciudad', " +
                            "promissory_issued_on = '2026-12-15', promissory_issued_by = '$issuer'",
                        4,
                        issuer,
                    ),
                )
            }
            return loan
        }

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

        /** A stored file of the loan, attached unless said otherwise. */
        fun file(
            owner: String,
            purpose: String = "association-promissory-note",
            type: String = "application/pdf",
            attached: Boolean = true,
            part: String = "pagare-copia",
        ): String {
            val id = UUID.randomUUID().toString()
            exec(
                "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, " +
                    "content_type, size, status, expires_at, " +
                    "created_by) VALUES ('$id', '$tenant', '${UUID.randomUUID()}', '$part', '$purpose', '$owner', " +
                    "'t/$tenant/$purpose/$owner/$id', '$type', 1000, 'PENDING', now() + interval '15 minutes', '$uploader')",
            )
            if (attached) exec("UPDATE stored_file SET status = 'ATTACHED', version = 2, updated_at = now() WHERE id = '$id'")
            return id
        }

        /** A release round of the loan: the uploader submits it, the credit's people are noted as editors (the uploader's own edit is not needed). */
        fun releaseRound(
            loan: String,
            submitter: String = uploader,
            editors: List<String> = listOf(creator, analyst, approver),
        ): String {
            val id = UUID.randomUUID().toString()
            exec(round(id, "ASOC_RELEASE", loan), step(id, "SUBMIT", submitter))
            editors.filter { it != submitter }.forEach { exec(step(id, "EDIT", it)) }
            return id
        }

        /** A fresh approved loan with its file and a release round of the given shape: (loan, file, round). */
        fun variant(
            contract: String,
            submitter: String = uploader,
            editors: List<String> = listOf(creator, analyst, approver),
            issuer: String = approver,
        ): Triple<String, String, String> {
            val loan = approved(contract, issuer = issuer)
            return Triple(loan, file(loan), releaseRound(loan, submitter, editors))
        }

        fun filing(
            file: String,
            round: String,
            sha: String,
            signedOn: String = "2026-12-17",
            reference: String = "FIRMA-${UUID.randomUUID().toString().take(8)}",
            by: String = uploader,
        ) = "status = 'EN_LIBERACION', promissory_file_id = '$file', promissory_sha256 = '$sha', promissory_uploaded_by = '$by', " +
            "promissory_uploaded_at = '2026-12-18T12:00:00Z', signed_on = '$signedOn', contract_signed_reference = '$reference', " +
            "release_round_id = '$round'"

        /** A committed loan EN_LIBERACION (version 5). Answers (loan, round). */
        fun inRelease(
            seed: Int,
            contract: String = "CT-$NUM_YEAR-%06d".format(seed),
            issuer: String = approver,
        ): Pair<String, String> {
            val loan = approved(contract, issuer = issuer)
            val file = file(loan)
            val round = releaseRound(loan, editors = listOf(creator, analyst, approver, issuer).distinct())
            exec(up(loan, filing(file, round, hash(seed)), 5, uploader))
            return loan to round
        }

        fun signature(
            loan: String,
            round: String,
            seat: String,
            signer: String,
            at: String = "2026-12-18T13:00:00Z",
            act: String? = null,
        ) = "INSERT INTO association_release_signature (tenant_id, loan_id, round_id, seat, signer, signed_at, act_reference) " +
            "VALUES ('$tenant', '$loan', '$round', '$seat', '$signer', '$at', ${if (act == null) "NULL" else "'$act'"})"

        /** The authorisation's columns, dated at the second signature. */
        fun authorised(
            number: Int,
            at: String = "2026-12-18T14:00:00Z",
        ) = "status = 'AUTORIZADO', loan_number = 'PR-$NUM_YEAR-%06d', order_number = 'SD-$NUM_YEAR-%06d', " +
            "payee_fingerprint = '${"b".repeat(
                64,
            )}', released_at = '$at'"
                .format(number, number)
    }

    private fun Org.bad(
        text: String,
        vararg sql: String,
    ) {
        val answer = refused(*sql)
        assertTrue(answer != null && answer.contains(text), "expected '$text' for ${sql.last()}, got $answer")
    }

    private fun Org.badByChecks(
        text: String,
        vararg sql: String,
    ) {
        val answer = refusedByChecks(*sql)
        assertTrue(answer != null && answer.contains(text), "expected '$text' for ${sql.last()}, got $answer")
    }

    @Test
    fun `TC-ASO-049-09 the database files the signed pagaré once, whole, by the person who updates`() {
        val org = Org()
        val loan = org.approved("CT-$NUM_YEAR-000001")
        val file = org.file(loan)
        val round = org.releaseRound(loan)
        val sha = org.hash(1)
        val ok = org.filing(file, round, sha)

        // The pagaré is issued first.
        val unissued = org.approved("CT-$NUM_YEAR-000002", issued = false)
        org.bad(
            "EN_LIBERACION needs the pagaré issued",
            org.up(unissued, org.filing(org.file(unissued), org.releaseRound(unissued), org.hash(2)), 4, org.uploader),
        )
        // The seven columns come whole, and by the person who updates.
        org.bad(
            "filed whole",
            org.up(
                loan,
                ok.replace(
                    ", contract_signed_reference = " + ok.substringAfter("contract_signed_reference = ").substringBefore(","),
                    "",
                ),
                5,
                org.uploader,
            ),
        )
        org.bad("filed whole, by the person who updates", org.up(loan, ok, 5, org.approver))
        org.bad("filed whole, by the person who updates", org.up(loan, org.filing(file, round, sha, by = org.creator), 5, org.uploader))
        org.bad("every change raises the version by one", org.up(loan, ok, 6, org.uploader))
        // The signing date: not after today (2026-12-18), not before the issue (2026-12-15), not after the planned disbursement (2026-12-20).
        org.bad("not signed after today", org.up(loan, org.filing(file, round, sha, signedOn = "2026-12-19"), 5, org.uploader))
        org.bad("association_loan_signed_on_ck", org.up(loan, org.filing(file, round, sha, signedOn = "2026-12-14"), 5, org.uploader))
        org.bad(
            "association_loan_signed_on_ck",
            org.up(loan, org.filing(file, round, sha, signedOn = "2026-12-21"), 5, org.uploader, at = "2026-12-30T12:00:00Z"),
        )
        assertNull(org.refused(org.up(loan, org.filing(file, round, sha, signedOn = "2026-12-15"), 5, org.uploader)))
        assertNull(org.refused(org.up(loan, org.filing(file, round, sha, signedOn = "2026-12-18"), 5, org.uploader)))
        // The file is this loan's own attached pagaré, of a type the pagaré may be.
        val other = org.approved("CT-$NUM_YEAR-000003")
        val otherRound = org.releaseRound(other)
        for (bad in listOf(
            org.file(loan, purpose = "product-photo"),
            org.file(loan, attached = false),
            org.file(loan, type = "image/webp"),
            org.file(other),
            // The client's upload, whose presigned link it still holds, is never the loan's file (the server's copy is `pagare-copia`).
            org.file(loan, part = "pagare"),
        )) {
            org.bad("own attached pagaré", org.up(loan, org.filing(bad, round, sha), 5, org.uploader))
        }
        assertNull(org.refused(org.up(loan, org.filing(org.file(loan, type = "image/png"), round, sha), 5, org.uploader)))
        assertNull(org.refused(org.up(loan, org.filing(org.file(loan, type = "image/jpeg"), round, sha), 5, org.uploader)))
        org.bad("own attached pagaré", org.up(loan, org.filing(UUID.randomUUID().toString(), round, sha), 5, org.uploader))
        // The round is the loan's own OPEN release round.
        val credit = org.text("SELECT credit_round_id::text FROM association_loan WHERE id = '$loan'")
        org.bad("OPEN ASOC_RELEASE round", org.up(loan, org.filing(file, credit, sha), 5, org.uploader))
        org.bad("OPEN ASOC_RELEASE round", org.up(loan, org.filing(file, otherRound, sha), 5, org.uploader))
        org.bad("OPEN ASOC_RELEASE round", org.up(loan, org.filing(file, UUID.randomUUID().toString(), sha), 5, org.uploader))

        // The round's steps: the uploader's submission and the credit's people noted as editors, nothing else.
        fun shaped(
            contract: String,
            text: String,
            submitter: String = org.uploader,
            editors: List<String> = listOf(org.creator, org.analyst, org.approver),
        ) {
            val (l, f, r) = org.variant(contract, submitter, editors)
            org.bad(text, org.up(l, org.filing(f, r, sha), 5, org.uploader))
        }
        shaped("CT-$NUM_YEAR-000011", "all noted on the release round", editors = listOf(org.creator, org.analyst))
        shaped("CT-$NUM_YEAR-000012", "all noted on the release round", editors = listOf(org.analyst, org.approver))
        shaped("CT-$NUM_YEAR-000013", "all noted on the release round", editors = listOf(org.creator, org.approver))
        shaped(
            "CT-$NUM_YEAR-000014",
            "edits of the credit's people only",
            editors = listOf(org.creator, org.analyst, org.approver, org.first),
        )
        shaped("CT-$NUM_YEAR-000015", "submission of whoever files the pagaré", submitter = org.first)
        // Whoever issued the pagaré, when it is not the approver, is noted too (and is no more than an editor).
        val (issued, issuedFile, issuedRound) = org.variant("CT-$NUM_YEAR-000016", issuer = org.second)
        org.bad(
            "pagaré's issuer are all noted on the release round",
            org.up(issued, org.filing(issuedFile, issuedRound, org.hash(16)), 5, org.uploader),
        )
        val (noted, notedFile, notedRound) =
            org.variant(
                "CT-$NUM_YEAR-000017",
                editors = listOf(org.creator, org.analyst, org.approver, org.second),
                issuer = org.second,
            )
        assertNull(org.refused(org.up(noted, org.filing(notedFile, notedRound, org.hash(17)), 5, org.uploader)))
        // The move changes nothing but its columns.
        org.bad("touches a column it may not", org.up(loan, "$ok, purpose = 'Otro'", 5, org.uploader))
        org.bad("touches a column it may not", org.up(loan, "$ok, loan_number = 'PR-$NUM_YEAR-000001'", 5, org.uploader))
        org.bad("touches a column it may not", org.up(loan, "$ok, promissory_number = 'PG-$NUM_YEAR-999999'", 5, org.uploader))
        // The uploader may be the loan's creator: the submitter needs no edit of their own.
        val (byCreator, creatorFile, creatorRound) = org.variant("CT-$NUM_YEAR-000004", submitter = org.creator)
        assertNull(org.refused(org.up(byCreator, org.filing(creatorFile, creatorRound, org.hash(4), by = org.creator), 5, org.creator)))
        // Filed, the loan takes no second filing and no other move to a later status.
        org.exec(org.up(loan, ok, 5, org.uploader))
        assertEquals("EN_LIBERACION", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        org.bad("cannot go EN_LIBERACION", org.up(loan, ok, 6, org.uploader))
        org.bad("cannot go APROBADO", org.up(loan, "status = 'APROBADO'", 6, org.uploader))
        org.bad("cannot go VIGENTE", org.up(loan, "status = 'VIGENTE'", 6, org.uploader))
        org.bad("cannot go PAGADO", org.up(loan, "status = 'PAGADO'", 6, org.uploader))
        assertTrue(org.refused("DELETE FROM association_loan WHERE id = '$loan'")!!.contains("never deleted"))
    }

    @Test
    fun `TC-ASO-049-10 the database keeps the hash unique among live loans and the references unique`() {
        val org = Org()
        val (first, _) = org.inRelease(1)
        val sha = org.text("SELECT promissory_sha256 FROM association_loan WHERE id = '$first'")
        val reference = org.text("SELECT contract_signed_reference FROM association_loan WHERE id = '$first'")
        val request = org.text("SELECT request_reference FROM association_loan WHERE id = '$first'")

        val loan = org.approved("CT-$NUM_YEAR-000002")
        val file = org.file(loan)
        val round = org.releaseRound(loan)
        // The same file hash on another live loan, and the same contract reference, are refused by their indexes.
        org.bad("association_loan_promissory_sha_uq", org.up(loan, org.filing(file, round, sha), 5, org.uploader))
        org.bad(
            "association_loan_contract_signed_uq",
            org.up(loan, org.filing(file, round, org.hash(2), reference = reference), 5, org.uploader),
        )
        // The contract's signed reference is not the request's.
        org.bad(
            "association_loan_contract_signed_reference_ck",
            org.up(loan, org.filing(file, round, org.hash(2), reference = "SOL-CT-000002"), 5, org.uploader),
        )
        org.bad(
            "association_loan_contract_signed_reference_ck",
            org.up(loan, org.filing(file, round, org.hash(2), reference = " X"), 5, org.uploader),
        )
        org.bad(
            "association_loan_contract_signed_reference_ck",
            org.up(loan, org.filing(file, round, org.hash(2), reference = "a".repeat(41)), 5, org.uploader),
        )
        assertNotNull(request)
        // The shape of the hash and of the numbers.
        org.bad("association_loan_promissory_sha256_ck", org.up(loan, org.filing(file, round, "A".repeat(64)), 5, org.uploader))
        org.bad("association_loan_promissory_sha256_ck", org.up(loan, org.filing(file, round, "abc"), 5, org.uploader))
        org.badByChecks("association_loan_loan_number_ck", "UPDATE association_loan SET loan_number = 'PR-1' WHERE id = '$loan'")
        org.badByChecks("association_loan_order_number_ck", "UPDATE association_loan SET order_number = 'SD-1' WHERE id = '$loan'")
        org.badByChecks("association_loan_payee_fingerprint_ck", "UPDATE association_loan SET payee_fingerprint = 'abc' WHERE id = '$loan'")
        // The filing columns come whole or not at all, and the release round belongs to a loan from EN_LIBERACION on.
        org.badByChecks("association_loan_filing_ck", "UPDATE association_loan SET promissory_file_id = '$file' WHERE id = '$loan'")
        org.badByChecks("association_loan_filing_ck", "UPDATE association_loan SET promissory_sha256 = '${org.hash(3)}' WHERE id = '$loan'")
        org.badByChecks("association_loan_filing_ck", "UPDATE association_loan SET release_round_id = '$round' WHERE id = '$loan'")
        org.badByChecks("association_loan_release_ck", "UPDATE association_loan SET status = 'EN_LIBERACION' WHERE id = '$loan'")
        org.badByChecks("association_loan_released_ck", "UPDATE association_loan SET status = 'AUTORIZADO' WHERE id = '$first'")
        org.badByChecks(
            "association_loan_released_ck",
            "UPDATE association_loan SET loan_number = 'PR-$NUM_YEAR-000001' WHERE id = '$first'",
        )
        // One file serves one loan.
        org.badByChecks(
            "association_loan_promissory_file_uq",
            "UPDATE association_loan SET status = 'EN_LIBERACION', " +
                "promissory_file_id = (SELECT promissory_file_id FROM association_loan WHERE id = '$first'), " +
                "promissory_sha256 = '${org.hash(5)}', promissory_uploaded_by = '${org.uploader}', promissory_uploaded_at = now(), " +
                "signed_on = '2026-12-16', contract_signed_reference = 'OTRA-1', release_round_id = '$round' WHERE id = '$loan'",
        )
        // The numbers are unique in the company.
        org.exec(org.up(loan, org.filing(file, round, org.hash(2), reference = "FIRMA-2"), 5, org.uploader))
        // A loan rejected at the release frees its hash (not its contract reference), and a new loan may use the hash.
        org.exec(
            org.step(round, "REJECT", org.first, "Sin firma"),
            org.up(
                loan,
                "status = 'RECHAZADO', rejected_by = '${org.first}', rejected_at = now(), rejection_reason = 'Sin firma'",
                6,
                org.first,
            ),
        )
        val again = org.approved("CT-$NUM_YEAR-000003")
        val againFile = org.file(again)
        val againRound = org.releaseRound(again)
        org.bad(
            "association_loan_contract_signed_uq",
            org.up(again, org.filing(againFile, againRound, org.hash(9), reference = "FIRMA-2"), 5, org.uploader),
        )
        assertNull(org.refused(org.up(again, org.filing(againFile, againRound, org.hash(2), reference = "FIRMA-3"), 5, org.uploader)))
    }

    @Test
    fun `TC-ASO-050-09 the database keeps a signature per seat and per person, two per release, while the round is open`() {
        val org = Org()
        val (loan, round) = org.inRelease(1)
        val approved = org.approved("CT-$NUM_YEAR-000090")
        val (otherLoan, otherRound) = org.inRelease(2)

        // Only for an EN_LIBERACION loan and its own open release round.
        org.bad("while the loan is EN_LIBERACION", org.signature(approved, round, "PRESIDENCIA", org.first))
        org.bad("while the loan is EN_LIBERACION", org.signature(loan, otherRound, "PRESIDENCIA", org.first))
        org.bad("while the loan is EN_LIBERACION", org.signature(loan, UUID.randomUUID().toString(), "PRESIDENCIA", org.first))
        // Never by the people who made the credit or filed the pagaré.
        for (person in listOf(org.creator, org.analyst, org.approver, org.uploader)) {
            org.bad("do not sign the release", org.signature(loan, round, "PRESIDENCIA", person))
        }
        // Nor by whoever issued the pagaré (when it is not the approver).
        val (issuedLoan, issuedRound) = org.inRelease(7, issuer = org.third)
        org.bad("do not sign the release", org.signature(issuedLoan, issuedRound, "PRESIDENCIA", org.third))
        assertNull(org.refused(org.signature(issuedLoan, issuedRound, "PRESIDENCIA", org.first)))
        org.bad("association_release_signature_seat_ck", org.signature(loan, round, "GERENCIA", org.first))
        org.bad("association_release_signature_act_ck", org.signature(loan, round, "PRESIDENCIA", org.first, act = " x"))
        org.bad("association_release_signature_act_ck", org.signature(loan, round, "PRESIDENCIA", org.first, act = "a".repeat(101)))
        assertNull(org.refused(org.signature(loan, round, "PRESIDENCIA", org.first, act = "Acta 5-2026")))
        org.exec(org.signature(loan, round, "PRESIDENCIA", org.first))
        // A seat signs once and a person signs once.
        org.bad("association_release_signature_round_seat_uq", org.signature(loan, round, "PRESIDENCIA", org.second))
        org.bad("association_release_signature_round_signer_uq", org.signature(loan, round, "TESORERIA", org.first))
        // The same person and seat on another loan's round are another row.
        assertNull(org.refused(org.signature(otherLoan, otherRound, "PRESIDENCIA", org.first)))
        // Two per release.
        org.exec(org.signature(loan, round, "VICEPRESIDENCIA", org.second))
        org.bad("takes two signatures", org.signature(loan, round, "TESORERIA", org.third))
        // A closed round takes none.
        org.exec(org.step(otherRound, "REJECT", org.third, "No"))
        org.bad("OPEN ASOC_RELEASE round", org.signature(otherLoan, otherRound, "TESORERIA", org.second))
        // Append-only, for the owner too.
        org.bad("never changed or removed", "UPDATE association_release_signature SET act_reference = 'x' WHERE loan_id = '$loan'")
        org.bad("never changed or removed", "UPDATE association_release_signature SET signer = signer WHERE loan_id = '$loan'")
        org.bad("never changed or removed", "DELETE FROM association_release_signature WHERE loan_id = '$loan'")
        assertNotNull(org.refused("TRUNCATE association_release_signature"))
        assertEquals(2L, org.count("SELECT count(*) FROM association_release_signature WHERE loan_id = '$loan'"))
    }

    @Test
    fun `TC-ASO-050-13 the database does not take a signer for a stranger to the credit while the authors hold a missing value`() {
        val org = Org()
        val (loan, round) = org.inRelease(1)
        val (other, otherRound) = org.inRelease(2)
        // The guard owns `authors` and never writes a missing value into it; with the guard off the array is made to hold one.
        val missing =
            arrayOf(
                "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
                "UPDATE association_loan SET authors = authors || NULL::uuid WHERE id = '$loan'",
                "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
            )
        org.bad("do not sign the release", *missing, org.signature(loan, round, "PRESIDENCIA", org.first))
        assertNull(org.refused(org.signature(other, otherRound, "PRESIDENCIA", org.first)))
    }

    @Test
    fun `TC-ASO-050-10 the database authorises a loan after two signatures of two seats by the round's two deciders`() {
        val org = Org()
        val (loan, round) = org.inRelease(1)
        val at1 = "2026-12-18T13:00:00Z"
        val at2 = "2026-12-18T14:00:00Z"

        // The round must be APPROVED first.
        org.bad("names its ASOC_RELEASE round APPROVED", org.up(loan, org.authorised(1), 6, org.second, at = at2))
        org.exec(org.signature(loan, round, "PRESIDENCIA", org.first, at = at1), org.step(round, "VALIDATE", org.first))
        org.bad("names its ASOC_RELEASE round APPROVED", org.up(loan, org.authorised(1), 6, org.second, at = at2))
        org.exec(org.signature(loan, round, "TESORERIA", org.second, at = at2), org.step(round, "APPROVE", org.second))
        // The authorisation's columns are all given, in their shapes, and the move changes nothing else.
        org.bad("association_loan_released_ck", org.up(loan, "status = 'AUTORIZADO', released_at = '$at2'", 6, org.second, at = at2))
        org.bad(
            "association_loan_released_ck",
            org.up(loan, "status = 'AUTORIZADO', loan_number = 'PR-$NUM_YEAR-000001', released_at = '$at2'", 6, org.second, at = at2),
        )
        org.bad(
            "association_loan_loan_number_ck",
            org.up(loan, org.authorised(1).replace("PR-$NUM_YEAR-000001", "PR-1"), 6, org.second, at = at2),
        )
        org.bad("touches a column it may not", org.up(loan, org.authorised(1) + ", purpose = 'Otro'", 6, org.second, at = at2))
        org.bad(
            "touches a column it may not",
            org.up(loan, org.authorised(1) + ", contract_signed_reference = 'OTRA'", 6, org.second, at = at2),
        )
        // Dated at the second signature, by the person who made it.
        org.bad(
            "dated at the second signature",
            org.up(loan, org.authorised(1, at = "2026-12-18T15:00:00Z"), 6, org.second, at = "2026-12-18T15:00:00Z"),
        )
        org.bad("the second the person who updates", org.up(loan, org.authorised(1), 6, org.first, at = at2))
        org.bad("the second the person who updates", org.up(loan, org.authorised(1), 6, org.third, at = at2))
        org.bad("every change raises the version by one", org.up(loan, org.authorised(1), 7, org.second, at = at2))
        assertNull(org.refused(org.up(loan, org.authorised(1), 6, org.second, at = at2)))
        org.exec(org.up(loan, org.authorised(1), 6, org.second, at = at2))
        assertEquals("AUTORIZADO", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertEquals("PR-$NUM_YEAR-000001", org.text("SELECT loan_number FROM association_loan WHERE id = '$loan'"))
        // An authorised loan moves only to VIGENTE, and that only with its live disbursement (stage 3, AssociationDisbursementDatabaseTest).
        org.bad("VIGENTE follows a live REGISTRADO disbursement", org.up(loan, "status = 'VIGENTE'", 7, org.second))
        org.bad("a AUTORIZADO loan cannot go AUTORIZADO", org.up(loan, "purpose = 'Otro'", 7, org.second))
        // The numbers are one per loan.
        val (second, secondRound) = org.inRelease(2)
        org.exec(org.signature(second, secondRound, "PRESIDENCIA", org.first, at = at1), org.step(secondRound, "VALIDATE", org.first))
        org.exec(org.signature(second, secondRound, "TESORERIA", org.second, at = at2), org.step(secondRound, "APPROVE", org.second))
        org.bad("association_loan_number_uq", org.up(second, org.authorised(1), 6, org.second, at = at2))
        org.bad(
            "association_loan_order_uq",
            org.up(second, org.authorised(2).replace("SD-$NUM_YEAR-000002", "SD-$NUM_YEAR-000001"), 6, org.second, at = at2),
        )
        assertNull(org.refused(org.up(second, org.authorised(2), 6, org.second, at = at2)))

        // Signatures that are not the round's deciders', or a signature missing, do not authorise.
        val (stray, strayRound) = org.inRelease(3)
        org.exec(org.signature(stray, strayRound, "PRESIDENCIA", org.third, at = at1))
        org.exec(org.signature(stray, strayRound, "TESORERIA", org.first, at = at2))
        org.exec(org.step(strayRound, "VALIDATE", org.first), org.step(strayRound, "APPROVE", org.second))
        org.bad("two signatures, of two seats, of the round's two deciders", org.up(stray, org.authorised(3), 6, org.second, at = at2))
        // The order of the signatures is the order of the decisions.
        val (late, lateRound) = org.inRelease(4)
        org.exec(org.signature(late, lateRound, "PRESIDENCIA", org.first, at = at2), org.step(lateRound, "VALIDATE", org.first))
        org.exec(org.signature(late, lateRound, "TESORERIA", org.second, at = at1), org.step(lateRound, "APPROVE", org.second))
        org.bad("two signatures, of two seats, of the round's two deciders", org.up(late, org.authorised(4), 6, org.second, at = at2))
        // The engine's own bar: one person is not both deciders.
        val (one, oneRound) = org.inRelease(5)
        org.exec(org.step(oneRound, "VALIDATE", org.first))
        assertNotNull(org.refused(org.step(oneRound, "APPROVE", org.first)))
        // Never two decisions of two people with no signature rows.
        val (bare, bareRound) = org.inRelease(6)
        org.exec(org.step(bareRound, "VALIDATE", org.first), org.step(bareRound, "APPROVE", org.second))
        org.bad("two signatures", org.up(bare, org.authorised(6), 6, org.second, at = at2))
        assertNotNull(one)
        // Money leaves at the disbursement: the member is still ACTIVO when the loan is authorised (the first signature needs no check).
        val (idle, idleRound) = org.inRelease(7)
        org.exec(org.signature(idle, idleRound, "PRESIDENCIA", org.first, at = at1), org.step(idleRound, "VALIDATE", org.first))
        org.exec(org.signature(idle, idleRound, "TESORERIA", org.second, at = at2), org.step(idleRound, "APPROVE", org.second))
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '2026-01-01', version = version + 1 WHERE id = '${org.member}'",
        )
        org.bad("the member is not ACTIVO", org.up(idle, org.authorised(7), 6, org.second, at = at2))
        org.exec("UPDATE association_member SET status = 'ACTIVO', left_on = NULL, version = version + 1 WHERE id = '${org.member}'")
        assertNull(org.refused(org.up(idle, org.authorised(7), 6, org.second, at = at2)))
    }

    @Test
    fun `TC-ASO-051-05 the database ends a loan RECHAZADO at the release by its round's rejecter and keeps its plan`() {
        val org = Org()
        val (loan, round) = org.inRelease(1)
        val rejection = { by: String ->
            "status = 'RECHAZADO', rejected_by = '$by', rejected_at = now(), rejection_reason = 'Sin la firma'"
        }

        // The round is REJECTED by the person who updates.
        org.bad("names its ASOC_RELEASE round REJECTED", org.up(loan, rejection(org.second), 6, org.second))
        org.exec(org.signature(loan, round, "PRESIDENCIA", org.first), org.step(round, "VALIDATE", org.first))
        org.bad("names its ASOC_RELEASE round REJECTED", org.up(loan, rejection(org.second), 6, org.second))
        org.exec(org.step(round, "REJECT", org.second, "Sin la firma"))
        org.bad("the rejecter is the person who updates", org.up(loan, rejection(org.second), 6, org.first))
        org.bad("names its ASOC_RELEASE round REJECTED", org.up(loan, rejection(org.third), 6, org.third))
        org.bad(
            "association_loan_rejected_ck",
            org.up(loan, "status = 'RECHAZADO', rejected_by = '${org.second}', rejected_at = now()", 6, org.second),
        )
        org.bad("touches a column it may not", org.up(loan, rejection(org.second) + ", purpose = 'Otro'", 6, org.second))
        org.bad("touches a column it may not", org.up(loan, rejection(org.second) + ", approved_by = '${org.second}'", 6, org.second))
        org.exec(org.up(loan, rejection(org.second), 6, org.second))
        // It keeps its approval, its plan, its pagaré and its signature as history, and ends there.
        assertEquals("RECHAZADO", org.text("SELECT status FROM association_loan WHERE id = '$loan'"))
        assertEquals(3L, org.count("SELECT count(*) FROM association_loan_instalment WHERE loan_id = '$loan'"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_release_signature WHERE loan_id = '$loan'"))
        assertEquals(
            1L,
            org.count(
                "SELECT count(*) FROM association_loan WHERE id = '$loan' AND approved_by IS NOT NULL AND release_round_id IS NOT NULL",
            ),
        )
        org.bad("a RECHAZADO loan does not change", org.up(loan, "purpose = 'Otro'", 7, org.second))
        org.bad("while the loan is EN_LIBERACION", org.signature(loan, round, "TESORERIA", org.second))
        // A rejected loan has its approval only with its release round, and a rejected credit has neither.
        org.badByChecks(
            "association_loan_release_ck",
            "UPDATE association_loan SET release_round_id = NULL, promissory_file_id = NULL, promissory_sha256 = NULL, promissory_uploaded_by = NULL, promissory_uploaded_at = NULL, signed_on = NULL, contract_signed_reference = NULL WHERE id = '$loan'",
        )
        // A credit rejected still has none of the release's columns.
        val quote = org.approved("CT-$NUM_YEAR-000002")
        org.badByChecks(
            "association_loan_release_ck",
            "UPDATE association_loan SET status = 'RECHAZADO', rejected_by = '${org.second}', rejected_at = now(), rejection_reason = 'x' WHERE id = '$quote'",
        )
    }

    @Test
    fun `TC-ASO-049-11 the association's log is append-only for every role`() {
        val org = Org()
        org.exec(
            "INSERT INTO association_log (tenant_id, actor, event, subject_type, detail) VALUES ('${org.tenant}', '${org.creator}', 'association_loan.quote', 'LOAN', '{}')",
        )
        org.bad("never changed or removed", "UPDATE association_log SET flag = true")
        org.bad("never changed or removed", "UPDATE association_log SET detail = '{}'::jsonb")
        org.bad("never changed or removed", "DELETE FROM association_log")
        assertNotNull(org.refused("TRUNCATE association_log"))
        assertTrue(org.refused("TRUNCATE association_log")!!.contains("never truncated"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_log"))
        // The application role still inserts and reads, and nothing else.
        for (kind in listOf("UPDATE", "DELETE", "TRUNCATE")) {
            assertFalse(
                TestTenants
                    .query(
                        org.tenant,
                        "SELECT has_table_privilege('bba_app', 'association_log', '$kind') AS p",
                    ).single()["p"] as Boolean,
                kind,
            )
        }
        assertTrue(
            TestTenants
                .query(
                    org.tenant,
                    "SELECT has_table_privilege('bba_app', 'association_log', 'INSERT') AS p",
                ).single()["p"] as Boolean,
        )
    }

    @Test
    fun `TC-ASO-050-11 the database isolates the signatures by company and grants the application only its columns`() {
        val org = Org()
        val (loan, round) = org.inRelease(1)
        org.exec(org.signature(loan, round, "PRESIDENCIA", org.first))
        val stranger = Org()
        assertEquals(
            0L,
            TestTenants
                .query(stranger.tenant, "SELECT count(*) FROM association_release_signature")
                .single()
                .values
                .single(),
        )
        assertEquals(1L, org.count("SELECT count(*) FROM association_release_signature"))
        // The other company cannot reach this company's loan from its own session: the guard finds no loan, and the policy would refuse the row.
        assertNotNull(TestTenants.ownerAttempt(stranger.tenant, org.signature(loan, round, "TESORERIA", org.second)))

        fun privilege(
            table: String,
            column: String,
            kind: String,
        ) = TestTenants
            .query(org.tenant, "SELECT has_column_privilege('bba_app', '$table', '$column', '$kind') AS p")
            .single()["p"] as Boolean
        for (column in listOf(
            "promissory_file_id",
            "promissory_sha256",
            "promissory_uploaded_by",
            "promissory_uploaded_at",
            "signed_on",
            "contract_signed_reference",
            "release_round_id",
            "loan_number",
            "order_number",
            "payee_fingerprint",
            "released_at",
        )) {
            assertTrue(privilege("association_loan", column, "UPDATE"), "UPDATE $column")
            assertFalse(privilege("association_loan", column, "INSERT"), "INSERT $column")
        }
        assertFalse(privilege("association_loan", "authors", "UPDATE"))
        for (column in listOf("loan_id", "round_id", "seat", "signer", "signed_at", "act_reference")) {
            assertTrue(privilege("association_release_signature", column, "INSERT"), "INSERT $column")
            assertFalse(privilege("association_release_signature", column, "UPDATE"), "UPDATE $column")
        }
        val tables =
            TestTenants
                .query(
                    org.tenant,
                    "SELECT has_table_privilege('bba_app', 'association_release_signature', 'DELETE') AS d, " +
                        "has_table_privilege('bba_app', 'association_release_signature', 'SELECT') AS s",
                ).single()
        assertEquals(false, tables["d"])
        assertEquals(true, tables["s"])
    }
}
