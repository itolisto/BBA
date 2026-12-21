package com.bbacore.association.aso

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-ASO-052, 053, 054 and 056 (T-ASOC S4 stage 3, ADR-0030; BR-ASO-021, BR-ASO-004, BR-ASO-020, BR-TRE-018, BR-APR-007, BR-PAY-042): the
 * disbursement orders, the disbursement with its EG, its void and the order's print data. The authorised loans are written as the owner
 * role (their making is the credit's and the release's tests), with the release's two signatures by two real users, so the recorder's
 * bars are the service's and the database's. Every person is invented ("Asociado demo N", `example.test`) and so is every account number.
 */
class AssociationDisbursementApiTest : AbstractApiTest() {
    private val base = "/api/v1/association"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    private val readCode = AsoPermissions.DISBURSEMENT_READ
    private val createCode = AsoPermissions.DISBURSEMENT_CREATE
    private val voidCode = AsoPermissions.DISBURSEMENT_VOID
    private val bankReadCode = AsoPermissions.MEMBER_BANK_READ

    /** A person who signs in, with their user id. */
    private inner class Person(
        tenant: UUID,
        vararg permissions: String,
    ) {
        val client: TestClient = client().also { it.signIn(TestUsers.createUser(tenant, *permissions).email) }
        val id: String by lazy { client.get("/api/v1/me").read("$.user.id") }
    }

    /** A member with the bank details its test gives it. */
    private inner class Member(
        val id: String,
        val name: String,
        val code: String,
    ) {
        var bank: Triple<String, String, String>? = null

        fun identity() = sha256("$name\u0000$code")

        fun payee() = payeeFingerprintOf(bank?.first, bank?.second, bank?.third)
    }

    /** A loan written as the owner, and what a test needs of it. */
    private class Loan(
        val id: String,
        val planned: LocalDate,
        val amount: Long,
        val member: Member,
    )

    private inner class Org(
        enabled: Boolean = true,
        currentYear: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        val accounts: Map<String, UUID> = LedgerSeed.ownChart(tenant).let { it + receivableExtras(tenant, it.getValue("11")) }
        val bank = UUID.randomUUID().toString()
        val bankNoCode = UUID.randomUUID().toString()
        private var members = 0
        private var loans = 0
        private var cheques = 100_000

        val treasurer by lazy { person(createCode, readCode, bankReadCode) }
        val treasurer2 by lazy { person(createCode, readCode, bankReadCode) }
        val accountant by lazy { person(voidCode, readCode) }
        val accountant2 by lazy { person(voidCode, readCode) }

        /** An administrator: both codes, the account number and the president's seat. */
        val admin by lazy { person(createCode, voidCode, readCode, bankReadCode, AsoPermissions.RELEASE_SIGN_PRESIDENCY) }
        val admin2 by lazy { person(createCode, voidCode, readCode, bankReadCode) }
        val admin3 by lazy { person(createCode, voidCode, readCode, bankReadCode) }
        val s1 by lazy { person(AsoPermissions.RELEASE_SIGN_PRESIDENCY) }
        val s2 by lazy { person(AsoPermissions.RELEASE_SIGN_TREASURY) }
        val reader by lazy { person(readCode) }
        val loanReader by lazy { person(AsoPermissions.LOAN_READ) }

        init {
            if (currentYear) LedgerSeed.openYear(tenant, today.year)
            LedgerSeed.openYear(tenant, today.year - 1)
            if (enabled) {
                exec("INSERT INTO association_settings (tenant_id) VALUES ('$tenant')")
                exec(
                    "INSERT INTO association_account_default (tenant_id, key, account_id) " +
                        "VALUES ('$tenant', 'LOAN_EXTRAFINANCIAMIENTO', '${account("112")}')",
                )
            }
            exec(
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, bank_code) " +
                    "VALUES ('$bank', '$tenant', 'Cuenta de prueba', 'Banco de prueba', 'MONETARIA', '1000000001', " +
                    "'${account("1110101")}', 'BI')",
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id) " +
                    "VALUES ('$bankNoCode', '$tenant', 'Cuenta sin codigo', 'Otro banco', 'AHORRO', '1000000002', '${account("112")}')",
            )
        }

        fun person(vararg permissions: String) = Person(tenant, *permissions)

        fun account(code: String): UUID = accounts.getValue(code)

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = query(sql).single().values.single() as Long

        fun text(sql: String): String = query(sql).single().values.single() as String

        fun cheque(): String = (++cheques).toString()

        fun member(
            code: String? = null,
            number: String = "0001234567",
            verified: Boolean = true,
        ): Member {
            members++
            val id = UUID.randomUUID().toString()
            val member = Member(id, "Asociado demo $members", "E-$members")
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, hired_on, affiliated_on, " +
                    "created_by) VALUES ('$id', '$tenant', 'ASO-$NUM_YEAR-${members.toString().padStart(6, '0')}', '${member.code}', " +
                    "'${member.name}', 'ACTIVO', '2019-01-10', '2020-02-15', '${UUID.randomUUID()}')",
            )
            if (code != null) bankDetails(member, code, number, verified)
            return member
        }

        /** Sets the member's bank details (the trigger clears the verification), and verifies them by another person when [verified]. */
        fun bankDetails(
            member: Member,
            code: String,
            number: String = "0001234567",
            verified: Boolean = true,
        ) {
            member.bank = Triple(code, "AHORRO", number)
            exec(
                "UPDATE association_member SET bank_code = '$code', bank_name = 'Banco de prueba', bank_account_type = 'AHORRO', " +
                    "bank_account_number = '$number', updated_by = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${member.id}'",
            )
            if (verified) {
                val by = UUID.randomUUID()
                exec(
                    "UPDATE association_member SET bank_verified_by = '$by', bank_verified_at = now(), updated_by = '$by', " +
                        "version = version + 1 WHERE id = '${member.id}'",
                )
            }
        }

        /**
         * A loan written as the owner up to [stage] (`AUTORIZADO` by default: two signatures of two seats, the order `SD-`, the payee's
         * fingerprint frozen as the member's details stand now), planned on [planned] and released at [hour] (UTC) two days before it.
         */
        fun loan(
            planned: LocalDate = today,
            amount: Long = 300_000,
            member: Member = member(),
            first: String = s1.id,
            second: String = s2.id,
            stage: String = "AUTORIZADO",
            hour: Int = 14,
        ): Loan {
            loans++
            val n = loans
            val loan = UUID.randomUUID().toString()
            val credit = UUID.randomUUID().toString()
            val release = UUID.randomUUID().toString()
            val file = UUID.randomUUID().toString()
            val num = "%06d".format(n)
            val contract = "CT-$NUM_YEAR-$num"
            val creator = UUID.randomUUID().toString()
            val analyst = UUID.randomUUID().toString()
            val approver = UUID.randomUUID().toString()
            val uploader = UUID.randomUUID().toString()
            val filed = "${planned.minusDays(3)}T12:00:00Z"
            val firstAt = "${planned.minusDays(2)}T%02d:00:00Z".format(hour - 1)
            val secondAt = "${planned.minusDays(2)}T%02d:00:00Z".format(hour)
            val instalment = amount / 3
            val statements = mutableListOf<String>()
            statements +=
                listOf(
                    "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, band, policy, method, " +
                        "term_months, overrides, disbursement_date, purpose, created_by, updated_by) VALUES ('$loan', '$tenant', " +
                        "'SC-$NUM_YEAR-$num', '${member.id}', 'EXTRAFINANCIAMIENTO', $amount, 1200, 'HASTA_100K', " +
                        "'TARIFARIO', 'VENCIDA', 3, " +
                        "'[]'::jsonb, '$planned', 'Compra', '$creator', '$creator')",
                    round(credit, "ASOC_CREDIT", loan),
                    step(credit, "SUBMIT", analyst),
                    step(credit, "EDIT", creator),
                    up(
                        loan,
                        "status = 'EN_APROBACION', request_reference = 'SOL-$contract', analysis_result = 'FAVORABLE', " +
                            "analysis_text = 'Cumple', analyst_id = '$analyst', member_fingerprint = '${member.identity()}', " +
                            "credit_round_id = '$credit'",
                        2,
                        analyst,
                    ),
                    step(credit, "APPROVE", approver),
                    plan(loan, 1, planned.plusMonths(1), amount, amount / 100, instalment, amount - instalment),
                    plan(loan, 2, planned.plusMonths(2), amount - instalment, amount / 100, instalment, amount - 2 * instalment),
                    plan(loan, 3, planned.plusMonths(3), amount - 2 * instalment, amount / 100, amount - 2 * instalment, 0),
                    up(
                        loan,
                        "status = 'APROBADO', approved_by = '$approver', approved_at = now(), approval_route = 'GERENCIA', " +
                            "contract_number = '$contract'",
                        3,
                        approver,
                    ),
                    up(
                        loan,
                        "promissory_number = 'PG-$NUM_YEAR-$num', promissory_issue_place = 'Ciudad', " +
                            "promissory_payment_place = 'Ciudad', " +
                            "promissory_issued_on = '${planned.minusDays(5)}', promissory_issued_by = '$approver'",
                        4,
                        approver,
                        at = filed,
                    ),
                )
            if (stage != "APROBADO") {
                statements +=
                    listOf(
                        "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, " +
                            "status, expires_at, created_by) VALUES ('$file', '$tenant', '${UUID.randomUUID()}', 'pagare-copia', " +
                            "'association-promissory-note', '$loan', 't/$tenant/association-promissory-note/$loan/$file', " +
                            "'application/pdf', 1000, 'PENDING', now() + interval '15 minutes', '$uploader')",
                        "UPDATE stored_file SET status = 'ATTACHED', version = 2, updated_at = now() WHERE id = '$file'",
                        round(release, "ASOC_RELEASE", loan),
                        step(release, "SUBMIT", uploader),
                        step(release, "EDIT", creator),
                        step(release, "EDIT", analyst),
                        step(release, "EDIT", approver),
                        up(
                            loan,
                            "status = 'EN_LIBERACION', promissory_file_id = '$file', promissory_sha256 = '${sha256("pagare $n")}', " +
                                "promissory_uploaded_by = '$uploader', promissory_uploaded_at = '$filed', " +
                                "signed_on = '${planned.minusDays(3)}', contract_signed_reference = 'FIRMA-$n', " +
                                "release_round_id = '$release'",
                            5,
                            uploader,
                            at = filed,
                        ),
                    )
            }
            if (stage == "AUTORIZADO") {
                statements +=
                    listOf(
                        signature(loan, release, "PRESIDENCIA", first, firstAt),
                        step(release, "VALIDATE", first),
                        signature(loan, release, "TESORERIA", second, secondAt),
                        step(release, "APPROVE", second),
                        up(
                            loan,
                            "status = 'AUTORIZADO', loan_number = 'PR-$NUM_YEAR-$num', order_number = 'SD-$NUM_YEAR-$num', " +
                                "payee_fingerprint = '${member.payee()}', released_at = '$secondAt'",
                            6,
                            second,
                            at = secondAt,
                        ),
                    )
            }
            exec(*statements.toTypedArray())
            return Loan(loan, planned, amount, member)
        }

        private fun up(
            id: String,
            set: String,
            version: Int,
            by: String,
            at: String = "2026-01-01T12:00:00Z",
        ) = "UPDATE association_loan SET $set, version = $version, updated_by = '$by', updated_at = '$at' WHERE id = '$id'"

        private fun step(
            round: String,
            kind: String,
            actor: String,
        ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
            "VALUES ('$tenant', '$round', '$kind', '$actor', now(), NULL)"

        private fun round(
            id: String,
            type: String,
            loan: String,
        ) = "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
            "VALUES ('$id', '$tenant', '$type', '$loan', 1, now())"

        private fun plan(
            loan: String,
            number: Int,
            due: LocalDate,
            opening: Long,
            interest: Long,
            capital: Long,
            closing: Long,
        ) = "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, capital, payment, closing, " +
            "created_by) VALUES ('$tenant', '$loan', $number, '$due', $opening, $interest, $capital, ${interest + capital}, " +
            "$closing, '${UUID.randomUUID()}')"

        private fun signature(
            loan: String,
            round: String,
            seat: String,
            signer: String,
            at: String,
        ) = "INSERT INTO association_release_signature (tenant_id, loan_id, round_id, seat, signer, signed_at) " +
            "VALUES ('$tenant', '$loan', '$round', '$seat', '$signer', '$at')"

        fun status(loan: Loan): String = text("SELECT status FROM association_loan WHERE id = '${loan.id}'")

        fun version(id: String): Long =
            query("SELECT version FROM association_disbursement WHERE id = ?::uuid", id).single()["version"] as Long

        /** The body of a disbursement of [loan]; the order's amount and date unless the test changes them. */
        fun body(
            loan: Loan,
            method: String = "CHEQUE",
            reference: String = if (method == "CHEQUE") cheque() else "TRF-${UUID.randomUUID().toString().take(8)}",
            amount: Long = loan.amount,
            date: LocalDate = loan.planned,
            bankAccount: String = bank,
            receivable: String? = null,
        ): String =
            """{"loanId":"${loan.id}","method":"$method","bankAccountId":"$bankAccount","reference":"$reference","amount":$amount,""" +
                """"disbursedOn":"$date"${receivable?.let { ""","receivableAccountId":"$it"""" } ?: ""}}"""

        fun disburse(
            by: Person,
            body: String,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.client.post("$base/disbursements", body, mapOf("Idempotency-Key" to key))

        /** Records a disbursement and answers its id; it must succeed. */
        fun record(
            loan: Loan,
            by: Person = treasurer,
            method: String = "CHEQUE",
            reference: String? = null,
        ): String {
            val body = if (reference == null) body(loan, method) else body(loan, method, reference)
            return disburse(by, body).created().read("$.id")
        }

        fun void(
            id: String,
            by: Person,
            reason: String = "Error de captura",
            version: Long = version(id),
        ): ResultActions = by.client.post("$base/disbursements/$id/void", """{"reason":"$reason"}""", mapOf("If-Match" to "\"$version\""))

        fun entryOf(disbursement: String): Map<String, Any?> =
            query(
                "SELECT e.id::text AS id, e.number, e.type, e.origin, e.status, e.entry_date, e.document_date, e.reference, e.total, " +
                    "e.document_type, e.document_purpose FROM journal_entry e WHERE e.document_id = ?::uuid",
                disbursement,
            ).single()

        fun linesOf(entry: String) =
            query(
                "SELECT account_id::text AS account, debit, credit, branch_id, cost_center_id, business_line_id, project_id " +
                    "FROM journal_entry_line WHERE entry_id = ?::uuid ORDER BY line_no",
                entry,
            )

        fun rows(
            by: Person,
            vararg query: Pair<String, String>,
        ): List<Map<String, Any?>> =
            by.client
                .get("$base/disbursement-orders", *query)
                .ok()
                .read("$.items")

        fun logs(event: String) = query("SELECT detail::text AS detail, flag FROM association_log WHERE event = ? ORDER BY at, id", event)

        fun closeMonth(date: LocalDate) =
            exec(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 " +
                    "WHERE year = ${date.year} AND month = ${date.monthValue}",
            )
    }

    /** Two more accounts under the receivable group: `11201` a posting account and `11202` a group. Their ids by code. */
    private fun receivableExtras(
        tenant: UUID,
        parent: UUID,
    ): Map<String, UUID> {
        val ids = mapOf("11201" to UUID.randomUUID(), "11202" to UUID.randomUUID())
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use { st ->
                st.execute(
                    "INSERT INTO account (id, tenant_id, code, name, parent_id, role, status, origin) VALUES " +
                        "('${ids["11201"]}', '$tenant', '11201', 'Cobrar dos propias', '$parent', 'POSTING', 'ACTIVE', 'OFFICIAL'), " +
                        "('${ids["11202"]}', '$tenant', '11202', 'Cobrar grupo propias', '$parent', 'GROUP', 'ACTIVE', 'OFFICIAL')",
                )
            }
        }
        return ids
    }

    private fun sha256(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = expect(httpStatus).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.ok(): ResultActions = expect(200)

    private fun ResultActions.created(): ResultActions = expect(201)

    private fun ResultActions.expect(httpStatus: Int): ResultActions {
        val response = andReturn().response
        assertEquals(httpStatus, response.status, response.contentAsString)
        return this
    }

    private fun forbidden(
        answer: ResultActions,
        permission: String,
    ) = answer.code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(permission))

    private fun statusInvalid(
        answer: ResultActions,
        status: String,
        action: String,
    ) = answer
        .code(409, "ASO_LOAN_STATUS_INVALID")
        .andExpect(jsonPath("$.params.status").value(status))
        .andExpect(jsonPath("$.params.action").value(action))

    private fun fieldCode(
        answer: ResultActions,
        field: String,
        code: String,
    ) = answer.code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))

    // UC-ASO-053

    @Test
    fun `TC-ASO-053-01 a cheque is disbursed, its EG posted and the loan goes VIGENTE`() {
        val org = Org()
        val loan = org.loan()
        val answer = org.disburse(org.treasurer, org.body(loan)).created()
        val id = answer.read<String>("$.id")
        assertTrue(answer.read<String>("$.number").matches(Regex("DS-[0-9]{4}-[0-9]{6}")))
        assertEquals("REGISTRADO", answer.read<String>("$.status"))
        assertEquals("VIGENTE", answer.read<String>("$.loanStatus"))
        assertEquals(1, answer.read<Int>("$.version"))
        assertEquals(loan.planned.toString(), answer.read<String>("$.disbursedOn"))
        assertEquals(org.account("112").toString(), answer.read<String>("$.receivableAccountId"))
        answer.andExpect(header().string("ETag", "\"1\"")).andExpect(header().string("Location", "$base/loans/${loan.id}"))
        assertEquals("VIGENTE", org.status(loan))
        val standing =
            org
                .query(
                    "SELECT balance, interest_due, arrears, version FROM association_loan WHERE id = ?::uuid",
                    loan.id,
                ).single()
        assertEquals(300_000L, standing["balance"])
        assertEquals(0L, standing["interest_due"])
        assertEquals(0L, standing["arrears"])
        assertEquals(7L, standing["version"])
        // The EG: the origin, type, document and reference; one debit on the receivable account, one credit on the bank's ledger account.
        val entry = org.entryOf(id)
        assertEquals("EG", entry["type"])
        assertEquals("ASSOCIATION", entry["origin"])
        assertEquals("POSTED", entry["status"])
        assertEquals("ASSOCIATION_DISBURSEMENT", entry["document_type"])
        assertEquals("MAIN", entry["document_purpose"])
        assertEquals(answer.read<String>("$.number"), entry["reference"])
        assertEquals(loan.planned, (entry["entry_date"] as java.sql.Date).toLocalDate())
        assertEquals(300_000L, entry["total"])
        val lines = org.linesOf(entry["id"] as String)
        assertEquals(2, lines.size)
        assertEquals(org.account("112").toString(), lines[0]["account"])
        assertEquals(300_000L, lines[0]["debit"])
        assertEquals(0L, lines[0]["credit"])
        assertEquals(org.account("1110101").toString(), lines[1]["account"])
        assertEquals(300_000L, lines[1]["credit"])
        assertTrue(lines.all { l -> listOf("branch_id", "cost_center_id", "business_line_id", "project_id").all { l[it] == null } })
        // The claim, the bank account marked used, the audit event and the log hold codes and amounts only.
        assertEquals(
            1L,
            org.count("SELECT count(*) FROM bank_reference WHERE document_id = '$id' AND voucher_kind = 'CHEQUE' AND released_at IS NULL"),
        )
        assertEquals(true, org.query("SELECT has_movements FROM bank_account WHERE id = '${org.bank}'").single()["has_movements"])
        val audit = auditEvents(org.tenant, "association_disbursement.create").single()
        assertEquals("INFO", audit.severity)
        assertTrue(audit.after!!.contains(answer.read<String>("$.number")))
        val log = org.logs("association_disbursement.create").single()
        assertEquals(false, log["flag"])
        assertTrue(Regex("\"amount\": ?300000").containsMatchIn(log["detail"] as String))
    }

    @Test
    fun `TC-ASO-053-02 a transfer is disbursed and no account number is kept anywhere`() {
        val org = Org()
        val ach = org.loan(member = org.member("BAC"))
        val electronic = org.loan(member = org.member("BI", number = "0009876543"))
        val one = org.disburse(org.treasurer, org.body(ach, "ACH", "ACH-0001")).created()
        val two = org.disburse(org.treasurer, org.body(electronic, "ELECTRONICO", "EL-0001")).created()
        // The reference is claimed as the method's kind on that bank account.
        assertEquals(
            1L,
            org.count(
                "SELECT count(*) FROM bank_reference WHERE document_id = '${one.read<String>(
                    "$.id",
                )}' AND voucher_kind = 'ACH' AND bank_account_id = '${org.bank}'",
            ),
        )
        assertEquals(
            1L,
            org.count(
                "SELECT count(*) FROM bank_reference WHERE document_id = '${two.read<String>("$.id")}' AND voucher_kind = 'ELECTRONICO'",
            ),
        )
        assertEquals(true, org.query("SELECT has_movements FROM bank_account WHERE id = '${org.bank}'").single()["has_movements"])
        // The row holds the order's payee fingerprint; the number is nowhere: not in the row, the answer, the audit event or the log.
        val row =
            org
                .query(
                    "SELECT payee_fingerprint, method, reference FROM association_disbursement WHERE id = ?::uuid",
                    one.read<String>("$.id"),
                ).single()
        assertEquals(ach.member.payee(), row["payee_fingerprint"])
        val everything =
            org.query("SELECT d::text AS t FROM association_disbursement d").joinToString { it["t"] as String } +
                one.body() + two.body() + org.query("SELECT detail::text AS t FROM association_log").joinToString { it["t"] as String } +
                listOf("association_disbursement.create").flatMap { auditEvents(org.tenant, it) }.joinToString { "${it.before}${it.after}" }
        assertFalse(everything.contains("0001234567"))
        assertFalse(everything.contains("0009876543"))
        assertEquals("VIGENTE", org.status(ach))
        assertEquals("VIGENTE", org.status(electronic))
    }

    @Test
    fun `TC-ASO-053-03 a reference in use is refused, per kind, and writes nothing`() {
        val org = Org()
        val first = org.loan()
        val second = org.loan()
        val third = org.loan(member = org.member("BAC"))
        val held = org.record(first, reference = "55001")
        org
            .disburse(org.treasurer, org.body(second, "CHEQUE", "55001"))
            .code(409, "TRE_REFERENCE_DUPLICATE")
            .andExpect(jsonPath("$.params.documentType").value("ASSOCIATION_DISBURSEMENT"))
            .andExpect(jsonPath("$.params.documentId").value(held))
        // The refusal wrote nothing: the loan is still AUTORIZADO, one disbursement, one entry, no number consumed.
        assertEquals("AUTORIZADO", org.status(second))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(1L, org.count("SELECT count(*) FROM journal_entry WHERE document_type = 'ASSOCIATION_DISBURSEMENT'"))
        assertEquals(1L, org.count("SELECT count(*) FROM bank_reference"))
        // The kinds are separate: the same text as a transfer is free.
        org.disburse(org.treasurer, org.body(third, "ACH", "55001")).created()
        assertEquals("DS-$NUM_YEAR-000002", org.text("SELECT number FROM association_disbursement WHERE loan_id = '${third.id}'"))
    }

    @Test
    fun `TC-ASO-053-04 a transfer needs verified details that still match the order`() {
        val org = Org()
        val missing = org.loan(member = org.member())
        val unverified = org.loan(member = org.member("BAC"))
        val changed = org.loan(member = org.member("BAC"))
        val reverified = org.loan(member = org.member("BAC", number = "0001111111"))
        // After the release: the unverified one's details change (the verification is cleared); the other is changed and verified again.
        org.bankDetails(unverified.member, "BAC", "0002222222", verified = false)
        org.bankDetails(changed.member, "BAC", "0003333333", verified = true)
        org.bankDetails(reverified.member, "BAC", "0001111111", verified = true)

        fun ach(loan: Loan) = org.disburse(org.treasurer, org.body(loan, "ACH", "ACH-${UUID.randomUUID().toString().take(8)}"))
        ach(missing).code(422, "ASO_BANK_MISSING")
        ach(unverified).code(422, "ASO_BANK_NOT_VERIFIED")
        ach(changed).code(409, "ASO_PAYEE_CHANGED")
        assertEquals("AUTORIZADO", org.status(changed))
        assertEquals(0L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(0L, org.count("SELECT count(*) FROM bank_reference"))
        // Details put back to what they were are the order's again (the fingerprint is the details', not a change counter).
        ach(reverified).created()
        // A cheque pays every one whose member is active and unchanged.
        org.disburse(org.treasurer, org.body(missing)).created()
        org.disburse(org.treasurer, org.body(unverified)).created()
        org.disburse(org.treasurer, org.body(changed)).created()
        assertEquals(4L, org.count("SELECT count(*) FROM association_disbursement WHERE status = 'REGISTRADO'"))
    }

    @Test
    fun `TC-ASO-053-05 the destination bank fits the method as BR-PAY-042 says`() {
        val org = Org()
        val sameBank = org.loan(member = org.member("BI"))
        val otherBank = org.loan(member = org.member("BAC"))
        val sameBank2 = org.loan(member = org.member("BI", number = "0004444444"))
        val otherBank2 = org.loan(member = org.member("BAC", number = "0005555555"))
        val noCode = org.loan(member = org.member("MIBANCO"))
        val noCodeMember = org.loan(member = org.member("BI", number = "0006666666"))

        fun send(
            loan: Loan,
            method: String,
            bank: String = org.bank,
        ) = org.disburse(
            org.treasurer,
            org.body(
                loan,
                method,
                "T-${UUID.randomUUID().toString().take(8)}",
                bankAccount = bank,
                receivable = org.account("11201").toString(),
            ),
        )

        fun refused(
            answer: ResultActions,
            method: String,
            reason: String,
        ) = answer
            .code(422, "ASO_DESTINATION_BANK")
            .andExpect(jsonPath("$.params.method").value(method))
            .andExpect(jsonPath("$.params.reason").value(reason))
        refused(send(sameBank, "ACH"), "ACH", "SAME")
        send(otherBank, "ACH").created()
        send(sameBank2, "ELECTRONICO").created()
        refused(send(otherBank2, "ELECTRONICO"), "ELECTRONICO", "DIFFERENT")
        // A bank with no code in the list fits neither (the association's own list has MIBANCO unknown to treasury's accounts).
        org.exec("UPDATE bank_account SET bank_code = NULL, version = version + 1 WHERE id = '${org.bank}'")
        refused(send(noCode, "ACH"), "ACH", "UNKNOWN")
        refused(send(noCode, "ELECTRONICO"), "ELECTRONICO", "UNKNOWN")
        // A paying account with no code fits neither either.
        refused(send(noCodeMember, "ACH", org.bankNoCode), "ACH", "UNKNOWN")
        refused(send(noCodeMember, "ELECTRONICO", org.bankNoCode), "ELECTRONICO", "UNKNOWN")
        // A cheque has no destination bank.
        org.disburse(org.treasurer, org.body(noCodeMember)).created()
    }

    @Test
    fun `TC-ASO-053-06 whoever signed the release does not record its disbursement, the administrator neither`() {
        val org = Org()
        // The first signer is an administrator holding both disbursement codes; the second a pure seat holder.
        val loan = org.loan(first = org.admin.id, second = org.s2.id)

        fun barred(
            answer: ResultActions,
            seat: String,
        ) = answer
            .code(422, "ASO_DISBURSER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.seat").value(seat))
        barred(org.disburse(org.admin, org.body(loan)), "PRESIDENCIA")
        // The second signer holds no disbursement code: the code's refusal comes first, so give the seat the code too.
        val signer = org.person(createCode, readCode, AsoPermissions.RELEASE_SIGN_TREASURY)
        val other = org.loan(first = org.s1.id, second = signer.id)
        barred(org.disburse(signer, org.body(other)), "TESORERIA")
        assertEquals("AUTORIZADO", org.status(loan))
        assertEquals("AUTORIZADO", org.status(other))
        assertEquals(0L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry"))
        org.disburse(org.treasurer, org.body(loan)).created()
        org.disburse(org.treasurer, org.body(other)).created()
    }

    @Test
    fun `TC-ASO-053-07 the amount and the date are the order's, and the money does not leave before its date`() {
        val org = Org()
        val now = org.loan()
        val later = org.loan(planned = today.plusDays(1))

        fun mismatch(
            answer: ResultActions,
            field: String,
            reason: String? = null,
        ) = answer
            .code(422, "ASO_DISBURSEMENT_MISMATCH")
            .andExpect(jsonPath("$.params.field").value(field))
            .also {
                if (reason !=
                    null
                ) {
                    it.andExpect(jsonPath("$.params.reason").value(reason))
                } else {
                    it.andExpect(jsonPath("$.params.reason").doesNotExist())
                }
            }
        mismatch(org.disburse(org.treasurer, org.body(now, amount = 299_999)), "AMOUNT")
        mismatch(org.disburse(org.treasurer, org.body(now, date = today.minusDays(1))), "DATE")
        mismatch(org.disburse(org.treasurer, org.body(later)), "DATE", "FUTURE")
        assertEquals(0L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry"))
        org.disburse(org.treasurer, org.body(now)).created()
    }

    @Test
    fun `TC-ASO-053-08 the member is checked again at the disbursement`() {
        val org = Org()
        val gone = org.loan()
        val renamed = org.loan()
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '${today.minusDays(
                1,
            )}', version = version + 1 WHERE id = '${gone.member.id}'",
        )
        org.exec("UPDATE association_member SET name = 'Asociado demo cambiado', version = version + 1 WHERE id = '${renamed.member.id}'")
        org
            .disburse(org.treasurer, org.body(gone))
            .code(422, "ASO_MEMBER_NOT_ACTIVE")
            .andExpect(jsonPath("$.params.status").value("INACTIVO"))
        org.disburse(org.treasurer, org.body(renamed)).code(409, "ASO_MEMBER_CHANGED")
        assertEquals("AUTORIZADO", org.status(gone))
        assertEquals("AUTORIZADO", org.status(renamed))
        assertEquals(0L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(0L, org.count("SELECT count(*) FROM bank_reference"))
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry"))
        // The first member active again: the same request is accepted.
        org.exec("UPDATE association_member SET status = 'ACTIVO', left_on = NULL, version = version + 1 WHERE id = '${gone.member.id}'")
        org.disburse(org.treasurer, org.body(gone)).created()
    }

    @Test
    fun `TC-ASO-053-09 a status gate, a second disbursement and two at once`() {
        val org = Org()
        val approved = org.loan(stage = "APROBADO")
        val releasing = org.loan(stage = "EN_LIBERACION")
        statusInvalid(org.disburse(org.treasurer, org.body(approved)), "APROBADO", "DISBURSE")
        statusInvalid(org.disburse(org.treasurer, org.body(releasing)), "EN_LIBERACION", "DISBURSE")
        val done = org.loan()
        org.record(done)
        // A second disbursement of the disbursed loan, with a new key: the loan is VIGENTE.
        statusInvalid(org.disburse(org.treasurer, org.body(done)), "VIGENTE", "DISBURSE")
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '${done.id}'"))
        assertEquals(
            1L,
            org.count(
                "SELECT count(*) FROM journal_entry e JOIN association_disbursement d ON d.id = e.document_id WHERE d.loan_id = '${done.id}'",
            ),
        )
        // Two at once on a fresh loan: one wins, the other finds the loan VIGENTE.
        val race = org.loan()
        val answers =
            listOf(org.treasurer, org.treasurer2)
                .map { by -> CompletableFuture.supplyAsync { org.disburse(by, org.body(race)).andReturn().response } }
                .map { it.join() }
        assertEquals(listOf(201, 409), answers.map { it.status }.sorted())
        assertTrue(answers.single { it.status == 409 }.contentAsString.contains("ASO_LOAN_STATUS_INVALID"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '${race.id}' AND status = 'REGISTRADO'"))
        assertEquals(
            1L,
            org.count(
                "SELECT count(*) FROM journal_entry e JOIN association_disbursement d ON d.id = e.document_id WHERE d.loan_id = '${race.id}'",
            ),
        )
    }

    @Test
    fun `TC-ASO-053-10 the receivable account is a posting account of the 112 group`() {
        val org = Org()
        val byDefault = org.loan()
        val named = org.loan()
        val refusedLoan = org.loan()
        val one = org.disburse(org.treasurer, org.body(byDefault)).created()
        assertEquals(org.account("112").toString(), org.linesOf(org.entryOf(one.read("$.id"))["id"] as String)[0]["account"])
        // Another posting account under 112 is accepted and the EG debits it.
        val two = org.disburse(org.treasurer, org.body(named, receivable = org.account("11201").toString())).created()
        assertEquals(org.account("11201").toString(), org.linesOf(org.entryOf(two.read("$.id"))["id"] as String)[0]["account"])
        // Refused, each with nothing written: an expense account, the bank's own ledger account, a group under 112, an account
        // outside the group, another company's account.
        val other = Org()
        listOf(
            org.account("51201") to "NOT_ALLOWED_VALUE",
            org.account("1110101") to "NOT_ALLOWED_VALUE",
            org.account("11202") to "NOT_ALLOWED_VALUE",
            org.account("111") to "NOT_ALLOWED_VALUE",
            org.account("21") to "NOT_ALLOWED_VALUE",
            other.account("112") to "REFERENCE_NOT_FOUND",
        ).forEach { (account, code) ->
            fieldCode(org.disburse(org.treasurer, org.body(refusedLoan, receivable = account.toString())), "receivableAccountId", code)
        }
        assertEquals("AUTORIZADO", org.status(refusedLoan))
        assertEquals(2L, org.count("SELECT count(*) FROM journal_entry WHERE document_type = 'ASSOCIATION_DISBURSEMENT'"))
        // A mis-seeded default outside the group is refused too; no default and none named is REQUIRED.
        org.exec("UPDATE association_account_default SET account_id = '${org.account("51201")}' WHERE key = 'LOAN_EXTRAFINANCIAMIENTO'")
        fieldCode(org.disburse(org.treasurer, org.body(refusedLoan)), "receivableAccountId", "NOT_ALLOWED_VALUE")
        org.exec("DELETE FROM association_account_default WHERE key = 'LOAN_EXTRAFINANCIAMIENTO'")
        fieldCode(org.disburse(org.treasurer, org.body(refusedLoan)), "receivableAccountId", "REQUIRED")
        assertEquals(2L, org.count("SELECT count(*) FROM journal_entry WHERE document_type = 'ASSOCIATION_DISBURSEMENT'"))
    }

    @Test
    fun `TC-ASO-053-11 a closed month, the bank account, the body and the idempotency key`() {
        val org = Org()
        val last = today.minusMonths(1).withDayOfMonth(15)
        val closed = org.loan(planned = last)
        org.closeMonth(last)
        org
            .disburse(org.treasurer, org.body(closed))
            .code(409, "JRN_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.year").value(last.year))
            .andExpect(jsonPath("$.params.month").value(last.monthValue))
        assertEquals("AUTORIZADO", org.status(closed))
        assertEquals(0L, org.count("SELECT count(*) FROM association_disbursement"))
        assertEquals(0L, org.count("SELECT count(*) FROM bank_reference"))
        val loan = org.loan()
        // The bank account: inactive, another company's.
        org.exec("UPDATE bank_account SET active = false, version = version + 1 WHERE id = '${org.bankNoCode}'")
        fieldCode(org.disburse(org.treasurer, org.body(loan, bankAccount = org.bankNoCode)), "bankAccountId", "REFERENCE_INACTIVE")
        val other = Org()
        fieldCode(org.disburse(org.treasurer, org.body(loan, bankAccount = other.bank)), "bankAccountId", "REFERENCE_NOT_FOUND")
        // The body.
        fieldCode(org.disburse(org.treasurer, org.body(loan, reference = "ABC")), "reference", "INVALID_FORMAT")
        fieldCode(org.disburse(org.treasurer, org.body(loan, reference = "1".repeat(21))), "reference", "TOO_LONG")
        fieldCode(org.disburse(org.treasurer, org.body(loan, "ACH", "AB")), "reference", "TOO_SHORT")
        fieldCode(
            org.disburse(org.treasurer, org.body(loan).replace("\"method\":\"CHEQUE\"", "\"method\":\"EFECTIVO\"")),
            "method",
            "NOT_ALLOWED_VALUE",
        )
        fieldCode(org.disburse(org.treasurer, org.body(loan).dropLast(1) + ""","extra":1}"""), "extra", "UNKNOWN_FIELD")
        fieldCode(org.disburse(org.treasurer, org.body(loan).replace(loan.id, "no")), "loanId", "INVALID_FORMAT")
        fieldCode(org.disburse(org.treasurer, "{}"), "loanId", "REQUIRED")
        // No key: refused naming the header.
        org.treasurer.client
            .post("$base/disbursements", org.body(loan))
            .code(400, "VALIDATION_FAILED")
        // The same key and request again: the stored answer, no second row, no number consumed; the same key and another body: refused.
        val key = UUID.randomUUID().toString()
        val body = org.body(loan, reference = "77001")
        val first = org.disburse(org.treasurer, body, key).created()
        val replay = org.disburse(org.treasurer, body, key).created()
        assertEquals(first.read<String>("$.id"), replay.read("$.id"))
        assertEquals(first.read<String>("$.number"), replay.read("$.number"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '${loan.id}'"))
        assertEquals("DS-$NUM_YEAR-000001", org.text("SELECT max(number) FROM association_disbursement"))
        org.disburse(org.treasurer, org.body(loan, reference = "77002"), key).code(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-ASO-053-11 a caller without the code, another company's loan and a company that is no association`() {
        val org = Org()
        val loan = org.loan()
        forbidden(org.disburse(org.reader, org.body(loan)), createCode)
        forbidden(org.disburse(org.accountant, org.body(loan)), createCode)
        // Another company's loan answers 404 to the treasurer of this one.
        val other = Org()
        val foreign = other.loan()
        org.disburse(org.treasurer, org.body(foreign)).code(404, "RESOURCE_NOT_FOUND")
        // A company without association settings.
        val plain = Org(enabled = false)
        plain
            .disburse(
                plain.treasurer,
                plain.body(Loan(UUID.randomUUID().toString(), today, 100, plain.member())),
            ).code(409, "ASO_NOT_ENABLED")
        assertEquals("AUTORIZADO", org.status(loan))
    }

    // UC-ASO-054

    @Test
    fun `TC-ASO-054-01 a transfer's void reverses the entry, frees the reference and sends the loan back`() {
        val org = Org()
        val loan = org.loan(member = org.member("BAC"))
        val id = org.record(loan, method = "ACH", reference = "ACH-9001")
        val answer = org.void(id, org.accountant).ok()
        assertEquals("ANULADO", answer.read<String>("$.status"))
        assertEquals("AUTORIZADO", answer.read<String>("$.loanStatus"))
        assertEquals(2, answer.read<Int>("$.version"))
        assertEquals(org.accountant.id, answer.read<String>("$.voidedBy"))
        assertEquals("AUTORIZADO", org.status(loan))
        val standing = org.query("SELECT balance, interest_due, arrears FROM association_loan WHERE id = ?::uuid", loan.id).single()
        assertTrue(standing.values.all { it == null })
        // The EG is voided with a reversal entry; the reference is released and usable again; the order waits again.
        assertEquals("VOIDED", org.entryOf(id)["status"])
        assertEquals(1L, org.count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL' AND type = 'RV'"))
        assertEquals(1L, org.count("SELECT count(*) FROM bank_reference WHERE document_id = '$id' AND released_at IS NOT NULL"))
        assertEquals(1, org.rows(org.treasurer).size)
        val again = org.disburse(org.treasurer, org.body(loan, "ACH", "ACH-9001")).created()
        assertNotEquals(id, again.read<String>("$.id"))
        assertEquals("DS-$NUM_YEAR-000002", again.read<String>("$.number"))
        // Audit WARN and a flagged log row, with no account number.
        assertEquals("WARNING", auditEvents(org.tenant, "association_disbursement.void").single().severity)
        val log = org.logs("association_disbursement.void").single()
        assertEquals(true, log["flag"])
        assertFalse((log["detail"] as String).contains("0001234567") || (log["detail"] as String).contains("Error de captura"))
    }

    @Test
    fun `TC-ASO-054-02 a voided cheque keeps its number on the account`() {
        val org = Org()
        val first = org.loan()
        val second = org.loan()
        val id = org.record(first, reference = "88001")
        org.void(id, org.accountant).ok()
        assertEquals(1L, org.count("SELECT count(*) FROM bank_reference WHERE document_id = '$id' AND released_at IS NULL"))
        org.disburse(org.treasurer, org.body(second, "CHEQUE", "88001")).code(409, "TRE_REFERENCE_DUPLICATE")
        // The loan returned to its order takes another cheque.
        org.record(first, reference = "88002")
        // A transfer's reference of another voided disbursement is usable again.
        val transfer = org.loan(member = org.member("BAC"))
        val t = org.record(transfer, method = "ACH", reference = "ACH-77")
        org.void(t, org.accountant).ok()
        val again = org.loan(member = org.member("BAC"))
        org.disburse(org.treasurer, org.body(again, "ACH", "ACH-77")).created()
    }

    @Test
    fun `TC-ASO-054-03 the recorder cannot void, an administrator holding both codes included`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan, by = org.admin2)
        org
            .void(id, org.admin2)
            .code(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("ASSOCIATION_DISBURSEMENT"))
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_disbursement WHERE id = '$id'"))
        assertEquals("VIGENTE", org.status(loan))
        assertEquals(1L, org.count("SELECT count(*) FROM journal_entry WHERE document_id = '$id' AND status = 'POSTED'"))
        org.void(id, org.admin3).ok()
        assertEquals("AUTORIZADO", org.status(loan))
    }

    @Test
    fun `TC-ASO-054-04 a payment applied stops the void and nothing is half done`() {
        val org = Org()
        val loan = org.loan(member = org.member("BAC"))
        val id = org.record(loan, method = "ACH", reference = "ACH-5401")
        org.exec(
            "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
            "ALTER TABLE association_loan DISABLE TRIGGER association_loan_standing_check_tg",
            "UPDATE association_loan SET payments_applied = 1 WHERE id = '${loan.id}'",
            "ALTER TABLE association_loan ENABLE TRIGGER association_loan_standing_check_tg",
            "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
        )
        org.void(id, org.accountant).code(409, "ASO_DISBURSEMENT_HAS_PAYMENTS")
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_disbursement WHERE id = '$id'"))
        assertEquals("VIGENTE", org.status(loan))
        assertEquals("POSTED", org.entryOf(id)["status"])
        // The entry was not reversed, the reference stays claimed and nothing was logged.
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL'"))
        assertEquals(1L, org.count("SELECT count(*) FROM bank_reference WHERE document_id = '$id' AND released_at IS NULL"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_log WHERE event = 'association_disbursement.void'"))
        assertEquals(0, auditEvents(org.tenant, "association_disbursement.void").size)
    }

    @Test
    fun `TC-ASO-054-05 a voided disbursement, or a loan that is not VIGENTE, has nothing to void`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan)
        org.void(id, org.accountant).ok()
        val version = org.version(id)
        statusInvalid(org.void(id, org.accountant2, version = version), "ANULADO", "VOID_DISBURSEMENT")
        assertEquals(1L, org.count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL'"))
    }

    @Test
    fun `TC-ASO-054-06 a reconciled entry stops the void`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan)
        val entry = org.entryOf(id)
        val line =
            org
                .query(
                    "SELECT line_no FROM journal_entry_line WHERE entry_id = ?::uuid AND credit > 0",
                    entry["id"],
                ).single()["line_no"]
        val statement = UUID.randomUUID()
        val match = UUID.randomUUID()
        // The statement is closed with the entry's bank line matched, written as the owner with the guards off (treasury's tests cover
        // the import and the close themselves).
        org.exec(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER",
            "ALTER TABLE bank_match DISABLE TRIGGER USER",
            "ALTER TABLE bank_match_item DISABLE TRIGGER USER",
            "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, status, is_first, opening_balance, " +
                "closing_balance, book_balance, outstanding_book_debits, outstanding_book_credits, outstanding_bank_credits, " +
                "outstanding_bank_debits, close_count, closed_at, closed_by) VALUES ('$statement', '${org.tenant}', '${org.bank}', " +
                "${loan.planned.year}, ${loan.planned.monthValue}, 'CERRADO', true, 0, 0, 0, 0, 0, 0, 0, 1, now(), gen_random_uuid())",
            "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                "VALUES ('$match', '${org.tenant}', '$statement', -300000, 1, 1, gen_random_uuid(), gen_random_uuid())",
            "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                "VALUES (gen_random_uuid(), '${org.tenant}', '$match', '${entry["id"]}', $line, -300000, '${loan.planned}')",
            "ALTER TABLE bank_statement ENABLE TRIGGER USER",
            "ALTER TABLE bank_match ENABLE TRIGGER USER",
            "ALTER TABLE bank_match_item ENABLE TRIGGER USER",
        )
        org
            .void(id, org.accountant)
            .code(409, "TRE_ENTRY_RECONCILED")
            .andExpect(jsonPath("$.params.month").value(loan.planned.monthValue))
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_disbursement WHERE id = '$id'"))
        assertEquals("VIGENTE", org.status(loan))
        assertEquals("POSTED", org.entryOf(id)["status"])
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL'"))
    }

    @Test
    fun `TC-ASO-054-07 a missing current month refuses the void of an entry in a closed month`() {
        // Only last year's periods exist: the entry's month is closed and the current month is missing.
        val org = Org(currentYear = false)
        val last = today.minusYears(1).withDayOfMonth(15)
        val loan = org.loan(planned = last)
        val id = org.record(loan)
        org.closeMonth(last)
        org
            .void(id, org.accountant)
            .code(409, "JRN_PERIOD_MISSING")
            .andExpect(jsonPath("$.params.year").value(today.year))
            .andExpect(jsonPath("$.params.month").value(today.monthValue))
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_disbursement WHERE id = '$id'"))
        assertEquals("VIGENTE", org.status(loan))
        assertEquals("POSTED", org.entryOf(id)["status"])
        assertEquals(0L, org.count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL'"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_log WHERE event = 'association_disbursement.void'"))
    }

    @Test
    fun `TC-ASO-043-08 the loan's detail carries its live disbursement and no account number`() {
        val org = Org()
        val loan = org.loan(member = org.member("BAC"))

        fun detail() =
            org.loanReader.client
                .get("$base/loans/${loan.id}")
                .ok()
        assertNull(detail().read<Any?>("$.disbursement"))
        val id = org.record(loan, method = "ACH", reference = "ACH-4301")
        val answer = detail()
        assertEquals(id, answer.read<String>("$.disbursement.id"))
        assertEquals(org.text("SELECT number FROM association_disbursement WHERE id = '$id'"), answer.read<String>("$.disbursement.number"))
        assertEquals("ACH", answer.read<String>("$.disbursement.method"))
        assertEquals("ACH-4301", answer.read<String>("$.disbursement.reference"))
        assertEquals(org.bank, answer.read<String>("$.disbursement.bankAccountId"))
        assertEquals(loan.planned.toString(), answer.read<String>("$.disbursement.disbursedOn"))
        assertEquals(300_000, answer.read<Int>("$.disbursement.amount"))
        assertEquals("REGISTRADO", answer.read<String>("$.disbursement.status"))
        assertEquals(org.account("112").toString(), answer.read<String>("$.disbursement.receivableAccountId"))
        assertEquals(org.entryOf(id)["id"], answer.read<String>("$.disbursement.entryId"))
        assertEquals(300_000, answer.read<Int>("$.disbursement.balance"))
        assertEquals(0, answer.read<Int>("$.disbursement.interestDue"))
        assertEquals(0, answer.read<Int>("$.disbursement.arrears"))
        assertEquals(0, answer.read<Int>("$.disbursement.paymentsApplied"))
        assertEquals(org.version(id), answer.read<Long>("$.disbursement.version"))
        assertFalse(answer.body().contains("0001234567"))
        // After the void the loan shows none.
        org.void(id, org.accountant).ok()
        assertNull(detail().read<Any?>("$.disbursement"))
    }

    @Test
    fun `TC-ASO-054-17 the version in the loan's detail is the void's If-Match`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan)
        val version =
            org.loanReader.client
                .get("$base/loans/${loan.id}")
                .ok()
                .read<Long>("$.disbursement.version")
        org.void(id, org.accountant, version = version + 1).code(412, "VERSION_CONFLICT")
        assertEquals("VIGENTE", org.status(loan))
        org.void(id, org.accountant, version = version).ok()
        assertEquals("AUTORIZADO", org.status(loan))
    }

    @Test
    fun `TC-ASO-054-07 across a closed month the reversal is dated today and the original keeps its date`() {
        val org = Org()
        val last = today.minusMonths(1).withDayOfMonth(15)
        val loan = org.loan(planned = last)
        val id = org.record(loan)
        org.closeMonth(last)
        org.void(id, org.accountant).ok()
        val reversal = org.query("SELECT entry_date FROM journal_entry WHERE origin = 'REVERSAL'").single()
        assertEquals(today, (reversal["entry_date"] as java.sql.Date).toLocalDate())
        assertEquals(last, (org.entryOf(id)["entry_date"] as java.sql.Date).toLocalDate())
        assertEquals("AUTORIZADO", org.status(loan))
    }

    @Test
    fun `TC-ASO-054-14 disburse, void and disburse again leaves one live disbursement and one live entry`() {
        val org = Org()
        val loan = org.loan()
        val first = org.record(loan)
        org.void(first, org.accountant).ok()
        val second = org.record(loan, by = org.treasurer2)
        assertNotEquals(first, second)
        assertEquals("VIGENTE", org.status(loan))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '${loan.id}' AND status = 'REGISTRADO'"))
        assertEquals(1L, org.count("SELECT count(*) FROM association_disbursement WHERE loan_id = '${loan.id}' AND status = 'ANULADO'"))
        // The first entry is reversed once; the live entries of the loan's disbursements: the second's EG only.
        assertEquals("VOIDED", org.entryOf(first)["status"])
        assertEquals("POSTED", org.entryOf(second)["status"])
        assertEquals(1L, org.count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL'"))
        assertEquals(
            1L,
            org.count(
                "SELECT count(*) FROM journal_entry WHERE document_type = 'ASSOCIATION_DISBURSEMENT' AND status = 'POSTED' AND origin = 'ASSOCIATION'",
            ),
        )
        // A third request on the loan, the live disbursement standing, is refused with nothing posted.
        statusInvalid(org.disburse(org.treasurer, org.body(loan)), "VIGENTE", "DISBURSE")
        assertEquals(3L, org.count("SELECT count(*) FROM journal_entry"))
    }

    @Test
    fun `TC-ASO-054-13 the reason is a single line`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan)
        listOf("uno\\ndos", "uno\\tdos", "uno\\u0085dos", "uno\\rdos").forEach { reason ->
            fieldCode(org.void(id, org.accountant, reason = reason), "reason", "INVALID_FORMAT")
        }
        assertEquals("REGISTRADO", org.text("SELECT status FROM association_disbursement WHERE id = '$id'"))
        assertEquals("VIGENTE", org.status(loan))
        assertEquals("POSTED", org.entryOf(id)["status"])
    }

    @Test
    fun `TC-ASO-054-08 the body, the version and another company's disbursement`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan)
        org.accountant.client
            .post("$base/disbursements/$id/void", """{"reason":"x"}""")
            .code(428, "VERSION_REQUIRED")
        org.void(id, org.accountant, version = 7).code(412, "VERSION_CONFLICT")
        org.accountant.client
            .post("$base/disbursements/$id/void", "{}", mapOf("If-Match" to "\"1\""))
            .code(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        org.accountant.client
            .post("$base/disbursements/$id/void", """{"reason":"x","other":1}""", mapOf("If-Match" to "\"1\""))
            .code(400, "VALIDATION_FAILED")
        org.accountant.client
            .post("$base/disbursements/$id/void", """{"reason":"${"x".repeat(201)}"}""", mapOf("If-Match" to "\"1\""))
            .code(400, "VALIDATION_FAILED")
        val other = Org()
        other.void(id, other.accountant, version = 1).code(404, "RESOURCE_NOT_FOUND")
        org.accountant.client
            .post(
                "$base/disbursements/no/void",
                """{"reason":"x"}""",
                mapOf("If-Match" to "\"1\""),
            ).code(404, "RESOURCE_NOT_FOUND")
        assertEquals("VIGENTE", org.status(loan))
    }

    @Test
    fun `TC-ASO-054-09 a caller without the code and a company that is no association`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan)
        forbidden(org.void(id, org.treasurer), voidCode)
        val plain = Org(enabled = false)
        plain.accountant.client
            .post("$base/disbursements/${UUID.randomUUID()}/void", """{"reason":"x"}""", mapOf("If-Match" to "\"1\""))
            .code(409, "ASO_NOT_ENABLED")
    }

    // UC-ASO-052

    @Test
    fun `TC-ASO-052-01 the orders waiting, newest release first, ties by id`() {
        val org = Org()
        val a = org.loan(hour = 10)
        val b = org.loan(hour = 12)
        val c = org.loan(hour = 12)
        org.loan(stage = "EN_LIBERACION")
        org.loan(stage = "APROBADO")
        val paid = org.loan(hour = 16)
        org.record(paid)
        val items = org.rows(org.reader)
        assertEquals(3, items.size)
        assertEquals(listOf(b.id, c.id).sorted(), items.take(2).map { it["loanId"] as String })
        assertEquals(a.id, items[2]["loanId"])
        val first = items[0]
        assertTrue((first["orderNumber"] as String).matches(Regex("SD-[0-9]{4}-[0-9]{6}")))
        assertTrue((first["loanNumber"] as String).matches(Regex("PR-[0-9]{4}-[0-9]{6}")))
        assertEquals(300_000, first["amount"])
        assertEquals(today.toString(), first["disbursedOn"])
        assertTrue(first.containsKey("memberNumber") && first.containsKey("memberName") && first.containsKey("releasedAt"))
        assertEquals(true, first["memberActive"])
        // The fingerprint never leaves.
        assertFalse(
            org.reader.client
                .get("$base/disbursement-orders")
                .ok()
                .body()
                .contains("ingerprint"),
        )
    }

    @Test
    fun `TC-ASO-052-02 a voided disbursement puts the order back`() {
        val org = Org()
        val loan = org.loan()
        assertEquals(1, org.rows(org.reader).size)
        val id = org.record(loan)
        assertEquals(0, org.rows(org.reader).size)
        org.void(id, org.accountant).ok()
        assertEquals(listOf(loan.id), org.rows(org.reader).map { it["loanId"] })
    }

    @Test
    fun `TC-ASO-052-03 the account number is masked without bank_read and whole with it`() {
        val org = Org()
        org.loan(member = org.member("BI"))
        val masked = org.rows(org.reader).single()["payee"] as Map<*, *>
        assertEquals("****4567", masked["accountNumber"])
        assertEquals(true, masked["verified"])
        assertEquals(false, masked["changedSinceOrder"])
        val whole = org.rows(org.treasurer).single()["payee"] as Map<*, *>
        assertEquals("0001234567", whole["accountNumber"])
        assertEquals("AHORRO", whole["accountType"])
        // A read writes nothing: no audit event, no log row.
        assertEquals(0L, org.count("SELECT count(*) FROM association_log"))
        assertEquals(0, auditEvents(org.tenant, "association_disbursement.create").size)
    }

    @Test
    fun `TC-ASO-052-04 the payee as it stands now`() {
        val org = Org()
        val moved = org.loan(member = org.member("BI"))
        val none = org.loan(member = org.member())
        val left = org.loan(member = org.member("BAC"))
        org.bankDetails(moved.member, "BI", "0007777777", verified = false)
        org.exec(
            "UPDATE association_member SET status = 'INACTIVO', left_on = '${today.minusDays(
                1,
            )}', version = version + 1 WHERE id = '${left.member.id}'",
        )
        val byLoan = org.rows(org.treasurer).associateBy { it["loanId"] as String }
        val changed = byLoan.getValue(moved.id)["payee"] as Map<*, *>
        assertEquals(true, changed["changedSinceOrder"])
        assertEquals(false, changed["verified"])
        assertNull(byLoan.getValue(none.id)["payee"])
        assertEquals(false, byLoan.getValue(left.id)["memberActive"])
    }

    @Test
    fun `TC-ASO-052-05 filters, sort, paging and invalid values`() {
        val org = Org()
        val m1 = org.member()
        val m2 = org.member()
        val a = org.loan(member = m1, amount = 100_000, hour = 10)
        val b = org.loan(member = m2, amount = 500_000, hour = 11)
        val c = org.loan(member = m1, amount = 300_000, hour = 12)
        assertEquals(setOf(a.id, c.id), org.rows(org.reader, "memberId" to m1.id).map { it["loanId"] }.toSet())
        assertEquals(3, org.rows(org.reader, "product" to "EXTRAFINANCIAMIENTO", "product" to "BONO14").size)
        assertEquals(0, org.rows(org.reader, "product" to "BONO14").size)
        assertEquals(listOf(b.id, c.id, a.id), org.rows(org.reader, "sort" to "-amount").map { it["loanId"] })
        assertEquals(listOf(a.id, c.id, b.id).let { it }, org.rows(org.reader, "sort" to "memberName,orderNumber").map { it["loanId"] })
        val page =
            org.reader.client
                .get("$base/disbursement-orders", "page" to "2", "size" to "1", "sort" to "orderNumber")
                .ok()
        assertEquals(b.id, page.read<List<Map<String, Any?>>>("$.items").single()["loanId"])
        assertEquals(true, page.read<Boolean>("$.page.hasNext"))
        assertEquals(3, page.read<Int>("$.page.total"))
        org.reader.client
            .get(
                "$base/disbursement-orders",
                "sort" to "name",
            ).code(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.field").value("name"))
        org.reader.client
            .get(
                "$base/disbursement-orders",
                "memberId" to "x",
            ).code(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("memberId"))
        org.reader.client
            .get("$base/disbursement-orders", "product" to "OTRO")
            .code(400, "QUERY_PARAM_INVALID")
        org.reader.client
            .get("$base/disbursement-orders", "size" to "201")
            .code(400, "PAGE_SIZE_INVALID")
        org.reader.client
            .get("$base/disbursement-orders", "other" to "1")
            .code(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-ASO-052-06 permission, gate and tenant`() {
        val org = Org()
        org.loan()
        forbidden(org.loanReader.client.get("$base/disbursement-orders"), readCode)
        val other = Org()
        assertEquals(0, other.rows(other.reader).size)
        assertEquals(1, org.rows(org.reader).size)
        val plain = Org(enabled = false)
        plain.reader.client
            .get("$base/disbursement-orders")
            .code(409, "ASO_NOT_ENABLED")
    }

    // UC-ASO-056

    @Test
    fun `TC-ASO-056-01 the order of an authorised loan, as JSON`() {
        val org = Org()
        val loan = org.loan(member = org.member("BI"))
        val answer =
            org.treasurer.client
                .get("$base/disbursement-orders/${loan.id}/document")
                .ok()
        answer.andExpect(jsonPath("$.status").value("AUTORIZADO"))
        assertTrue(answer.read<String>("$.orderNumber").startsWith("SD-"))
        assertTrue(answer.read<String>("$.loanNumber").startsWith("PR-"))
        assertEquals(loan.member.name, answer.read<String>("$.member.name"))
        assertEquals(300_000, answer.read<Int>("$.amount"))
        assertEquals(listOf("CHEQUE", "ACH", "ELECTRONICO"), answer.read<List<String>>("$.methods"))
        assertEquals(listOf("PRESIDENCIA", "TESORERIA"), answer.read<List<String>>("$.signatures[*].seat"))
        assertEquals(listOf(org.s1.id, org.s2.id), answer.read<List<String>>("$.signatures[*].signerId"))
        assertNull(answer.read<Any?>("$.disbursement"))
        assertEquals("TEST_MODEL_PENDING_LEGAL_REVIEW", answer.read<String>("$.notice"))
        assertTrue(
            answer
                .andReturn()
                .response.contentType!!
                .startsWith("application/json"),
        )
        assertEquals(0L, org.count("SELECT count(*) FROM association_log"))
    }

    @Test
    fun `TC-ASO-056-02 the account number and the methods`() {
        val org = Org()
        val ok = org.loan(member = org.member("BI"))
        val moved = org.loan(member = org.member("BI", number = "0002345678"))
        val none = org.loan(member = org.member())
        org.bankDetails(moved.member, "BI", "0009999999", verified = true)

        fun document(
            by: Person,
            loan: Loan,
        ) = by.client.get("$base/disbursement-orders/${loan.id}/document").ok()
        assertEquals("0001234567", document(org.treasurer, ok).read<String>("$.payee.accountNumber"))
        assertEquals("****4567", document(org.reader, ok).read<String>("$.payee.accountNumber"))
        val second = document(org.treasurer, moved)
        assertEquals(listOf("CHEQUE"), second.read<List<String>>("$.methods"))
        assertEquals(true, second.read<Boolean>("$.payee.changedSinceOrder"))
        val third = document(org.treasurer, none)
        assertNull(third.read<Any?>("$.payee"))
        assertEquals(listOf("CHEQUE"), third.read<List<String>>("$.methods"))
        assertEquals(0L, org.count("SELECT count(*) FROM association_log"))
    }

    @Test
    fun `TC-ASO-056-03 the terms hash is stable, differs by terms and is the loan document's`() {
        val org = Org()
        val one = org.loan()
        val two = org.loan(amount = 330_000)

        fun hash(loan: Loan) =
            org.reader.client
                .get("$base/disbursement-orders/${loan.id}/document")
                .ok()
                .read<String>("$.termsHash")
        assertEquals(hash(one), hash(one))
        assertNotEquals(hash(one), hash(two))
        // The data of UC-ASO-048's contract of the same loan carries the same hash.
        val reader = org.person(readCode, AsoPermissions.LOAN_READ)
        val contract =
            reader.client
                .get("$base/loans/${one.id}/documents/CONTRATO")
                .ok()
                .read<String>("$.termsHash")
        assertEquals(hash(one), contract)
        // The purpose does not change it.
        org.exec(
            "ALTER TABLE association_loan DISABLE TRIGGER association_loan_guard_tg",
            "UPDATE association_loan SET purpose = 'Otro destino' WHERE id = '${one.id}'",
            "ALTER TABLE association_loan ENABLE TRIGGER association_loan_guard_tg",
        )
        assertEquals(contract, hash(one))
    }

    @Test
    fun `TC-ASO-056-04 a reprint after the payment`() {
        val org = Org()
        val loan = org.loan()
        val id = org.record(loan, reference = "99001")
        val answer =
            org.reader.client
                .get("$base/disbursement-orders/${loan.id}/document")
                .ok()
        assertEquals("VIGENTE", answer.read<String>("$.status"))
        assertEquals(org.text("SELECT number FROM association_disbursement WHERE id = '$id'"), answer.read<String>("$.disbursement.number"))
        assertEquals("CHEQUE", answer.read<String>("$.disbursement.method"))
        assertEquals("REGISTRADO", answer.read<String>("$.disbursement.status"))
        assertEquals(loan.planned.toString(), answer.read<String>("$.disbursement.disbursedOn"))
        assertEquals(2, answer.read<List<String>>("$.signatures[*].seat").size)
    }

    @Test
    fun `TC-ASO-056-05 a loan without an order`() {
        val org = Org()
        statusInvalid(
            org.reader.client.get("$base/disbursement-orders/${org.loan(stage = "APROBADO").id}/document"),
            "APROBADO",
            "DOCUMENT",
        )
        statusInvalid(
            org.reader.client.get("$base/disbursement-orders/${org.loan(stage = "EN_LIBERACION").id}/document"),
            "EN_LIBERACION",
            "DOCUMENT",
        )
    }

    @Test
    fun `TC-ASO-056-06 permission, gate and tenant`() {
        val org = Org()
        val loan = org.loan()
        forbidden(org.loanReader.client.get("$base/disbursement-orders/${loan.id}/document"), readCode)
        val other = Org()
        other.reader.client
            .get("$base/disbursement-orders/${loan.id}/document")
            .code(404, "RESOURCE_NOT_FOUND")
        org.reader.client
            .get("$base/disbursement-orders/no/document")
            .code(404, "RESOURCE_NOT_FOUND")
        org.reader.client
            .get("$base/disbursement-orders/${loan.id}/document", "x" to "1")
            .code(400, "QUERY_PARAM_INVALID")
        val plain = Org(enabled = false)
        plain.reader.client
            .get("$base/disbursement-orders/${UUID.randomUUID()}/document")
            .code(409, "ASO_NOT_ENABLED")
        assertEquals(0L, org.count("SELECT count(*) FROM association_log"))
    }
}
