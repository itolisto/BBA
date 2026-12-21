package com.bbacore.association.aso

import com.bbacore.association.loan.Amortisation
import com.bbacore.association.loan.Instalment
import com.bbacore.association.loan.LoanMethod
import com.bbacore.association.loan.PlanSpec
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The fixtures of the collections' api tests (T-ASOC S5; UC-ASO-060..078): a company that is an association, the people its permissions
 * make, and loans that are really `VIGENTE`: written as `AUTORIZADO` by the owner role (the credit's and the release's tests prove their
 * making), with the stored plan of the exact engine, then disbursed through the endpoint by a treasurer who signed nothing. Every person
 * is invented ("Asociado demo N", `example.test`).
 */
internal abstract class AssociationCollectionsApiBase : AbstractApiTest() {
    protected val base = "/api/v1/association"
    protected val today: LocalDate get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    /** A person who signs in, with their user id. */
    protected inner class Person(
        tenant: UUID,
        vararg permissions: String,
    ) {
        val client: TestClient = client().also { it.signIn(TestUsers.createUser(tenant, *permissions).email) }
        val id: String by lazy { client.get("/api/v1/me").read("$.user.id") }
    }

    protected class Member(
        val id: String,
        val name: String,
        val code: String,
    )

    /** A loan `VIGENTE` after its disbursement: its plan is the stored one. */
    protected class Loan(
        val id: String,
        val number: String,
        val amount: Long,
        val plan: List<Instalment>,
        val planned: LocalDate,
        val member: Member,
        val disbursement: String,
        val reference: String = "",
    )

    protected inner class Org(
        enabled: Boolean = true,
        val tenant: UUID = TestTenants.create(),
    ) {
        val accounts: Map<String, UUID> = LedgerSeed.ownChart(tenant)
        val bank = UUID.randomUUID().toString()
        private var members = 0
        private var loans = 0
        private var cheques = 200_000

        /** Records the disbursement; holds no seat, no creating code of S5. */
        val treasurer by lazy {
            person(AsoPermissions.DISBURSEMENT_CREATE, AsoPermissions.DISBURSEMENT_READ, AsoPermissions.MEMBER_BANK_READ)
        }

        /** Voids a disbursement: another person than the treasurer who recorded it. */
        val voider by lazy { person(AsoPermissions.DISBURSEMENT_VOID, AsoPermissions.DISBURSEMENT_READ) }
        val s1 by lazy { person(AsoPermissions.RELEASE_SIGN_PRESIDENCY) }
        val s2 by lazy { person(AsoPermissions.RELEASE_SIGN_TREASURY) }

        /** Records payments and requests exceptions (the `ASO_OPERACIONES` of the demo). */
        val operator by lazy { person(AsoPermissions.PAYMENT_CREATE, AsoPermissions.EXCEPTION_CREATE, AsoPermissions.LOAN_READ) }
        val operator2 by lazy { person(AsoPermissions.PAYMENT_CREATE, AsoPermissions.EXCEPTION_CREATE, AsoPermissions.LOAN_READ) }

        /** Voids payments (the `CONTADOR` of the demo). */
        val accountant by lazy { person(AsoPermissions.PAYMENT_VOID, AsoPermissions.LOAN_READ) }

        /** An administrator: every code of the slice's payments and exceptions. */
        val admin by lazy {
            person(
                AsoPermissions.PAYMENT_CREATE,
                AsoPermissions.PAYMENT_VOID,
                AsoPermissions.EXCEPTION_CREATE,
                AsoPermissions.EXCEPTION_APPROVE,
                AsoPermissions.EXCEPTION_APPROVE_UNLIMITED,
                AsoPermissions.LOAN_READ,
            )
        }
        val admin2 by lazy {
            person(
                AsoPermissions.PAYMENT_CREATE,
                AsoPermissions.PAYMENT_VOID,
                AsoPermissions.EXCEPTION_CREATE,
                AsoPermissions.EXCEPTION_APPROVE,
                AsoPermissions.EXCEPTION_APPROVE_UNLIMITED,
                AsoPermissions.LOAN_READ,
            )
        }

        /** The Gerencia and the Junta. */
        val gerencia by lazy { person(AsoPermissions.EXCEPTION_APPROVE, AsoPermissions.LOAN_READ) }
        val junta by lazy { person(AsoPermissions.EXCEPTION_APPROVE, AsoPermissions.EXCEPTION_APPROVE_UNLIMITED, AsoPermissions.LOAN_READ) }
        val reader by lazy { person(AsoPermissions.LOAN_READ) }

        /** The lots' people (the `ASO_OPERACIONES`, `ASO_GERENCIA` and `ADMIN` of the demo, provisional): issue and apply; request; decide. */
        val lotOp by lazy { person(AsoPermissions.LOT_CREATE, AsoPermissions.LOT_READ, AsoPermissions.LOAN_READ) }
        val lotOp2 by lazy { person(AsoPermissions.LOT_CREATE, AsoPermissions.LOT_READ, AsoPermissions.LOAN_READ) }
        val lotReader by lazy { person(AsoPermissions.LOT_READ) }
        val canceller by lazy { person(AsoPermissions.LOT_CANCEL, AsoPermissions.LOT_READ) }
        val approver by lazy { person(AsoPermissions.LOT_APPROVE, AsoPermissions.LOT_READ) }
        val approver2 by lazy { person(AsoPermissions.LOT_APPROVE, AsoPermissions.LOT_READ) }

        /** Every lot code at once: the administrator, who is barred from deciding what they requested. */
        val adminLot by lazy {
            person(
                AsoPermissions.LOT_CREATE,
                AsoPermissions.LOT_READ,
                AsoPermissions.LOT_CANCEL,
                AsoPermissions.LOT_APPROVE,
                AsoPermissions.LOAN_READ,
                AsoPermissions.PAYMENT_CREATE,
                AsoPermissions.PAYMENT_VOID,
            )
        }

        init {
            // BR-ASO-029: a payment or a return is refused where the ledger has no open month for its date: the tests' fixed 2025 too.
            setOf(2024, 2025, today.year - 1, today.year).forEach { LedgerSeed.openYear(tenant, it) }
            if (enabled) {
                exec("INSERT INTO association_settings (tenant_id) VALUES ('$tenant')")
                exec(
                    "INSERT INTO association_account_default (tenant_id, key, account_id) " +
                        "VALUES ('$tenant', 'LOAN_EXTRAFINANCIAMIENTO', '${accounts.getValue("112")}')",
                )
            }
            exec(
                "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, bank_code) " +
                    "VALUES ('$bank', '$tenant', 'Cuenta de prueba', 'Banco de prueba', 'MONETARIA', '1000000001', " +
                    "'${accounts.getValue("1110101")}', 'BI')",
            )
        }

        fun person(vararg permissions: String) = Person(tenant, *permissions)

        fun today(): LocalDate = this@AssociationCollectionsApiBase.today

        fun exec(vararg sql: String) = TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }

        /** Each statement in its own transaction (an ALTER TABLE cannot follow a write that has deferred checks pending). */
        fun execEach(vararg sql: String) = sql.forEach { exec(it) }

        /** The month of [date] closed by a person (the ledger's period row), as the close does (BR-ASO-029's tests). */
        fun closeMonth(date: LocalDate) =
            exec(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE tenant_id = '$tenant' AND year = ${date.year} AND month = ${date.monthValue}",
            )

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = query(sql).single().values.single() as Long

        fun text(sql: String): String = query(sql).single().values.single() as String

        fun settings(sql: String) = exec("UPDATE association_settings SET $sql WHERE tenant_id = '$tenant'")

        fun member(): Member {
            members++
            val id = UUID.randomUUID().toString()
            val member = Member(id, "Asociado demo $members", "E-$members")
            exec(
                "INSERT INTO association_member (id, tenant_id, member_number, employer_code, name, status, hired_on, affiliated_on, " +
                    "created_by) VALUES ('$id', '$tenant', 'ASO-$NUM_YEAR-${members.toString().padStart(6, '0')}', 'E-$members', " +
                    "'${member.name}', 'ACTIVO', '2019-01-10', '2020-02-15', '${UUID.randomUUID()}')",
            )
            return member
        }

        /**
         * A loan written as the owner up to `AUTORIZADO`, planned [daysAgo] days ago, with the stored plan of the exact engine for
         * [amount], [term] instalments and [method]. Answers its id and plan; [live] disburses it. A [stage] before `AUTORIZADO` stops
         * the statements earlier: `EN_APROBACION` (the credit's round open), `EN_LIBERACION` (the release's round open, no seat signed)
         * or `EN_LIBERACION_FIRMADA` (the Presidencia's signature and its `VALIDATE` step in).
         */
        private fun authorised(
            amount: Long,
            term: Int,
            method: LoanMethod,
            daysAgo: Long,
            member: Member,
            stage: String = "AUTORIZADO",
        ): Triple<String, String, List<Instalment>> {
            loans++
            val planned = today.minusDays(daysAgo)
            val plan = Amortisation.plan(PlanSpec(amount, RATE, planned, method, term))
            val loan = UUID.randomUUID().toString()
            val credit = UUID.randomUUID().toString()
            val release = UUID.randomUUID().toString()
            val file = UUID.randomUUID().toString()
            val num = "%06d".format(loans)
            val contract = "CT-$NUM_YEAR-$num"
            val creator = UUID.randomUUID().toString()
            val analyst = UUID.randomUUID().toString()
            val approver = UUID.randomUUID().toString()
            val uploader = UUID.randomUUID().toString()
            val filed = "${planned.minusDays(3)}T12:00:00Z"
            val firstAt = "${planned.minusDays(2)}T13:00:00Z"
            val secondAt = "${planned.minusDays(2)}T14:00:00Z"
            val statements = mutableListOf<String>()
            statements +=
                listOf(
                    "INSERT INTO association_loan (id, tenant_id, folio, member_id, product, amount, rate_bps, band, policy, method, " +
                        "term_months, overrides, disbursement_date, purpose, created_by, updated_by) VALUES ('$loan', '$tenant', " +
                        "'SC-$NUM_YEAR-$num', '${member.id}', 'EXTRAFINANCIAMIENTO', $amount, $RATE, 'HASTA_100K', " +
                        "'TARIFARIO', '${method.name}', " +
                        "$term, '[]'::jsonb, '$planned', 'Compra', '$creator', '$creator')",
                    round(credit, "ASOC_CREDIT", loan),
                    step(credit, "SUBMIT", analyst),
                    step(credit, "EDIT", creator),
                    up(
                        loan,
                        "status = 'EN_APROBACION', request_reference = 'SOL-$contract', analysis_result = 'FAVORABLE', " +
                            "analysis_text = 'Cumple', analyst_id = '$analyst', member_fingerprint = '${fingerprint(member)}', " +
                            "credit_round_id = '$credit'",
                        2,
                        analyst,
                    ),
                    step(credit, "APPROVE", approver),
                ) +
                plan.map { r ->
                    "INSERT INTO association_loan_instalment (tenant_id, loan_id, number, due_on, opening, interest, capital, payment, " +
                        "closing, created_by) VALUES ('$tenant', '$loan', ${r.number}, '${r.dueOn}', ${r.opening}, ${r.interest}, " +
                        "${r.capital}, ${r.payment}, ${r.closing}, '${UUID.randomUUID()}')"
                } +
                listOf(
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
                        "status = 'EN_LIBERACION', promissory_file_id = '$file', promissory_sha256 = '${sha("pagare $loans")}', " +
                            "promissory_uploaded_by = '$uploader', promissory_uploaded_at = '$filed', " +
                            "signed_on = '${planned.minusDays(3)}', contract_signed_reference = 'FIRMA-$loans', " +
                            "release_round_id = '$release'",
                        5,
                        uploader,
                        at = filed,
                    ),
                    signature(loan, release, "PRESIDENCIA", s1.id, firstAt),
                    step(release, "VALIDATE", s1.id),
                    signature(loan, release, "TESORERIA", s2.id, secondAt),
                    step(release, "APPROVE", s2.id),
                    up(
                        loan,
                        "status = 'AUTORIZADO', loan_number = 'PR-$NUM_YEAR-$num', order_number = 'SD-$NUM_YEAR-$num', " +
                            "payee_fingerprint = '${sha(
                                "payee",
                            )}', " +
                            "released_at = '$secondAt'",
                        6,
                        s2.id,
                        at = secondAt,
                    ),
                )
            val cut =
                when (stage) {
                    "EN_APROBACION" -> statements.indexOfFirst { it.contains("status = 'EN_APROBACION'") } + 1
                    "EN_LIBERACION" -> statements.indexOfFirst { it.contains("status = 'EN_LIBERACION'") } + 1
                    "EN_LIBERACION_FIRMADA" -> statements.indexOfFirst { it.startsWith("INSERT INTO association_release_signature") } + 2
                    else -> statements.size
                }
            exec(*statements.take(cut).toTypedArray())
            return Triple(loan, "PR-$NUM_YEAR-$num", plan)
        }

        /** A loan left at [stage] (see `authorised`), whose round of that stage is open; no disbursement. */
        fun loanAt(
            stage: String,
            amount: Long = 1_200_000,
        ): Loan {
            val member = member()
            val (id, number, plan) = authorised(amount, 12, LoanMethod.CAPITAL_UNIFORME, 40, member, stage)
            return Loan(id, number, amount, plan, today.minusDays(40), member, "")
        }

        /** A loan left `AUTORIZADO` (not disbursed). */
        fun authorisedLoan(
            amount: Long = 1_200_000,
            term: Int = 12,
        ): Loan {
            val member = member()
            val (id, number, plan) = authorised(amount, term, LoanMethod.CAPITAL_UNIFORME, 40, member)
            return Loan(id, number, amount, plan, today.minusDays(40), member, "")
        }

        /**
         * An open lot written as the owner with its guards set aside for the statements (the lot's making is UC-ASO-061's own test): it
         * holds [held] and answers its id and number. [status] is `EMITIDO` or `ENVIADO`; [month] must be free of a live lot.
         */
        fun lot(
            vararg held: Loan,
            status: String = "EMITIDO",
            month: String = today.toString().take(7),
        ): Pair<String, String> {
            val id = UUID.randomUUID().toString()
            val file = UUID.randomUUID().toString()
            val number = "RH-${month.take(4)}-9000${month.takeLast(2)}"
            val rows =
                (
                    if (held.isEmpty()) {
                        listOf(UUID.randomUUID().toString())
                    } else {
                        held.map {
                            it.id
                        }
                    }
                ).joinToString(",", "[", "]") { """{"loanId":"${it.trim('"')}"}""" }
            val sent = if (status == "ENVIADO") ", sent_reference, sent_by, sent_at" else ""
            val sentValues = if (status == "ENVIADO") ", 'OFICIO-1', '${UUID.randomUUID()}', now()" else ""
            execEach(
                "ALTER TABLE association_lot DISABLE TRIGGER association_lot_guard_tg",
                "ALTER TABLE association_lot DISABLE TRIGGER association_lot_check_tg",
                "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, status, " +
                    "expires_at, created_by) VALUES ('$file', '$tenant', '${UUID.randomUUID()}', 'pagare-copia', " +
                    "'association-promissory-note', '$id', 't/$tenant/association-promissory-note/$id/$file', 'application/pdf', 1000, " +
                    "'PENDING', now() + interval '15 minutes', '${UUID.randomUUID()}')",
                "UPDATE stored_file SET status = 'ATTACHED', version = 2, updated_at = now() WHERE id = '$file'",
                "INSERT INTO association_lot (id, tenant_id, number, month, status, rows, row_count, expected_total, " +
                    "file_id, created_by, " +
                    "updated_by$sent) VALUES ('$id', '$tenant', '$number', '$month', '$status', '$rows'::jsonb, 1, 100000, '$file', " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}'$sentValues)",
                "ALTER TABLE association_lot ENABLE TRIGGER association_lot_guard_tg",
                "ALTER TABLE association_lot ENABLE TRIGGER association_lot_check_tg",
            )
            return id to number
        }

        /**
         * Posts the manual payment for real (UC-ASO-081): the counterpart is the bank's ledger account and the interest goes to `42`
         * (the chart's financial income), so no default account is needed; the poster is another person each time.
         */
        fun markPosted(payment: String) {
            val poster = person(AsoPermissions.ENTRY_READ, AsoPermissions.ENTRY_POST)
            val body = """{"counterpartAccountId":"${accounts.getValue("52")}","interestAccountId":"${accounts.getValue("42")}"}"""
            val answer =
                poster.client.post(
                    "$base/postings/PAYMENT/$payment",
                    body,
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                )
            assertEquals(200, answer.andReturn().response.status, answer.andReturn().response.contentAsString)
        }

        /** A manual payment of a full instalment made a lot's row, as the applied lot would have written it. */
        fun makeLotRow(
            payment: String,
            lot: String,
        ) = execEach(
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_guard_tg",
            "ALTER TABLE association_loan_payment DISABLE TRIGGER association_loan_payment_check_tg",
            "UPDATE association_loan_payment SET kind = 'LOTE', lot_id = '$lot' WHERE id = '$payment'",
            "ALTER TABLE association_loan_payment ENABLE TRIGGER association_loan_payment_guard_tg",
            "ALTER TABLE association_loan_payment ENABLE TRIGGER association_loan_payment_check_tg",
        )

        /** A loan `VIGENTE`: authorised as above and disbursed by the treasurer, a cheque for the whole amount on its planned date. */
        fun live(
            amount: Long = 1_200_000,
            term: Int = 12,
            method: LoanMethod = LoanMethod.CAPITAL_UNIFORME,
            daysAgo: Long = 40,
            member: Member = member(),
        ): Loan {
            val (id, number, plan) = authorised(amount, term, method, daysAgo, member)
            val planned = today.minusDays(daysAgo)
            val cheque = (++cheques).toString()
            val body =
                """{"loanId":"$id","method":"CHEQUE","bankAccountId":"$bank","reference":"$cheque","amount":$amount,"disbursedOn":"$planned"}"""
            val answer = treasurer.client.post("$base/disbursements", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            val response = answer.andReturn().response
            assertEquals(201, response.status, response.contentAsString)
            return Loan(id, number, amount, plan, planned, member, JsonPath.read(response.contentAsString, "$.id"), cheque)
        }

        /** The loan's disbursement voided by [by] with its current version. */
        fun voidDisbursement(
            loan: Loan,
            by: Person = voider,
        ): ResultActions {
            val version =
                query(
                    "SELECT version FROM association_disbursement WHERE id = ?::uuid",
                    loan.disbursement,
                ).single()["version"] as Long
            return by.client.post(
                "$base/disbursements/${loan.disbursement}/void",
                """{"reason":"Error de captura"}""",
                mapOf(
                    "If-Match" to "\"$version\"",
                ),
            )
        }

        /** What a refused void left as it was: the disbursement, the loan and its payments. */
        fun assertVoidRefused(loan: Loan) {
            assertEquals(
                "REGISTRADO",
                query("SELECT status FROM association_disbursement WHERE id = ?::uuid", loan.disbursement).single()["status"],
            )
            assertEquals("VIGENTE", loanRow(loan)["status"])
            assertEquals(0L, count("SELECT count(*) FROM journal_entry WHERE origin = 'REVERSAL'"))
        }

        fun loanRow(loan: Loan): Map<String, Any?> =
            query(
                "SELECT status, balance, interest_due, arrears, payments_applied, instalments_taken, version FROM association_loan " +
                    "WHERE id = ?::uuid",
                loan.id,
            ).single()

        fun logs(event: String) = query("SELECT detail::text AS detail, flag FROM association_log WHERE event = ? ORDER BY at, id", event)

        // ---- Payments ---------------------------------------------------------------------------------------------------------

        private var receipts = 0

        fun paymentBody(
            kind: String = "CUOTA",
            amount: Long,
            paidOn: LocalDate = today,
            reference: String = "REC-${++receipts}",
            reason: String? = null,
        ): String =
            """{"kind":"$kind","amount":$amount,"paidOn":"$paidOn","reference":"$reference"""" +
                (reason?.let { ""","reason":"$it"""" } ?: "") + "}"

        fun pay(
            loan: Loan,
            by: Person,
            body: String,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.client.post("$base/loans/${loan.id}/payments", body, mapOf("Idempotency-Key" to key))

        /** Records a payment and answers its id; it must succeed. */
        fun record(
            loan: Loan,
            by: Person,
            amount: Long,
            kind: String = "CUOTA",
            reason: String? = null,
            paidOn: LocalDate = today,
        ): String = pay(loan, by, paymentBody(kind, amount, paidOn, reason = reason)).created().read("$.id")

        fun voidPayment(
            id: String,
            by: Person,
            reason: String = "Recibo duplicado",
            version: Long = paymentVersion(id),
        ): ResultActions = by.client.post("$base/payments/$id/void", """{"reason":"$reason"}""", mapOf("If-Match" to "\"$version\""))

        fun paymentVersion(id: String): Long =
            query("SELECT version FROM association_loan_payment WHERE id = ?::uuid", id).single()["version"] as Long

        // ---- Exceptions -------------------------------------------------------------------------------------------------------

        private var requests = 0

        fun exceptionBody(
            amount: Long,
            reason: String = "EMERGENCIA_FAMILIAR",
            reference: String = "SOL-${++requests}",
        ) = """{"amount":$amount,"reason":"$reason","reference":"$reference"}"""

        fun requestException(
            loan: Loan,
            by: Person,
            body: String,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = by.client.post("$base/loans/${loan.id}/exceptions", body, mapOf("Idempotency-Key" to key))

        fun askFor(
            loan: Loan,
            by: Person,
            amount: Long = 1_000,
        ): String = requestException(loan, by, exceptionBody(amount)).created().read("$.id")

        fun decide(
            id: String,
            by: Person,
            decision: String = "AUTORIZAR",
            reference: String = "ACTA-1",
            version: Long = exceptionVersion(id),
        ): ResultActions =
            by.client.post(
                "$base/exceptions/$id/decide",
                """{"decision":"$decision","reference":"$reference"}""",
                mapOf(
                    "If-Match" to "\"$version\"",
                ),
            )

        fun exceptionVersion(id: String): Long =
            query("SELECT version FROM association_instalment_exception WHERE id = ?::uuid", id).single()["version"] as Long

        // ---- Rows written as the owner ----------------------------------------------------------------------------------------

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

        private fun signature(
            loan: String,
            round: String,
            seat: String,
            signer: String,
            at: String,
        ) = "INSERT INTO association_release_signature (tenant_id, loan_id, round_id, seat, signer, signed_at) " +
            "VALUES ('$tenant', '$loan', '$round', '$seat', '$signer', '$at')"

        private fun fingerprint(member: Member) = sha("${member.name}\u0000${member.code}")
    }

    protected fun sha(text: String): String =
        java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    protected fun ResultActions.body(): String = andReturn().response.contentAsString

    protected fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    protected fun ResultActions.code(
        httpStatus: Int,
        code: String,
    ): ResultActions = expect(httpStatus).andExpect(jsonPath("$.code").value(code))

    protected fun ResultActions.ok(): ResultActions = expect(200)

    protected fun ResultActions.created(): ResultActions = expect(201)

    protected fun ResultActions.expect(httpStatus: Int): ResultActions {
        val response = andReturn().response
        assertEquals(httpStatus, response.status, response.contentAsString)
        return this
    }

    protected fun forbidden(
        answer: ResultActions,
        permission: String,
    ): ResultActions = answer.code(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(permission))

    protected fun fieldCode(
        answer: ResultActions,
        field: String,
        code: String,
    ): ResultActions = answer.code(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))

    private companion object {
        const val RATE = 1200
    }
}
