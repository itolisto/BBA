package com.bbacore.payroll.prl.decisions

import com.bbacore.payroll.prl.ControlFixtures
import com.bbacore.payroll.prl.FileChangeFixtures
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.payroll.prl.operator.OperatorFixtures
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.io.path.extension
import kotlin.io.path.readText

/**
 * V338 HR-4 stage 2 (BR-PRL-080, BR-PRL-079, BR-PRL-042, BR-PRL-047, BR-PRL-077, BR-APR-002): Gerencia's board (UC-PRL-124) and her
 * decisions on several requests at once (UC-PRL-125), which call the services of the three single use cases and are applied all or none.
 * Every person is invented; the clock is pinned in December 2026, inside the year the minimum wages are loaded for.
 */
class DecisionBoardApiTest : AbstractApiTest() {
    private val files = "/api/v1/payroll/employees"
    private val board = "/api/v1/payroll/decisions"
    private val payChanges = "/api/v1/payroll/pay-changes"
    private val fileChanges = "/api/v1/payroll/file-changes"
    private val documents = "/api/v1/payroll/staff-documents"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_600_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    /** A request as the board names it. */
    private data class Req(
        val type: String,
        val id: String,
        val version: Int = 1,
    )

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr =
            signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, PrlPermissions.ATTENDANCE, "employee.read", "employee.create")

        /** Gerencia: she holds the approval alone, and reads nothing else. */
        val gerencia = signedIn(tenant, PrlPermissions.CHANGE_APPROVE)
        val gerencia2 = signedIn(tenant, PrlPermissions.CHANGE_APPROVE)

        /** An approver who also reads the lists, to compare the board with them. */
        val lister = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val verifier = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ, "employee.verify")

        /** An administrator who also proposes and records: the engine bars him from deciding his own requests all the same. */
        val boss: TestClient =
            run {
                val person = TestUsers.createPerson()
                val profile =
                    TestUsers.createProfile(
                        tenant,
                        "ADMIN",
                        PrlPermissions.READ,
                        PrlPermissions.EMPLOYEE,
                        PrlPermissions.ATTENDANCE,
                        PrlPermissions.CHANGE_APPROVE,
                        "employee.read",
                        "employee.create",
                    )
                TestUsers.addUser(person, tenant, profile)
                client().also { it.signIn(person.email) }
            }
        private val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = (query(sql).single().values.single() as Number).toLong()

        fun file(code: String): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"TURNOS","frequency":"QUINCENAL",""" +
                        """"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        }

        /** A pending pay change of [file] proposed by [client] (a `COMISION` by default). */
        fun pay(
            file: String,
            kind: String = "COMISION",
            amount: Long = 100,
            client: TestClient = hr,
            draft: Boolean = false,
        ): Req {
            val created =
                client
                    .post(
                        "$files/$file/pay-changes",
                        """{"kind":"$kind","effectiveFrom":"2026-12-01","support":"Acta 2026-001","amount":$amount,"draft":$draft}""",
                        key(),
                    ).andExpect(status().isCreated)
            return Req("PAY_CHANGE", created.read("$.id"), created.read("$.version"))
        }

        /** A pending `LIBRO` file change of [file]: the quickest valid one. */
        fun libro(
            file: String,
            client: TestClient = hr,
        ): Req {
            val created =
                client
                    .post(
                        "$files/$file/file-changes",
                        """{"scope":"LIBRO","before":{"nationality":null},"after":{"nationality":"Guatemalteca"},"draft":false}""",
                        key(),
                    ).andExpect(status().isCreated)
            return Req("FILE_CHANGE", created.read("$.id"), created.read("$.version"))
        }

        /** A pending file change of the file's phone (scope `IDENTIDAD`), which a moved phone makes stale. */
        fun phone(
            file: String,
            client: TestClient = hr,
        ): Req {
            val created =
                client
                    .post(
                        "$files/$file/file-changes",
                        """{"scope":"IDENTIDAD","before":{"phone":null},"after":{"phone":"5555-0010"},"support":"Acta 2026-001","draft":false}""",
                        key(),
                    ).andExpect(status().isCreated)
            return Req("FILE_CHANGE", created.read("$.id"), created.read("$.version"))
        }

        /** A pending staff document of [file] recorded by [client]. */
        fun doc(
            file: String,
            client: TestClient = hr,
        ): Req {
            val created =
                client
                    .post(
                        "$files/$file/staff-documents",
                        """{"kind":"AUSENCIA_SIN_GOCE","dateFrom":"2026-12-08","dateTo":"2026-12-10","reference":"Acta 55"}""",
                        key(),
                    ).andExpect(status().isCreated)
            return Req("STAFF_DOCUMENT", created.read("$.id"), created.read("$.version"))
        }

        fun table(type: String) =
            when (type) {
                "PAY_CHANGE" -> "payroll_pay_change"
                "FILE_CHANGE" -> "payroll_file_change"
                else -> "payroll_staff_document"
            }

        fun status(req: Req): String =
            query("SELECT status AS s FROM ${table(req.type)} WHERE id = ?", UUID.fromString(req.id)).single()["s"] as String

        fun version(req: Req): Long =
            (query("SELECT version AS v FROM ${table(req.type)} WHERE id = ?", UUID.fromString(req.id)).single()["v"] as Number).toLong()

        /** What a refused batch must not have moved: the audit, the round steps, the counters and the salaries. */
        fun written(): Map<String, Any?> =
            mapOf(
                "audit" to count("SELECT count(*) FROM audit_event"),
                "steps" to count("SELECT count(*) FROM approval_step"),
                "rounds" to count("SELECT count(*) FROM approval_round"),
                "sequences" to
                    query(
                        "SELECT type || ':' || year || ':' || last_value AS s FROM number_sequence ORDER BY 1",
                    ).map { it["s"] },
                "salaries" to count("SELECT count(*) FROM payroll_salary"),
                "concepts" to count("SELECT count(*) FROM payroll_pay_concept"),
            )

        fun send(
            client: TestClient,
            items: List<String>,
            key: String = UUID.randomUUID().toString(),
        ): ResultActions = client.post(board, """{"items":[${items.joinToString(",")}]}""", mapOf("Idempotency-Key" to key))
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    /** A 400 whose `fieldErrors` carry [code] on [field]. */
    private fun ResultActions.expectField(
        field: String,
        code: String,
    ): ResultActions {
        expectError(400, "VALIDATION_FAILED")
        val found = JsonPath.read<List<String>>(body(), "$.fieldErrors[?(@.field=='$field')].code")
        assertTrue(code in found, "$field should carry $code, got ${body()}")
        return this
    }

    private fun item(
        req: Req,
        decision: String,
        note: String? = null,
        salary: Long? = null,
        version: Int = req.version,
    ): String =
        buildString {
            append("""{"type":"${req.type}","id":"${req.id}","version":$version,"decision":"$decision"""")
            note?.let { append(""","note":"$it"""") }
            salary?.let { append(""","salary":$it""") }
            append("}")
        }

    private fun ok(req: Req) = item(req, "AUTORIZAR")

    private fun back(req: Req) = item(req, "DEVOLVER", "Falta el soporte firmado")

    // ---- UC-PRL-124 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-124-01 the board lists the three kinds, pending only`() {
        val c = Company()
        val pay = c.pay(c.file("DB-01"))
        val libro = c.libro(c.file("DB-02"))
        val doc = c.doc(c.file("DB-03"))
        // Not on the board: a draft, a returned, a closed and an approved request of each kind.
        c.pay(c.file("DB-04"), draft = true)
        val returned = c.pay(c.file("DB-05"))
        c.send(c.gerencia, listOf(back(returned))).andExpect(status().isOk)
        val closedPay = c.pay(c.file("DB-06"))
        c.send(c.gerencia, listOf(item(closedPay, "CERRAR", "El monto no corresponde"))).andExpect(status().isOk)
        val approvedPay = c.pay(c.file("DB-07"))
        c.send(c.gerencia, listOf(ok(approvedPay))).andExpect(status().isOk)
        val returnedFile = c.libro(c.file("DB-08"))
        val closedFile = c.libro(c.file("DB-09"))
        val approvedFile = c.libro(c.file("DB-10"))
        c
            .send(
                c.gerencia,
                listOf(back(returnedFile), item(closedFile, "CERRAR", "El acta no corresponde"), ok(approvedFile)),
            ).andExpect(status().isOk)
        val returnedDoc = c.doc(c.file("DB-11"))
        val approvedDoc = c.doc(c.file("DB-12"))
        c.send(c.gerencia, listOf(back(returnedDoc), ok(approvedDoc))).andExpect(status().isOk)

        val answer = c.lister.get(board).andExpect(status().isOk)
        assertEquals(setOf(pay.id, libro.id, doc.id), answer.read<List<String>>("$.items[*].id").toSet())
        assertEquals(3, answer.read<Int>("$.page.total"))
        // The `review` of each is the object its own list returns, for the same reader.
        val lists =
            mapOf(
                "PAY_CHANGE" to c.lister.get("$payChanges?status=PENDIENTE").read<Map<String, Any?>>("$.items[0]"),
                "FILE_CHANGE" to c.lister.get("$fileChanges?status=PENDIENTE").read<Map<String, Any?>>("$.items[0]"),
                "STAFF_DOCUMENT" to c.lister.get("$documents?status=PENDIENTE").read<Map<String, Any?>>("$.items[0]"),
            )
        for (row in answer.read<List<Map<String, Any?>>>("$.items")) {
            val type = row["type"] as String
            assertEquals(lists[type], row["review"], type)
            assertEquals(lists[type]!!["version"], row["version"])
            assertEquals(lists[type]!!["id"], row["id"])
        }
        val rows = answer.read<List<Map<String, Any?>>>("$.items").associateBy { it["type"] }
        assertTrue((rows["FILE_CHANGE"]!!["number"] as String).startsWith("FI-2026-"))
        assertNull(rows["PAY_CHANGE"]!!["number"])
        assertEquals("COMISION", rows["PAY_CHANGE"]!!["kind"])
        assertEquals("LIBRO", rows["FILE_CHANGE"]!!["kind"])
        assertEquals("AUSENCIA_SIN_GOCE", rows["STAFF_DOCUMENT"]!!["kind"])
        assertEquals("DB-01", rows["PAY_CHANGE"]!!["employeeCode"])
        assertEquals(3, rows.values.count { it["proposedBy"] != null && it["proposedAt"] != null })
        rows.values.forEach {
            @Suppress("UNCHECKED_CAST")
            val proposer = it["proposedBy"] as Map<String, Any?>
            assertNotNull(proposer["id"], "UX-6: the proposer is a person")
            assertNotNull(proposer["name"], "UX-6: the proposer is named")
        }
    }

    @Test
    fun `TC-PRL-124-02 the proposer's own request is flagged and not decidable`() {
        val c = Company()
        val own = c.pay(c.file("DB-20"), client = c.boss)
        val ownDoc = c.doc(c.file("DB-21"), client = c.boss)
        val other = c.libro(c.file("DB-22"))
        val answer = c.boss.get(board).andExpect(status().isOk)
        val rows = answer.read<List<Map<String, Any?>>>("$.items").associateBy { it["id"] }
        assertEquals(3, rows.size)
        for (mine in listOf(own, ownDoc)) {
            assertEquals(true, rows[mine.id]!!["own"])
            assertEquals(false, rows[mine.id]!!["decidable"])
        }
        assertEquals(false, rows[other.id]!!["own"])
        assertEquals(true, rows[other.id]!!["decidable"])
    }

    @Test
    fun `TC-PRL-124-03 a salary change asks for the salary typed back`() {
        val c = Company()
        val salary = c.pay(c.file("DB-30"), kind = "SUELDO", amount = 450_000)
        val commission = c.pay(c.file("DB-31"))
        val rows =
            c.gerencia
                .get(board)
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")
                .associateBy { it["id"] }
        assertEquals(true, rows[salary.id]!!["salaryTypedBack"])
        assertEquals(false, rows[commission.id]!!["salaryTypedBack"])
    }

    @Test
    fun `TC-PRL-124-04 default sort, a tie, an invalid sort`() {
        val c = Company()
        val first = c.libro(c.file("DB-40"))
        val tie = c.pay(c.file("DB-41"))
        // The clock runs in real time: the two are made to be proposed at the very same instant.
        c.owner(
            "ALTER TABLE payroll_pay_change DISABLE TRIGGER USER",
            "ALTER TABLE payroll_file_change DISABLE TRIGGER USER",
            "UPDATE payroll_pay_change SET created_at = TIMESTAMPTZ '2026-12-01T18:00:00Z' WHERE id = '${tie.id}'",
            "UPDATE payroll_file_change SET created_at = TIMESTAMPTZ '2026-12-01T18:00:00Z' WHERE id = '${first.id}'",
            "ALTER TABLE payroll_pay_change ENABLE TRIGGER USER",
            "ALTER TABLE payroll_file_change ENABLE TRIGGER USER",
        )
        clock.setTo(Instant.parse("2026-12-01T18:05:00Z"))
        val later = c.doc(c.file("DB-42"))
        // Oldest first; the two proposed at the same instant by type (FILE_CHANGE before PAY_CHANGE).
        assertEquals(
            listOf(first.id, tie.id, later.id),
            c.gerencia
                .get(board)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(later.id, first.id, tie.id),
            c.gerencia
                .get(board, "sort" to "-proposedAt")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(first.id, tie.id, later.id),
            c.gerencia
                .get(board, "sort" to "employeeCode")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        c.gerencia.get(board, "sort" to "bogus").expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-PRL-124-05 filters and paging`() {
        val c = Company()
        val one = c.file("DB-50")
        val two = c.file("DB-51")
        val payOne = c.pay(one)
        c.libro(one)
        c.doc(one)
        val payTwo = c.pay(two)
        c.doc(two)

        fun ids(vararg query: Pair<String, String>) =
            c.gerencia
                .get(board, *query)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(setOf(payOne.id, payTwo.id), ids("type" to "PAY_CHANGE").toSet())
        assertEquals(3, ids("type" to "PAY_CHANGE", "type" to "FILE_CHANGE").size)
        val employeeOne = c.hr.get("$files/$one").read<String>("$.id")
        assertEquals(3, ids("employeeId" to employeeOne).size)
        assertEquals(listOf(payOne.id), ids("type" to "PAY_CHANGE", "employeeId" to employeeOne))
        val firstPage = c.gerencia.get(board, "size" to "2").andExpect(status().isOk)
        assertEquals(2, firstPage.read<List<String>>("$.items[*].id").size)
        assertEquals(true, firstPage.read<Boolean>("$.page.hasNext"))
        assertEquals(5, firstPage.read<Int>("$.page.total"))
        val last = c.gerencia.get(board, "size" to "2", "page" to "3").andExpect(status().isOk)
        assertEquals(1, last.read<List<String>>("$.items[*].id").size)
        assertEquals(false, last.read<Boolean>("$.page.hasNext"))
        c.gerencia.get(board, "type" to "X").expectError(400, "QUERY_PARAM_INVALID")
        c.gerencia.get(board, "employeeId" to "no").expectError(400, "QUERY_PARAM_INVALID")
        c.gerencia.get(board, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-PRL-124-06 a bank account number follows the request's masking`() {
        val c = Company()
        val file = c.file("DB-60")
        val first =
            c.hr
                .post(
                    "$files/$file/file-changes",
                    """{"scope":"PAGO","before":{"bankName":null,"bankAccountType":null,"bankAccountNumber":null},""" +
                        """"after":{"bankName":"Banco Demo","bankAccountType":"AHORRO","bankAccountNumber":"001234567890"},""" +
                        """"support":"Acta 2026-001","draft":false}""",
                    key(),
                ).andExpect(status().isCreated)
        c.send(c.gerencia, listOf(ok(Req("FILE_CHANGE", first.read("$.id"), first.read("$.version"))))).andExpect(status().isOk)
        c.hr
            .post(
                "$files/$file/file-changes",
                """{"scope":"PAGO","before":{"bankAccountNumber":"001234567890"},"after":{"bankAccountNumber":"009876543210"},""" +
                    """"support":"Acta 2026-002","draft":false}""",
                key(),
            ).andExpect(status().isCreated)
        val before = c.count("SELECT count(*) FROM audit_event")
        c.gerencia
            .get(board)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].review.after.bankAccountNumber").value("009876543210"))
            .andExpect(jsonPath("$.items[0].review.before.bankAccountNumber").value("****7890"))
        assertEquals(before, c.count("SELECT count(*) FROM audit_event"), "the read writes nothing")
    }

    @Test
    fun `TC-PRL-124-07 no permission, tenant isolation`() {
        val c = Company()
        c.pay(c.file("DB-70"))
        c.reader
            .get(board)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        val other = Company()
        val foreign = other.pay(other.file("DB-71"))
        val mine =
            c.gerencia
                .get(board)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(1, mine.size)
        assertFalse(foreign.id in mine)
    }

    // ---- UC-PRL-125 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-125-01 three kinds decided at once`() {
        val c = Company()
        val salary = c.pay(c.file("DB-100"), kind = "SUELDO", amount = 450_000)
        val libro = c.libro(c.file("DB-101"))
        val doc = c.doc(c.file("DB-102"))
        val before = c.written()
        val answer =
            c
                .send(
                    c.gerencia,
                    listOf(
                        item(salary, "AUTORIZAR", "Verificado contra la carta", 450_000),
                        item(libro, "DEVOLVER", "Falta el documento que respalda el cambio"),
                        ok(doc),
                    ),
                ).andExpect(status().isOk)
        assertEquals(listOf("PAY_CHANGE", "FILE_CHANGE", "STAFF_DOCUMENT"), answer.read<List<String>>("$.decided[*].type"))
        assertEquals(listOf("APROBADO", "DEVUELTA", "APROBADO"), answer.read<List<String>>("$.decided[*].status"))
        assertEquals(listOf(2, 2, 2), answer.read<List<Int>>("$.decided[*].version"))
        assertEquals(listOf(salary.id, libro.id, doc.id), answer.read<List<String>>("$.decided[*].id"))
        answer.andExpect(jsonPath("$.decided[0].effectiveFrom").value("2026-12-01"))
        val second = answer.read<Map<String, Any?>>("$.decided[1]")
        assertTrue(second.containsKey("effectiveFrom") && second["effectiveFrom"] == null && second["bankVerified"] == null)
        assertEquals(1, c.count("SELECT count(*) FROM payroll_salary WHERE monthly_salary = 450000"), "the salary row")
        assertEquals(1, c.count("SELECT count(*) FROM audit_event WHERE action = 'payroll_pay_change.approve'"))
        assertEquals(1, c.count("SELECT count(*) FROM audit_event WHERE action = 'payroll_file_change.return'"))
        assertEquals(1, c.count("SELECT count(*) FROM audit_event WHERE action = 'payroll_staff_document.approve'"))
        assertEquals(
            (before["audit"] as Long) + 3,
            c.count("SELECT count(*) FROM audit_event"),
            "each item the audit event its single call writes, and the batch none of its own",
        )
        assertEquals((before["steps"] as Long) + 2, c.count("SELECT count(*) FROM approval_step"), "one step in each of the two rounds")
        assertEquals(
            "Verificado contra la carta",
            c.query("SELECT decision_note AS n FROM payroll_pay_change WHERE id = ?", UUID.fromString(salary.id)).single()["n"],
        )
    }

    @Test
    fun `TC-PRL-125-02 each cell of the matrix equals the single call`() {
        val c = Company()
        val files = (1..4).map { c.file("DB-11$it") }
        val salary = c.pay(files[0], kind = "SUELDO", amount = 450_000)
        val commission = c.pay(files[1])
        val returnedPay = c.pay(files[2])
        val closedPay = c.pay(files[3])
        val approvedFile = c.libro(files[0])
        val returnedFile = c.libro(files[1])
        val closedFile = c.libro(files[2])
        val approvedDoc = c.doc(files[0])
        val returnedDoc = c.doc(files[1])
        val answer =
            c
                .send(
                    c.gerencia,
                    listOf(
                        item(salary, "AUTORIZAR", salary = 450_000),
                        item(commission, "AUTORIZAR", "Con el soporte"),
                        item(returnedPay, "DEVOLVER", "El monto no coincide con el acuerdo"),
                        item(closedPay, "CERRAR", "No hay acuerdo firmado"),
                        ok(approvedFile),
                        item(returnedFile, "DEVOLVER", "Falta el acta firmada"),
                        item(closedFile, "CERRAR", "El acta no corresponde"),
                        ok(approvedDoc),
                        back(returnedDoc),
                    ),
                ).andExpect(status().isOk)
        assertEquals(
            listOf("APROBADO", "APROBADO", "DEVUELTA", "RECHAZADO", "AUTORIZADA", "DEVUELTA", "NO_AUTORIZADA", "APROBADO", "DEVUELTA"),
            answer.read<List<String>>("$.decided[*].status"),
        )
        assertEquals(
            "El monto no coincide con el acuerdo",
            c.query("SELECT reject_reason AS r FROM payroll_pay_change WHERE id = ?", UUID.fromString(returnedPay.id)).single()["r"],
        )
        assertEquals(
            "No hay acuerdo firmado",
            c.query("SELECT reject_reason AS r FROM payroll_pay_change WHERE id = ?", UUID.fromString(closedPay.id)).single()["r"],
        )
        assertEquals(
            "Con el soporte",
            c.query("SELECT decision_note AS r FROM payroll_pay_change WHERE id = ?", UUID.fromString(commission.id)).single()["r"],
        )
        assertEquals(
            "Falta el acta firmada",
            c.query("SELECT decision_note AS r FROM payroll_file_change WHERE id = ?", UUID.fromString(returnedFile.id)).single()["r"],
        )
        assertEquals(
            "El acta no corresponde",
            c.query("SELECT decision_note AS r FROM payroll_file_change WHERE id = ?", UUID.fromString(closedFile.id)).single()["r"],
        )
        assertEquals(
            "Falta el soporte firmado",
            c.query("SELECT reject_reason AS r FROM payroll_staff_document WHERE id = ?", UUID.fromString(returnedDoc.id)).single()["r"],
        )
        val actions =
            c.query("SELECT action AS a, count(*) AS n FROM audit_event WHERE action LIKE 'payroll_%.%' GROUP BY action").associate {
                it["a"] to
                    (it["n"] as Number).toInt()
            }
        for (action in listOf(
            "payroll_pay_change.approve",
            "payroll_pay_change.return",
            "payroll_pay_change.reject",
            "payroll_file_change.approve",
            "payroll_file_change.return",
            "payroll_file_change.close",
            "payroll_staff_document.approve",
            "payroll_staff_document.return",
        )) {
            assertEquals(if (action == "payroll_pay_change.approve") 2 else 1, actions[action], action)
        }
        // A commission takes no salary: the single call's own body.
        assertEquals(1, c.count("SELECT count(*) FROM payroll_pay_concept"))
    }

    @Test
    fun `TC-PRL-125-03 the failing third item rolls everything back`() {
        val c = Company()
        val salary = c.pay(c.file("DB-130"), kind = "SUELDO", amount = 450_000)
        val libro = c.libro(c.file("DB-131"))
        val doc = c.doc(c.file("DB-132"))
        val before = c.written()
        val versions = listOf(salary, libro, doc).map { c.version(it) }
        val sent = UUID.randomUUID().toString()
        // The request's order is the sorted order's reverse for the first two; the document is processed last and is stale.
        c
            .send(c.gerencia, listOf(item(salary, "AUTORIZAR", salary = 450_000), ok(libro), ok(doc.copy(version = 9))), sent)
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.item").value(2))
            .andExpect(jsonPath("$.params.type").value("STAFF_DOCUMENT"))
            .andExpect(jsonPath("$.params.id").value(doc.id))
            .andExpect(jsonPath("$.params.current").value(1))
        for (req in listOf(salary, libro, doc)) assertEquals("PENDIENTE", c.status(req))
        assertEquals(versions, listOf(salary, libro, doc).map { c.version(it) })
        assertEquals(before, c.written(), "no audit event, no round step, no number, no salary row")
        assertEquals(0, c.count("SELECT count(*) FROM payroll_pay_change WHERE decision_note IS NOT NULL OR resolved_by IS NOT NULL"))
        // The key was not stored: the corrected body succeeds under the same key.
        c.send(c.gerencia, listOf(item(salary, "AUTORIZAR", salary = 450_000), ok(libro), ok(doc)), sent).andExpect(status().isOk)
        assertNoNewTransactionOnTheDecisionPath()
    }

    /** UC-PRL-125 "Design constraint": no `REQUIRES_NEW`, `NOT_SUPPORTED` or `TransactionTemplate` on the path that decides. */
    private fun assertNoNewTransactionOnTheDecisionPath() {
        val prl = Path.of("modules/payroll/src/main/kotlin/com/bbacore/payroll/prl")
        val roots =
            listOf(
                prl.resolve("PayChangeService.kt"),
                prl.resolve("FileChangeService.kt"),
                prl.resolve("StaffDocumentService.kt"),
                prl.resolve("LabourFileService.kt"),
                prl.resolve("PayrollSettings.kt"),
                Path.of("modules/platform/src/main/kotlin/com/bbacore/platform/idempotency"),
                prl.resolve("decisions"),
                Path.of("modules/approval/src/main"),
                Path.of("modules/audit/src/main"),
                Path.of("modules/numbering/src/main"),
                Path.of("modules/partners/src/main/kotlin/com/bbacore/partners/emp"),
            )
        val forbidden = Regex("REQUIRES_NEW|NOT_SUPPORTED|TransactionTemplate|PROPAGATION_REQUIRES_NEW")
        var scanned = 0
        for (root in roots) {
            assertTrue(Files.exists(root), "$root is part of the path the test scans")
            Files.walk(root).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.extension == "kt" }.forEach {
                    scanned++
                    val text = it.readText().replace(Regex("(?s)/\\*.*?\\*/"), "").replace(Regex("//[^\n]*"), "")
                    assertFalse(forbidden.containsMatchIn(text), "$it opens another transaction on the path of a decision")
                }
            }
        }
        assertTrue(scanned > 10, "the scan read the files of the path")
    }

    @Test
    fun `TC-PRL-125-04 the request's index, not the sorted order, names the item`() {
        val c = Company()
        val doc = c.doc(c.file("DB-140"), client = c.boss)
        val pay = c.pay(c.file("DB-141"))
        val libro = c.libro(c.file("DB-142"))
        val before = c.written()
        c
            .send(c.boss, listOf(ok(doc), ok(pay), ok(libro)))
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.item").value(0))
            .andExpect(jsonPath("$.params.type").value("STAFF_DOCUMENT"))
        for (req in listOf(doc, pay, libro)) assertEquals("PENDIENTE", c.status(req))
        assertEquals(before, c.written())
    }

    @Test
    fun `TC-PRL-125-05 the proposer's own request is refused, an administrator included`() {
        val c = Company()
        val pay = c.pay(c.file("DB-150"), client = c.boss)
        val libro = c.libro(c.file("DB-151"), client = c.boss)
        val doc = c.doc(c.file("DB-152"), client = c.boss)
        val before = c.written()
        for (req in listOf(pay, libro, doc)) {
            val choices = if (req.type == "STAFF_DOCUMENT") listOf("AUTORIZAR", "DEVOLVER") else listOf("AUTORIZAR", "DEVOLVER", "CERRAR")
            for (choice in choices) {
                val one = item(req, choice, "Motivo suficiente para el cierre".takeIf { choice != "AUTORIZAR" })
                c
                    .send(c.boss, listOf(one))
                    .expectError(422, "APR_SEGREGATION_OF_DUTIES")
                    .andExpect(jsonPath("$.params.item").value(0))
            }
        }
        assertEquals(before, c.written())
        // In a batch with another person's request the other is untouched.
        val other = c.libro(c.file("DB-153"))
        c
            .send(
                c.boss,
                listOf(ok(other), ok(doc)),
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.item").value(1))
        assertEquals("PENDIENTE", c.status(other))
    }

    @Test
    fun `TC-PRL-125-06 the salary is typed back`() {
        val c = Company()
        val salary = c.pay(c.file("DB-160"), kind = "SUELDO", amount = 450_000)
        val commission = c.pay(c.file("DB-161"))
        val before = c.written()
        c.send(c.gerencia, listOf(ok(salary))).expectField("items[0].salary", "REQUIRED")
        c
            .send(c.gerencia, listOf(item(salary, "AUTORIZAR", salary = 440_000)))
            .expectError(422, "PRL_CHANGE_CONFIRMATION_MISMATCH")
            .andExpect(jsonPath("$.params.item").value(0))
        assertEquals(before, c.written())
        c.send(c.gerencia, listOf(item(commission, "AUTORIZAR", salary = 100))).expectField("items[0].salary", "NOT_ALLOWED_VALUE")
        c
            .send(c.gerencia, listOf(item(salary, "DEVOLVER", "El monto no coincide", salary = 450_000)))
            .expectField("items[0].salary", "NOT_ALLOWED_VALUE")
        assertEquals(before, c.written())
        c.send(c.gerencia, listOf(item(salary, "AUTORIZAR", salary = 450_000))).andExpect(status().isOk)
        assertEquals("APROBADO", c.status(salary))
    }

    @Test
    fun `TC-PRL-125-07 notes by BR-PRL-079 and the matrix's refusals`() {
        val c = Company()
        val pay = c.pay(c.file("DB-170"))
        val libro = c.libro(c.file("DB-171"))
        val doc = c.doc(c.file("DB-172"))
        val before = c.written()
        c
            .send(c.gerencia, listOf(item(pay, "DEVOLVER", "no")))
            .expectError(422, "PRL_DECISION_NOTE_INVALID")
            .andExpect(jsonPath("$.params.item").value(0))
        c
            .send(c.gerencia, listOf(ok(doc), item(libro, "CERRAR", "ab")))
            .expectError(422, "PRL_DECISION_NOTE_INVALID")
            .andExpect(jsonPath("$.params.item").value(1))
            .andExpect(jsonPath("$.params.type").value("FILE_CHANGE"))
        c.send(c.gerencia, listOf(item(pay, "DEVOLVER"))).expectField("items[0].note", "REQUIRED")
        c.send(c.gerencia, listOf(item(doc, "AUTORIZAR", "Una nota que no cabe"))).expectField("items[0].note", "NOT_ALLOWED_VALUE")
        c.send(c.gerencia, listOf(item(doc, "CERRAR", "Una nota que no cabe"))).expectField("items[0].decision", "NOT_ALLOWED_VALUE")
        c.send(c.gerencia, listOf(item(pay, "DEVOLVER", "x".repeat(301)))).expectField("items[0].note", "TOO_LONG")
        c.send(c.gerencia, listOf(item(pay, "DEVOLVER", "una línea\\nOtra línea"))).expectField("items[0].note", "INVALID_FORMAT")
        for (req in listOf(pay, libro, doc)) assertEquals("PENDIENTE", c.status(req))
        assertEquals(before, c.written())
    }

    @Test
    fun `TC-PRL-125-08 shape errors are reported together`() {
        val c = Company()
        val pay = c.pay(c.file("DB-180"))
        c.gerencia.post(board, "{}", mapOf("Idempotency-Key" to UUID.randomUUID().toString())).expectField("items", "REQUIRED")
        c.send(c.gerencia, emptyList()).expectField("items", "REQUIRED")
        c
            .send(
                c.gerencia,
                List(101) { ok(pay) },
            ).expectField("items", "TOO_LONG")
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(100))
        val shape =
            c.gerencia.post(
                board,
                """{"items":[{"id":"${pay.id}","version":"a","decision":"AUTORIZAR","x":1},""" +
                    """{"type":"PAY_CHANGE","id":"${pay.id}","version":1,"decision":"AUTORIZAR"},""" +
                    """{"type":"PAY_CHANGE","id":"${pay.id}","version":1,"decision":"AUTORIZAR"}]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            )
        shape.expectError(400, "VALIDATION_FAILED")
        val pairs =
            JsonPath
                .read<List<String>>(shape.body(), "$.fieldErrors[*].field")
                .zip(JsonPath.read<List<String>>(shape.body(), "$.fieldErrors[*].code"))
                .toSet()
        assertTrue(
            pairs.containsAll(
                setOf(
                    "items[0].type" to "REQUIRED",
                    "items[0].version" to "INVALID_FORMAT",
                    "items[0].x" to "UNKNOWN_FIELD",
                    "items[2].id" to "NOT_UNIQUE",
                ),
            ),
            pairs.toString(),
        )
        c.gerencia
            .post(board, """{"items":[${ok(pay)}]}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        assertEquals("PENDIENTE", c.status(pay))
    }

    @Test
    fun `TC-PRL-125-09 a request that does not exist or belongs to another company`() {
        val c = Company()
        val other = Company()
        val foreign = other.pay(other.file("DB-190"))
        val mine = c.pay(c.file("DB-191"))
        val before = c.written()
        c
            .send(c.gerencia, listOf(ok(mine), ok(foreign)))
            .expectError(404, "RESOURCE_NOT_FOUND")
            .andExpect(jsonPath("$.params.item").value(1))
            .andExpect(jsonPath("$.params.id").value(foreign.id))
        c
            .send(c.gerencia, listOf(ok(mine), ok(Req("FILE_CHANGE", UUID.randomUUID().toString()))))
            .expectError(404, "RESOURCE_NOT_FOUND")
            .andExpect(jsonPath("$.params.item").value(1))
        assertEquals("PENDIENTE", c.status(mine))
        assertEquals(before, c.written())
        assertEquals("PENDIENTE", other.status(foreign))
    }

    @Test
    fun `TC-PRL-125-10 idempotency`() {
        val c = Company()
        val pay = c.pay(c.file("DB-200"))
        val libro = c.libro(c.file("DB-201"))
        val sent = UUID.randomUUID().toString()
        val first = c.send(c.gerencia, listOf(ok(pay), back(libro)), sent).andExpect(status().isOk).body()
        val versions = listOf(pay, libro).map { c.version(it) }
        val steps = c.written()
        val replay = c.send(c.gerencia, listOf(ok(pay), back(libro)), sent).andExpect(status().isOk).body()
        assertEquals(first, replay)
        assertEquals(versions, listOf(pay, libro).map { c.version(it) })
        assertEquals(steps, c.written())
        c.send(c.gerencia, listOf(ok(pay)), sent).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        // A failed attempt leaves no stored response: the same key and the corrected body then succeed.
        val third = c.pay(c.file("DB-202"))
        val failing = UUID.randomUUID().toString()
        c.send(c.gerencia, listOf(ok(third.copy(version = 5))), failing).expectError(412, "VERSION_CONFLICT")
        c.send(c.gerencia, listOf(ok(third)), failing).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-125-11 no deadlock between batches and single calls`() {
        val c = Company()
        val employeeOne = c.file("DB-210")
        val employeeTwo = c.file("DB-211")
        // Two batches of the same items in opposite request orders at once: one wins, the other answers its own refusal.
        val file = c.phone(employeeOne)
        val pay = c.pay(employeeOne)
        val doc = c.doc(employeeTwo)
        val results =
            concurrently(
                {
                    c
                        .send(c.gerencia, listOf(ok(file), ok(pay), ok(doc)))
                        .andReturn()
                        .response.status
                },
                {
                    c
                        .send(c.gerencia2, listOf(ok(doc), ok(pay), ok(file)))
                        .andReturn()
                        .response.status
                },
            )
        assertEquals(listOf(200, 409), results.map { if (it == 412) 409 else it }.sorted())
        for (req in listOf(file, pay, doc)) assertEquals(2L, c.version(req))
        // A batch and a single approval of one of its items at once.
        val phone = c.phone(employeeTwo)
        val commission = c.pay(employeeTwo)
        val single =
            concurrently(
                {
                    c
                        .send(c.gerencia, listOf(ok(phone), ok(commission)))
                        .andReturn()
                        .response.status
                },
                {
                    c.gerencia2
                        .post("$fileChanges/${phone.id}/approve", null, mapOf("If-Match" to "\"1\""))
                        .andReturn()
                        .response.status
                },
            )
        assertTrue(single.count { it == 200 } >= 1 && single.all { it in setOf(200, 409, 412) }, single.toString())
        assertEquals(2L, c.version(phone))
        // Two batches on disjoint requests but the same files, in opposite file order: both succeed.
        val a = c.file("DB-212")
        val b = c.file("DB-213")
        val payA = c.pay(a)
        val docB = c.doc(b)
        val docA = c.doc(a)
        val payB = c.pay(b)
        val disjoint =
            concurrently(
                {
                    c
                        .send(c.gerencia, listOf(ok(payA), ok(docB)))
                        .andReturn()
                        .response.status
                },
                {
                    c
                        .send(c.gerencia2, listOf(ok(payB), ok(docA)))
                        .andReturn()
                        .response.status
                },
            )
        assertEquals(listOf(200, 200), disjoint)
        for (req in listOf(payA, docB, docA, payB)) assertEquals(2L, c.version(req))
    }

    private fun concurrently(vararg work: () -> Int): List<Int> {
        val pool = Executors.newFixedThreadPool(work.size)
        val start = CountDownLatch(1)
        try {
            val futures =
                work.map { job ->
                    pool.submit<Int> {
                        start.await()
                        job()
                    }
                }
            start.countDown()
            return futures.map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `TC-PRL-125-12 two requests of one employee decided in sequence`() {
        val c = Company()
        val file = c.file("DB-220")
        val libro = c.phone(file)
        val pay = c.pay(file, kind = "SUELDO", amount = 450_000)
        c.send(c.gerencia, listOf(item(pay, "AUTORIZAR", salary = 450_000), ok(libro))).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.status(libro))
        assertEquals("APROBADO", c.status(pay))
        // The pay change is stale (a salary moved after it was proposed): the file change, applied first, is rolled back too.
        val second = c.file("DB-221")
        val phone = c.phone(second)
        val raise = c.pay(second, kind = "SUELDO", amount = 450_000)
        c.owner(
            "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason, created_by) " +
                "SELECT gen_random_uuid(), tenant_id, payroll_employee_id, '2026-11-15', 420000, 'CAMBIO', 'fixture', created_by " +
                "FROM payroll_pay_change WHERE id = '${raise.id}'",
        )
        val before = c.written()
        c
            .send(c.gerencia, listOf(ok(phone), item(raise, "AUTORIZAR", salary = 450_000)))
            .expectError(409, "PRL_REQUEST_STALE")
            .andExpect(jsonPath("$.params.item").value(1))
        assertEquals("PENDIENTE", c.status(phone))
        assertEquals("PENDIENTE", c.status(raise))
        assertEquals(before, c.written())
    }

    // ---- UC-PRL-125 with a run: the makers and the personnel annex (BR-PRL-081) -------------------------------------------------

    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"

    /** A company that can submit and review a run: the chart and the roles the run's posting needs, a validated fortnight. */
    private inner class RunCompany {
        val tenant: UUID = TestTenants.create()
        private val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                PrlPermissions.ATTENDANCE,
                PrlPermissions.PREPARE,
                "employee.read",
                "employee.create",
            )
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val proposer = signedIn(tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.READ)

        /** Gerencia, who also holds the run's review: deciding on the board makes no maker. */
        val decider = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.REVIEW, PrlPermissions.READ)
        private val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        private val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        private val businessLine: UUID = TestDimensions.businessLine(tenant, "01")

        init {
            LedgerSeed.openYear(tenant, 2026)
            listOf(
                "PAYROLL_SALARIES" to "612010101",
                "PAYROLL_SEVERANCE" to "612010103",
                "PAYROLL_VACATION" to "612010104",
                "PAYROLL_AGUINALDO" to "612010105",
                "PAYROLL_BONO14" to "612010106",
                "PAYROLL_INCENTIVE_BONUS" to "612010107",
                "PAYROLL_EMPLOYER_CONTRIBUTIONS" to "612010108",
                "SALARIES_PAYABLE" to "211030101",
                "IGSS_EMPLOYEE_PAYABLE" to "211020103",
                "IGSS_EMPLOYER_PAYABLE" to "211020104",
                "IRTRA_PAYABLE" to "211020102",
                "ISR_SALARIES_WITHHELD" to "211020203",
                "PROVISION_AGUINALDO" to "231010201",
                "PROVISION_BONO14" to "231010202",
                "PROVISION_SEVERANCE" to "231010203",
                "PROVISION_VACATION" to "231010204",
                "PAYROLL_ADVANCES" to "112040102",
            ).forEach { (role, code) ->
                TestTenants.asOwner(tenant) {
                    it.createStatement().use { st ->
                        st.executeUpdate(
                            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(
                                code,
                            )}')",
                        )
                    }
                }
            }
        }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun file(code: String): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO","frequency":"QUINCENAL","restWeekday":7,""" +
                        """"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine",""" +
                        """"monthlySalary":400228,"paymentMethod":"CHEQUE"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        /** The second fortnight of November, validated. */
        fun fortnight(): String {
            val period: String =
                hr.post(periods, """{"kind":"Q2","month":"2026-11"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")
            val version = hr.get("$periods/$period/attendance").read<Int>("$.period.version")
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
            return period
        }

        fun act(
            run: String,
            action: String,
            client: TestClient,
        ): ResultActions =
            client.post(
                "$runs/$run/$action",
                OperatorFixtures.forAction(action, client, run),
                mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\""),
            )

        /** A run of the fortnight prepared and sent by human resources. */
        fun submitted(period: String): String {
            ControlFixtures.confirm(hr, period, "QUINCENAL")
            val run: String =
                hr
                    .post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"QUINCENAL"}""", key())
                    .andExpect(status().isCreated)
                    .read("$.id")
            act(run, "submit", hr).andExpect(status().isOk)
            return run
        }
    }

    @Test
    fun `TC-PRL-125-13 deciding on the board makes no maker, and a decider may review the run`() {
        val c = RunCompany()
        val file = c.file("DB-300")
        val period = c.fortnight()
        val change =
            c.proposer
                .post(
                    "$files/$file/pay-changes",
                    """{"kind":"SUELDO","effectiveFrom":"2026-11-16","support":"Acta 2026-001","amount":450000}""",
                    key(),
                ).andExpect(status().isCreated)
        val req = Req("PAY_CHANGE", change.read("$.id"), change.read("$.version"))
        // G authorises it through the board before the run is submitted; the run is submitted by another.
        val sent = UUID.randomUUID().toString()
        c.decider
            .post(
                board,
                """{"items":[${item(req, "AUTORIZAR", salary = 450_000)}]}""",
                mapOf("Idempotency-Key" to sent),
            ).andExpect(status().isOk)
        val run = c.submitted(period)
        val proposed = c.query("SELECT proposed_by::text AS p FROM payroll_pay_change WHERE id = ?::uuid", req.id).single()["p"]
        val decidedBy = c.query("SELECT resolved_by::text AS d FROM payroll_pay_change WHERE id = ?::uuid", req.id).single()["d"]
        val makers = c.query("SELECT user_id::text AS u, source FROM payroll_run_maker WHERE run_id = ?::uuid", run)
        assertTrue(makers.any { it["u"] == proposed && it["source"] == "PAY_CHANGE" })
        assertTrue(makers.none { it["u"] == decidedBy })
        c.act(run, "review", c.proposer).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.act(run, "review", c.decider).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-125-14 a file change authorised on the board after the run's submission changes the annex`() {
        val c = RunCompany()
        val file = c.file("DB-310")
        val period = c.fortnight()
        c.hr
            .post(
                "/api/v1/payroll/movements/terminations",
                """{"employeeId":"$file","terminationDate":"2026-11-25","reference":"Carta de renuncia 114"}""",
                key(),
            ).andExpect(status().isCreated)
        val run = c.submitted(period)
        val proposed =
            FileChangeFixtures
                .propose(
                    c.proposer,
                    file,
                    "givenNames" to FileChangeFixtures.text("Nombre Nuevo"),
                    "surnames" to FileChangeFixtures.text("Apellido Nuevo"),
                ).andExpect(status().isCreated)
        val req = Req("FILE_CHANGE", proposed.read("$.id"), proposed.read("$.version"))
        c.decider
            .post(
                board,
                """{"items":[${ok(req)}]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).expectError(409, "PRL_ANNEX_CHANGED").andExpect(jsonPath("$.params.reason").value("CHANGED"))
    }

    @Test
    fun `TC-PRL-125-15 no permission, tenant isolation`() {
        val c = Company()
        val pay = c.pay(c.file("DB-250"))
        val before = c.written()
        c
            .send(
                c.reader,
                listOf(ok(pay)),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        val other = Company()
        other
            .send(other.gerencia, listOf(ok(pay)))
            .expectError(404, "RESOURCE_NOT_FOUND")
            .andExpect(jsonPath("$.params.item").value(0))
        assertEquals("PENDIENTE", c.status(pay))
        assertEquals(before, c.written())
        assertNotNull(other.tenant)
    }
}
