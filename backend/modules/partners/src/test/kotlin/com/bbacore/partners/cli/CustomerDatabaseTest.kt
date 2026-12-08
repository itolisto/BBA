package com.bbacore.partners.cli

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/**
 * The guards of the migrations `cli_customer` and `apr_customer_subject` (BR-CLI-001, BR-CLI-002, BR-CLI-007; ADR-0017,
 * amendment 4), broken as the owner role so they hold without the application.
 */
class CustomerDatabaseTest : CustomerTestBase() {
    private val insertColumns = "tenant_id, code, status, current_round_id, final_consumer, legal_name, nit, customer_type, segment"

    @Test
    fun `TC-CLI-003-09 the database keeps the shape`() {
        val c = Company()
        val id = c.request()
        val where = "WHERE id = '$id'"
        val round = c.roundId(id)
        val t = c.tenant

        fun insert(values: String) = owner(t, "INSERT INTO customer ($insertColumns) VALUES ('$t', $values)")
        assertEquals(
            CHECK,
            insert("'CLI-2026-000090', 'ACTIVO', NULL, false, 'x', '90', 'EMPRESA', 'INSTITUCIONAL'"),
            "ACTIVO with no round",
        )
        assertEquals(
            CHECK,
            insert("'CLI-2026-000091', 'ACTIVO', '$round', false, 'x', '91', 'EMPRESA', 'INSTITUCIONAL'"),
            "a new customer is not ACTIVO",
        )
        assertEquals(CHECK, owner(t, "UPDATE customer SET code = 'CLI001', version = version + 1 $where"), "the code's shape")
        assertEquals(CHECK, owner(t, "UPDATE customer SET nit = '12-3', version = version + 1 $where"), "the NIT's shape")
        assertEquals(CHECK, owner(t, "UPDATE customer SET nit = '012345', version = version + 1 $where"), "a leading zero (2026-11-24)")
        assertEquals(CHECK, owner(t, "UPDATE customer SET credit_enabled = true, version = version + 1 $where"), "credit with a limit of 0")
        assertEquals(CHECK, owner(t, "UPDATE customer SET vat_exempt = true, version = version + 1 $where"), "exempt with no document")
        assertEquals(CHECK, owner(t, "UPDATE customer SET legal_name = 'x' $where"), "the version must go up")
        // Each of these trips one guard alone (deliberate breaks of 2026-11-24): the other cases above reach two at once.
        val fresh = UUID.randomUUID()
        val freshRound = submittedRound(t, fresh)
        assertEquals(
            CHECK,
            owner(
                t,
                "INSERT INTO customer (id, $insertColumns) VALUES ('$fresh', '$t', 'CLI-2026-000093', 'ACTIVO', '$freshRound', false, 'x', '93', 'EMPRESA', 'INSTITUCIONAL')",
            ),
            "ACTIVO at its insert, on its own round just submitted",
        )
        assertEquals(
            CHECK,
            owner(
                t,
                "INSERT INTO customer (id, $insertColumns) VALUES ('$fresh', '$t', 'CLI093', 'PENDIENTE_VALIDACION', '$freshRound', false, 'x', '93', 'EMPRESA', 'INSTITUCIONAL')",
            ),
            "a malformed code at its insert",
        )
        val strangerRound = submittedRound(t, UUID.randomUUID())
        assertEquals(
            CHECK,
            insert("'CLI-2026-000094', 'PENDIENTE_VALIDACION', '$strangerRound', false, 'x', '94', 'EMPRESA', 'INSTITUCIONAL'"),
            "another subject's round, just submitted",
        )
        // The consumer final turned into an ordinary customer under review, with a fresh round of its own: only the
        // "final_consumer never changes" clause refuses it.
        val cfRound = submittedRound(t, UUID.fromString(c.finalConsumer))
        assertEquals(
            CHECK,
            owner(
                t,
                "UPDATE customer SET final_consumer = false, current_round_id = '$cfRound', status = 'PENDIENTE_VALIDACION', " +
                    "nit = '95', customer_type = 'EMPRESA', version = version + 1 WHERE id = '${c.finalConsumer}'",
            ),
            "the consumer final made an ordinary customer",
        )
        // The consumer final: one per company, and no other customer looks like one.
        assertEquals(
            "23505",
            insert("'CLI-2026-000092', 'ACTIVO', NULL, true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL', 'PUBLICO'"),
            "a second consumer final",
        )
        assertEquals(CHECK, owner(t, "UPDATE customer SET nit = 'CF', version = version + 1 $where"), "NIT CF on another customer")
        assertEquals(
            CHECK,
            owner(t, "UPDATE customer SET customer_type = 'CONSUMIDOR_FINAL', version = version + 1 $where"),
            "type CONSUMIDOR_FINAL on another customer",
        )
        assertEquals(
            CHECK,
            owner(t, "UPDATE customer SET final_consumer = true, version = version + 1 $where"),
            "the flag set on an update",
        )
        // In a company with none yet: a consumer final with credit on, or an account of its own, or under review.
        val other = TestTenants.create()
        val chart =
            com.bbacore.testsupport.LedgerSeed
                .chart(other)

        fun insertIn(values: String) = owner(other, "INSERT INTO customer ($insertColumns) VALUES ('$other', $values)")
        assertEquals(
            CHECK,
            owner(
                other,
                "INSERT INTO customer ($insertColumns, credit_enabled, credit_limit, credit_days) VALUES " +
                    "('$other', 'CLI-2026-000001', 'ACTIVO', NULL, true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL', 'PUBLICO', true, 100, 1)",
            ),
            "a consumer final on credit",
        )
        assertEquals(
            CHECK,
            owner(
                other,
                "INSERT INTO customer ($insertColumns, sales_account_id) VALUES ('$other', 'CLI-2026-000001', 'ACTIVO', NULL, true, " +
                    "'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL', 'PUBLICO', '${chart.getValue("411010101")}')",
            ),
            "a consumer final with an account of its own",
        )
        assertEquals(
            CHECK,
            insertIn("'CLI-2026-000001', 'PENDIENTE_VALIDACION', NULL, true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL', 'PUBLICO'"),
            "a consumer final under review",
        )
        assertEquals(
            CHECK,
            insertIn("'CLI-2026-000001', 'ACTIVO', NULL, true, 'Consumidor Final', 'CF', 'EMPRESA', 'PUBLICO'"),
            "of another type",
        )
        val otherRound = submittedRound(other, UUID.randomUUID())
        assertEquals(
            CHECK,
            insertIn("'CLI-2026-000001', 'ACTIVO', '$otherRound', true, 'Consumidor Final', 'CF', 'CONSUMIDOR_FINAL', 'PUBLICO'"),
            "a consumer final with a round",
        )

        // Once inserted, the consumer final changes only its trade name and contact details.
        val cf = "WHERE id = '${c.finalConsumer}'"
        assertEquals(null, owner(t, "UPDATE customer SET phone = '1', trade_name = 'Mostrador', version = version + 1 $cf"))
        assertEquals(CHECK, owner(t, "UPDATE customer SET legal_name = 'Otro', version = version + 1 $cf"), "its legal name")
        assertEquals(CHECK, owner(t, "UPDATE customer SET fiscal_verified = true, version = version + 1 $cf"), "its fiscal mark")
        assertEquals(CHECK, owner(t, "UPDATE customer SET segment = 'SOCIO', version = version + 1 $cf"), "a SOCIO (T-AR)")
        assertEquals(CHECK, owner(t, "UPDATE customer SET employee_code = 'E-1', version = version + 1 $cf"), "an employee code")
        assertEquals(
            CHECK,
            owner(t, "UPDATE customer SET credit_enabled = true, credit_limit = 100, credit_days = 1, version = version + 1 $cf"),
            "its credit",
        )
        assertEquals(
            CHECK,
            owner(t, "UPDATE customer SET sales_account_id = '${c.chart().getValue("411010101")}', version = version + 1 $cf"),
            "an account of its own",
        )
        assertEquals(CHECK, owner(t, "UPDATE customer SET final_consumer = false, version = version + 1 $cf"), "the flag cleared")
        assertTrue(owner(t, "DELETE FROM customer $where") != null, "a customer is never deleted")
        assertTrue(owner(t, "DELETE FROM customer $cf") != null, "nor the consumer final")
    }

    @Test
    fun `TC-CLI-003-09 the consumer final's function and the application role's grants`() {
        val c = Company()
        val again =
            TestTenants.asOwner(c.tenant) { connection ->
                connection.prepareStatement("SELECT customer_final_consumer_create(?)").use {
                    it.setObject(1, c.tenant)
                    it.executeQuery().use { rows -> rows.next().let { rows.getObject(1, UUID::class.java) } }
                }
            }
        assertEquals(c.finalConsumer, again.toString(), "a company that has one keeps it")
        assertEquals(1L, c.query("SELECT last_value FROM number_sequence WHERE type = 'CLI'").single()["last_value"], "no second number")
        val other = TestTenants.create()
        val unbound =
            runCatching {
                TestTenants.asOwner(c.tenant) { it.createStatement().execute("SELECT customer_final_consumer_create('$other')") }
            }.exceptionOrNull() as SQLException?
        assertEquals("22023", unbound?.sqlState, "another tenant than the one bound")
        // The application role can neither call it nor name the flag.
        assertEquals("42501", asApp(c.tenant, "SELECT customer_final_consumer_create('${c.tenant}')").sqlState())
        val round = c.roundId(c.request())
        assertEquals(
            "42501",
            asApp(
                c.tenant,
                "INSERT INTO customer ($insertColumns) VALUES ('${c.tenant}', 'CLI-2026-000099', 'PENDIENTE_VALIDACION', '$round', " +
                    "false, 'x', '99', 'EMPRESA', 'INSTITUCIONAL')",
            ).sqlState(),
        )
        assertEquals("42501", asApp(c.tenant, "UPDATE customer SET final_consumer = true WHERE id = '${c.finalConsumer}'").sqlState())
        assertEquals("42501", asApp(c.tenant, "DELETE FROM customer WHERE id = '${c.finalConsumer}'").sqlState())
    }

    @Test
    fun `TC-CLI-005-07 the database keeps the order, the segregation and the step count`() {
        val c = Company()
        val id = c.request()
        val round = c.roundId(id)
        val submitter = UUID.fromString(c.idOf(c.assistant))
        val other = UUID.fromString(c.idOf(c.reviewer))

        fun step(
            kind: String,
            actor: UUID,
        ) = owner(
            c.tenant,
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) VALUES " +
                "('${c.tenant}', '$round', '$kind', '$actor', now(), ${if (kind == "REJECT") "'x'" else "NULL"})",
        )
        val subject = UUID.randomUUID()
        assertEquals(
            CHECK,
            owner(
                c.tenant,
                "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                    "VALUES ('${c.tenant}', 'CUSTOMER', '$subject', 1, now(), 1)",
            ),
            "a CUSTOMER round of one step",
        )
        assertEquals(
            null,
            owner(
                c.tenant,
                "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('${c.tenant}', 'CUSTOMER', '$subject', 1, now())",
            ),
        )
        assertEquals(
            2,
            c.query("SELECT step_count FROM approval_round WHERE subject_id = ?", subject).single()["step_count"],
            "set by the database",
        )
        assertEquals(CHECK, step("VALIDATE", submitter), "the submitter validates")
        assertEquals(CHECK, step("APPROVE", other), "approval before validation")
        assertEquals(null, step("VALIDATE", other))
        assertEquals(CHECK, step("APPROVE", other), "the validator approves")
        assertEquals(null, step("REJECT", UUID.randomUUID()))
        assertEquals(CHECK, step("EDIT", UUID.randomUUID()), "a step on a closed round")
    }

    @Test
    fun `TC-CLI-006-06 the database keeps ACTIVO behind approval`() {
        val c = Company()
        val id = c.request()
        val where = "WHERE id = '$id'"
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer SET status = 'ACTIVO', version = version + 1 $where"),
            "under review to ACTIVO",
        )
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer SET status = 'PENDIENTE_APROBACION', version = version + 1 $where"),
            "not validated",
        )
        c.validate(id).andExpect(status().isOk)
        assertEquals(CHECK, owner(c.tenant, "UPDATE customer SET status = 'ACTIVO', version = version + 1 $where"), "the round still open")
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer SET status = 'INACTIVO', stop_reason = 'x', stopped_at = now(), version = version + 1 $where"),
            "only an active customer is stopped",
        )
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer SET phone = 'x', updated_by = '${UUID.randomUUID()}', version = version + 1 $where"),
            "a change during review by a person the round does not record",
        )
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer SET current_round_id = NULL, version = version + 1 $where"),
            "a customer without its round",
        )
        val stranger = c.request()
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer SET current_round_id = '${c.roundId(stranger)}', version = version + 1 $where"),
            "another customer's round",
        )
        c.approve(id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ACTIVO"))
    }

    @Test
    fun `TC-CLI-008-05 the consumer final is never stopped`() {
        val c = Company()
        c.stop(c.finalConsumer, "INACTIVO", by = c.admin).expectError(409, "CLI_FINAL_CONSUMER_FIXED")
        assertEquals(
            CHECK,
            owner(
                c.tenant,
                "UPDATE customer SET status = 'INACTIVO', stop_reason = 'x', stopped_at = now(), version = version + 1 " +
                    "WHERE id = '${c.finalConsumer}'",
            ),
        )
        c.assistant.get("$path/${c.finalConsumer}").andExpect(jsonPath("$.status").value("ACTIVO"))
        assertTrue(auditEvents(c.tenant, "customer.stop").isEmpty())
    }

    @Test
    fun `TC-CLI-003-09 the columns' checks and the unique code, each alone`() {
        val c = Company()
        val id = c.active()
        val t = c.tenant
        val where = "WHERE id = '$id'"

        fun set(assignments: String) = owner(t, "UPDATE customer SET $assignments, version = version + 1 $where")
        mapOf(
            "legal_name = '  '" to "a blank legal name",
            "trade_name = repeat('x', 201)" to "trade name over 200",
            "contact_name = repeat('x', 121)" to "contact over 120",
            "email = repeat('x', 255)" to "email over 254",
            "phone = repeat('x', 31)" to "phone over 30",
            "address = repeat('x', 301)" to "address over 300",
            "status = 'BORRADOR'" to "a status outside the six",
            "customer_type = 'PARTICULAR'" to "a type outside the six",
            "credit_enabled = true, credit_limit = 100000000000, credit_days = 30" to "a limit over 99 999 999 999",
            "credit_enabled = true, credit_limit = 100, credit_days = 366" to "days over 365",
            "vat_exempt = true, exemption_document = ' ', exemption_valid_until = '2030-01-01'" to "a blank exemption document",
            "stop_reason = 'x', stopped_at = now()" to "stop fields on a customer that is not stopped",
        ).forEach { (assignments, what) -> assertEquals(CHECK, set(assignments), what) }
        assertEquals(CHECK, set("status = 'INACTIVO', stop_reason = ' ', stopped_at = now()"), "a blank stop reason")
        assertEquals(null, set("status = 'INACTIVO', stop_reason = 'x', stopped_at = now()"), "the control: a stop with its reason")
        val code = c.query("SELECT code FROM customer WHERE id = ?", UUID.fromString(id)).single()["code"]
        val fresh = UUID.randomUUID()
        val round = submittedRound(t, fresh)
        assertEquals(
            "23505",
            owner(
                t,
                "INSERT INTO customer (id, $insertColumns) VALUES " +
                    "('$fresh', '$t', '$code', 'PENDIENTE_VALIDACION', '$round', false, 'x', " +
                    "'96', 'EMPRESA', 'INSTITUCIONAL')",
            ),
            "a code already used",
        )
        val nit = c.query("SELECT nit FROM customer WHERE id = ?", UUID.fromString(id)).single()["nit"]
        val again = UUID.randomUUID()
        assertEquals(
            "23505",
            owner(
                t,
                "INSERT INTO customer (id, $insertColumns) VALUES " +
                    "('$again', '$t', 'CLI-2026-000098', 'PENDIENTE_VALIDACION', '${submittedRound(
                        t,
                        again,
                    )}', false, 'x', '$nit', 'EMPRESA', 'INSTITUCIONAL')",
            ),
            "a NIT already used",
        )
        assertEquals(
            CHECK,
            owner(t, "UPDATE customer SET code = 'CLI-2026-000777', version = version + 1 $where"),
            "a well-formed code changed",
        )
    }

    @Test
    fun `TC-CLI-006-06 the status follows the round, each clause alone`() {
        val c = Company()
        val t = c.tenant
        val other = UUID.fromString(c.idOf(c.reviewer))

        fun update(
            id: String,
            assignments: String,
        ) = owner(t, "UPDATE customer SET $assignments, version = version + 1 WHERE id = '$id'")

        // Under review with its round closed under it.
        val closed = c.request()
        owner(
            t,
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
                "VALUES ('$t', '${c.roundId(closed)}', 'REJECT', '$other', now(), 'x')",
        ).also { assertEquals(null, it) }
        assertEquals(CHECK, update(closed, "phone = '1'"), "a customer under review has an open round")
        // A new customer on its own round, already validated.
        val fresh = UUID.randomUUID()
        val validated = submittedRound(t, fresh)
        owner(
            t,
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('$t', '$validated', 'VALIDATE', '$other', now())",
        ).also { assertEquals(null, it) }
        assertEquals(
            CHECK,
            owner(
                t,
                "INSERT INTO customer (id, $insertColumns) VALUES " +
                    "('$fresh', '$t', 'CLI-2026-000097', 'PENDIENTE_VALIDACION', '$validated', " +
                    "false, 'x', '97', 'EMPRESA', 'INSTITUCIONAL')",
            ),
            "a new customer names its first round, just submitted",
        )
        // An active customer given a new round of its own, still ACTIVO.
        val active = c.active()
        assertEquals(
            CHECK,
            update(active, "current_round_id = '${submittedRound(t, UUID.fromString(active))}'"),
            "a new round starts at review",
        )
        // Awaiting approval sent back to review on the same round.
        val awaiting = c.request()
        c.validate(awaiting).andExpect(status().isOk)
        assertEquals(CHECK, update(awaiting, "status = 'PENDIENTE_VALIDACION'"), "back to review only with a new round")
        // Rejected while its round is still open.
        val review = c.request()
        assertEquals(CHECK, update(review, "status = 'RECHAZADO'"), "RECHAZADO only by a rejection")
        // Stopped while under review, changed by its submitter (so the change-during-review clause lets it through).
        assertEquals(
            CHECK,
            update(review, "status = 'INACTIVO', stop_reason = 'x', stopped_at = now()"),
            "only an active customer is stopped",
        )
    }

    @Test
    fun `TC-CLI-003-15 the database keeps the segments, the employee code and the CUI`() {
        val c = Company()
        val t = c.tenant
        val cash = c.active()
        val credit = c.active(""""creditEnabled":true,"creditLimit":100000,"creditDays":30""")

        fun set(
            id: String,
            assignments: String,
        ) = owner(t, "UPDATE customer SET $assignments, version = version + 1 WHERE id = '$id'")
        mapOf(
            "segment = 'ASOCIADO'" to "a segment outside the five",
            "employee_code = ' E-1'" to "an employee code with spaces around it",
            "employee_code = repeat('9', 21)" to "an employee code over 20",
            "employee_code = ''" to "an empty employee code",
            "id_kind = 'DPI'" to "an id kind outside the two",
            "id_kind = 'CUI', nit = '0101234567890'" to "a CUI for a company",
            "id_kind = 'CUI', customer_type = 'PERSONA', nit = '12345'" to "a CUI not of 13 digits",
            "id_kind = 'CUI', customer_type = 'PERSONA', nit = '010123456789K'" to "a CUI with a letter",
            "nit = '0101234567890'" to "a NIT with a leading zero",
        ).forEach { (assignments, what) -> assertEquals(CHECK, set(cash, assignments), what) }
        assertEquals(CHECK, set(credit, "segment = 'EMPLEADO'"), "EMPLEADO on credit")
        assertEquals(CHECK, set(credit, "segment = 'PUBLICO'"), "PUBLICO on credit")
        assertEquals(null, set(credit, "segment = 'SOCIO', employee_code = 'E-77'"), "the control: a SOCIO on credit")
        assertEquals(null, set(cash, "id_kind = 'CUI', customer_type = 'PERSONA', nit = '0101234567890'"), "the control: a person's CUI")
        // Unique per kind, and one employee code per company.
        val other = c.active()
        assertEquals(null, set(other, "customer_type = 'PERSONA', nit = '1012345678901'"), "the same digits as a NIT")
        val third = c.active()
        assertEquals(null, set(third, "id_kind = 'CUI', customer_type = 'PERSONA', nit = '1012345678901'"), "and as a CUI")
        assertEquals("23505", set(c.active(), "id_kind = 'CUI', customer_type = 'PERSONA', nit = '0101234567890'"), "a CUI used")
        assertEquals("23505", set(c.active(), "employee_code = 'E-77'"), "an employee code used")
        assertEquals(null, set(c.active(), "employee_code = 'e-77'"), "codes are compared as written")
        // The consumer final: PUBLICO on a NIT with no employee code.
        val cf = c.finalConsumer
        assertEquals(CHECK, set(cf, "segment = 'PUBLICO', employee_code = 'E-1'"), "the consumer final with a code")
        // ANTERIOR: never entered but by the owner (customer_segment_guard), and left once.
        assertEquals("23514", asApp(t, "UPDATE customer SET segment = 'ANTERIOR', version = version + 1 WHERE id = '$cash'").sqlState())
        assertEquals(null, set(cash, "segment = 'ANTERIOR'"), "the owner keeps a customer from before")
        assertEquals(
            null,
            asApp(t, "UPDATE customer SET segment = 'INSTITUCIONAL', version = version + 1 WHERE id = '$cash'").sqlState(),
            "the application role leaves it",
        )

        // A new customer on its own first round, just submitted (so customer_guard lets it through): refused for ANTERIOR alone.
        fun newCustomer(segment: String): Result<*> {
            val (fresh, round) = UUID.randomUUID() to UUID.randomUUID()
            return asApp(
                t,
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '$t', 'CUSTOMER', '$fresh', 1, now()); " +
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('$t', '$round', 'SUBMIT', '${UUID.randomUUID()}', now()); " +
                    "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, customer_type, segment) " +
                    "VALUES ('$fresh', '$t', 'CLI-2026-000088', 'PENDIENTE_VALIDACION', '$round', 'x', '88', 'EMPRESA', '$segment')",
            )
        }
        assertEquals(null, newCustomer("INSTITUCIONAL").sqlState(), "the control, rolled back")
        val refused = newCustomer("ANTERIOR").exceptionOrNull() as SQLException?
        assertEquals("23514", refused?.sqlState)
        assertTrue(refused?.message?.contains("ANTERIOR") == true, "refused by customer_segment_guard: ${refused?.message}")
    }

    private fun Result<*>.sqlState(): String? = (exceptionOrNull() as SQLException?)?.sqlState

    /** A first CUSTOMER round of [subject] with its SUBMIT step, as the owner role; its id. */
    private fun submittedRound(
        tenant: UUID,
        subject: UUID,
    ): UUID {
        val round = UUID.randomUUID()
        val next = "(SELECT coalesce(max(number), 0) + 1 FROM approval_round WHERE subject_type = 'CUSTOMER' AND subject_id = '$subject')"
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '$tenant', 'CUSTOMER', '$subject', $next, now())",
            )
            it.createStatement().executeUpdate(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
            )
        }
        return round
    }
}
