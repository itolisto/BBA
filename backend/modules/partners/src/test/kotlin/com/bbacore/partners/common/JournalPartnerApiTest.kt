package com.bbacore.partners.common

import com.bbacore.partners.cli.CustomerTestBase
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * The partner of a manual entry (BR-JRN-017, slice 12e) against the real directory `partners` implements for the ledger
 * (`ledger.api.PartnerDirectory`, `JdbcPartnerDirectory`): UC-JRN-001 E19..E21, UC-JRN-002's filter, UC-JRN-003's names and
 * UC-JRN-004's reversal. The ledger's own tests run without `partners` and cover the rest.
 */
class JournalPartnerApiTest : CustomerTestBase() {
    private inner class Books {
        val c = Company()
        val chart: Map<String, UUID> = c.chart()
        val cash: UUID = chart.getValue("111010101")
        val payables: UUID = chart.getValue("211010101")
        val poster: TestClient = signedIn(c.tenant, "journal.post", "journal.read")
        val reader: TestClient = signedIn(c.tenant, "journal.read", "supplier.read", "customer.read")
        val voider: TestClient = signedIn(c.tenant, "journal.read", "journal.void")

        /** A supplier as requested, pending its approval: a manual entry may name a partner of any status. */
        val supplier: String =
            signedIn(c.tenant, "supplier.read", "supplier.create")
                .post(
                    "/api/v1/suppliers",
                    """{"legalName":"Proveedor del diario, S.A.","nit":"${nextNit()}","fiscalVerified":true,"legalDocsReviewed":true,""" +
                        """"dueDiligenceDone":true,"conflictOfInterestReviewed":true,"paymentMethod":"CHEQUE","isrRegime":"UTILIDADES","vatRegime":"GENERAL_12"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read("$.id")

        init {
            LedgerSeed.openYear(c.tenant, year)
            TestTenants.asOwner(c.tenant) {
                it.createStatement().executeUpdate("UPDATE account SET partner_kind = 'SUPPLIER' WHERE id = '$payables'")
            }
        }

        fun body(
            partner: String?,
            debit: UUID = payables,
        ): String =
            """{"date":"$year-03-10","concept":"Ajuste de saldo",""" + (partner?.let { "\"partner\":$it," } ?: "") +
                """"lines":[{"accountId":"$debit","debit":5000,"credit":0},{"accountId":"$cash","debit":0,"credit":5000}]}"""

        fun post(body: String) = poster.post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))

        fun partner(
            kind: String,
            id: String,
        ) = """{"kind":"$kind","id":"$id"}"""
    }

    @Test
    fun `TC-JRN-001-47 the partner is a customer or supplier of the company, of the kind its lines' accounts require`() {
        val b = Books()

        // E21: the payables account requires a supplier; the entry names a customer.
        b
            .post(b.body(b.partner("CUSTOMER", b.c.finalConsumer)))
            .expectError(422, "JRN_PARTNER_KIND_MISMATCH")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.account").value("211010101"))
            .andExpect(jsonPath("$.params.partnerKind").value("SUPPLIER"))
        // E19: another company's customer, and a customer's id named as a supplier, are not found.
        val stranger = Company().finalConsumer
        for (partner in listOf(b.partner("CUSTOMER", stranger), b.partner("SUPPLIER", b.c.finalConsumer))) {
            b
                .post(b.body(partner, debit = b.cash))
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("partner.id"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        }
        assertEquals(0, b.c.query("SELECT 1 FROM journal_entry").size, "nothing posted, no number taken")

        // A pending supplier is accepted; its lines carry it, and the poster, without supplier.read, sees its kind and id only.
        val id: String =
            b
                .post(b.body(b.partner("SUPPLIER", b.supplier)))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.partner.kind").value("SUPPLIER"))
                .andExpect(jsonPath("$.partner.id").value(b.supplier))
                .andExpect(jsonPath("$.partner.name").value(null as Any?))
                .read("$.id")
        assertEquals(
            listOf("SUPPLIER" to UUID.fromString(b.supplier), "SUPPLIER" to UUID.fromString(b.supplier)),
            b.c.query("SELECT partner_kind, partner_id FROM journal_entry_line WHERE entry_id = ?", UUID.fromString(id)).map {
                it["partner_kind"] to it["partner_id"]
            },
        )
        // A partner on lines whose accounts require none is informative and accepted.
        b.post(b.body(b.partner("CUSTOMER", b.c.finalConsumer), debit = b.cash)).andExpect(status().isCreated)
    }

    @Test
    fun `TC-JRN-003-09 the partner's code and name for who may read it, TC-JRN-002-18 the register by partner`() {
        val b = Books()
        val supplierEntry: String = b.post(b.body(b.partner("SUPPLIER", b.supplier))).andExpect(status().isCreated).read("$.id")
        val customerEntry: String =
            b.post(b.body(b.partner("CUSTOMER", b.c.finalConsumer), debit = b.cash)).andExpect(status().isCreated).read("$.id")
        b.post(b.body(null, debit = b.cash)).andExpect(status().isCreated)

        b.reader
            .get("/api/v1/journal-entries/$supplierEntry")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.partner.name").value("Proveedor del diario, S.A."))
            .andExpect(jsonPath("$.partner.code").exists())
        b.poster
            .get("/api/v1/journal-entries/$supplierEntry")
            .andExpect(jsonPath("$.partner.id").value(b.supplier))
            .andExpect(jsonPath("$.partner.code").value(null as Any?))

        fun ids(vararg filter: Pair<String, String>): List<String> =
            b.reader
                .get("/api/v1/journal-entries", "from" to "$year-01-01", "to" to "$year-12-31", *filter)
                .andExpect(status().isOk)
                .read("$.items[*].id")
        assertEquals(listOf(supplierEntry), ids("partnerKind" to "SUPPLIER", "partnerId" to b.supplier))
        assertEquals(listOf(customerEntry), ids("partnerKind" to "CUSTOMER"))
        assertEquals(emptyList<String>(), ids("partnerKind" to "CUSTOMER", "partnerId" to b.supplier))
        assertEquals(3, ids().size)
    }

    @Test
    fun `TC-JRN-002-20 a partner's name finds the entry only for who may read its kind`() {
        val b = Books()
        val staff = signedIn(b.c.tenant, "employee.read", "employee.create")
        val worker: String =
            staff
                .post(
                    "/api/v1/employees",
                    """{"name":"Colaboradora Ñandú de prueba","cui":"1000000004571"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read("$.id")
        val supplierEntry: String = b.post(b.body(b.partner("SUPPLIER", b.supplier))).andExpect(status().isCreated).read("$.id")
        val employeeEntry: String =
            b.post(b.body(b.partner("EMPLOYEE", worker), debit = b.cash)).andExpect(status().isCreated).read("$.id")
        val customerEntry: String =
            b.post(b.body(b.partner("CUSTOMER", b.c.finalConsumer), debit = b.cash)).andExpect(status().isCreated).read("$.id")

        fun find(
            client: TestClient,
            q: String,
        ): List<String> =
            client
                .get("/api/v1/journal-entries", "from" to "$year-01-01", "to" to "$year-12-31", "q" to q)
                .andExpect(status().isOk)
                .read("$.items[*].id")
        val supplierReader = signedIn(b.c.tenant, "journal.read", "supplier.read")
        val employeeReader = signedIn(b.c.tenant, "journal.read", "employee.read")
        val customerReader = signedIn(b.c.tenant, "journal.read", "customer.read")

        // A supplier's name, with the accents folded, for who holds `supplier.read`; the others get nothing.
        assertEquals(listOf(supplierEntry), find(supplierReader, "proveedor DEL diario"))
        assertEquals(emptyList<String>(), find(b.poster, "proveedor del diario"))
        assertEquals(emptyList<String>(), find(employeeReader, "proveedor del diario"))
        // An employee's name for `employee.read`.
        assertEquals(listOf(employeeEntry), find(employeeReader, "nandu"))
        assertEquals(emptyList<String>(), find(supplierReader, "nandu"))
        // A customer's code or name for `customer.read`.
        val customerName: String =
            b.c
                .query(
                    "SELECT legal_name FROM customer WHERE id = ?",
                    UUID.fromString(b.c.finalConsumer),
                ).single()["legal_name"] as String
        assertEquals(listOf(customerEntry), find(customerReader, customerName))
        assertEquals(emptyList<String>(), find(b.poster, customerName))
        // Another company's partner is never found.
        assertEquals(
            emptyList<String>(),
            find(signedIn(Company().tenant, "journal.read", "supplier.read", "employee.read"), "proveedor del diario"),
        )
    }

    @Test
    fun `TC-JRN-004-30 the reversal of an entry with a partner carries it, on a later date`() {
        val b = Books()
        val id: String = b.post(b.body(b.partner("SUPPLIER", b.supplier))).andExpect(status().isCreated).read("$.id")
        // The account's requirement changes afterwards: the reversal copies the original whatever the account says now.
        TestTenants.asOwner(b.c.tenant) {
            it.createStatement().executeUpdate("UPDATE account SET partner_kind = 'CUSTOMER' WHERE id = '${b.payables}'")
        }

        b.voider
            .post(
                "/api/v1/journal-entries/$id/void",
                """{"reason":"Proveedor equivocado","reversalDate":"$year-04-02"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("VOIDED"))

        val reversal =
            b.c
                .query(
                    "SELECT id, entry_date::text AS d, partner_kind, partner_id FROM journal_entry WHERE reversal_of = ?",
                    UUID.fromString(id),
                ).single()
        assertEquals("$year-04-02", reversal["d"])
        assertEquals("SUPPLIER" to UUID.fromString(b.supplier), reversal["partner_kind"] to reversal["partner_id"])
        assertNull(
            b.c
                .query("SELECT 1 FROM journal_entry_line WHERE entry_id = ? AND partner_id IS NULL", reversal["id"])
                .firstOrNull(),
        )
    }

    @Test
    fun `TC-JRN-001-56 an employee as the partner, of any status, and only of the company`() {
        val b = Books()
        val staff = signedIn(b.c.tenant, "employee.read", "employee.create", "employee.block")

        fun employee(
            client: TestClient,
            cui: String,
        ): String =
            client
                .post(
                    "/api/v1/employees",
                    """{"name":"Colaborador demo del diario","cui":"$cui"}""",
                    mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
                ).andExpect(status().isCreated)
                .read("$.id")
        val worker = employee(staff, "1000000004561")
        staff
            .post("/api/v1/employees/$worker/status", """{"status":"INACTIVO","reason":"Baja de prueba"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val stranger = Company()
        val theirs = employee(signedIn(stranger.tenant, "employee.read", "employee.create"), "1000000004562")
        TestTenants.asOwner(b.c.tenant) {
            it.createStatement().executeUpdate("UPDATE account SET partner_kind = 'EMPLOYEE' WHERE id = '${b.payables}'")
        }

        // E21: the account requires an employee, the entry names a supplier; E19: another company's employee is not found.
        b
            .post(b.body(b.partner("SUPPLIER", b.supplier)))
            .expectError(422, "JRN_PARTNER_KIND_MISMATCH")
            .andExpect(jsonPath("$.params.partnerKind").value("EMPLOYEE"))
        b
            .post(b.body(b.partner("EMPLOYEE", theirs)))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("partner.id"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))

        // The inactive employee is accepted, copied to the lines, and named for who may read employees.
        val id: String =
            b
                .post(b.body(b.partner("EMPLOYEE", worker)))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.partner.kind").value("EMPLOYEE"))
                .read("$.id")
        assertEquals(
            setOf("EMPLOYEE" to UUID.fromString(worker)),
            b.c
                .query("SELECT partner_kind, partner_id FROM journal_entry_line WHERE entry_id = ?", UUID.fromString(id))
                .map { it["partner_kind"] to it["partner_id"] }
                .toSet(),
        )
        b.post(b.body(null, debit = b.cash)).andExpect(status().isCreated)
        signedIn(b.c.tenant, "journal.read", "employee.read")
            .get("/api/v1/journal-entries/$id")
            .andExpect(jsonPath("$.partner.name").value("Colaborador demo del diario"))
            .andExpect(jsonPath("$.partner.code").exists())
        b.reader
            .get("/api/v1/journal-entries/$id")
            .andExpect(jsonPath("$.partner.id").value(worker))
            .andExpect(jsonPath("$.partner.name").value(null as Any?))
        b.reader
            .get(
                "/api/v1/journal-entries",
                "from" to "$year-01-01",
                "to" to "$year-12-31",
                "partnerKind" to "EMPLOYEE",
                "partnerId" to worker,
            ).andExpect { assertEquals(listOf(id), JsonPath.read<List<String>>(it.response.contentAsString, "$.items[*].id")) }

        // Its reversal names the employee.
        b.voider
            .post("/api/v1/journal-entries/$id/void", """{"reason":"Empleado equivocado"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        val reversal =
            b.c
                .query("SELECT partner_kind, partner_id FROM journal_entry WHERE reversal_of = ?", UUID.fromString(id))
                .single()
        assertEquals("EMPLOYEE" to UUID.fromString(worker), reversal["partner_kind"] to reversal["partner_id"])
    }
}
