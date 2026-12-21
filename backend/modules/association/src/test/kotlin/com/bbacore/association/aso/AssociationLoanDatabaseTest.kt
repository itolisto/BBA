package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * The loans' tables (`V20261219060000__aso_loans`, T-ASOC S4 stage 1) broken at the database, as the owner role, where the application's own
 * checks do not reach: the shape of the terms, what each status needs, the moves of `association_loan_guard`, the plan's triggers, isolation
 * and the grants. These are not rows of a use case, so none carries a TC id. Every member and person here is invented.
 */
class AssociationLoanDatabaseTest : AbstractApiTest() {
    private inner class Org(
        val tenant: UUID = TestTenants.create(),
    ) {
        val creator = UUID.randomUUID().toString()
        val analyst = UUID.randomUUID().toString()
        val approver = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        val inactive = UUID.randomUUID().toString()
        private var sequence = 0

        init {
            exec("INSERT INTO association_settings (tenant_id) VALUES ('$tenant')")
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, " +
                    "hired_on, affiliated_on, created_by) " +
                    "VALUES ('$member', '$tenant', 'ASO-$NUM_YEAR-000001', 'E-1', 'Asociado demo 1', 'ACTIVO', '2019-01-10', '2020-02-15', '$creator')",
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, " +
                    "hired_on, affiliated_on, left_on, created_by) " +
                    "VALUES ('$inactive', '$tenant', 'ASO-$NUM_YEAR-000002', 'E-2', 'Asociado demo 2', 'INACTIVO', '2019-01-10', '2020-02-15', '2024-01-01', '$creator')",
            )
        }

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        fun refused(vararg sql: String): String? = TestTenants.ownerAttempt(tenant, *sql)

        /** The same, with the loan's guard off: what the CHECKs alone refuse. */
        fun refusedByChecks(vararg sql: String): String? =
            TestTenants.ownerAttempt(tenant, "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg", *sql)

        fun count(sql: String): Long =
            TestTenants
                .query(tenant, sql)
                .single()
                .values
                .single() as Long

        private fun text(value: String?) = if (value == null) "NULL" else "'$value'"

        private fun number(value: Number?) = value?.toString() ?: "NULL"

        fun folio() = "SC-$NUM_YEAR-" + (++sequence).toString().padStart(6, '0')

        /** The insert of a quote: an EXTRAFINANCIAMIENTO of Q3,000.00 in three months unless a term says otherwise. */
        fun insertLoan(
            id: String = UUID.randomUUID().toString(),
            folio: String = folio(),
            memberId: String = member,
            product: String = "EXTRAFINANCIAMIENTO",
            amount: Long = 300_000,
            rateBps: Int = 1200,
            band: String = "HASTA_100K",
            policy: String = "TARIFARIO",
            vehicleNote: String? = null,
            method: String = "VENCIDA",
            term: Int? = 3,
            fee: Long? = null,
            overrides: String = "[]",
            disbursement: String = "2026-12-20",
            maturity: String? = null,
            dayBase: Int? = null,
            purpose: String = "Compra de enseres",
            purposeSql: String? = null,
            createdBy: String? = creator,
            extraColumns: String = "",
            extraValues: String = "",
        ) = "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, band, policy, " +
            "vehicle_note, method, " +
            "term_months, fee, overrides, disbursement_date, " +
            "maturity_date, day_base, purpose, created_by, updated_by$extraColumns) VALUES " +
            "('$id', '$tenant', '$folio', '$memberId', '$product', $amount, $rateBps, '$band', '$policy', ${text(
                vehicleNote,
            )}, '$method', " +
            "${number(
                term,
            )}, ${number(
                fee,
            )}, '$overrides'::jsonb, '$disbursement', ${text(maturity)}, ${number(dayBase)}, ${purposeSql ?: "'$purpose'"}, " +
            "${text(createdBy)}, ${text(createdBy)}$extraValues)"

        /** A committed quote; answers its id. */
        fun quote(folio: String = folio()): String {
            val id = UUID.randomUUID().toString()
            exec(insertLoan(id = id, folio = folio))
            return id
        }

        fun update(
            id: String,
            set: String,
            version: Int,
            by: String = analyst,
        ) = "UPDATE association_loan SET $set, version = $version, updated_by = '$by', updated_at = now() WHERE id = '$id'"

        fun round(
            id: String,
            loan: String,
        ) = "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
            "VALUES ('$id', '$tenant', 'ASOC_CREDIT', '$loan', 1, now())"

        fun step(
            round: String,
            kind: String,
            actor: String,
            reason: String? = null,
        ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
            "VALUES ('$tenant', '$round', '$kind', '$actor', now(), ${text(reason)})"

        fun review(
            round: String,
            result: String = "FAVORABLE",
            fingerprint: String? = "a".repeat(64),
            reference: String = "SOL-${UUID.randomUUID()}",
        ) = "status = 'EN_APROBACION', request_reference = '$reference', analysis_result = '$result', analysis_text = 'Cumple', " +
            "analyst_id = '$analyst', member_fingerprint = ${text(fingerprint)}, credit_round_id = '$round'"

        fun approvalSet(contract: String = "CT-$NUM_YEAR-000001") =
            "status = 'APROBADO', approved_by = '$approver', approved_at = now(), approval_route = 'GERENCIA', contract_number = '$contract'"

        val pagare get() =
            "promissory_number = 'PG-$NUM_YEAR-000001', promissory_issue_place = 'Ciudad', promissory_payment_place = 'Ciudad', " +
                "promissory_issued_on = '2026-12-20', promissory_issued_by = '$approver'"

        /** A committed loan under review: the round OPEN, the analyst's submission and the creator's edit. Answers (loan, round). */
        fun inReview(folio: String = folio()): Pair<String, String> {
            val loan = quote(folio)
            val round = UUID.randomUUID().toString()
            exec(
                round(round, loan),
                step(round, "SUBMIT", analyst),
                step(round, "EDIT", creator),
                update(loan, review(round), 2),
            )
            return loan to round
        }

        fun instalment(
            loan: String,
            number: Int,
            dueOn: String,
            opening: Long,
            interest: Long,
            capital: Long,
            closing: Long,
            createdBy: String? = creator,
        ) = "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, " +
            "opening, interest, capital, payment, closing, created_by) " +
            "VALUES ('$tenant', '$loan', $number, '$dueOn', $opening, $interest, $capital, ${interest + capital}, $closing, ${text(
                createdBy,
            )})"

        /** The plan of a quote from `quote()`: three instalments of Q1,000.00 capital. */
        fun plan(loan: String) =
            arrayOf(
                instalment(loan, 1, "2027-01-20", 300_000, 3_000, 100_000, 200_000),
                instalment(loan, 2, "2027-02-20", 200_000, 2_000, 100_000, 100_000),
                instalment(loan, 3, "2027-03-20", 100_000, 1_000, 100_000, 0),
            )

        /** A committed APROBADO loan with its plan. Answers (loan, round). */
        fun approved(
            folio: String = folio(),
            contract: String = "CT-$NUM_YEAR-000001",
        ): Pair<String, String> {
            val (loan, round) = inReview(folio)
            exec(step(round, "APPROVE", approver))
            exec(*plan(loan))
            exec(update(loan, approvalSet(contract), 3, by = approver))
            return loan to round
        }
    }

    @Test
    fun `the database keeps the shape of the terms`() {
        val org = Org()

        fun refused(sql: String) = org.refused(sql)!!
        assertNull(org.refused(org.insertLoan()))
        assertNull(org.refused(org.insertLoan(product = "FINANCIAMIENTO", term = 24, method = "ANTICIPADA")))
        assertNull(org.refused(org.insertLoan(method = "PLAN_VARIABLE", fee = 100_000)))
        assertNull(
            org.refused(org.insertLoan(product = "BONO14", method = "UNICO", term = null, maturity = "2027-07-14", dayBase = 365)),
        )
        assertTrue(refused(org.insertLoan(product = "FINANCIAMIENTO", term = 12)).contains("association_loan_terms_ck"))
        assertTrue(refused(org.insertLoan(product = "FINANCIAMIENTO", term = null)).contains("association_loan_terms_ck"))
        assertTrue(refused(org.insertLoan(term = 13)).contains("association_loan_terms_ck"))
        assertTrue(refused(org.insertLoan(method = "UNICO")).contains("association_loan_terms_ck"))
        assertTrue(refused(org.insertLoan(maturity = "2027-07-14", dayBase = 365)).contains("association_loan_terms_ck"))
        val single = { term: Int?, maturity: String?, dayBase: Int?, overrides: String ->
            org.insertLoan(
                product = "AGUINALDO",
                method = "UNICO",
                term = term,
                maturity = maturity,
                dayBase = dayBase,
                overrides = overrides,
            )
        }
        assertTrue(refused(single(3, "2026-12-15", 365, "[]")).contains("association_loan_terms_ck"))
        assertTrue(refused(single(null, null, 365, "[]")).contains("association_loan_terms_ck"))
        assertTrue(refused(single(null, "2026-12-20", 365, "[]")).contains("association_loan_terms_ck"))
        assertTrue(refused(single(null, "2026-12-15", null, "[]")).contains("association_loan_terms_ck"))
        assertTrue(refused(single(null, "2026-12-15", 300, "[]")).contains("association_loan_day_base_ck"))
        assertTrue(refused(single(null, "2026-12-15", 365, """[{"number":1,"payment":5}]""")).contains("association_loan_terms_ck"))
        assertTrue(refused(org.insertLoan(overrides = "{}")).contains("association_loan_overrides_ck"))
        // The fee is the variable plan's alone, and it has one.
        assertTrue(refused(org.insertLoan(method = "PLAN_VARIABLE")).contains("association_loan_fee_method_ck"))
        assertTrue(refused(org.insertLoan(fee = 5_000)).contains("association_loan_fee_method_ck"))
        assertTrue(refused(org.insertLoan(method = "PLAN_VARIABLE", fee = 0)).contains("association_loan_fee_ck"))
        // The vehicle policy and its note go together.
        assertTrue(refused(org.insertLoan(policy = "VEHICULO")).contains("association_loan_policy_note_ck"))
        assertTrue(refused(org.insertLoan(vehicleNote = "Pickup")).contains("association_loan_policy_note_ck"))
        assertTrue(refused(org.insertLoan(policy = "VEHICULO", vehicleNote = " Pickup")).contains("association_loan_vehicle_note_ck"))
        assertNull(org.refused(org.insertLoan(policy = "VEHICULO", vehicleNote = "Pickup")))
        // LIBRE is never formalised; the other closed lists and ranges.
        assertTrue(refused(org.insertLoan(band = "LIBRE")).contains("association_loan_band_ck"))
        assertTrue(refused(org.insertLoan(product = "OTRO")).contains("association_loan_product_ck"))
        assertTrue(refused(org.insertLoan(rateBps = 10_001)).contains("association_loan_rate_ck"))
        assertTrue(refused(org.insertLoan(amount = 0)).contains("association_loan_amount_ck"))
        assertTrue(refused(org.insertLoan(folio = "SC-1")).contains("association_loan_folio_ck"))
        assertTrue(refused(org.insertLoan(purpose = "Compra ")).contains("association_loan_purpose_ck"))
        assertTrue(refused(org.insertLoan(purpose = "")).contains("association_loan_purpose_ck"))
        assertTrue(refused(org.insertLoan(purpose = "a".repeat(201))).contains("association_loan_purpose_ck"))
        assertTrue(refused(org.insertLoan(purposeSql = "E'a\\x01b'")).contains("association_loan_purpose_ck"))
        // Whoever quoted it is always named (BR-APR-007 needs it).
        assertTrue(refused(org.insertLoan(createdBy = null)).contains("created_by"))
        org.quote("SC-$NUM_YEAR-000900")
        assertTrue(refused(org.insertLoan(folio = "SC-$NUM_YEAR-000900")).contains("association_loan_folio_uq"))
    }

    @Test
    fun `the database keeps a new loan a quote of an active member`() {
        val org = Org()
        assertTrue(org.refused(org.insertLoan(memberId = org.inactive))!!.contains("is not ACTIVO"))
        assertTrue(org.refused(org.insertLoan(memberId = UUID.randomUUID().toString()))!!.contains("is not ACTIVO"))
        assertTrue(org.refused(org.insertLoan(disbursement = "2020-02-14"))!!.contains("before the member's affiliation"))
        assertNull(org.refused(org.insertLoan(disbursement = "2020-02-15")))
        val stranger = Org()
        assertTrue(org.refused(org.insertLoan(memberId = stranger.member))!!.contains("is not ACTIVO"))

        fun born(
            columns: String,
            values: String,
        ) = org.refused(org.insertLoan(extraColumns = columns, extraValues = values))!!
        assertTrue(born(", status", ", 'EN_APROBACION'").contains("written as a quote"))
        assertTrue(born(", status", ", 'DESCARTADO'").contains("written as a quote"))
        assertTrue(born(", version", ", 2").contains("written as a quote"))
        assertTrue(born(", contract_number", ", 'CT-$NUM_YEAR-000001'").contains("no credit, contract or pagaré column"))
        assertTrue(born(", balance", ", 5").contains("no credit, contract or pagaré column"))
        assertTrue(born(", payments_applied", ", 1").contains("no credit, contract or pagaré column"))
        assertTrue(born(", request_reference", ", 'SOL-1'").contains("no credit, contract or pagaré column"))
        assertTrue(born(", analyst_id", ", '${org.analyst}'").contains("no credit, contract or pagaré column"))
        assertTrue(born(", promissory_issue_place", ", 'Ciudad'").contains("no credit, contract or pagaré column"))
        assertTrue(born(", approval_route", ", 'JUNTA'").contains("no credit, contract or pagaré column"))
    }

    @Test
    fun `the database keeps what each status needs and no null escapes it`() {
        val org = Org()
        val quote = org.quote()
        val fingerprint = "a".repeat(64)
        val credit = "request_reference = 'SOL-1', analysis_result = 'FAVORABLE', analysis_text = 'Cumple', analyst_id = '${org.analyst}'"
        val round = UUID.randomUUID().toString()

        fun check(
            set: String,
            constraint: String,
        ) {
            val answer = org.refusedByChecks("UPDATE association_loan SET $set, version = 2 WHERE id = '$quote'")
            assertTrue(answer != null && answer.contains(constraint), "$set -> $constraint, got $answer")
        }
        // From EN_APROBACION on the request's reference and the analysis are all there: the analyst missing, the text, the reference, the result.
        val path = "credit_round_id = '$round', member_fingerprint = '$fingerprint'"
        check(
            "status = 'EN_APROBACION', $path, analysis_result = 'FAVORABLE', analysis_text = 'x', analyst_id = '${org.analyst}'",
            "association_loan_request_ck",
        )
        check(
            "status = 'EN_APROBACION', $path, request_reference = 'S', analysis_result = 'FAVORABLE', analysis_text = 'x'",
            "association_loan_request_ck",
        )
        check(
            "status = 'EN_APROBACION', $path, request_reference = 'S', analysis_result = 'FAVORABLE', analyst_id = '${org.analyst}'",
            "association_loan_request_ck",
        )
        // (A missing result is refused by the credit check, which names the result a credit needs, before the request check.)
        check(
            "status = 'EN_APROBACION', $path, request_reference = 'S', analysis_text = 'x', analyst_id = '${org.analyst}'",
            "association_loan_credit_ck",
        )
        // A quote or a dropped one has none of them.
        check("analyst_id = '${org.analyst}'", "association_loan_request_ck")
        check("status = 'DESCARTADO', request_reference = 'SOL-1'", "association_loan_request_ck")
        // A favourable analysis has its round and the member's fingerprint; an unfavourable one is not on the path.
        check("status = 'EN_APROBACION', $credit", "association_loan_credit_ck")
        check("status = 'EN_APROBACION', $credit, credit_round_id = '$round'", "association_loan_credit_ck")
        check("status = 'EN_APROBACION', $credit, member_fingerprint = '$fingerprint'", "association_loan_credit_ck")
        check(
            "status = 'EN_APROBACION', request_reference = 'S', analysis_result = 'DESFAVORABLE', " +
                "analysis_text = 'x', analyst_id = '${org.analyst}', " +
                "credit_round_id = '$round', member_fingerprint = '$fingerprint'",
            "association_loan_credit_ck",
        )
        check("member_fingerprint = 'ABC'", "association_loan_member_fingerprint_ck")
        // From APROBADO on the approver, the time, the route and the contract are all there, and before it none.
        val full = "$credit, credit_round_id = '$round', member_fingerprint = '$fingerprint'"
        val approval =
            "approved_by = '${org.approver}', approved_at = now(), approval_route = 'GERENCIA', " +
                "contract_number = 'CT-$NUM_YEAR-000001'"
        check(
            "status = 'APROBADO', $full, approved_by = '${org.approver}', approved_at = now(), approval_route = 'GERENCIA'",
            "association_loan_approved_ck",
        )
        check(
            "status = 'APROBADO', $full, approved_by = '${org.approver}', approved_at = now(), contract_number = 'CT-$NUM_YEAR-000001'",
            "association_loan_approved_ck",
        )
        check(
            "status = 'APROBADO', $full, approved_at = now(), approval_route = 'GERENCIA', contract_number = 'CT-$NUM_YEAR-000001'",
            "association_loan_approved_ck",
        )
        check(
            "status = 'APROBADO', $full, approved_by = '${org.approver}', approval_route = 'GERENCIA', contract_number = 'CT-$NUM_YEAR-000001'",
            "association_loan_approved_ck",
        )
        check("status = 'EN_APROBACION', $full, $approval", "association_loan_approved_ck")
        check("contract_number = 'CT-$NUM_YEAR-000001'", "association_loan_approved_ck")
        check("approval_route = 'JUNTA'", "association_loan_approved_ck")
        check("approval_route = 'OTRA', status = 'APROBADO'", "association_loan_approval_route_ck")
        // A rejection: an unfavourable analysis alone, or a favourable one with its round and the whole rejection; no rejected_* otherwise.
        val unfavourable =
            "status = 'RECHAZADO', request_reference = 'S', " +
                "analysis_result = 'DESFAVORABLE', analysis_text = 'x', analyst_id = '${org.analyst}'"
        check("$unfavourable, rejected_by = '${org.approver}'", "association_loan_rejected_ck")
        check("$unfavourable, credit_round_id = '$round'", "association_loan_rejected_ck")
        check("$unfavourable, member_fingerprint = '$fingerprint'", "association_loan_rejected_ck")
        val rejectedRound = "status = 'RECHAZADO', $full, rejected_by = '${org.approver}', rejected_at = now()"
        check(rejectedRound, "association_loan_rejected_ck")
        check("status = 'RECHAZADO', $full, rejected_at = now(), rejection_reason = 'No'", "association_loan_rejected_ck")
        check("status = 'RECHAZADO', $full, rejected_by = '${org.approver}', rejection_reason = 'No'", "association_loan_rejected_ck")
        check(
            "status = 'EN_APROBACION', $full, rejected_by = '${org.approver}', rejected_at = now(), rejection_reason = 'No'",
            "association_loan_rejected_ck",
        )
        check("rejection_reason = 'No'", "association_loan_rejected_ck")
        check(
            "status = 'RECHAZADO', request_reference = 'S', analysis_result = 'FAVORABLE', analysis_text = 'x', analyst_id = '${org.analyst}'",
            "association_loan_rejected_ck",
        )
        // The pagaré is whole or absent.
        check("promissory_number = 'PG-$NUM_YEAR-000001'", "association_loan_promissory_whole_ck")
        check(
            "promissory_issue_place = 'Ciudad', promissory_payment_place = 'Ciudad', promissory_issued_on = '2026-12-20'",
            "association_loan_promissory_whole_ck",
        )
        check(
            "promissory_number = 'PG-1', promissory_issue_place = 'C', promissory_payment_place = 'C', promissory_issued_on = '2026-12-20', promissory_issued_by = '${org.approver}'",
            "association_loan_promissory_ck",
        )
        // The places are 1 to 100 characters.
        val whole =
            "promissory_number = 'PG-$NUM_YEAR-000001', promissory_issued_on = '2026-12-20', " +
                "promissory_issued_by = '${org.approver}'"
        check("$whole, promissory_issue_place = '${"x".repeat(101)}', promissory_payment_place = 'C'", "association_loan_issue_place_ck")
        check("$whole, promissory_issue_place = 'C', promissory_payment_place = '${"x".repeat(101)}'", "association_loan_payment_place_ck")
        val longest = "x".repeat(100)
        val answer =
            org.refusedByChecks(
                "UPDATE association_loan SET $whole, promissory_issue_place = '$longest', " +
                    "promissory_payment_place = '$longest', version = 2 WHERE id = '$quote'",
            )
        assertFalse(answer!!.contains("_place_ck"), answer)
    }

    @Test
    fun `the database keeps the moves of a loan`() {
        val org = Org()
        val quote = org.quote()
        val later = UUID.randomUUID().toString()

        fun refused(
            sql: String,
            text: String,
        ) = assertTrue(org.refused(sql)!!.contains(text), sql)
        // Quote to quote: the terms and the purpose change, nothing frozen does.
        assertNull(org.refused(org.update(quote, "amount = 400000, purpose = 'Otro', method = 'ANTICIPADA'", 2)))
        refused(org.update(quote, "purpose = 'Otro'", 3), "raises the version by one")
        refused(org.update(quote, "purpose = 'Otro'", 1), "raises the version by one")
        refused(org.update(quote, "folio = 'SC-$NUM_YEAR-000777'", 2), "touches a column it may not")
        refused(org.update(quote, "member_id = '${org.inactive}'", 2), "touches a column it may not")
        refused(org.update(quote, "created_by = '${org.other}'", 2), "touches a column it may not")
        refused(org.update(quote, "created_at = now() - interval '1 day'", 2), "touches a column it may not")
        refused(org.update(quote, "disbursement_date = '2020-02-14'", 2), "before the member's affiliation")
        refused(org.update(quote, "request_reference = 'SOL-1'", 2), "touches a column it may not")
        refused(org.update(quote, "contract_number = 'CT-$NUM_YEAR-000001'", 2), "touches a column it may not")
        // A quote is dropped with nothing else changed, and a dropped quote never changes.
        refused(org.update(quote, "status = 'DESCARTADO', purpose = 'Otro'", 2), "touches a column it may not")
        assertNull(org.refused(org.update(quote, "status = 'DESCARTADO'", 2)))
        org.exec(org.update(quote, "status = 'DESCARTADO'", 2))
        refused(org.update(quote, "status = 'COTIZACION'", 3), "a DESCARTADO loan does not change")
        refused(org.update(quote, "purpose = 'Otro'", 3), "a DESCARTADO loan does not change")
        // The statuses of the later stages are out of reach from a quote (VIGENTE and back are stage 3's moves of an authorised loan,
        // AssociationDisbursementDatabaseTest; PAGADO is still S5's).
        val open = org.quote()
        for (status in listOf("EN_LIBERACION", "AUTORIZADO", "VIGENTE", "PAGADO", "APROBADO")) {
            refused(org.update(open, "status = '$status'", 2), "cannot go $status")
        }
        // A quote has no standing: the loan's balance, interest due, arrears and payments are VIGENTE's.
        refused(org.update(open, "balance = 1, interest_due = 0, arrears = 0", 2), "touches a column it may not")
        refused(org.update(open, "payments_applied = 1", 2), "touches a column it may not")
        // An unfavourable analysis ends the quote with no round; a favourable one cannot end it.
        val unfavourable =
            "status = 'RECHAZADO', request_reference = 'SOL-1', " +
                "analysis_result = 'DESFAVORABLE', analysis_text = 'No cumple', analyst_id = '${org.analyst}'"
        refused(org.update(open, unfavourable.replace("DESFAVORABLE", "FAVORABLE"), 2), "an unfavourable analysis")
        refused(org.update(open, unfavourable, 2, by = org.other), "an unfavourable analysis")
        refused(org.update(open, "$unfavourable, purpose = 'Otro'", 2), "touches a column it may not")
        assertNull(org.refused(org.update(open, unfavourable, 2)))
        org.exec(org.update(open, unfavourable, 2))
        refused(org.update(open, "purpose = 'Otro'", 3), "a RECHAZADO loan does not change")
        // Deleting or truncating is refused for the owner too.
        assertTrue(org.refused("DELETE FROM association_loan WHERE id = '$open'")!!.contains("never deleted"))
        assertNotNull(org.refused("TRUNCATE association_loan"))
        assertNotNull(later)
    }

    @Test
    fun `the database keeps a credit under review tied to its own open round`() {
        val org = Org()

        fun refused(
            sql: Array<String>,
            text: String = "association_loan",
        ) = assertTrue(org.refused(*sql)!!.contains(text), sql.last())

        val loan = org.quote()
        val round = UUID.randomUUID().toString()
        val review = org.update(loan, org.review(round), 2)
        // No round, a round of another loan, of another subject, a closed one: the round it names must be this loan's own and OPEN.
        refused(arrayOf(review), "names the loan's own OPEN ASOC_CREDIT round")
        val stranger = org.quote()
        val strangerRound = UUID.randomUUID().toString()
        refused(
            arrayOf(
                org.round(strangerRound, stranger),
                org.step(strangerRound, "SUBMIT", org.analyst),
                org.update(loan, org.review(strangerRound), 2),
            ),
            "names the loan's own OPEN ASOC_CREDIT round",
        )
        refused(
            arrayOf(
                org.round(round, loan),
                org.step(round, "SUBMIT", org.analyst),
                org.step(round, "APPROVE", org.approver),
                review,
            ),
            "names the loan's own OPEN ASOC_CREDIT round",
        )
        // The analyst submitted it: nobody else, once, with no step but the edits of the quote's authors.
        refused(arrayOf(org.round(round, loan), review), "the quote authors' edits only")
        refused(arrayOf(org.round(round, loan), org.step(round, "SUBMIT", org.other), review), "the quote authors' edits only")
        refused(
            arrayOf(org.round(round, loan), org.step(round, "SUBMIT", org.analyst), org.step(round, "EDIT", org.other), review),
            "the quote authors' edits only",
        )
        assertNull(
            org.refused(org.round(round, loan), org.step(round, "SUBMIT", org.analyst), org.step(round, "EDIT", org.creator), review),
        )
        // The creator is noted on the round as its editor, so the engine bars them from the decision.
        refused(
            arrayOf(org.round(round, loan), org.step(round, "SUBMIT", org.analyst), review),
            "every author of the quote is noted on the round",
        )
        // The analyst is not the quote's creator (BR-ASO-017): three distinct people, with the service's check bypassed.
        val own = UUID.randomUUID().toString()
        val ownRound = UUID.randomUUID().toString()
        org.exec(org.insertLoan(id = own, createdBy = org.analyst))
        assertTrue(
            org
                .refused(org.round(ownRound, own), org.step(ownRound, "SUBMIT", org.analyst), org.update(own, org.review(ownRound), 2))!!
                .contains("the analyst is not an author of the quote"),
        )
        // The analysis is the caller's: the analyst writes it.
        refused(
            arrayOf(org.round(round, loan), org.step(round, "SUBMIT", org.analyst), org.update(loan, org.review(round), 2, by = org.other)),
            "favourable analysis",
        )
        // An unfavourable result does not open a credit.
        refused(
            arrayOf(
                org.round(round, loan),
                org.step(round, "SUBMIT", org.analyst),
                org.update(loan, org.review(round, result = "DESFAVORABLE"), 2),
            ),
            "favourable analysis",
        )
        // The fingerprint is a hash.
        assertTrue(
            org
                .refused(
                    org.round(round, loan),
                    org.step(round, "SUBMIT", org.analyst),
                    org.step(round, "EDIT", org.creator),
                    org.update(loan, org.review(round, fingerprint = "no"), 2),
                )!!
                .contains("association_loan_member_fingerprint_ck"),
        )
        // One loan per round and a round only ever the loan's.
        val (first, firstRound) = org.inReview()
        val second = org.quote()
        assertTrue(
            org.refused(org.update(second, org.review(firstRound), 2))!!.contains("names the loan's own OPEN ASOC_CREDIT round"),
        )
        // Once under review the terms are frozen and the request is not recorded again.
        for (set in listOf(
            "amount = 1",
            "purpose = 'Otro'",
            "status = 'EN_APROBACION'",
            "request_reference = 'SOL-2'",
            "analyst_id = '${org.other}'",
        )) {
            assertTrue(org.refused(org.update(first, set, 3))!!.contains("cannot go EN_APROBACION"), set)
        }
        assertTrue(org.refused(org.update(first, "status = 'DESCARTADO'", 3))!!.contains("cannot go DESCARTADO"))
        assertTrue(org.refused(org.update(first, "status = 'COTIZACION'", 3))!!.contains("cannot go COTIZACION"))
    }

    @Test
    fun `TC-ASO-044-16 the database keeps the analyst none of the quote's authors`() {
        val org = Org()
        val notAuthor = "the analyst is not an author of the quote"

        // The creator analyses: a favourable analysis, and an unfavourable one that opens no round (BR-ASO-017).
        val (favourable, favourableRound) = org.quote().let { it to UUID.randomUUID().toString() }
        val asCreator = org.review(favourableRound).replace("analyst_id = '${org.analyst}'", "analyst_id = '${org.creator}'")
        assertTrue(
            org
                .refused(
                    org.round(favourableRound, favourable),
                    org.step(favourableRound, "SUBMIT", org.creator),
                    org.update(favourable, asCreator, 2, by = org.creator),
                )!!
                .contains(notAuthor),
        )
        val unfavourable =
            "status = 'RECHAZADO', request_reference = 'SOL-1', analysis_result = 'DESFAVORABLE', analysis_text = 'No cumple', analyst_id = "
        val creatorQuote = org.quote()
        assertTrue(org.refused(org.update(creatorQuote, "$unfavourable'${org.creator}'", 2, by = org.creator))!!.contains(notAuthor))

        // Someone who only changed the quote is an author too: the guard adds them to `authors`, so they may not analyse it.
        org.exec(org.update(creatorQuote, "purpose = 'Otro destino'", 2, by = org.other))
        assertTrue(org.refused(org.update(creatorQuote, "$unfavourable'${org.other}'", 3, by = org.other))!!.contains(notAuthor))
        val editedRound = UUID.randomUUID().toString()
        val asEditor = org.review(editedRound).replace("analyst_id = '${org.analyst}'", "analyst_id = '${org.other}'")
        assertTrue(
            org
                .refused(
                    org.round(editedRound, creatorQuote),
                    org.step(editedRound, "SUBMIT", org.other),
                    org.step(editedRound, "EDIT", org.creator),
                    org.step(editedRound, "EDIT", org.other),
                    org.update(creatorQuote, asEditor, 3, by = org.other),
                )!!
                .contains(notAuthor),
        )

        // A stranger to the quote analyses it, both ways: the creator's and the editor's authorship stands, theirs is new.
        assertNull(org.refused(org.update(creatorQuote, "$unfavourable'${org.analyst}'", 3)))
        assertEquals(
            "{${org.creator},${org.other}}",
            org.query("SELECT authors::text AS a FROM association_loan WHERE id = '$creatorQuote'"),
        )
    }

    @Test
    fun `TC-ASO-044-18 the database keeps the analyst none of the authors when the authors hold a missing value`() {
        val org = Org()

        // The guard owns `authors` and never writes a missing value into it; with the guard off the array is made to hold one.
        fun withMissing(quote: String) =
            arrayOf(
                "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
                "UPDATE association_loan SET authors = ARRAY['${org.creator}'::uuid, NULL]::uuid[] WHERE id = '$quote'",
                "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
            )
        val quote = org.quote()
        val round = UUID.randomUUID().toString()
        // A missing value is not a way past the bar: the analyst is not shown to be a stranger to the quote.
        assertTrue(
            org
                .refused(
                    *withMissing(quote),
                    org.round(round, quote),
                    org.step(round, "SUBMIT", org.analyst),
                    org.update(quote, org.review(round), 2),
                )!!
                .contains("the analyst is not an author of the quote"),
        )
        // Whoever changes the quote joins its authors even then.
        val edited = org.quote()
        org.exec(*withMissing(edited))
        org.exec(org.update(edited, "purpose = 'Otro destino'", 2, by = org.other))
        assertTrue(org.query("SELECT authors::text AS a FROM association_loan WHERE id = '$edited'").contains(org.other))
    }

    @Test
    fun `the database keeps the member active at the reception and a name on every change`() {
        val org = Org()
        val lapsed = org.quote()
        val lapsedRound = UUID.randomUUID().toString()

        fun refused(
            text: String,
            vararg sql: String,
        ) = assertTrue(org.refused(*sql)!!.contains(text), sql.last())
        // Every change names who makes it.
        refused(
            "every change names who makes it",
            "UPDATE association_loan SET purpose = 'Otro', version = 2, updated_by = NULL, updated_at = now() WHERE id = '$lapsed'",
        )
        // The member is read as it is at the reception: no longer active, no credit.
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '2025-01-01', updated_at = now() WHERE id = '${org.member}'",
        )
        refused(
            "the member is not ACTIVO",
            org.round(lapsedRound, lapsed),
            org.step(lapsedRound, "SUBMIT", org.analyst),
            org.step(lapsedRound, "EDIT", org.creator),
            org.update(lapsed, org.review(lapsedRound), 2),
        )
    }

    @Test
    fun `the database keeps every author of a quote noted on its round`() {
        val org = Org()
        val editor = org.other
        val stranger = UUID.randomUUID().toString()
        val sideAuthor = UUID.randomUUID().toString()
        val loan = org.quote()
        val sideLoan = org.quote()

        fun authors(id: String) =
            (org.query("SELECT array_to_string(authors, ',') FROM association_loan WHERE id = '$id'")).split(",").toSet()
        // The creator is always an author, and nobody can write the column: an insert or an update that tries is overwritten.
        assertEquals(setOf(org.creator), authors(loan))
        val forged = UUID.randomUUID().toString()
        org.exec(org.insertLoan(id = forged, extraColumns = ", authors", extraValues = ", ARRAY['$stranger']::uuid[]"))
        assertEquals(setOf(org.creator), authors(forged))
        org.exec(org.update(forged, "authors = ARRAY['$stranger']::uuid[]", 2, by = org.creator))
        assertEquals(setOf(org.creator), authors(forged))
        for (kind in listOf("INSERT", "UPDATE")) {
            val granted =
                TestTenants
                    .query(org.tenant, "SELECT has_column_privilege('bba_app', 'association_loan', 'authors', '$kind') AS p")
                    .single()["p"] as Boolean
            assertFalse(granted, "$kind authors")
        }
        // An update by someone else adds them; a second one by them, or one by the creator, adds nobody; another loan's update adds nobody here.
        org.exec(org.update(loan, "purpose = 'Otro'", 2, by = editor))
        assertEquals(setOf(org.creator, editor), authors(loan))
        org.exec(org.update(loan, "purpose = 'Otro más'", 3, by = editor))
        org.exec(org.update(loan, "purpose = 'Otro más'", 4, by = org.creator))
        assertEquals(setOf(org.creator, editor), authors(loan))
        org.exec(org.update(sideLoan, "purpose = 'Aparte'", 2, by = sideAuthor))
        assertEquals(setOf(org.creator, editor), authors(loan))
        assertEquals(setOf(org.creator, sideAuthor), authors(sideLoan))
        // The change that was only a quote's reception adds nobody: a move other than a quote's change freezes the authors.
        val round = UUID.randomUUID().toString()

        fun attempt(vararg editors: String): String? =
            org.refused(
                org.round(round, loan),
                org.step(round, "SUBMIT", org.analyst),
                *editors.map { org.step(round, "EDIT", it) }.toTypedArray(),
                org.update(loan, org.review(round), 5),
            )
        // An author with no EDIT step on the round: refused, with or without the creator's edit.
        assertTrue(attempt(org.creator)!!.contains("every author of the quote is noted on the round"))
        assertTrue(attempt(editor)!!.contains("every author of the quote is noted on the round"))
        assertTrue(attempt()!!.contains("every author of the quote is noted on the round"))
        // Every author noted: accepted.
        assertNull(attempt(org.creator, editor))
        // An edit by a person who is not an author, or who only changed another quote, is refused.
        assertTrue(attempt(org.creator, editor, stranger)!!.contains("the quote authors' edits only"))
        assertTrue(attempt(org.creator, editor, sideAuthor)!!.contains("the quote authors' edits only"))
        // Once under review the authors are frozen.
        org.exec(
            org.round(round, loan),
            org.step(round, "SUBMIT", org.analyst),
            *arrayOf(org.creator, editor)
                .map {
                    org.step(round, "EDIT", it)
                }.toTypedArray(),
        )
        org.exec(org.update(loan, org.review(round), 5))
        assertTrue(org.refused(org.update(loan, "purpose = 'X'", 6, by = stranger))!!.contains("cannot go EN_APROBACION"))
        assertEquals(setOf(org.creator, editor), authors(loan))
    }

    @Test
    fun `the database keeps the association log append-only for the application`() {
        val org = Org()
        for (kind in listOf("UPDATE", "DELETE", "TRUNCATE")) {
            val granted =
                TestTenants
                    .query(org.tenant, "SELECT has_table_privilege('bba_app', 'association_log', '$kind') AS p")
                    .single()["p"] as Boolean
            assertFalse(granted, kind)
        }
        for (kind in listOf("SELECT", "INSERT")) {
            val granted =
                TestTenants
                    .query(org.tenant, "SELECT has_table_privilege('bba_app', 'association_log', '$kind') AS p")
                    .single()["p"] as Boolean
            assertTrue(granted, kind)
        }
        org.exec(
            "INSERT INTO association_log (tenant_id, actor, event, subject_type, subject_id) " +
                "VALUES ('${org.tenant}', '${org.creator}', 'association_loan.update', 'ASSOCIATION_LOAN', '${UUID.randomUUID()}')",
        )

        fun asApplication(sql: String): String? =
            PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                        it.setString(1, org.tenant.toString())
                        it.execute()
                    }
                    runCatching { connection.createStatement().use { st -> st.execute(sql) } }.exceptionOrNull()?.message
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(asApplication("UPDATE association_log SET flag = true")!!.contains("permission denied"))
        assertTrue(asApplication("UPDATE association_log SET actor = NULL")!!.contains("permission denied"))
        assertTrue(asApplication("DELETE FROM association_log")!!.contains("permission denied"))
        assertTrue(asApplication("TRUNCATE association_log")!!.contains("permission denied"))
        // The application does append and read.
        assertNull(
            asApplication(
                "INSERT INTO association_log (tenant_id, actor, event, subject_type) " +
                    "VALUES ('${org.tenant}', '${org.creator}', 'association_loan.quote', 'ASSOCIATION_LOAN')",
            ),
        )
        assertNull(asApplication("SELECT count(*) FROM association_log"))
    }

    @Test
    fun `the database keeps an approval and a rejection tied to the closed round and its actor`() {
        val org = Org()

        fun refused(
            text: String,
            vararg sql: String,
        ) = assertTrue(org.refused(*sql)!!.contains(text), sql.last())

        val (loan, round) = org.inReview()
        // The engine's own segregation holds for the owner: the analyst and the creator never decide (BR-APR-002).
        assertTrue(org.refused(org.step(round, "APPROVE", org.analyst))!!.contains("BR-APR-002"))
        assertTrue(org.refused(org.step(round, "APPROVE", org.creator))!!.contains("BR-APR-002"))
        assertTrue(org.refused(org.step(round, "REJECT", org.creator, "No"))!!.contains("BR-APR-002"))
        val approve = org.update(loan, org.approvalSet(), 3, by = org.approver)
        val closed = org.step(round, "APPROVE", org.approver)
        val plan = org.plan(loan)

        fun approving(
            text: String,
            update: String,
        ) = refused(text, closed, *plan, update)
        // The round is still OPEN; closed by someone else; the plan is missing, short, long, or not one per term.
        refused("APPROVED by the approver", approve)
        refused("APPROVED by the approver", org.step(round, "APPROVE", org.other), approve)
        refused("needs the stored plan", closed, approve)
        refused("needs the stored plan", closed, plan[0], plan[1], approve)
        refused("one instalment per term", closed, plan[0], plan[1], "SET CONSTRAINTS ALL IMMEDIATE")
        // Whoever writes the approval is the approver; the pagaré, if issued with it, is issued by the same person.
        approving("the approver is the person who updates", org.update(loan, org.approvalSet(), 3, by = org.other))
        approving("every change names who makes it", approve.replace("updated_by = '${org.approver}'", "updated_by = NULL"))
        approving(
            "the pagaré is issued by the person who updates",
            org.update(loan, "${org.approvalSet()}, ${org.pagare.replace(org.approver, org.other)}", 3, by = org.approver),
        )
        approving("touches a column it may not", org.update(loan, "${org.approvalSet()}, purpose = 'Otro'", 3, by = org.approver))
        approving("touches a column it may not", org.update(loan, "${org.approvalSet()}, amount = 5", 3, by = org.approver))
        approving(
            "touches a column it may not",
            org.update(loan, "${org.approvalSet()}, analyst_id = '${org.other}'", 3, by = org.approver),
        )
        approving("version by one", org.update(loan, org.approvalSet(), 4, by = org.approver))
        // An approved round is never a rejection.
        approving(
            "REJECTED by the rejecter",
            org.update(
                loan,
                "status = 'RECHAZADO', rejected_by = '${org.approver}', rejected_at = now(), rejection_reason = 'No'",
                3,
                by = org.approver,
            ),
        )
        assertNull(org.refused(closed, *plan, approve))
        assertNull(org.refused(closed, *plan, org.update(loan, "${org.approvalSet()}, ${org.pagare}", 3, by = org.approver)))
        // A rejection needs its closed round, its reason and its actor, and leaves no plan.
        val (rejected, rejectedRound) = org.inReview()
        val reject =
            "status = 'RECHAZADO', rejected_by = '${org.approver}', " +
                "rejected_at = now(), rejection_reason = 'Sin capacidad de pago'"
        refused("REJECTED by the rejecter", org.update(rejected, reject, 3, by = org.approver))
        refused(
            "REJECTED by the rejecter",
            org.step(rejectedRound, "REJECT", org.other, "No"),
            org.update(rejected, reject, 3, by = org.approver),
        )
        refused(
            "the rejecter is the person who updates",
            org.step(rejectedRound, "REJECT", org.approver, "No"),
            org.update(rejected, reject, 3, by = org.other),
        )
        refused(
            "touches a column it may not",
            org.step(rejectedRound, "REJECT", org.approver, "No"),
            org.update(rejected, "$reject, purpose = 'Otro'", 3, by = org.approver),
        )
        refused(
            "keeps no plan",
            "ALTER TABLE association_loan_instalment DISABLE TRIGGER association_loan_instalment_guard_tg",
            org.plan(rejected)[0],
            org.step(rejectedRound, "REJECT", org.approver, "No"),
            org.update(rejected, reject, 3, by = org.approver),
        )
        assertNull(
            org.refused(org.step(rejectedRound, "REJECT", org.approver, "No"), org.update(rejected, reject, 3, by = org.approver)),
        )
        // Committed, the approved loan carries its contract and the stored plan.
        val (approved, _) = org.approved()
        assertEquals("APROBADO", org.query("SELECT status FROM association_loan WHERE id = '$approved'"))
        assertEquals(3L, org.count("SELECT count(*) FROM association_loan_instalment WHERE loan_id = '$approved'"))
        assertTrue(org.refused(org.update(approved, "status = 'EN_APROBACION'", 4))!!.contains("cannot go EN_APROBACION"))
    }

    private fun Org.query(sql: String): String =
        TestTenants
            .query(tenant, sql)
            .single()
            .values
            .single() as String

    @Test
    fun `the database keeps the pagaré issued once and the numbers unique`() {
        val org = Org()
        val (loan, _) = org.approved()

        fun refused(
            text: String,
            vararg sql: String,
        ) = assertTrue(org.refused(*sql)!!.contains(text), sql.last())

        refused("whole", org.update(loan, "promissory_number = 'PG-$NUM_YEAR-000001'", 4, by = org.approver))
        refused("issued whole", org.update(loan, "promissory_issued_on = '2026-12-20'", 4, by = org.approver))
        refused("issued whole, by the person who updates", org.update(loan, org.pagare, 4, by = org.other))
        refused("touches a column it may not", org.update(loan, "${org.pagare}, purpose = 'Otro'", 4, by = org.approver))
        refused(
            "touches a column it may not",
            org.update(loan, "${org.pagare}, contract_number = 'CT-$NUM_YEAR-000002'", 4, by = org.approver),
        )
        refused("touches a column it may not", org.update(loan, "${org.pagare}, approval_route = 'JUNTA'", 4, by = org.approver))
        assertTrue(
            org
                .refused(
                    org.update(loan, "status = 'EN_LIBERACION'", 4, by = org.approver),
                )!!
                .contains("EN_LIBERACION needs the pagaré issued"),
        )
        assertNull(org.refused(org.update(loan, org.pagare, 4, by = org.approver)))
        // Issued once: never again and never changed; the number is unique in the company.
        refused(
            "issued once",
            org.update(loan, org.pagare, 4, by = org.approver),
            org.update(loan, "promissory_issue_place = 'Otra'", 5, by = org.approver),
        )
        org.exec(org.update(loan, org.pagare, 4, by = org.approver))
        refused("issued once", org.update(loan, org.pagare, 5, by = org.approver))
        refused("issued once", org.update(loan, "promissory_number = 'PG-$NUM_YEAR-000009'", 5, by = org.approver))
        refused(
            "association_loan_promissory_uq",
            org.update(org.approved(contract = "CT-$NUM_YEAR-000002").first, org.pagare, 4, by = org.approver),
        )
        val (third, thirdRound) = org.inReview()
        org.exec(org.step(thirdRound, "APPROVE", org.approver))
        org.exec(*org.plan(third))
        refused("association_loan_contract_uq", org.update(third, org.approvalSet(), 3, by = org.approver))
        // Two loans never share a request reference.
        val (first, _) = org.inReview()
        val reference = org.query("SELECT request_reference FROM association_loan WHERE id = '$first'")
        val other = org.quote()
        val otherRound = UUID.randomUUID().toString()
        refused(
            "association_loan_request_uq",
            org.round(otherRound, other),
            org.step(otherRound, "SUBMIT", org.analyst),
            org.step(otherRound, "EDIT", org.creator),
            org.update(other, org.review(otherRound, reference = reference), 2),
        )
        assertNotNull(first)
    }

    @Test
    fun `the database keeps the plan written once, in order and whole`() {
        val org = Org()
        val (loan, round) = org.inReview()

        fun refused(
            text: String,
            vararg sql: String,
        ) = assertTrue(org.refused(*sql)!!.contains(text), sql.last())

        val plan = org.plan(loan)
        // The plan is the approved credit's: nothing is written while the round is open.
        assertTrue(org.refused(plan[0])!!.contains("written once its ASOC_CREDIT round is APPROVED"))
        org.exec(org.step(round, "APPROVE", org.approver))
        // Numbered from 1 without a gap and no more than the term; each opens at the previous closing and falls after it.
        refused("without a gap", plan[1])
        refused("without a gap", plan[0], plan[2])
        refused("without a gap", plan[0], plan[0])
        refused("without a gap", *plan, org.instalment(loan, 4, "2027-04-20", 100_000, 0, 100_000, 0))
        refused("opens at the amount", org.instalment(loan, 1, "2027-01-20", 250_000, 3_000, 100_000, 150_000))
        refused("opens at the amount", org.instalment(loan, 1, "2026-12-19", 300_000, 3_000, 100_000, 200_000))
        refused("opens at the previous closing", plan[0], org.instalment(loan, 2, "2027-02-20", 150_000, 2_000, 100_000, 50_000))
        refused("opens at the previous closing", plan[0], org.instalment(loan, 2, "2027-01-20", 200_000, 2_000, 100_000, 100_000))
        // Each row keeps its own arithmetic, signs and author.
        assertTrue(
            org
                .refused(
                    "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, capital, payment, closing, created_by) VALUES ('${org.tenant}', '$loan', 1, '2027-01-20', 300000, 3000, 100000, 103000, 199999, '${org.creator}')",
                )!!
                .contains("association_loan_instalment_balance_ck"),
        )
        assertTrue(
            org
                .refused(
                    "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, capital, payment, closing, created_by) VALUES ('${org.tenant}', '$loan', 1, '2027-01-20', 300000, 3000, 100000, 100000, 200000, '${org.creator}')",
                )!!
                .contains("association_loan_instalment_balance_ck"),
        )
        assertTrue(
            org.refused(org.instalment(loan, 1, "2027-01-20", 300_000, 3_000, 100_000, 200_000, createdBy = null))!!.contains("created_by"),
        )
        assertTrue(
            org
                .refused(
                    org.instalment(loan, 1, "2027-01-20", 300_000, -1, 100_000, 200_000),
                )!!
                .contains("association_loan_instalment_interest_ck"),
        )
        // The capital adds up to the amount, proved at commit once per loan (here, at once).
        val short = org.instalment(loan, 1, "2027-01-20", 300_000, 3_000, 100_000, 200_000)
        assertTrue(
            org.refused(short, "SET CONSTRAINTS ALL IMMEDIATE")!!.contains("one instalment per term and its capital adds up to the amount"),
        )
        assertTrue(org.refused(plan[0], plan[1], "SET CONSTRAINTS ALL IMMEDIATE")!!.contains("one instalment per term"))
        assertNull(org.refused(*plan, "SET CONSTRAINTS ALL IMMEDIATE"))
        // A plan that is cut short does not commit.
        val failure = runCatching { org.exec(short) }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message!!.contains("one instalment per term"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_instalment"))
        // Once stored the plan is never changed or removed, whoever writes.
        org.exec(*plan)
        assertEquals(3L, org.count("SELECT count(*) FROM association_loan_instalment WHERE loan_id = '$loan'"))
        refused("never changed or removed", "UPDATE association_loan_instalment SET capital = capital WHERE loan_id = '$loan'")
        refused(
            "never changed or removed",
            "UPDATE association_loan_instalment SET due_on = due_on + 1 WHERE loan_id = '$loan' AND number = 1",
        )
        refused("never changed or removed", "DELETE FROM association_loan_instalment WHERE loan_id = '$loan' AND number = 3")
        assertNotNull(org.refused("TRUNCATE association_loan_instalment"))
        // A full plan takes no more rows, and a loan that is no longer under review takes none.
        refused("without a gap", org.instalment(loan, 4, "2027-04-20", 0, 0, 0, 0))
        assertNotNull(org.refused(org.instalment(loan, 4, "2027-04-20", 100_000, 0, 100_000, 0)))
        val quote = org.quote()
        assertTrue(org.refused(*org.plan(quote))!!.contains("while it is EN_APROBACION"))
        val (approved, _) = org.approved()
        assertTrue(org.refused(org.instalment(approved, 4, "2027-04-20", 100_000, 0, 100_000, 0))!!.contains("while it is EN_APROBACION"))
        // A loan with a stored plan is approved as it is: the same plan again, or a mismatch with the amount, never.
        assertTrue(org.refused(org.update(loan, "amount = 1", 3))!!.contains("cannot go EN_APROBACION"))
        assertNotNull(round)
    }

    @Test
    fun `the database keeps the plan of a single payment`() {
        val org = Org()
        val loan = UUID.randomUUID().toString()
        org.exec(
            org.insertLoan(
                id = loan,
                product = "BONO14",
                method = "UNICO",
                term = null,
                amount = 100_000,
                maturity = "2027-07-14",
                dayBase = 365,
            ),
        )
        val round = UUID.randomUUID().toString()
        org.exec(
            org.round(round, loan),
            org.step(round, "SUBMIT", org.analyst),
            org.step(round, "EDIT", org.creator),
            org.update(loan, org.review(round), 2),
            org.step(round, "APPROVE", org.approver),
        )
        assertTrue(org.refused(org.instalment(loan, 2, "2027-07-14", 100_000, 5_000, 100_000, 0))!!.contains("without a gap"))
        assertTrue(
            org
                .refused(org.instalment(loan, 1, "2027-07-14", 100_000, 5_000, 99_999, 1), "SET CONSTRAINTS ALL IMMEDIATE")!!
                .contains("capital adds up to the amount"),
        )
        org.exec(org.instalment(loan, 1, "2027-07-14", 100_000, 5_000, 100_000, 0))
        org.exec(org.update(loan, org.approvalSet(), 3, by = org.approver))
        assertEquals("APROBADO", org.query("SELECT status FROM association_loan WHERE id = '$loan'"))
    }

    @Test
    fun `the database isolates the loans by company and grants the application only its columns`() {
        val org = Org()
        val (loan, _) = org.approved()
        val stranger = Org()
        assertEquals(
            0L,
            TestTenants
                .query(stranger.tenant, "SELECT count(*) FROM association_loan")
                .single()
                .values
                .single(),
        )
        assertEquals(
            0L,
            TestTenants
                .query(stranger.tenant, "SELECT count(*) FROM association_loan_instalment")
                .single()
                .values
                .single(),
        )
        assertEquals(1L, org.count("SELECT count(*) FROM association_loan"))
        // The other company's session cannot write a row of this one, nor a plan of this company's loan.
        assertTrue(
            TestTenants
                .ownerAttempt(
                    stranger.tenant,
                    "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
                    org.insertLoan(id = UUID.randomUUID().toString()),
                )!!
                .contains("row-level security"),
        )
        assertNotNull(TestTenants.ownerAttempt(stranger.tenant, org.instalment(loan, 4, "2027-04-20", 100_000, 0, 100_000, 0)))

        // What the application role may do.
        fun privilege(
            table: String,
            column: String,
            kind: String,
        ) = TestTenants
            .query(org.tenant, "SELECT has_column_privilege('bba_app', '$table', '$column', '$kind') AS p")
            .single()["p"] as Boolean
        for (column in listOf("folio", "member_id", "created_by", "created_at", "id", "tenant_id")) {
            assertFalse(privilege("association_loan", column, "UPDATE"), "UPDATE $column")
        }
        for (column in listOf(
            "status",
            "purpose",
            "amount",
            "credit_round_id",
            "approved_by",
            "contract_number",
            "promissory_number",
            "version",
        )) {
            assertTrue(privilege("association_loan", column, "UPDATE"), "UPDATE $column")
        }
        for (column in listOf("folio", "member_id", "purpose", "created_by")) {
            assertTrue(privilege("association_loan", column, "INSERT"), "INSERT $column")
        }
        for (column in listOf("status", "request_reference", "contract_number", "credit_round_id", "version")) {
            assertFalse(privilege("association_loan", column, "INSERT"), "INSERT $column")
        }
        for (column in listOf("capital", "number", "due_on", "created_by")) {
            assertFalse(privilege("association_loan_instalment", column, "UPDATE"), "UPDATE instalment $column")
            assertTrue(privilege("association_loan_instalment", column, "INSERT"), "INSERT instalment $column")
        }
        val tables =
            TestTenants
                .query(
                    org.tenant,
                    "SELECT has_table_privilege('bba_app', 'association_loan', 'DELETE') AS a, has_table_privilege('bba_app', 'association_loan_instalment', 'DELETE') AS b",
                ).single()
        assertEquals(false, tables["a"])
        assertEquals(false, tables["b"])
    }
}
