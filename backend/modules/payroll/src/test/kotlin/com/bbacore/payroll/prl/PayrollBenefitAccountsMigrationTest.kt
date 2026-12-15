package com.bbacore.payroll.prl

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID

/**
 * Slice P4 of T-PRL, `V20261214550100__prl_benefit_accounts` (BR-PRL-048, BR-PRL-050, BR-PRL-019 rev.). The database keeps every guard of the
 * two new tables for every writer: these tests break each one on a scratch database migrated whole, as the superuser (RLS bypassed, the
 * triggers and foreign keys on; the fixtures that need no guard are written with `session_replication_role = replica`), and prove the tenant
 * isolation and the column grants as `bba_app`. Test names start with `P4 db:`.
 */
class PayrollBenefitAccountsMigrationTest {
    private class Company(
        val tenant: UUID = UUID.randomUUID(),
        val file: UUID = UUID.randomUUID(),
        val bank: UUID = UUID.randomUUID(),
        val idleBank: UUID = UUID.randomUUID(),
        val recorder: UUID = UUID.randomUUID(),
        val approver: UUID = UUID.randomUUID(),
        val payer: UUID = UUID.randomUUID(),
        val partner: UUID = UUID.randomUUID(),
    )

    @Test
    fun `P4 db - an opening is resolved by another person, once, and one live opening per cycle`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = opening(db, co)
            assertTrue(approveOpening(db, id, co.recorder)!!.contains("payroll_benefit_opening_sod_ck"), "the recorder never resolves")
            assertNull(approveOpening(db, id, co.approver), "another person approves it")
            // A second live opening of the same file, benefit and cycle (the first is APROBADO).
            assertEquals("23505", sqlState(db, openingSql(co, UUID.randomUUID(), "AGUINALDO", "2025-12-01", co.recorder, "NULL")))
            // Resolved once: neither back nor to the other decision, and nothing else changes.
            assertTrue(
                db
                    .refused(
                        update("payroll_benefit_opening", id, "status = 'PENDIENTE', resolved_by = NULL, resolved_at = NULL"),
                    )!!
                    .isNotBlank(),
            )
            assertTrue(
                rejectOpening(db, id, co.payer)!!.contains("is resolved once"),
                "an approved opening is not rejected afterwards",
            )
            assertTrue(db.refused(update("payroll_benefit_opening", id, "amount = 1", audit = false))!!.contains("only the status"))
            // A rejected opening frees the cycle for a new one.
            val other = opening(db, co, cycle = "2024-12-01")
            assertNull(rejectOpening(db, other, co.approver))
            assertNull(sqlState(db, openingSql(co, UUID.randomUUID(), "AGUINALDO", "2024-12-01", co.recorder, "NULL")))
            assertEquals(1, count(db, "payroll_benefit_opening WHERE tenant_id = '${co.tenant}' AND status = 'RECHAZADO'"))
        }
    }

    @Test
    fun `P4 db - an opening is inserted pending at version 1 and has the shape of its benefit`() {
        val co = company()
        val op = { benefit: String, cycle: String, days: String -> openingSql(co, UUID.randomUUID(), benefit, cycle, co.recorder, days) }
        PostgresTestContainer.superuserConnection(url).use { db ->
            val approved =
                op("AGUINALDO", "2025-12-01", "NULL")
                    .replace("'PENDIENTE'", "'APROBADO'")
            assertTrue(db.refused(approved).orEmpty().isNotBlank(), "an opening is never inserted resolved")
            val bad = db.refused(op("AGUINALDO", "2025-12-02", "NULL"))
            assertTrue(bad!!.contains("payroll_benefit_opening_cycle_ck"), "aguinaldo cycles start on 1 December: $bad")
            assertTrue(db.refused(op("BONO14", "2026-06-01", "NULL"))!!.contains("cycle_ck"))
            assertNull(db.refused(op("BONO14", "2026-07-01", "NULL")))
            // Days exactly for the vacation account.
            assertTrue(db.refused(op("VACACION", "2026-03-02", "NULL"))!!.contains("days_shape_ck"))
            assertTrue(db.refused(op("INDEMNIZACION", "2026-03-02", "5000"))!!.contains("days_shape_ck"))
            assertNull(db.refused(op("VACACION", "2026-03-02", "12500")))
            // Severance counts from the hire date; a vacation cycle starts on or after it.
            assertTrue(db.refused(op("INDEMNIZACION", "2026-03-03", "NULL"))!!.contains("hire date"))
            assertNull(db.refused(op("INDEMNIZACION", "2026-03-02", "NULL")))
            assertTrue(db.refused(op("VACACION", "2025-03-02", "1000"))!!.contains("hire date"))
            // The creator is the recorder.
            val forged =
                op("BONO14", "2025-07-01", "NULL").replace(
                    "'${co.recorder}', now(), '${co.recorder}')",
                    "'${co.recorder}', now(), '${co.approver}')",
                )
            assertTrue(db.refused(forged)!!.contains("recorded by its creator"))
            // A negative amount, nothing deleted, nothing truncated.
            assertTrue(db.refused(op("BONO14", "2025-07-01", "NULL").replace("100000", "-1"))!!.contains("amount_ck"))
            assertTrue(db.refused("DELETE FROM payroll_benefit_opening WHERE tenant_id = '${co.tenant}'")!!.isNotBlank())
            assertTrue(db.refused("TRUNCATE payroll_benefit_opening")!!.isNotBlank())
        }
    }

    @Test
    fun `P4 db - an application is approved by another, paid by a third, voided by a fourth and never skips a step`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = application(db, co)
            assertTrue(approveApplication(db, id, co.recorder)!!.contains("approver_ck"), "the approver is not the requester")
            assertTrue(rejectApplication(db, id, co.recorder, "No procede")!!.contains("rejecter_ck"))
            assertTrue(pay(db, co, id, co.payer, co.bank)!!.contains("is not a transition"), "PENDIENTE does not jump to PAGADA")
            assertTrue(db.refused(update("payroll_benefit_application", id, "status = 'ANULADA'"))!!.contains("is not a transition"))
            assertNull(approveApplication(db, id, co.approver))
            // The payer is neither of the two.
            assertTrue(pay(db, co, id, co.recorder, co.bank)!!.contains("payer_ck"), "the payer is not the requester")
            assertTrue(pay(db, co, id, co.approver, co.bank)!!.contains("payer_ck"), "the payer is not the approver")
            assertTrue(pay(db, co, id, co.payer, co.idleBank)!!.contains("active bank account"), "an inactive account pays nothing")
            assertTrue(
                approveApplication(db, id, co.payer)!!.contains("is not a transition"),
                "an authorised application is not approved twice",
            )
            assertNull(pay(db, co, id, co.payer, co.bank))
            assertTrue(
                db.refused(update("payroll_benefit_application", id, "amount = 1", audit = false))!!.isNotBlank(),
                "a paid row is frozen",
            )
            val frozen =
                db.refused(
                    update(
                        "payroll_benefit_application",
                        id,
                        "status = 'ANULADA', amount = 1, voided_by = '${co.approver}', voided_at = now(), void_reason = 'Error', " +
                            "updated_by = '${co.approver}'",
                    ),
                )
            assertTrue(frozen!!.contains("only the columns of its transition"), "a void moves nothing but its own columns: $frozen")
            // The voider is not the payer; the requester and the approver may void it.
            assertTrue(voidApplication(db, id, co.payer)!!.contains("void_ck"), "whoever paid cannot void")
            assertNull(voidApplication(db, id, co.approver))
            // Nothing leaves ANULADA, and a void is not repeated or paid again.
            assertTrue(voidApplication(db, id, co.recorder)!!.contains("is not a transition"))
            assertTrue(pay(db, co, id, co.payer, co.bank)!!.contains("is not a transition"))
            assertEquals("ANULADA", db.strings("SELECT status FROM payroll_benefit_application WHERE id = '$id'").single())
        }
    }

    @Test
    fun `P4 db - a rejected application is final and carries its reason`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = application(db, co)
            assertTrue(
                db
                    .refused(
                        update(
                            "payroll_benefit_application",
                            id,
                            "status = 'RECHAZADA', rejected_by = '${co.approver}', rejected_at = now(), updated_by = '${co.approver}'",
                        ),
                    )!!
                    .contains("stage_ck"),
                "a rejection says why",
            )
            assertNull(rejectApplication(db, id, co.approver, "No procede"))
            assertTrue(approveApplication(db, id, co.payer)!!.contains("is not a transition"))
            assertTrue(db.refused("DELETE FROM payroll_benefit_application WHERE id = '$id'")!!.isNotBlank())
        }
    }

    @Test
    fun `P4 db - a paid application a run nets cannot be voided, and the netting follows its run`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = paidApplication(db, co)
            val bono = run(co, "BONO14", "CERRADA")
            val annulled = run(co, "AGUINALDO", "ANULADA")
            val draft = run(co, "AGUINALDO", "BORRADOR")
            val closed = run(co, "AGUINALDO", "CERRADA")
            assertTrue(net(db, id, bono)!!.contains("netted only by a closed 20h run of its own benefit"), "the benefit's own run")
            assertTrue(net(db, id, annulled)!!.contains("netted only by a closed"), "a voided run nets nothing")
            assertTrue(net(db, id, draft)!!.contains("netted only by a closed"), "a draft run nets nothing")
            assertTrue(
                net(db, id, run(co, "AGUINALDO", "CERRADA", year = 2027))!!.contains("its own benefit and cycle"),
                "the cycle's own run",
            )
            assertNull(net(db, id, closed))
            assertTrue(net(db, id, run(co, "AGUINALDO", "CERRADA"))!!.contains("netted by one run"), "cleared before another nets it")
            assertTrue(voidApplication(db, id, co.approver)!!.contains("a run nets this application"), "refused once a 20h run nets it")
            assertTrue(db.refused(update("payroll_benefit_application", id, "amount = 1, netted_run_id = NULL"))!!.isNotBlank())
            // The run is voided (the run first, then its netted applications): the netting is cleared, and then the application may be voided.
            assertTrue(net(db, id, null)!!.contains("cleared when its run is voided"), "not while the run stands")
            annul(closed)
            assertNull(net(db, id, null))
            assertNull(voidApplication(db, id, co.approver))
            assertEquals(1, count(db, "payroll_benefit_application WHERE id = '$id' AND netted_run_id IS NULL AND status = 'ANULADA'"))
        }
    }

    @Test
    fun `P4 db - a paid run's netting stays and a severance application is never netted`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = paidApplication(db, co)
            assertNull(net(db, id, run(co, "AGUINALDO", "PAGADA")))
            assertTrue(net(db, id, null)!!.contains("cleared when its run is voided"), "a paid run's netting stays")
            val severance = paidApplication(db, co, benefit = "INDEMNIZACION", cycle = "2026-03-02")
            assertTrue(net(db, severance, run(co, "AGUINALDO", "CERRADA"))!!.isNotBlank(), "no 20h run pays severance")
            assertTrue(net(db, severance, null)!!.isNotBlank(), "nothing to clear")
        }
    }

    @Test
    fun `P4 db - a transfer is paid to verified bank details only, a cheque needs none`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            val id = application(db, co)
            assertNull(approveApplication(db, id, co.approver))
            // The flag of the employee's partner record is cleared (a change of the bank details clears it).
            clearVerification(co)
            val refused = pay(db, co, id, co.payer, co.bank)
            assertTrue(refused!!.contains("no verified bank details"), "a transfer to unverified details is refused: $refused")
            assertEquals("AUTORIZADA", db.strings("SELECT status FROM payroll_benefit_application WHERE id = '$id'").single())
            // A cheque goes to anyone.
            assertNull(pay(db, co, id, co.payer, co.bank, kind = "CHEQUE", reference = "004521"))
            assertEquals("PAGADA", db.strings("SELECT status FROM payroll_benefit_application WHERE id = '$id'").single())
            // Verified details are paid a transfer (the other company's file is verified).
            val verified = company()
            val other = application(db, verified)
            assertNull(approveApplication(db, other, verified.approver))
            assertNull(pay(db, verified, other, verified.payer, verified.bank))
        }
    }

    private fun clearVerification(co: Company) {
        PostgresTestContainer.superuserConnection(url).use { owner ->
            owner.autoCommit = false
            owner.run("SET LOCAL session_replication_role = replica")
            owner.run(
                "UPDATE employee SET bank_verified = false, bank_verified_by = NULL, bank_verified_at = NULL WHERE id = '${co.partner}'",
            )
            owner.commit()
        }
    }

    @Test
    fun `P4 db - each table is isolated by tenant and the application role has the columns it needs`() {
        val one = company()
        val two = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            opening(db, one)
            opening(db, two)
            application(db, one)
            application(db, two)
        }
        DriverManager.getConnection(url, PostgresTestContainer.APP_USER, PostgresTestContainer.APP_PASSWORD).use { app ->
            app.autoCommit = false
            assertEquals(0, count(app, "payroll_benefit_opening"), "no tenant bound sees nothing")
            assertEquals(0, count(app, "payroll_benefit_application"))
            app.run("SELECT set_config('app.tenant_id', '${one.tenant}', true)")
            assertEquals(1, count(app, "payroll_benefit_opening"))
            assertEquals(1, count(app, "payroll_benefit_application"))
            assertEquals(0, count(app, "payroll_benefit_opening WHERE tenant_id = '${two.tenant}'"))
            assertEquals(0, count(app, "payroll_benefit_application WHERE tenant_id = '${two.tenant}'"))
            // Another tenant's rows cannot be written, nor can a column the use cases do not move, nor a row be deleted.
            assertTrue(app.refused(openingSql(two, UUID.randomUUID(), "BONO14", "2025-07-01", two.recorder, "NULL"))!!.isNotBlank())
            app.rollback()
            app.run("SELECT set_config('app.tenant_id', '${one.tenant}', true)")
            assertTrue(app.refused("UPDATE payroll_benefit_opening SET amount = 1")!!.contains("permission denied"))
            assertTrue(app.refused("UPDATE payroll_benefit_application SET amount = 1")!!.contains("permission denied"))
            assertTrue(
                app.refused("UPDATE payroll_benefit_application SET proposed_by = gen_random_uuid()")!!.contains("permission denied"),
            )
            assertTrue(app.refused("DELETE FROM payroll_benefit_opening")!!.contains("permission denied"))
            assertTrue(app.refused("DELETE FROM payroll_benefit_application")!!.contains("permission denied"))
            app.rollback()
            // What it does write: a new opening and a new application of its tenant, and the transitions' columns.
            app.run("SELECT set_config('app.tenant_id', '${one.tenant}', true)")
            app.run(openingSql(one, UUID.randomUUID(), "BONO14", "2025-07-01", one.recorder, "NULL"))
            app.run(applicationSql(one, UUID.randomUUID(), "BONO14", "2025-07-01", one.recorder))
            app.rollback()
        }
    }

    @Test
    fun `P4 db - the file's extra fields and the employer's IGSS number`() {
        val co = company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            assertEquals(
                listOf("address", "birth_date", "department", "gender", "licence_number", "nationality", "phone", "section"),
                db.strings(
                    "SELECT column_name FROM information_schema.columns WHERE table_name = 'payroll_employee' AND column_name IN " +
                        "('address', 'phone', 'department', 'section', 'licence_number', 'birth_date', 'gender', 'nationality') " +
                        "AND is_nullable = 'YES' ORDER BY column_name",
                ),
                "the eight columns, all nullable",
            )
            assertEquals(
                listOf("true"),
                db.strings(
                    "SELECT (bool_and(has_column_privilege('bba_app', 'payroll_employee', c, 'UPDATE')) AND " +
                        "bool_and(has_column_privilege('bba_app', 'payroll_employee', c, 'INSERT')) AND " +
                        "has_column_privilege('bba_app', 'payroll_settings', 'employer_igss_number', 'UPDATE') AND " +
                        "has_column_privilege('bba_app', 'payroll_settings', 'employer_igss_number', 'INSERT'))::text " +
                        "FROM unnest(ARRAY['address', 'phone', 'department', 'section', 'licence_number', 'birth_date', 'gender', " +
                        "'nationality']) AS c",
                ),
                "the application role writes them",
            )
            val file = "WHERE id = '${co.file}'"
            assertNull(
                db.refused(
                    "UPDATE payroll_employee SET address = 'Calle demo 1', phone = '2200 0001', department = 'Operaciones', " +
                        "section = 'A', " +
                        "licence_number = 'L-1', birth_date = DATE '1990-05-14', gender = 'Masculino', nationality = 'Guatemalteca', " +
                        "version = version + 1 $file",
                ),
            )
            assertTrue(db.refused("UPDATE payroll_employee SET address = ' x', version = version + 1 $file")!!.contains("address_ck"))
            assertTrue(db.refused("UPDATE payroll_employee SET phone = '', version = version + 1 $file")!!.contains("phone_ck"))
            assertTrue(
                db.refused("UPDATE payroll_employee SET gender = repeat('x', 21), version = version + 1 $file")!!.contains("gender_ck"),
            )
            assertTrue(
                db
                    .refused(
                        "UPDATE payroll_employee SET birth_date = DATE '2026-03-02', version = version + 1 $file",
                    )!!
                    .contains("birth_hire_ck"),
                "born before the hire",
            )
            assertTrue(
                db
                    .refused(
                        "UPDATE payroll_employee SET birth_date = DATE '1800-01-01', version = version + 1 $file",
                    )!!
                    .contains("birth_ck"),
            )
            val settings =
                "INSERT INTO payroll_settings (id, tenant_id, hour_divisor, aguinaldo_bp, bono14_bp, severance_bp, vacation_bp, " +
                    "default_frequency, employer_igss_number) VALUES (gen_random_uuid(), '${co.tenant}', 240, 833, 833, 972, 417, 'MENSUAL', "
            assertTrue(db.refused(settings + "'12 34')")!!.contains("employer_igss_ck"))
            assertNull(db.refused(settings + "'1234567')"))
        }
    }

    // ---- fixtures ------------------------------------------------------------------------------------------------------------------

    /** A tenant with one active file hired on [hire] and two bank accounts, one inactive, written without guards or foreign keys. */
    private fun company(hire: String = "2026-03-02"): Company {
        val c = Company()
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            db.run("INSERT INTO tenant (id, name) VALUES ('${c.tenant}', 'Prueba P4')")
            db.run(
                "INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, " +
                    "work_centre, activity, branch_id, status, created_by) VALUES ('${c.file}', '${c.tenant}', '${c.partner}', " +
                    "'T-0001', 'SALARIO_FIJO', 'MENSUAL', 'Analista', DATE '$hire', 'CE1', 'NO_AGRICOLA', " +
                    "'${UUID.randomUUID()}', 'ACTIVO', " +
                    "'${c.recorder}')",
            )
            db.run(
                "INSERT INTO employee (id, tenant_id, code, name, cui, status, bank_name, bank_account_type, bank_account_number, " +
                    "bank_details_set_by, bank_details_set_at, bank_verified, bank_verified_by, bank_verified_at) VALUES " +
                    "('${c.partner}', '${c.tenant}', 'EMP-2026-000001', 'Colaborador demo', '3900000000001', 'ACTIVO', 'Banco Demo', " +
                    "'MONETARIA', '00123456', '${c.recorder}', now(), true, '${c.approver}', now())",
            )
            for (role in listOf("PROVISION_AGUINALDO", "PROVISION_BONO14", "PROVISION_SEVERANCE")) {
                db.run("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', '$role', '${UUID.randomUUID()}')")
            }
            for ((bank, active) in listOf(c.bank to true, c.idleBank to false)) {
                db.run(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                        "VALUES ('$bank', '${c.tenant}', 'Cuenta $active', 'Banco Demo', 'MONETARIA', '${bank.toString().filter {
                            it
                                .isDigit()
                        }.take(
                            10,
                        ).ifEmpty { "1" }}', " +
                        "'${UUID.randomUUID()}', $active)",
                )
            }
            db.commit()
        }
        return c
    }

    /** A run of [kind] in [status], written as the schema holds one in that status, without guards or foreign keys. */
    private fun run(
        co: Company,
        kind: String,
        status: String,
        year: Int = 2026,
    ): UUID {
        val id = UUID.randomUUID()
        val part = if (kind == "AGUINALDO") "'FULL'" else "NULL"
        val end = if (kind == "AGUINALDO") "$year-11-30" else "$year-06-30"
        val round = "'${UUID.randomUUID()}'"
        val user = co.recorder
        val live = status != "BORRADOR"
        val approved = status in listOf("APROBADA", "CERRADA", "PAGADA", "ANULADA")
        val closed = status in listOf("CERRADA", "PAGADA", "ANULADA")
        val columns = StringBuilder("id, tenant_id, number, period_id, period_end, kind, aguinaldo_part, frequency, status, prepared_by, ")
        val values =
            StringBuilder(
                "'$id', '${co.tenant}', 'NOM-$year-${(100000..999999).random()}', '${UUID.randomUUID()}', DATE '$end', '$kind', $part, 'MENSUAL', '$status', '$user', ",
            )
        columns.append("validated_by, validated_at, ")
        values.append("'$user', now(), ")
        if (live) {
            columns.append("submitted_by, round_id, ")
            values.append("'$user', $round, ")
        }
        if (live && status != "EN_REVISION") {
            columns.append("reviewed_by, reviewed_at, ")
            values.append("'${co.approver}', now(), ")
        }
        if (approved) {
            columns.append("approved_by, approved_at, ")
            values.append("'${co.payer}', now(), ")
        }
        if (closed) {
            columns.append("closed_by, closed_at, entry_id, ")
            values.append("'${co.recorder}', now(), '${UUID.randomUUID()}', ")
        }
        if (status == "ANULADA") {
            columns.append("void_reason, voided_at, voided_by, ")
            values.append("'Error', now(), '${co.approver}', ")
        }
        val sql =
            "INSERT INTO payroll_run (${columns}gross, deductions, net, employer_cost, provisions, " +
                "employee_count, line_count, created_by) " +
                "VALUES (${values}100, 0, 100, 0, 0, 1, 1, '$user')"
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            db.run(sql)
            db.commit()
        }
        return id
    }

    /** The void of a closed run, as the run's own guard leaves it (no guard here: the run is a fixture). */
    private fun annul(run: UUID) {
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            db.run(
                "UPDATE payroll_run SET status = 'ANULADA', void_reason = 'Error', voided_at = now(), voided_by = prepared_by WHERE id = '$run'",
            )
            db.commit()
        }
    }

    private fun openingSql(
        co: Company,
        id: UUID,
        benefit: String,
        cycle: String,
        by: UUID,
        days: String,
    ) = "INSERT INTO payroll_benefit_opening (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, days, reference, status, " +
        "recorded_by, created_at, created_by) VALUES ('$id', '${co.tenant}', '${co.file}', '$benefit', DATE '$cycle', 100000, $days, " +
        "'Saldo inicial', 'PENDIENTE', '$by', now(), '$by')"

    private fun opening(
        db: Connection,
        co: Company,
        cycle: String = "2025-12-01",
    ): UUID {
        val id = UUID.randomUUID()
        db.run(openingSql(co, id, "AGUINALDO", cycle, co.recorder, "NULL"))
        return id
    }

    private fun approveOpening(
        db: Connection,
        id: UUID,
        by: UUID,
    ) = db.refused(
        update("payroll_benefit_opening", id, "status = 'APROBADO', resolved_by = '$by', resolved_at = now(), updated_by = '$by'"),
    )

    private fun rejectOpening(
        db: Connection,
        id: UUID,
        by: UUID,
    ) = db.refused(
        update(
            "payroll_benefit_opening",
            id,
            "status = 'RECHAZADO', resolved_by = '$by', resolved_at = now(), reject_reason = 'No procede', updated_by = '$by'",
        ),
    )

    private fun applicationSql(
        co: Company,
        id: UUID,
        benefit: String,
        cycle: String,
        by: UUID,
    ) = "INSERT INTO payroll_benefit_application (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, application_date, " +
        "reference, status, proposed_by, created_at, created_by) VALUES ('$id', '${co.tenant}', '${co.file}', '$benefit', DATE '$cycle', " +
        "50000, DATE '2026-12-10', 'Solicitud demo', 'PENDIENTE', '$by', now(), '$by')"

    private fun application(
        db: Connection,
        co: Company,
        benefit: String = "AGUINALDO",
        cycle: String = "2025-12-01",
    ): UUID {
        val id = UUID.randomUUID()
        db.run(applicationSql(co, id, benefit, cycle, co.recorder))
        return id
    }

    private fun approveApplication(
        db: Connection,
        id: UUID,
        by: UUID,
    ) = db.refused(
        update(
            "payroll_benefit_application",
            id,
            "status = 'AUTORIZADA', approved_by = '$by', approved_at = now(), updated_by = '$by'",
        ),
    )

    private fun rejectApplication(
        db: Connection,
        id: UUID,
        by: UUID,
        reason: String,
    ) = db.refused(
        update(
            "payroll_benefit_application",
            id,
            "status = 'RECHAZADA', rejected_by = '$by', rejected_at = now(), reject_reason = '$reason', updated_by = '$by'",
        ),
    )

    /** The payment of an AUTORIZADA application by [by] from [bank], with the entry that posted it (a fixture row, no agreement here). */
    private fun pay(
        db: Connection,
        co: Company,
        id: UUID,
        by: UUID,
        bank: UUID,
        kind: String = "TRANSFERENCIA",
        reference: String = "TRF-0001",
    ): String? {
        val entry = id
        entry(co, entry, id, bank)
        val refused =
            db.refused(
                update(
                    "payroll_benefit_application",
                    id,
                    "status = 'PAGADA', paid_by = '$by', paid_at = now(), bank_account_id = '$bank', payment_kind = '$kind', " +
                        "payment_reference = '$reference', payment_date = DATE '2026-12-11', entry_id = '$entry', updated_by = '$by'",
                ),
            )
        // A refused payment leaves no entry naming the application (the ledger posts and the application follows in one transaction).
        if (refused != null) dropEntry(entry)
        return refused
    }

    private fun dropEntry(id: UUID) {
        PostgresTestContainer.superuserConnection(url).use { owner ->
            owner.autoCommit = false
            owner.run("SET LOCAL session_replication_role = replica")
            owner.run("DELETE FROM journal_entry_line WHERE entry_id = '$id'")
            owner.run("DELETE FROM journal_entry WHERE id = '$id'")
            owner.commit()
        }
    }

    private fun paidApplication(
        db: Connection,
        co: Company,
        benefit: String = "AGUINALDO",
        cycle: String = "2025-12-01",
    ): UUID {
        val id = application(db, co, benefit, cycle)
        assertNull(approveApplication(db, id, co.approver))
        assertNull(pay(db, co, id, co.payer, co.bank))
        return id
    }

    /** The void of a paid application: its entry is voided first, as the ledger does, then the application follows (the agreement). */
    private fun voidApplication(
        db: Connection,
        id: UUID,
        by: UUID,
    ): String? {
        PostgresTestContainer.superuserConnection(url).use { owner ->
            owner.autoCommit = false
            owner.run("SET LOCAL session_replication_role = replica")
            owner.run(
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'Error', reversed_by = '${UUID.randomUUID()}' " +
                    "WHERE id = (SELECT entry_id FROM payroll_benefit_application WHERE id = '$id')",
            )
            owner.commit()
        }
        val refused =
            db.refused(
                update(
                    "payroll_benefit_application",
                    id,
                    "status = 'ANULADA', voided_by = '$by', voided_at = now(), void_reason = 'Error', updated_by = '$by'",
                ),
            )
        if (refused != null) {
            PostgresTestContainer.superuserConnection(url).use { owner ->
                owner.autoCommit = false
                owner.run("SET LOCAL session_replication_role = replica")
                owner.run(
                    "UPDATE journal_entry SET status = 'POSTED', void_reason = NULL, reversed_by = NULL " +
                        "WHERE id = (SELECT entry_id FROM payroll_benefit_application " +
                        "WHERE id = '$id' AND status = 'PAGADA')",
                )
                owner.commit()
            }
        }
        return refused
    }

    private fun net(
        db: Connection,
        id: UUID,
        run: UUID?,
    ) = db.refused(update("payroll_benefit_application", id, "netted_run_id = ${run?.let { "'$it'" } ?: "NULL"}"))

    /**
     * The entry of an application's payment, as the ledger holds one: its row and its two lines (the bank's credit and the provision's
     * debit on the file's branch), the agreement of `V20261214550200__prl_benefit_posting` that the application's commit proves.
     */
    private fun entry(
        co: Company,
        id: UUID,
        document: UUID,
        bank: UUID = co.bank,
    ) {
        PostgresTestContainer.superuserConnection(url).use { db ->
            db.autoCommit = false
            db.run("SET LOCAL session_replication_role = replica")
            db.run(
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, " +
                    "total, " +
                    "line_count, created_at, created_by, updated_at, updated_by, document_type, document_id, document_purpose, " +
                    "document_date, posting_seq) " +
                    "VALUES ('$id', '${co.tenant}', 'EG-2026-${(100000..999999).random()}', 'EG', 'PAYROLL', DATE '2026-12-11', " +
                    "'${UUID.randomUUID()}', 'Pago de prestacion', 'POSTED', 'GTQ', 50000, 2, now(), '${co.payer}', now(), " +
                    "'${co.payer}', " +
                    "'PAYROLL_BENEFIT_PAYMENT', '$document', 'MAIN', DATE '2026-12-11', ${(1..900000).random()}) ON CONFLICT DO NOTHING",
            )
            db.run(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, branch_id, entry_date, " +
                    "period_id, entry_number, posting_seq) " +
                    "SELECT '${co.tenant}', '$id', 1, s.account_id, 50000, 0, f.branch_id, e.entry_date, e.period_id, e.number, " +
                    "e.posting_seq FROM payroll_benefit_application a " +
                    "JOIN journal_entry e ON e.id = '$id' " +
                    "JOIN payroll_employee f ON f.tenant_id = a.tenant_id AND f.id = a.payroll_employee_id " +
                    "JOIN system_account s ON s.tenant_id = a.tenant_id AND s.role = CASE a.benefit WHEN 'AGUINALDO' THEN " +
                    "'PROVISION_AGUINALDO' WHEN 'BONO14' THEN 'PROVISION_BONO14' ELSE 'PROVISION_SEVERANCE' END " +
                    "WHERE a.id = '$document' ON CONFLICT DO NOTHING",
            )
            db.run(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, " +
                    "entry_number, posting_seq) " +
                    "SELECT '${co.tenant}', '$id', 2, b.ledger_account_id, 0, 50000, e.entry_date, e.period_id, e.number, " +
                    "e.posting_seq FROM bank_account b JOIN journal_entry e ON e.id = '$id' " +
                    "WHERE b.id = '$bank' ON CONFLICT DO NOTHING",
            )
            db.commit()
        }
    }

    /** The statement `UPDATE [table] SET [set], version = version + 1 WHERE id = [id]`, with the audit columns unless [audit] is false. */
    private fun update(
        table: String,
        id: UUID,
        set: String,
        audit: Boolean = true,
    ) = "UPDATE $table SET $set" + (if (audit) ", updated_at = now()" else "") + ", version = version + 1 WHERE id = '$id'"

    // ---- plumbing ------------------------------------------------------------------------------------------------------------------

    private fun sqlState(
        db: Connection,
        sql: String,
    ): String? =
        try {
            db.run(sql)
            null
        } catch (e: java.sql.SQLException) {
            e.sqlState
        }

    private fun count(
        db: Connection,
        from: String,
    ) = db.strings("SELECT count(*) FROM $from").single().toInt()

    /** The text of the refusal, or null when the statement went through. The connection stays usable (a savepoint per statement). */
    private fun Connection.refused(sql: String): String? {
        val savepoint = if (autoCommit) null else setSavepoint()
        return try {
            run(sql)
            null
        } catch (e: java.sql.SQLException) {
            if (savepoint != null) rollback(savepoint)
            assertNotNull(e.message)
            e.message
        }
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }

    private companion object {
        /** One scratch database migrated whole (every version, the new one included) for the class. */
        val url: String by lazy {
            val scratch = PostgresTestContainer.scratchDatabase("bba_p4_benefits_${UUID.randomUUID().toString().replace("-", "").take(12)}")
            PostgresTestContainer.migrate(scratch)
            scratch
        }
    }
}
