package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/**
 * T-PRL P4 stage 2 (N-41, T-PRL D-2; BR-PRL-048..050): the benefit accounts (UC-PRL-060), the openings (UC-PRL-061..063, UC-PRL-073) and
 * the cash applications (UC-PRL-067..072). The database's guards are broken as the owner role. Every person is invented and every amount
 * worked by hand; the clock is pinned at 2026-12-01 (the aguinaldo's cycle starts that day, Bono 14's on 2026-07-01). A balance is made
 * of an approved opening, so no run is needed; the accruals and the netting by a run are proved with the runs (UC-PRL-017, UC-PRL-020).
 */
class BenefitApiTest : AbstractApiTest() {
    private val files = "/api/v1/payroll/employees"
    private val openings = "/api/v1/payroll/benefit-openings"
    private val applications = "/api/v1/payroll/benefit-applications"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_900_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create")
        val approver = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val approver2 = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val boss = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, PrlPermissions.CHANGE_APPROVE)
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val payer2 = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val voider = signedIn(tenant, PrlPermissions.VOID, PrlPermissions.READ)
        val payerVoider = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.VOID, PrlPermissions.READ)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val employeeOnly = signedIn(tenant, PrlPermissions.EMPLOYEE)
        val approveOnly = signedIn(tenant, PrlPermissions.CHANGE_APPROVE)
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        private val partners = mutableMapOf<String, String>()

        init {
            LedgerSeed.openYear(tenant, 2026)
            listOf(
                "PROVISION_AGUINALDO" to "231010201",
                "PROVISION_BONO14" to "231010202",
                "PROVISION_SEVERANCE" to "231010203",
                "PROVISION_VACATION" to "231010204",
            ).forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            }
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun refusedWith(sql: String): String =
            (runCatching { owner(sql) }.exceptionOrNull() as SQLException?)?.message ?: error("not refused: $sql")

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        /** A file of an invented employee whose bank details are verified; [dimensions] false leaves the cost centre and line unset. */
        fun file(
            code: String,
            hire: String = "2026-02-01",
            dimensions: Boolean = true,
            verified: Boolean = true,
        ): String {
            val partner =
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Colaborador demo $code","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                            """"bankAccountNumber":"00$cuis"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val dims = if (dimensions) ""","costCentreId":"$costCentre","businessLineId":"$businessLine"""" else ""
            val file =
                hr
                    .post(
                        files,
                        """{"employeeId":"$partner","employeeCode":"$code","scheme":"TURNOS","frequency":"QUINCENAL",""" +
                            """"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                            """"branchId":"$branch","monthlySalary":400228$dims}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            partners[file] = partner
            if (verified) {
                owner(
                    "UPDATE employee SET bank_verified = true, updated_by = '${UUID.randomUUID()}', updated_at = now(), " +
                        "version = version + 1 WHERE id = '$partner'",
                )
            }
            return file
        }

        fun bank(
            ledger: String = "111020101",
            active: Boolean = true,
            currency: String = "GTQ",
        ): UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta $ledger', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue(ledger)}', $active, '$currency')",
                )
            }

        // ---- openings -----------------------------------------------------------------------------------------------------

        fun record(
            file: String,
            benefit: String = "AGUINALDO",
            cycle: String = "2026-12-01",
            amount: Long = 100_000,
            days: Long? = null,
            reference: String = "Saldo inicial",
            client: TestClient = hr,
            key: Map<String, String> = key(),
        ): ResultActions =
            client.post(
                "$files/$file/benefit-openings",
                """{"benefit":"$benefit","cycleStart":"$cycle","amount":$amount,${days?.let { """"days":$it,""" }.orEmpty()}""" +
                    """"reference":"$reference"}""",
                key,
            )

        fun recordId(
            file: String,
            benefit: String = "AGUINALDO",
            cycle: String = "2026-12-01",
            amount: Long = 100_000,
            days: Long? = null,
        ): String = record(file, benefit, cycle, amount, days).andExpect(status().isCreated).read("$.id")

        fun decideOpening(
            id: String,
            action: String,
            client: TestClient = approver,
            version: Int = 1,
            body: String? = if (action == "reject") """{"reason":"No procede"}""" else null,
        ): ResultActions = client.post("$openings/$id/$action", body, mapOf("If-Match" to "\"$version\""))

        /** An opening recorded by human resources and approved by the first approver: the balance of its cycle. */
        fun balance(
            file: String,
            benefit: String = "AGUINALDO",
            cycle: String = "2026-12-01",
            amount: Long = 100_000,
            days: Long? = null,
        ): String {
            val id = recordId(file, benefit, cycle, amount, days)
            decideOpening(id, "approve").andExpect(status().isOk)
            return id
        }

        // ---- applications ---------------------------------------------------------------------------------------------------

        fun request(
            file: String,
            benefit: String = "AGUINALDO",
            amount: Long = 50_000,
            date: String = "2026-12-01",
            reference: String = "Solicitud escrita",
            client: TestClient = hr,
            key: Map<String, String> = key(),
        ): ResultActions =
            client.post(
                "$files/$file/benefit-applications",
                """{"benefit":"$benefit","amount":$amount,"date":"$date","reference":"$reference"}""",
                key,
            )

        fun requestId(
            file: String,
            benefit: String = "AGUINALDO",
            amount: Long = 50_000,
            date: String = "2026-12-01",
        ): String = request(file, benefit, amount, date).andExpect(status().isCreated).read("$.id")

        fun decideApplication(
            id: String,
            action: String,
            client: TestClient = approver,
            version: Int = 1,
            body: String? = if (action == "reject") """{"reason":"No procede"}""" else null,
        ): ResultActions = client.post("$applications/$id/$action", body, mapOf("If-Match" to "\"$version\""))

        fun authorised(
            file: String,
            benefit: String = "AGUINALDO",
            amount: Long = 50_000,
            date: String = "2026-12-01",
        ): String {
            val id = requestId(file, benefit, amount, date)
            decideApplication(id, "approve").andExpect(status().isOk)
            return id
        }

        fun pay(
            id: String,
            bank: UUID,
            method: String = "TRANSFERENCIA",
            reference: String = "TRF-${++cuis}",
            date: String = "2026-12-01",
            client: TestClient = payer,
            key: Map<String, String> = key(),
        ): ResultActions =
            client.post(
                "$applications/$id/payment",
                """{"bankAccountId":"$bank","date":"$date","method":"$method","reference":"$reference"}""",
                key,
            )

        fun paid(
            file: String,
            bank: UUID,
            benefit: String = "AGUINALDO",
            amount: Long = 50_000,
            method: String = "TRANSFERENCIA",
            reference: String = "TRF-${++cuis}",
        ): String {
            val id = authorised(file, benefit, amount)
            pay(id, bank, method, reference).andExpect(status().isCreated)
            return id
        }

        fun void(
            id: String,
            client: TestClient = voider,
            version: Int = 3,
            body: String? = """{"reason":"Error de captura"}""",
        ): ResultActions = client.post("$applications/$id/void", body, mapOf("If-Match" to "\"$version\""))

        fun account(
            file: String,
            benefit: String,
            date: String? = null,
        ): Map<String, Any>? {
            val body = reader.get("$files/$file/benefits${date?.let { "?date=$it" }.orEmpty()}").andExpect(status().isOk).body()
            return JsonPath
                .read<List<Map<String, Any>>>(body, "$.accounts")
                .filter { it["benefit"] == benefit }
                .maxByOrNull { it["cycleStart"] as String }
        }

        /** The `days` of the vacation account of the cycle that starts on [cycle], at [date]. */
        @Suppress("UNCHECKED_CAST")
        fun vacationDays(
            file: String,
            date: String,
            cycle: String,
        ): Map<String, Number> =
            JsonPath
                .read<List<Map<String, Any>>>(
                    reader.get("$files/$file/benefits?date=$date").andExpect(status().isOk).body(),
                    "$.accounts",
                ).first { it["benefit"] == "VACACION" && it["cycleStart"] == cycle }["days"] as Map<String, Number>

        fun figure(
            account: Map<String, Any>?,
            name: String,
        ): Long = (account?.get(name) as Number?)?.toLong() ?: 0L
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    /** The field errors of a `400`, by field. */
    private fun ResultActions.fieldCodes(): Map<String, String> =
        JsonPath
            .read<List<Map<String, Any>>>(body(), "$.fieldErrors")
            .associate { it["field"] as String to it["code"] as String }

    // ---- UC-PRL-060 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-060-01 the balance of a cycle`() {
        val c = Company()
        val file = c.file("BN-1")
        val bank = c.bank()
        c.balance(file, amount = 100_000)
        c.paid(file, bank, amount = 50_000)
        val reserved = c.authorised(file, amount = 20_000)
        val aguinaldo = c.account(file, "AGUINALDO")
        assertEquals("2026-12-01", aguinaldo!!["cycleStart"])
        assertEquals(100_000, c.figure(aguinaldo, "opening"))
        assertEquals(0, c.figure(aguinaldo, "accrued"))
        assertEquals(50_000, c.figure(aguinaldo, "applied"))
        assertEquals(20_000, c.figure(aguinaldo, "authorised"))
        assertEquals(50_000, c.figure(aguinaldo, "balance"))
        assertEquals(30_000, c.figure(aguinaldo, "available"))
        assertNotNull(reserved)
        val body = c.reader.get("$files/$file/benefits").andExpect(status().isOk)
        assertEquals(1, body.read<List<Any>>("$.openings").size)
        assertEquals(2, body.read<List<Any>>("$.applications").size)
    }

    @Test
    fun `TC-PRL-060-02 voided and waiting records are left out`() {
        val c = Company()
        val file = c.file("BN-2")
        val bank = c.bank()
        c.balance(file, amount = 100_000)
        c.recordId(file, "BONO14", "2026-07-01", 77_000) // PENDIENTE: not in the account
        val paid = c.paid(file, bank, amount = 40_000)
        assertEquals(40_000, c.figure(c.account(file, "AGUINALDO"), "applied"))
        c.void(paid, version = 3).andExpect(status().isOk)
        assertEquals(0, c.figure(c.account(file, "AGUINALDO"), "applied"))
        assertEquals(100_000, c.figure(c.account(file, "AGUINALDO"), "balance"))
        assertNull(c.account(file, "BONO14"))
    }

    @Test
    fun `TC-PRL-060-04 vacation days`() {
        val c = Company()
        val file = c.file("BN-4", hire = "2026-02-01")
        // Recorded on the pinned 2026-12-01: ten full months of the cycle had run, and the opening holds them (12 500).
        c.balance(file, "VACACION", "2026-02-01", amount = 0, days = 12_500)

        @Suppress("UNCHECKED_CAST")
        fun days(date: String) = c.account(file, "VACACION", date)!!["days"] as Map<String, Number>

        // 2027-01-20: eleven full months, one of them after the opening.
        val after = days("2027-01-20")
        assertEquals(12_500, after.getValue("opening").toInt())
        assertEquals(1_250, after.getValue("earned").toInt())
        assertEquals(0, after.getValue("taken").toInt())
        assertEquals(13_750, after.getValue("balance").toInt())
        // Before the opening's date nothing accrues beyond the opening: the months are inside it.
        assertEquals(0, days("2026-08-20").getValue("earned").toInt())
    }

    @Test
    fun `TC-PRL-060-08 an opening's cycle accrues from the opening's date`() {
        val c = Company()
        val opened = c.file("BN-8", hire = "2026-02-01")
        val plain = c.file("BN-9", hire = "2026-02-01")
        c.balance(opened, "VACACION", "2026-02-01", amount = 0, days = 14_000)
        c.balance(plain, "VACACION", "2026-02-01", amount = 0, days = 1_000)

        fun earned(
            file: String,
            date: String,
            cycle: String,
        ) = c.vacationDays(file, date, cycle).getValue("earned").toInt()

        // One month after the opening, but the cycle holds 14 000 already: only 1 000 more fit under the 15 000 cap.
        assertEquals(1_000, earned(opened, "2027-01-20", "2026-02-01"))
        assertEquals(1_000, earned(opened, "2027-03-20", "2026-02-01"))
        // The next cycle has no opening: 1.25 a month from its start (2027-02-01), one full month at 2027-03-20.
        assertEquals(1_250, earned(opened, "2027-03-20", "2027-02-01"))
        // The file's vacation block (today 2026-12-01) holds the opening's days and no month of accrual after it; the file with a
        // smaller opening of the same cycle accrues nothing either, since the months so far are inside every opening.
        c.reader
            .get("$files/$opened")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.vacation.earned").value(14_000))
        c.reader
            .get("$files/$plain")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.vacation.earned").value(1_000))
    }

    @Test
    fun `TC-PRL-060-05 cycles and the date`() {
        val c = Company()
        val file = c.file("BN-5")
        c.balance(file, cycle = "2025-12-01", amount = 30_000)
        c.balance(file, cycle = "2026-12-01", amount = 90_000)

        fun cycles(query: String) =
            JsonPath
                .read<List<Map<String, Any>>>(c.reader.get("$files/$file/benefits$query").body(), "$.accounts")
                .filter { it["benefit"] == "AGUINALDO" }
                .map { it["cycleStart"] }
        assertEquals(listOf("2025-12-01", "2026-12-01"), cycles(""))
        assertEquals(listOf("2025-12-01"), cycles("?date=2026-06-01"))
    }

    @Test
    fun `TC-PRL-060-06 another tenant, a bad date, no permission`() {
        val c = Company()
        val other = Company()
        val foreign = other.file("BN-6")
        val file = c.file("BN-6")
        c.reader.get("$files/$foreign/benefits").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader
            .get("$files/$file/benefits?date=2026-13-01")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("date"))
        c.reader.get("$files/$file/benefits?date=2028-01-01").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$files/$file/benefits?foo=1").expectError(400, "QUERY_PARAM_INVALID")
        c.employeeOnly
            .get("$files/$file/benefits")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.READ))
    }

    // ---- UC-PRL-061 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-061-01 an opening recorded, then the same request again`() {
        val c = Company()
        val file = c.file("OP-1")
        val key = key()
        val first = c.record(file, amount = 833_334, key = key).andExpect(status().isCreated)
        assertEquals("PENDIENTE", first.read<String>("$.status"))
        assertEquals(1, first.read<Int>("$.version"))
        assertNotNull(first.read<String>("$.recordedBy"))
        val replay = c.record(file, amount = 833_334, key = key).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), replay.read<String>("$.id"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_opening.create'").size)
        assertEquals(1, c.query("SELECT 1 FROM payroll_benefit_opening").size)
    }

    @Test
    fun `TC-PRL-061-02 the vacation days`() {
        val c = Company()
        val file = c.file("OP-2", hire = "2026-01-02")
        c.record(file, "VACACION", "2026-01-02", 0, days = 6_250).andExpect(status().isCreated)
        c
            .record(file, "VACACION", "2026-03-01", 0)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals("REQUIRED", it.fieldCodes()["days"]) }
        c
            .record(file, "AGUINALDO", "2026-12-01", 1, days = 1_000)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["days"]) }
        assertEquals(1, c.query("SELECT 1 FROM payroll_benefit_opening").size)
    }

    @Test
    fun `TC-PRL-061-03 every field error`() {
        val c = Company()
        val file = c.file("OP-3", hire = "2026-02-01")
        c.record(file, "X").expectError(400, "VALIDATION_FAILED").also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["benefit"]) }
        c.record(file, "AGUINALDO", "2026-12-02").also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["cycleStart"]) }
        c.record(file, "BONO14", "2026-07-02").also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["cycleStart"]) }
        c.record(file, "INDEMNIZACION", "2026-03-01").also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["cycleStart"]) }
        c.record(file, "AGUINALDO", "2024-12-01").also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["cycleStart"]) }
        c.record(file, amount = -1).also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["amount"]) }
        c.record(file, reference = "ab").also { assertEquals("TOO_SHORT", it.fieldCodes()["reference"]) }
        c.hr
            .post(
                "$files/$file/benefit-openings",
                """{"benefit":"AGUINALDO","cycleStart":"2026-12-01","amount":1,"reference":"Saldo","foo":1}""",
                key(),
            ).expectError(400, "VALIDATION_FAILED")
            .also { assertEquals("UNKNOWN_FIELD", it.fieldCodes()["foo"]) }
        assertEquals(0, c.query("SELECT 1 FROM payroll_benefit_opening").size)
    }

    @Test
    fun `TC-PRL-061-04 a live opening exists`() {
        val c = Company()
        val file = c.file("OP-4")
        val first = c.recordId(file)
        c.record(file).expectError(409, "PRL_OPENING_EXISTS").andExpect(jsonPath("$.params.opening").value(first))
        c.decideOpening(first, "approve").andExpect(status().isOk)
        c.record(file).expectError(409, "PRL_OPENING_EXISTS")
        val other = c.recordId(file, cycle = "2025-12-01")
        c.decideOpening(other, "reject").andExpect(status().isOk)
        c.record(file, cycle = "2025-12-01").andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-061-05 the database's checks`() {
        val c = Company()
        val file = c.file("OP-5")
        val user = UUID.randomUUID()

        fun insert(
            benefit: String,
            cycle: String,
            days: String,
            recorded: UUID = user,
        ) = "INSERT INTO payroll_benefit_opening (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, days, reference, " +
            "status, recorded_by, created_at, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$file', '$benefit', " +
            "DATE '$cycle', 1000, $days, 'Saldo inicial', 'PENDIENTE', '$recorded', now(), '$recorded')"
        assertTrue(c.refusedWith(insert("BONO14", "2026-08-01", "NULL")).isNotBlank())
        assertTrue(c.refusedWith(insert("VACACION", "2026-02-01", "NULL")).isNotBlank())
        assertTrue(c.refusedWith(insert("AGUINALDO", "2026-12-01", "100")).isNotBlank())
        c.owner(insert("AGUINALDO", "2026-12-01", "NULL"))
        assertTrue(c.refusedWith(insert("AGUINALDO", "2026-12-01", "NULL")).contains("payroll_benefit_opening_live_uq"))
        val id = c.query("SELECT id FROM payroll_benefit_opening").single()["id"]
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_benefit_opening SET status = 'APROBADO', resolved_by = recorded_by, resolved_at = now(), " +
                        "updated_by = recorded_by, updated_at = now(), version = version + 1 WHERE id = '$id'",
                ).contains("payroll_benefit_opening_sod_ck"),
        )
    }

    @Test
    fun `TC-PRL-061-06 no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val file = c.file("OP-6")
        c
            .record(file, client = c.reader)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.EMPLOYEE))
        c.record(other.file("OP-6")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-062, UC-PRL-063 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-062-01 an opening approved`() {
        val c = Company()
        val file = c.file("AP-1")
        val id = c.recordId(file, amount = 60_000)
        val approved = c.decideOpening(id, "approve").andExpect(status().isOk)
        assertEquals("APROBADO", approved.read<String>("$.status"))
        assertEquals(2, approved.read<Int>("$.version"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_opening.approve'").size)
        assertEquals(60_000, c.figure(c.account(file, "AGUINALDO"), "balance"))
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `TC-PRL-062-02 the recorder cannot approve`() {
        val c = Company()
        val file = c.file("AP-2")
        val id = c.record(file, client = c.boss).andExpect(status().isCreated).read<String>("$.id")
        c
            .decideOpening(id, "approve", client = c.boss)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_benefit_opening").single()["status"])
    }

    @Test
    fun `TC-PRL-062-03 not pending, stale, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val file = c.file("AP-3")
        val id = c.recordId(file)
        c.decideOpening(id, "approve", version = 5).expectError(412, "VERSION_CONFLICT")
        c
            .decideOpening(id, "approve", client = c.employeeOnly)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.CHANGE_APPROVE))
        c.decideOpening(id, "approve").andExpect(status().isOk)
        c
            .decideOpening(id, "approve", client = c.approver2, version = 2)
            .expectError(409, "PRL_BENEFIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("APROBADO"))
        val foreign = other.recordId(other.file("AP-3"))
        c.decideOpening(foreign, "approve").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-062-04 nothing changes after an approval`() {
        val c = Company()
        val file = c.file("AP-4")
        val id = c.recordId(file)
        c.decideOpening(id, "approve").andExpect(status().isOk)
        assertEquals(1, c.query("SELECT 1 FROM payroll_benefit_opening WHERE resolved_at IS NOT NULL").size)
        assertTrue(c.refusedWith("UPDATE payroll_benefit_opening SET amount = 1 WHERE id = '$id'").isNotBlank())
    }

    @Test
    fun `TC-PRL-063-01 an opening rejected`() {
        val c = Company()
        val file = c.file("RJ-1")
        val id = c.recordId(file)
        val rejected = c.decideOpening(id, "reject").andExpect(status().isOk)
        assertEquals("RECHAZADO", rejected.read<String>("$.status"))
        assertEquals("No procede", rejected.read<String>("$.rejectReason"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_opening.reject'").size)
        assertNull(c.account(file, "AGUINALDO"))
        c.record(file).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-063-02 the recorder cannot reject`() {
        val c = Company()
        val id = c.record(c.file("RJ-2"), client = c.boss).andExpect(status().isCreated).read<String>("$.id")
        c
            .decideOpening(id, "reject", client = c.boss)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_benefit_opening").single()["status"])
    }

    @Test
    fun `TC-PRL-063-03 a bad reason, not pending, stale, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val id = c.recordId(c.file("RJ-3"))
        c.decideOpening(id, "reject", body = "{}").expectError(400, "VALIDATION_FAILED")
        c.decideOpening(id, "reject", body = """{"reason":"${"x".repeat(501)}"}""").expectError(400, "VALIDATION_FAILED")
        c.decideOpening(id, "reject", version = 4).expectError(412, "VERSION_CONFLICT")
        c.decideOpening(id, "reject", client = c.employeeOnly).expectError(403, "AUTH_FORBIDDEN")
        c.decideOpening(id, "approve").andExpect(status().isOk)
        c.decideOpening(id, "reject", version = 2).expectError(409, "PRL_BENEFIT_STATUS_INVALID")
        c.decideOpening(other.recordId(other.file("RJ-3")), "reject").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-073 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-073-01 the default order, a tie`() {
        val c = Company()
        val ids = listOf("LS-1", "LS-2", "LS-3").map { c.recordId(c.file(it)) }
        // The clock is pinned, so every opening was created at one instant: the id breaks the tie, ascending.
        val all =
            c.reader
                .get(openings)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(ids.sorted(), all)
        val first = c.reader.get("$openings?size=2")
        val second = c.reader.get("$openings?size=2&page=2")
        assertEquals(true, first.read<Boolean>("$.page.hasNext"))
        assertEquals(all, first.read<List<String>>("$.items[*].id") + second.read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PRL-073-02 the queue and the filters`() {
        val c = Company()
        val a = c.file("LF-1")
        val b = c.file("LF-2")
        val approved = c.balance(a, amount = 10_000)
        val pending = c.recordId(a, "BONO14", "2026-07-01", 30_000)
        val other = c.recordId(b, amount = 20_000)
        val queue = c.reader.get("$openings?status=PENDIENTE").andExpect(status().isOk)
        assertEquals(setOf(pending, other), queue.read<List<String>>("$.items[*].id").toSet())
        assertEquals(1, queue.read<List<Int>>("$.items[*].version").distinct().size)
        assertEquals(
            3,
            c.reader
                .get("$openings?status=PENDIENTE&status=APROBADO")
                .read<List<String>>("$.items[*].id")
                .size,
        )
        assertEquals(
            setOf(approved, pending),
            c.reader
                .get("$openings?employeeId=$a")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(
            pending,
            c.reader
                .get("$openings?sort=-amount")
                .read<List<String>>("$.items[*].id")
                .first(),
        )
    }

    @Test
    fun `TC-PRL-073-03 invalid sort, filter and page, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        other.recordId(other.file("LI-1"))
        c.reader.get("$openings?sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$openings?status=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$openings?employeeId=x").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$openings?size=500").expectError(400, "PAGE_SIZE_INVALID")
        c.employeeOnly
            .get(openings)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.READ))
        assertEquals(
            0,
            c.reader
                .get(openings)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    // ---- UC-PRL-067 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-067-01 an aguinaldo application, then the same request again`() {
        val c = Company()
        val file = c.file("RQ-1")
        c.balance(file, amount = 300_000)
        val key = key()
        val first = c.request(file, amount = 100_000, key = key).andExpect(status().isCreated)
        assertEquals("PENDIENTE", first.read<String>("$.status"))
        assertEquals(1, first.read<Int>("$.version"))
        assertEquals("2026-12-01", first.read<String>("$.cycleStart"))
        assertEquals(first.read<String>("$.id"), c.request(file, amount = 100_000, key = key).andExpect(status().isCreated).read("$.id"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_application.create'").size)
        assertEquals(1, c.query("SELECT 1 FROM payroll_benefit_application").size)
    }

    @Test
    fun `TC-PRL-067-02 the cycles`() {
        val c = Company()
        val file = c.file("RQ-2", hire = "2026-02-01")
        c.balance(file, "BONO14", "2025-07-01", 10_000)
        c.balance(file, "BONO14", "2026-07-01", 20_000)
        c.balance(file, "INDEMNIZACION", "2026-02-01", 40_000)
        assertEquals(
            "2025-07-01",
            c.request(file, "BONO14", 1_000, "2026-06-30").andExpect(status().isCreated).read<String>("$.cycleStart"),
        )
        assertEquals(
            "2026-07-01",
            c.request(file, "BONO14", 1_000, "2026-07-01").andExpect(status().isCreated).read<String>("$.cycleStart"),
        )
        assertEquals(
            "2026-02-01",
            c.request(file, "INDEMNIZACION", 1_000, "2026-11-01").andExpect(status().isCreated).read<String>("$.cycleStart"),
        )
    }

    @Test
    fun `TC-PRL-067-03 severance at any time, within the balance`() {
        val c = Company()
        val active = c.file("RQ-3A", hire = "2026-02-01")
        val other = c.file("RQ-3B", hire = "2026-02-01")
        c.balance(active, "INDEMNIZACION", "2026-02-01", 250_000)
        c.balance(other, "INDEMNIZACION", "2026-02-01", 50_000)
        c.request(active, "INDEMNIZACION", 200_000, "2026-11-15").andExpect(status().isCreated)
        c
            .request(other, "INDEMNIZACION", 60_000, "2026-11-15")
            .expectError(422, "PRL_BENEFIT_BALANCE_EXCEEDED")
            .andExpect(jsonPath("$.params.available").value(50_000))
    }

    @Test
    fun `TC-PRL-067-04 the cap and the reserved balance`() {
        val c = Company()
        val file = c.file("RQ-4")
        c.balance(file, amount = 100_000)
        c.authorised(file, amount = 70_000)
        c
            .request(file, amount = 40_000)
            .expectError(422, "PRL_BENEFIT_BALANCE_EXCEEDED")
            .andExpect(jsonPath("$.params.available").value(30_000))
            .andExpect(jsonPath("$.params.requested").value(40_000))
        assertEquals(1, c.query("SELECT 1 FROM payroll_benefit_application").size)
        c.request(file, amount = 30_000).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-067-05 vacation has none, every field error`() {
        val c = Company()
        val file = c.file("RQ-5")
        c.request(file, "VACACION").also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["benefit"]) }
        c.request(file, amount = 0).also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["amount"]) }
        c.request(file, date = "2026-12-02").also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["date"]) }
        c.request(file, date = "2026-01-15").also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["date"]) }
        c.request(file, reference = "ab").also { assertEquals("TOO_SHORT", it.fieldCodes()["reference"]) }
        c.hr
            .post(
                "$files/$file/benefit-applications",
                """{"benefit":"AGUINALDO","amount":1,"date":"2026-12-01","reference":"Solicitud","foo":1}""",
                key(),
            ).also { assertEquals("UNKNOWN_FIELD", it.fieldCodes()["foo"]) }
        assertEquals(0, c.query("SELECT 1 FROM payroll_benefit_application").size)
    }

    @Test
    fun `TC-PRL-067-06 the database's checks`() {
        val c = Company()
        val file = c.file("RQ-6")
        val user = UUID.randomUUID()

        fun insert(
            cycle: String = "2026-12-01",
            amount: Long = 1000,
            date: String = "2026-12-01",
            extra: String = "",
        ) = "INSERT INTO payroll_benefit_application (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, " +
            "application_date, reference, status, proposed_by, created_at, created_by$extra) VALUES " +
            "('${UUID.randomUUID()}', '${c.tenant}', '$file', " +
            "'AGUINALDO', DATE '$cycle', $amount, DATE '$date', 'Solicitud demo', 'PENDIENTE', '$user', now(), '$user'"
        assertTrue(c.refusedWith(insert(cycle = "2026-12-02") + ")").isNotBlank())
        assertTrue(c.refusedWith(insert(amount = 0) + ")").isNotBlank())
        assertTrue(c.refusedWith(insert(date = "2026-11-30") + ")").isNotBlank())
        assertTrue(c.refusedWith(insert(extra = ", approved_by, approved_at") + ", '$user', now())").isNotBlank())
    }

    @Test
    fun `TC-PRL-067-07 no permission, another tenant`() {
        val c = Company()
        val other = Company()
        c
            .request(c.file("RQ-7"), client = c.reader)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.EMPLOYEE))
        c.request(other.file("RQ-7")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-068 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-068-01 the default order, a tie`() {
        val c = Company()
        val file = c.file("QL-1")
        c.balance(file, amount = 100_000)
        val ids = (1..3).map { c.requestId(file, amount = 1_000L * it) }
        // One pinned instant: newest first is the id descending.
        val all =
            c.payer
                .get(applications)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(ids.sortedDescending(), all)
        val pages =
            c.reader.get("$applications?size=2").read<List<String>>("$.items[*].id") +
                c.reader.get("$applications?size=2&page=2").read<List<String>>("$.items[*].id")
        assertEquals(all, pages)
    }

    @Test
    fun `TC-PRL-068-02 the queue and the filters`() {
        val c = Company()
        val a = c.file("QF-1")
        val b = c.file("QF-2")
        c.balance(a, amount = 500_000)
        c.balance(a, cycle = "2025-12-01", amount = 500_000)
        c.balance(a, "BONO14", "2026-07-01", 500_000)
        c.balance(b, amount = 500_000)
        val pending = c.requestId(a, amount = 1_000)
        val authorised = c.authorised(a, amount = 2_000, date = "2026-11-20")
        val bono = c.authorised(a, "BONO14", 3_000, "2026-11-10")
        val rejected = c.requestId(b, amount = 4_000)
        c.decideApplication(rejected, "reject").andExpect(status().isOk)
        val queue = c.payer.get("$applications?status=AUTORIZADA&sort=date").andExpect(status().isOk)
        assertEquals(listOf(bono, authorised), queue.read<List<String>>("$.items[*].id"))
        assertEquals(listOf(2, 2), queue.read<List<Int>>("$.items[*].version"))
        assertEquals(
            setOf(pending, authorised, bono),
            c.reader
                .get("$applications?status=PENDIENTE&status=AUTORIZADA")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(listOf(bono), c.reader.get("$applications?benefit=BONO14").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(rejected), c.reader.get("$applications?employeeId=$b").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(authorised, bono),
            c.reader.get("$applications?dateFrom=2026-11-01&dateTo=2026-11-30&sort=-date").read<List<String>>("$.items[*].id"),
        )
    }

    @Test
    fun `TC-PRL-068-03 invalid sort, filter and page, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val foreign = other.file("QI-1")
        other.balance(foreign)
        other.requestId(foreign)
        val validator = signedIn(c.tenant, PrlPermissions.VALIDATE)
        c.reader.get("$applications?sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.reader.get("$applications?status=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$applications?benefit=VACACION").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get("$applications?size=500").expectError(400, "PAGE_SIZE_INVALID")
        validator.get(applications).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(PrlPermissions.READ))
        assertEquals(
            0,
            c.payer
                .get(applications)
                .andExpect(status().isOk)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    // ---- UC-PRL-069, UC-PRL-070 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-069-01 an application approved`() {
        val c = Company()
        val file = c.file("DA-1")
        c.balance(file, amount = 100_000)
        val id = c.requestId(file, amount = 30_000)
        val approved = c.decideApplication(id, "approve").andExpect(status().isOk)
        assertEquals("AUTORIZADA", approved.read<String>("$.status"))
        assertEquals(2, approved.read<Int>("$.version"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_application.approve'").size)
        val account = c.account(file, "AGUINALDO")
        assertEquals(30_000, c.figure(account, "authorised"))
        assertEquals(100_000, c.figure(account, "balance"))
        assertEquals(70_000, c.figure(account, "available"))
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `TC-PRL-069-02 the requester cannot approve`() {
        val c = Company()
        val file = c.file("DA-2")
        c.balance(file)
        val id = c.request(file, client = c.boss).andExpect(status().isCreated).read<String>("$.id")
        c
            .decideApplication(id, "approve", client = c.boss)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_benefit_application").single()["status"])
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_benefit_application SET status = 'AUTORIZADA', approved_by = proposed_by, approved_at = now(), " +
                        "updated_by = proposed_by, updated_at = now(), version = version + 1 WHERE id = '$id'",
                ).contains("approver_ck"),
        )
    }

    @Test
    fun `TC-PRL-069-03 the balance is checked again`() {
        val c = Company()
        val file = c.file("DA-3")
        c.balance(file, amount = 100_000)
        val first = c.requestId(file, amount = 70_000)
        val second = c.requestId(file, amount = 70_000)
        c.decideApplication(first, "approve").andExpect(status().isOk)
        c
            .decideApplication(second, "approve")
            .expectError(422, "PRL_BENEFIT_BALANCE_EXCEEDED")
            .andExpect(jsonPath("$.params.available").value(30_000))
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_benefit_application WHERE id = '$second'").single()["status"])
        assertEquals(2, c.query("SELECT 1 FROM payroll_benefit_application").size)
    }

    @Test
    fun `TC-PRL-069-04 severance of an active file is capped by its balance`() {
        val c = Company()
        val file = c.file("DA-4")
        c.balance(file, "INDEMNIZACION", "2026-02-01", 80_000)
        val within = c.requestId(file, "INDEMNIZACION", 50_000, "2026-11-01")
        val above = c.requestId(file, "INDEMNIZACION", 35_000, "2026-11-02")
        c.decideApplication(within, "approve").andExpect(status().isOk)
        c
            .decideApplication(above, "approve")
            .expectError(422, "PRL_BENEFIT_BALANCE_EXCEEDED")
            .andExpect(jsonPath("$.params.available").value(30_000))
    }

    @Test
    fun `TC-PRL-069-05 not pending, stale, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val file = c.file("DA-5")
        c.balance(file)
        val id = c.requestId(file)
        c.decideApplication(id, "approve", version = 7).expectError(412, "VERSION_CONFLICT")
        c
            .decideApplication(id, "approve", client = c.employeeOnly)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.CHANGE_APPROVE))
        c.decideApplication(id, "reject").andExpect(status().isOk)
        c
            .decideApplication(id, "approve", version = 2)
            .expectError(409, "PRL_BENEFIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("RECHAZADA"))
        val foreignFile = other.file("DA-5")
        other.balance(foreignFile)
        c.decideApplication(other.requestId(foreignFile), "approve").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-070-01 an application rejected`() {
        val c = Company()
        val file = c.file("DR-1")
        c.balance(file, amount = 100_000)
        val id = c.requestId(file, amount = 100_000)
        val rejected = c.decideApplication(id, "reject").andExpect(status().isOk)
        assertEquals("RECHAZADA", rejected.read<String>("$.status"))
        assertEquals("No procede", rejected.read<String>("$.rejectReason"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_application.reject'").size)
        assertEquals(0, c.figure(c.account(file, "AGUINALDO"), "authorised"))
        c.request(file, amount = 100_000).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-070-02 the requester cannot reject`() {
        val c = Company()
        val file = c.file("DR-2")
        c.balance(file)
        val id = c.request(file, client = c.boss).andExpect(status().isCreated).read<String>("$.id")
        c
            .decideApplication(id, "reject", client = c.boss)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_benefit_application").single()["status"])
    }

    @Test
    fun `TC-PRL-070-03 not pending, bad reason, stale, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val file = c.file("DR-3")
        c.balance(file)
        val id = c.requestId(file)
        c.decideApplication(id, "reject", body = "{}").expectError(400, "VALIDATION_FAILED")
        c.decideApplication(id, "reject", body = """{"reason":"${"x".repeat(501)}"}""").expectError(400, "VALIDATION_FAILED")
        c.decideApplication(id, "reject", version = 4).expectError(412, "VERSION_CONFLICT")
        c.decideApplication(id, "reject", client = c.employeeOnly).expectError(403, "AUTH_FORBIDDEN")
        c.decideApplication(id, "approve").andExpect(status().isOk)
        c.decideApplication(id, "reject", version = 2).expectError(409, "PRL_BENEFIT_STATUS_INVALID")
        val foreignFile = other.file("DR-3")
        other.balance(foreignFile)
        c.decideApplication(other.requestId(foreignFile), "reject").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-071 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-071-01 an aguinaldo application paid`() {
        val c = Company()
        val file = c.file("PG-1")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.authorised(file, amount = 50_000)
        val key = key()
        val paid = c.pay(id, bank, reference = "TRF-0042", key = key).andExpect(status().isCreated)
        assertEquals("PAGADA", paid.read<String>("$.status"))
        assertEquals("TRANSFERENCIA", paid.read<String>("$.payment.method"))
        assertEquals("TRF-0042", paid.read<String>("$.payment.reference"))
        assertNotNull(paid.read<String>("$.payment.entryId"))
        assertEquals(3, paid.read<Int>("$.version"))
        c.pay(id, bank, reference = "TRF-0042", key = key).andExpect(status().isCreated)
        val lines =
            c.query(
                "SELECT l.debit, l.credit, l.account_id, l.branch_id, l.cost_center_id, l.business_line_id FROM journal_entry_line l " +
                    "JOIN journal_entry e ON e.id = l.entry_id WHERE e.document_type = 'PAYROLL_BENEFIT_PAYMENT' ORDER BY l.line_no",
            )
        assertEquals(2, lines.size)
        assertEquals(50_000L, lines[0]["debit"])
        assertEquals(c.chart.getValue("231010201"), lines[0]["account_id"])
        assertEquals(c.costCentre, lines[0]["cost_center_id"])
        assertEquals(c.businessLine, lines[0]["business_line_id"])
        assertEquals(50_000L, lines[1]["credit"])
        assertEquals(c.chart.getValue("111020101"), lines[1]["account_id"])
        assertNull(lines[1]["cost_center_id"])
        assertEquals(1, c.query("SELECT 1 FROM journal_entry WHERE document_type = 'PAYROLL_BENEFIT_PAYMENT'").size)
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_application.pay'").size)
        assertEquals(true, c.query("SELECT has_movements FROM bank_account WHERE id = ?", bank).single()["has_movements"])
        assertEquals(50_000, c.figure(c.account(file, "AGUINALDO"), "applied"))
    }

    @Test
    fun `TC-PRL-071-02 Bono 14 and severance, by cheque`() {
        val c = Company()
        val file = c.file("PG-2", hire = "2026-02-01")
        c.balance(file, "BONO14", "2026-07-01", 40_000)
        c.balance(file, "INDEMNIZACION", "2026-02-01", 60_000)
        val bank = c.bank()
        val bono = c.authorised(file, "BONO14", 40_000, "2026-11-01")
        val severance = c.authorised(file, "INDEMNIZACION", 60_000, "2026-11-01")
        c.pay(bono, bank, "TRANSFERENCIA", "TRF-BONO").andExpect(status().isCreated)
        c.pay(severance, bank, "CHEQUE", "004521").andExpect(status().isCreated)
        val accounts =
            c
                .query(
                    "SELECT l.account_id FROM journal_entry_line l JOIN journal_entry e ON e.id = l.entry_id " +
                        "WHERE e.document_type = 'PAYROLL_BENEFIT_PAYMENT' AND l.debit > 0",
                ).map { it["account_id"] }
                .toSet()
        assertEquals(setOf(c.chart.getValue("231010202"), c.chart.getValue("231010203")), accounts)
        assertEquals(
            "CHEQUE",
            c.query("SELECT voucher_kind FROM bank_reference WHERE document_id = '$severance'").single()["voucher_kind"],
        )
    }

    @Test
    fun `TC-PRL-071-03 the payer bar`() {
        val c = Company()
        val file = c.file("PG-3")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val proposer = signedIn(c.tenant, PrlPermissions.EMPLOYEE, PrlPermissions.PAY, PrlPermissions.READ)
        val approver = signedIn(c.tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.PAY, PrlPermissions.READ)
        val id = c.request(file, client = proposer).andExpect(status().isCreated).read<String>("$.id")
        c.decideApplication(id, "approve", client = approver).andExpect(status().isOk)
        c
            .pay(id, bank, client = proposer)
            .expectError(422, "PRL_PAYER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("PROPOSER"))
        c
            .pay(id, bank, client = approver)
            .expectError(422, "PRL_PAYER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("APPROVER"))
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
        c.pay(id, bank, client = c.payer).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-071-04 not authorised, a second payment, a replay`() {
        val c = Company()
        val file = c.file("PG-4")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val pending = c.requestId(file, amount = 10_000)
        c.pay(pending, bank).expectError(409, "PRL_BENEFIT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("PENDIENTE"))
        val id = c.authorised(file, amount = 20_000)
        val key = key()
        c.pay(id, bank, reference = "TRF-REPLAY", key = key).andExpect(status().isCreated)
        c.pay(id, bank).expectError(409, "PRL_BENEFIT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("PAGADA"))
        c.pay(id, bank, reference = "TRF-REPLAY", key = key).andExpect(status().isCreated)
        assertEquals(1, c.query("SELECT 1 FROM journal_entry WHERE document_type = 'PAYROLL_BENEFIT_PAYMENT'").size)
    }

    @Test
    fun `TC-PRL-071-05 a bad body`() {
        val c = Company()
        val file = c.file("PG-5")
        c.balance(file, amount = 100_000)
        val id = c.authorised(file, amount = 20_000)
        c.pay(id, c.bank("111020102", active = false)).also { assertEquals("REFERENCE_INACTIVE", it.fieldCodes()["bankAccountId"]) }
        val bank = c.bank()
        c.pay(id, UUID.randomUUID()).also { assertEquals("REFERENCE_NOT_FOUND", it.fieldCodes()["bankAccountId"]) }
        c.pay(id, bank, date = "2026-11-30").also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["date"]) }
        c.pay(id, bank, date = "2026-12-02").also { assertEquals("OUT_OF_RANGE", it.fieldCodes()["date"]) }
        c.pay(id, bank, method = "EFECTIVO").also { assertEquals("NOT_ALLOWED_VALUE", it.fieldCodes()["method"]) }
        c.pay(id, bank, method = "CHEQUE", reference = "12A").also { assertEquals("INVALID_FORMAT", it.fieldCodes()["reference"]) }
        c.pay(id, bank, reference = "ab").also { assertEquals("TOO_SHORT", it.fieldCodes()["reference"]) }
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `TC-PRL-071-06 the reference in use`() {
        val c = Company()
        val file = c.file("PG-6")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.authorised(file, amount = 20_000)
        c.owner(
            "INSERT INTO bank_reference (id, tenant_id, bank_account_id, voucher_kind, reference_key, document_type, document_id) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$bank', 'CHEQUE', bank_reference_key('CHEQUE', '7001'), " +
                "'SUPPLIER_PAYMENT', '${UUID.randomUUID()}')",
        )
        c.pay(id, bank, "CHEQUE", "07001").expectError(409, "TRE_REFERENCE_DUPLICATE")
        assertEquals("AUTORIZADA", c.query("SELECT status FROM payroll_benefit_application").single()["status"])
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `TC-PRL-071-07 the balance, the role, the dimensions`() {
        val c = Company()
        val bank = c.bank()
        // A balance that fell: a request waits, the whole balance is authorised and paid, so the waiting one is above it at its approval.
        val spent = c.file("PG-7A")
        c.balance(spent, amount = 50_000)
        val second = c.requestId(spent, amount = 1_000)
        val first = c.authorised(spent, amount = 50_000)
        c.pay(first, bank).andExpect(status().isCreated)
        // The second one cannot be authorised any more; one authorised before the first was paid is above the balance at its payment.
        c.decideApplication(second, "approve").expectError(422, "PRL_BENEFIT_BALANCE_EXCEEDED")
        // The role: PROVISION_BONO14 names no account.
        val bono = c.file("PG-7B")
        c.balance(bono, "BONO14", "2026-07-01", 10_000)
        val authorised = c.authorised(bono, "BONO14", 10_000, "2026-11-01")
        c.owner("DELETE FROM system_account WHERE tenant_id = '${c.tenant}' AND role = 'PROVISION_BONO14'")
        c
            .pay(authorised, bank)
            .expectError(422, "PRL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("PROVISION_BONO14"))
        // The dimensions: a file with no cost centre.
        val bare = c.file("PG-7C", dimensions = false)
        c.balance(bare, amount = 10_000)
        val noDims = c.authorised(bare, amount = 10_000)
        c.pay(noDims, bank).expectError(422, "PRL_EMPLOYEE_DIMENSION_MISSING").andExpect(jsonPath("$.params.employees[0]").value("PG-7C"))
        assertEquals(1, c.query("SELECT 1 FROM journal_entry WHERE document_type = 'PAYROLL_BENEFIT_PAYMENT'").size)
    }

    @Test
    fun `TC-PRL-071-08 a closed period`() {
        val c = Company()
        val file = c.file("PG-8")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.authorised(file, amount = 20_000)
        c.owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER; " +
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE year = 2026 AND month = 12; ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )
        c.pay(id, bank).expectError(409, "JRN_PERIOD_CLOSED")
        assertEquals("AUTORIZADA", c.query("SELECT status FROM payroll_benefit_application").single()["status"])
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `TC-PRL-071-09 the database keeps the posting`() {
        val c = Company()
        val file = c.file("PG-9")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.paid(file, bank, amount = 50_000)
        val entry = c.query("SELECT entry_id FROM payroll_benefit_application WHERE id = '$id'").single()["entry_id"]
        // The owner role marks another application PAGADA with this entry, or changes the entry's lines under the paid application.
        val other = c.authorised(file, amount = 10_000)
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_benefit_application SET status = 'PAGADA', paid_by = '${UUID.randomUUID()}', paid_at = now(), " +
                        "bank_account_id = '$bank', payment_kind = 'CHEQUE', payment_reference = '1', payment_date = DATE '2026-12-01', " +
                        "entry_id = '$entry', updated_by = '${UUID.randomUUID()}', updated_at = now(), version = version + 1 " +
                        "WHERE id = '$other'",
                ).isNotBlank(),
        )
        assertTrue(
            c
                .refusedWith(
                    "UPDATE journal_entry_line SET account_id = '${c.chart.getValue("612010105")}' WHERE entry_id = '$entry' AND debit > 0",
                ).isNotBlank(),
        )
    }

    @Test
    fun `TC-PRL-071-10 no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val file = c.file("PG-10")
        c.balance(file)
        val id = c.authorised(file)
        val bank = c.bank()
        c
            .pay(id, bank, client = c.approver)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.PAY))
        val foreign = other.file("PG-10")
        other.balance(foreign)
        c.pay(other.authorised(foreign), bank).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-071-12 a transfer needs verified bank details, a cheque does not`() {
        val c = Company()
        val file = c.file("PG-12", verified = false)
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.authorised(file, amount = 20_000)
        c.pay(id, bank).expectError(422, "PRL_BANK_NOT_VERIFIED").andExpect(jsonPath("$.params.employees[0]").value("PG-12"))
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size)
        assertEquals("AUTORIZADA", c.query("SELECT status FROM payroll_benefit_application").single()["status"])
        c.pay(id, bank, "CHEQUE", "004522").andExpect(status().isCreated)
    }

    // ---- UC-PRL-072 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-072-01 a paid application voided`() {
        val c = Company()
        val file = c.file("VD-1")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.paid(file, bank, amount = 50_000, reference = "TRF-VOID")
        val voided = c.void(id).andExpect(status().isOk)
        assertEquals("ANULADA", voided.read<String>("$.status"))
        assertEquals(
            "VOIDED",
            c
                .query("SELECT status FROM journal_entry WHERE document_type = 'PAYROLL_BENEFIT_PAYMENT' AND document_purpose = 'MAIN'")
                .first()["status"],
        )
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_application.void'").size)
        assertEquals(0, c.figure(c.account(file, "AGUINALDO"), "applied"))
        // A transfer's reference is free again.
        val again = c.authorised(file, amount = 10_000)
        c.pay(again, bank, reference = "TRF-VOID").andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-072-02 a cheque keeps its claim`() {
        val c = Company()
        val file = c.file("VD-2")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.paid(file, bank, amount = 30_000, method = "CHEQUE", reference = "004521")
        c.void(id).andExpect(status().isOk)
        val next = c.authorised(file, amount = 10_000)
        c.pay(next, bank, "CHEQUE", "004521").expectError(409, "TRE_REFERENCE_DUPLICATE")
        c.pay(next, bank, "CHEQUE", "004522").andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-072-03 the payer cannot void`() {
        val c = Company()
        val file = c.file("VD-3")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.authorised(file, amount = 30_000)
        c.pay(id, bank, client = c.payerVoider).andExpect(status().isCreated)
        c
            .void(id, client = c.payerVoider)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("PAYROLL_BENEFIT_PAYMENT"))
        assertEquals("PAGADA", c.query("SELECT status FROM payroll_benefit_application").single()["status"])
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_benefit_application SET status = 'ANULADA', voided_by = paid_by, voided_at = now(), " +
                        "void_reason = 'Error', updated_by = paid_by, updated_at = now(), version = version + 1 WHERE id = '$id'",
                ).contains("void_ck"),
        )
        c.void(id).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-072-05 a payment matched in a closed reconciliation is not voided`() {
        val c = Company()
        val file = c.file("VD-5")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val id = c.paid(file, bank, amount = 50_000)
        val entry =
            c
                .query(
                    "SELECT id::text AS id, document_date::text AS date FROM journal_entry WHERE document_type = 'PAYROLL_BENEFIT_PAYMENT'",
                ).single()
        val line =
            c
                .query("SELECT line_no FROM journal_entry_line WHERE entry_id = '${entry["id"]}' AND credit > 0 ORDER BY line_no")
                .first()["line_no"]
        val month = (entry["date"] as String).split("-")
        val statement = UUID.randomUUID()
        val match = UUID.randomUUID()
        // The statement is closed with the entry's bank line matched: written as the owner role with the guards off (treasury's tests
        // cover the import and the close themselves).
        c.owner(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER; ALTER TABLE bank_match DISABLE TRIGGER USER; " +
                "ALTER TABLE bank_match_item DISABLE TRIGGER USER; " +
                "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, status, is_first, opening_balance, " +
                "closing_balance, book_balance, outstanding_book_debits, outstanding_book_credits, outstanding_bank_credits, " +
                "outstanding_bank_debits, close_count, closed_at, closed_by) VALUES ('$statement', '${c.tenant}', '$bank', " +
                "${month[0].toInt()}, ${month[1].toInt()}, 'CERRADO', true, 0, 0, 0, 0, 0, 0, 0, 1, now(), gen_random_uuid()); " +
                "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                "VALUES ('$match', '${c.tenant}', '$statement', -50000, 1, 1, gen_random_uuid(), gen_random_uuid()); " +
                "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', '$match', '${entry["id"]}', $line, -50000, '${entry["date"]}'); " +
                "ALTER TABLE bank_statement ENABLE TRIGGER USER; ALTER TABLE bank_match ENABLE TRIGGER USER; " +
                "ALTER TABLE bank_match_item ENABLE TRIGGER USER",
        )
        c.void(id).expectError(409, "TRE_ENTRY_RECONCILED")
        assertEquals("PAGADA", c.query("SELECT status FROM payroll_benefit_application WHERE id = '$id'").single()["status"])
        assertEquals("POSTED", c.query("SELECT status FROM journal_entry WHERE id = '${entry["id"]}'").single()["status"])
        assertEquals(0, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_benefit_application.void'").size)
    }

    @Test
    fun `TC-PRL-072-06 not paid, stale, bad reason, no permission, another tenant`() {
        val c = Company()
        val other = Company()
        val file = c.file("VD-6")
        c.balance(file, amount = 100_000)
        val bank = c.bank()
        val authorised = c.authorised(file, amount = 10_000)
        c
            .void(authorised, version = 2)
            .expectError(409, "PRL_BENEFIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("AUTORIZADA"))
        val id = c.paid(file, bank, amount = 20_000)
        c.void(id, version = 9).expectError(412, "VERSION_CONFLICT")
        c.void(id, body = "{}").expectError(400, "VALIDATION_FAILED")
        c
            .void(id, client = c.payer)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(PrlPermissions.VOID))
        val foreignFile = other.file("VD-6")
        other.balance(foreignFile)
        val foreign = other.paid(foreignFile, other.bank())
        c.void(foreign).expectError(404, "RESOURCE_NOT_FOUND")
    }
}
