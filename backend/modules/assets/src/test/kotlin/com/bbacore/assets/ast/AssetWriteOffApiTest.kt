package com.bbacore.assets.ast

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 19b stage 2: an asset's write-off, requested, approved by another holder (its entry `BAJ`, the asset `BAJA`) and voided by
 * another person than its requester (UC-AST-011, UC-AST-013, UC-AST-015; BR-AST-015, BR-AST-018, BR-AST-011, BR-AST-013), on the
 * clock of 2026-06-15 with 2026 open.
 */
class AssetWriteOffApiTest : AbstractApiTest() {
    private val movements = "/api/v1/fixed-asset-movements"
    private val runs = "/api/v1/depreciation-runs"

    @BeforeEach
    fun midJune() {
        clock.setTo(Instant.parse("2026-06-15T18:00:00Z"))
    }

    /** An [AssetCompany] with 2026 open, the role ASSET_WRITE_OFF on 613010106, a requester, an approver and a run generator. */
    private inner class WriteOffs(
        role: Boolean = true,
    ) {
        val c = AssetCompany { tenant, perms -> signedIn(tenant, *perms) }
        val tenant: UUID get() = c.tenant
        val requester: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val approver: TestClient = signedIn(c.tenant, ASSET_READ, ASSET_MOVE)
        val runner: TestClient = signedIn(c.tenant, ASSET_READ, DEP_POST, DEP_VOID)

        init {
            LedgerSeed.openYear(c.tenant, 2026)
            if (role) {
                c.owner(
                    "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', 'ASSET_WRITE_OFF', " +
                        "'${c.chart.getValue("613010106")}')",
                )
            }
        }

        /** A COMP asset (cost 1 200 000, quota 33 330) whose opening amount covers through May 2026: June is its first month. */
        fun asset(
            accumulated: Long = 500_000,
            through: String? = "2026-05",
            businessLine: UUID? = null,
        ): UUID = c.asset(cost = 1_200_000, accumulated = accumulated, through = through, businessLine = businessLine)

        fun generateJune(): UUID =
            UUID.fromString(runner.post(runs, """{"year":2026,"month":6}""", key()).andExpect(status().isCreated).read("$.id"))

        fun writeOff(
            asset: UUID,
            cause: String = "INSERVIBLE",
            occurredOn: String = "2026-06-10",
            evidence: String? = null,
            by: TestClient = requester,
        ): ResultActions =
            by.post(
                movements,
                """{"assetId":"$asset","kind":"BAJA","reason":"Equipo dañado sin reparación","cause":"$cause",""" +
                    """"occurredOn":"$occurredOn"""" + (evidence?.let { ""","evidenceReference":"$it"""" } ?: "") + "}",
                key(),
            )

        fun requested(asset: UUID): String = writeOff(asset).andExpect(status().isCreated).read("$.id")

        fun approve(
            id: String,
            version: Int = 1,
            by: TestClient = approver,
        ): ResultActions = by.post("$movements/$id/approve", "", mapOf("If-Match" to "\"$version\""))

        fun void(
            id: String,
            version: Int = 2,
            by: TestClient = approver,
        ): ResultActions = by.post("$movements/$id/void", """{"reason":"Se encontró el equipo"}""", mapOf("If-Match" to "\"$version\""))

        fun approved(asset: UUID): String {
            val id = requested(asset)
            approve(id).andExpect(status().isOk)
            return id
        }

        fun query(
            sql: String,
            vararg params: Any?,
        ) = TestTenants.query(c.tenant, sql, *params)

        /** The entry's lines of movement [id]: account code, debit, credit, branch, cost centre, business line, in line order. */
        fun entryLines(id: String) =
            query(
                "SELECT a.code, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id FROM fixed_asset_movement m " +
                    "JOIN journal_entry_line l ON l.tenant_id = m.tenant_id AND l.entry_id = m.entry_id " +
                    "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id WHERE m.id = ? ORDER BY l.line_no",
                UUID.fromString(id),
            )
    }

    // ---- UC-AST-011 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-011-12 a write-off requested`() {
        val w = WriteOffs()
        val id = w.asset()
        w
            .writeOff(id, cause = "ROBO", evidence = "Denuncia MP-2026-0456")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.kind").value("BAJA"))
            .andExpect(jsonPath("$.status").value("PENDIENTE"))
            .andExpect(jsonPath("$.to").value(nullValue()))
            .andExpect(jsonPath("$.from.branch.code").value("0101"))
            .andExpect(jsonPath("$.writeOff.cause").value("ROBO"))
            .andExpect(jsonPath("$.writeOff.occurredOn").value("2026-06-10"))
            .andExpect(jsonPath("$.writeOff.evidenceReference").value("Denuncia MP-2026-0456"))
            .andExpect(jsonPath("$.writeOff.cost").value(nullValue()))
            .andExpect(jsonPath("$.writeOff.entry").value(nullValue()))
            .andExpect(jsonPath("$.mayVoid").value(false))
        assertEquals("ACTIVO", w.c.row(id, "status")["status"])
        val events = auditEvents(w.tenant, "fixed_asset_movement.request")
        assertTrue(events.single().after!!.contains("\"cause\": \"ROBO\""), events.single().after)
    }

    @Test
    fun `TC-AST-011-13 a write-off's validation`() {
        val w = WriteOffs()
        val id = w.asset()
        val base = """{"assetId":"$id","kind":"BAJA","reason":"x""""
        listOf(
            """$base,"occurredOn":"2026-06-10"}""" to ("cause" to "REQUIRED"),
            """$base,"cause":"VENDIDO","occurredOn":"2026-06-10"}""" to ("cause" to "NOT_ALLOWED_VALUE"),
            """$base,"cause":"OTRO"}""" to ("occurredOn" to "REQUIRED"),
            """$base,"cause":"ROBO","occurredOn":"2026-06-10"}""" to ("evidenceReference" to "REQUIRED"),
            """$base,"cause":"EXTRAVIO","occurredOn":"2026-06-10","evidenceReference":"  "}""" to ("evidenceReference" to "REQUIRED"),
            """$base,"cause":"OTRO","occurredOn":"2026-06-10","toBranchId":"${w.c.b2}"}""" to ("toBranchId" to "UNKNOWN_FIELD"),
            """{"assetId":"$id","kind":"TRASLADO","reason":"x","toBranchId":"${w.c.b2}","toCostCenterId":"${w.c.cc03}",""" +
                """"cause":"OTRO"}""" to ("cause" to "UNKNOWN_FIELD"),
            // E10 (BR-AST-015): not after the day it is requested.
            """$base,"cause":"OTRO","occurredOn":"2026-06-16"}""" to ("occurredOn" to "OUT_OF_RANGE"),
        ).forEach { (body, error) ->
            w.requester
                .post(movements, body, key())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[?(@.field == '${error.first}')].code", hasItem(error.second)))
        }
        assertEquals(0, w.query("SELECT id FROM fixed_asset_movement").size)
        // An evidence reference with any other cause is kept.
        w.writeOff(id, cause = "INSERVIBLE", evidence = "Acta 12").andExpect(status().isCreated)
    }

    // ---- UC-AST-013 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-013-09 a write-off approved posts its entry and sets the asset BAJA`() {
        val w = WriteOffs()
        val id = w.asset(businessLine = w.c.line01)
        w.generateJune()
        val movement = w.requested(id)
        w
            .approve(movement)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("APROBADO"))
            .andExpect(jsonPath("$.effectiveDate").value("2026-06-15"))
            .andExpect(jsonPath("$.writeOff.cost").value(1_200_000))
            .andExpect(jsonPath("$.writeOff.accumulated").value(533_330))
            .andExpect(jsonPath("$.writeOff.bookValue").value(666_670))
            .andExpect(jsonPath("$.writeOff.entry.number").value("BAJ-2026-000001"))
            .andExpect(jsonPath("$.writeOff.entry.status").value("POSTED"))
            .andExpect(jsonPath("$.mayVoid").value(true))
        // BR-AST-015: the accumulated depreciation and the loss debited, the asset's cost credited, with the asset's dimensions.
        val lines = w.entryLines(movement)
        assertEquals(listOf("121010187", "613010106", "121010103"), lines.map { it["code"] })
        assertEquals(listOf(533_330L, 666_670L, 0L), lines.map { (it["debit"] as Number).toLong() })
        assertEquals(listOf(0L, 0L, 1_200_000L), lines.map { (it["credit"] as Number).toLong() })
        assertTrue(lines.all { it["branch_id"] == w.c.b1 && it["cost_center_id"] == w.c.cc01 && it["business_line_id"] == w.c.line01 })
        val entry =
            w
                .query(
                    "SELECT e.origin, e.type, e.entry_date, e.reference, e.document_type FROM journal_entry e " +
                        "JOIN fixed_asset_movement m ON m.entry_id = e.id WHERE m.id = ?",
                    UUID.fromString(movement),
                ).single()
        assertEquals(listOf("ASSETS", "BAJ", "2026-06-15", "MAF-2026-000001", "FIXED_ASSET_MOVEMENT"), entry.values.map { it.toString() })
        val asset = w.c.row(id, "status, disposed_on, last_movement_id")
        assertEquals("BAJA", asset["status"])
        assertEquals("2026-06-15", asset["disposed_on"].toString())
        assertEquals(UUID.fromString(movement), asset["last_movement_id"])
        w.c.admin
            .get("/api/v1/fixed-assets/$id")
            .andExpect(jsonPath("$.status").value("BAJA"))
            .andExpect(jsonPath("$.disposedOn").value("2026-06-15"))
            .andExpect(jsonPath("$.movements[0].writeOff.entry.number").value("BAJ-2026-000001"))
        w.c.admin
            .get("/api/v1/fixed-assets", "status" to "BAJA")
            .andExpect(jsonPath("$.items[*].code", contains("AF-2026-000001")))
            .andExpect(jsonPath("$.items[0].disposedOn").value("2026-06-15"))
        val event = auditEvents(w.tenant, "fixed_asset_movement.approve").single()
        assertEquals("WARNING", event.severity)
        assertTrue(event.after!!.contains("\"bookValue\": 666670"), event.after)
        // A BAJA asset is never depreciated again, nor changed (UC-AST-005 E4), nor moved (UC-AST-011 E4).
        w.c.admin
            .patch("/api/v1/fixed-assets/$id", """{"description":"Otro"}""", "\"2\"")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("BAJA"))
        w.writeOff(id).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("AST_ASSET_STATUS_INVALID"))
    }

    @Test
    fun `TC-AST-013-10 a fully depreciated asset's write-off has no loss line and needs no role`() {
        val w = WriteOffs(role = false)
        val id = w.asset(accumulated = 1_200_000, through = "2026-03")
        val movement = w.approved(id)
        val lines = w.entryLines(movement)
        assertEquals(listOf("121010187", "121010103"), lines.map { it["code"] })
        assertEquals(listOf(1_200_000L, 0L), lines.map { (it["debit"] as Number).toLong() })
        assertEquals("BAJA", w.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-013-11 a write-off's refusals`() {
        // E8 (BR-AST-018): June still waits for the asset's depreciation.
        val w = WriteOffs()
        val id = w.asset()
        val movement = w.requested(id)
        w
            .approve(movement)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_DEPRECIATION_INCOMPLETE"))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(6))
        // A month closed without it does not hold the asset (its quota is lost, decision 7 of the 19 list): May waits, closed.
        val may = WriteOffs()
        val late = may.asset(through = "2026-04")
        may.c.closeMonth(2026, 5)
        may.generateJune()
        may.approve(may.requested(late)).andExpect(status().isOk)
        // E5: the requester does not approve it.
        w
            .approve(movement, by = w.requester)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
        // E9: the role names no account and the book value is above 0.
        val bare = WriteOffs(role = false)
        val other = bare.asset()
        bare.generateJune()
        bare
            .approve(bare.requested(other))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("AST_SYSTEM_ACCOUNT_MISSING"))
            .andExpect(jsonPath("$.params.role").value("ASSET_WRITE_OFF"))
        assertEquals("ACTIVO", bare.c.row(other, "status")["status"])
        assertEquals(0, bare.query("SELECT id FROM journal_entry WHERE type = 'BAJ'").size)
    }

    @Test
    fun `TC-AST-013-13 the current month not yet opened still waits`() {
        val w = WriteOffs()
        val id = w.asset()
        // Slice 13a: June still FUTURE (the nightly job has not opened it); the write-off's own posting would open it undepreciated.
        w.c.owner(
            "ALTER TABLE accounting_period DISABLE TRIGGER USER",
            "UPDATE accounting_period SET status = 'FUTURE', version = version + 1 WHERE year = 2026 AND month >= 6",
            "ALTER TABLE accounting_period ENABLE TRIGGER USER",
        )
        val movement = w.requested(id)
        w
            .approve(movement)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_DEPRECIATION_INCOMPLETE"))
            .andExpect(jsonPath("$.params.month").value(6))
        w.generateJune()
        w.approve(movement).andExpect(status().isOk)
    }

    // ---- UC-AST-015 --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-015-01 an approved write-off voided by another person`() {
        val w = WriteOffs()
        val id = w.asset()
        val run = w.generateJune()
        val movement = w.approved(id)
        // BR-AST-011 as revised: the June run is not voided while its asset is BAJA (by another person than its generator).
        val signer = signedIn(w.tenant, ASSET_READ, DEP_VOID)
        signer
            .post("$runs/$run/void", """{"reason":"Clase equivocada"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DISPOSED"))
            .andExpect(jsonPath("$.params.code").value("AF-2026-000001"))
        // The list says so before the click (UC-AST-008, final pass): not voidable, and the asset that blocks it.
        signer
            .get(runs)
            .andExpect(jsonPath("$.items[0].voidable").value(false))
            .andExpect(jsonPath("$.items[0].disposedAsset").value("AF-2026-000001"))
            .andExpect(jsonPath("$.items[0].blockingMonth").doesNotExist())
        val voider = signedIn(w.tenant, ASSET_READ, ASSET_MOVE)
        w
            .void(movement, by = voider)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ANULADO"))
            .andExpect(jsonPath("$.voidReason").value("Se encontró el equipo"))
            .andExpect(jsonPath("$.writeOff.entry.status").value("VOIDED"))
            .andExpect(jsonPath("$.writeOff.entry.reversalNumber").value("RV-2026-000001"))
            .andExpect(jsonPath("$.mayVoid").value(false))
        val asset = w.c.row(id, "status, disposed_on, last_movement_id")
        assertEquals("ACTIVO", asset["status"])
        assertEquals(null, asset["disposed_on"])
        assertEquals(UUID.fromString(movement), asset["last_movement_id"])
        assertEquals("WARNING", auditEvents(w.tenant, "fixed_asset_movement.void").single().severity)
        // UC-AST-012: the history's filters by the new kind and status.
        w.approver
            .get(movements, "kind" to "BAJA", "status" to "ANULADO")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[*].id", contains(movement)))
        w.approver
            .get(movements, "kind" to "TRASLADO")
            .andExpect(jsonPath("$.items.length()").value(0))
        // Then the run voids, and the asset may be written off again.
        signer.post("$runs/$run/void", """{"reason":"Clase equivocada"}""", mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        w.generateJune()
        w.approve(w.requested(id)).andExpect(status().isOk)
        assertEquals("BAJA", w.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-015-02 a void's refusals`() {
        val w = WriteOffs()
        val id = w.asset()
        w.generateJune()
        val movement = w.approved(id)
        // E4 (BR-APR-007): its requester does not void it.
        w
            .void(movement, by = w.requester)
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("JRN_VOID_BY_AUTHOR"))
            .andExpect(jsonPath("$.params.document").value("FIXED_ASSET_MOVEMENT"))
        // E3: the version read.
        w.void(movement, version = 1).andExpect(status().isPreconditionFailed)
        // A reader without fixed_asset.move.
        signedIn(w.tenant, ASSET_READ)
            .post("$movements/$movement/void", """{"reason":"x"}""", mapOf("If-Match" to "\"2\""))
            .andExpect(status().isForbidden)
        w.approver
            .post("$movements/$movement/void", """{}""", mapOf("If-Match" to "\"2\""))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'reason')].code", hasItem("REQUIRED")))
        // E2: a pending movement, and an approved transfer, are not voided.
        val other = w.asset()
        val pending = w.requested(other)
        w
            .void(pending, version = 1)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
        w.approver.post("$movements/$pending/reject", """{"reason":"No"}""", mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        val transfer =
            w.requester
                .post(
                    movements,
                    """{"assetId":"$other","kind":"TRASLADO","reason":"x","toBranchId":"${w.c.b2}","toCostCenterId":"${w.c.cc03}"}""",
                    key(),
                ).read("$.id")
        w.approve(transfer).andExpect(status().isOk)
        w
            .void(transfer)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_MOVEMENT_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.kind").value("TRASLADO"))
        // E5 (BR-JRN-019): the write-off's month closed while it is the current month, so the reversal has no open month.
        w.c.closeMonth(2026, 6)
        w.void(movement).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("JRN_PERIOD_CLOSED"))
        assertEquals("BAJA", w.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-015-05 a write-off is not voided while a later month's run skipped the asset`() {
        val w = WriteOffs()
        val id = w.asset()
        w.generateJune()
        val movement = w.approved(id)
        // July: another asset (first month July) is depreciated while this one is BAJA, so the July run skipped it.
        val other = w.asset(accumulated = 500_000, through = "2026-06")
        clock.setTo(Instant.parse("2026-07-15T18:00:00Z"))
        // New sessions: the earlier ones ended past their limits.
        val runner = signedIn(w.tenant, ASSET_READ, DEP_POST)
        val voider = signedIn(w.tenant, ASSET_READ, ASSET_MOVE)
        val july =
            UUID.fromString(
                runner
                    .post(runs, """{"year":2026,"month":7}""", key())
                    .andExpect(status().isCreated)
                    .read("$.id"),
            )
        assertEquals(listOf(other), w.query("SELECT asset_id FROM depreciation_line WHERE run_id = ?", july).map { it["asset_id"] })
        // E8 (BR-AST-019): refused, naming the latest such month and the asset; nothing changes.
        w
            .void(movement, by = voider)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_LATER_RUN_SKIPPED"))
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(7))
            .andExpect(jsonPath("$.params.code").value("AF-2026-000001"))
        assertEquals("BAJA", w.c.row(id, "status")["status"])
        assertEquals(
            "APROBADO",
            w.query("SELECT status FROM fixed_asset_movement WHERE id = ?", UUID.fromString(movement)).single()["status"],
        )
        // The July run is voided first (by another person than its generator); then the write-off's void goes through.
        signedIn(w.tenant, ASSET_READ, DEP_VOID)
            .post("$runs/$july/void", """{"reason":"Se corrige"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        w.void(movement, by = voider).andExpect(status().isOk)
        assertEquals("ACTIVO", w.c.row(id, "status")["status"])
        // The asset waits again for July, so its run can be generated.
        runner.post(runs, """{"year":2026,"month":7}""", key()).andExpect(status().isCreated)
    }

    @Test
    fun `TC-AST-015-06 an asset with nothing left to depreciate does not hold its write-off's void`() {
        val w = WriteOffs()
        // June's quota (33 330) is all that remains: 1 200 000 - 1 166 670. After June the asset is fully depreciated.
        val id = w.asset(accumulated = 1_166_670)
        w.generateJune()
        val movement = w.approved(id)
        w.asset(accumulated = 500_000, through = "2026-06")
        clock.setTo(Instant.parse("2026-07-15T18:00:00Z"))
        signedIn(w.tenant, ASSET_READ, DEP_POST).post(runs, """{"year":2026,"month":7}""", key()).andExpect(status().isCreated)
        w.void(movement, by = signedIn(w.tenant, ASSET_READ, ASSET_MOVE)).andExpect(status().isOk)
        assertEquals("ACTIVO", w.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-015-07 a later run of a month closed since does not hold the write-off's void`() {
        val w = WriteOffs()
        val id = w.asset()
        w.generateJune()
        val movement = w.approved(id)
        w.asset(accumulated = 500_000, through = "2026-06")
        clock.setTo(Instant.parse("2026-07-15T18:00:00Z"))
        signedIn(w.tenant, ASSET_READ, DEP_POST).post(runs, """{"year":2026,"month":7}""", key()).andExpect(status().isCreated)
        // July closed without the asset: its quota for July is lost (BR-AST-018), so the run cannot hold the void (BR-AST-019).
        w.c.closeMonth(2026, 7)
        w.void(movement, by = signedIn(w.tenant, ASSET_READ, ASSET_MOVE)).andExpect(status().isOk)
        assertEquals("ACTIVO", w.c.row(id, "status")["status"])
    }

    @Test
    fun `TC-AST-015-04 a write-off's void after its month is closed is reversed today`() {
        val w = WriteOffs()
        val id = w.asset()
        w.generateJune()
        val movement = w.approved(id)
        // A3 (BR-JRN-019, slice 13b): June closed, the void on 10 July reverses the entry in July; the entry keeps 15 June.
        w.c.closeMonth(2026, 6)
        clock.setTo(Instant.parse("2026-07-10T18:00:00Z"))
        val voider = signedIn(w.tenant, ASSET_READ, ASSET_MOVE) // a new session: the earlier ones ended past their limits
        w.void(movement, by = voider).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ANULADO"))
        val dates =
            w
                .query(
                    "SELECT e.entry_date AS original, e.document_date AS document, r.entry_date AS reversal FROM fixed_asset_movement m " +
                        "JOIN journal_entry e ON e.tenant_id = m.tenant_id AND e.id = m.entry_id " +
                        "JOIN journal_entry r ON r.tenant_id = e.tenant_id AND r.id = e.reversed_by WHERE m.id = ?",
                    UUID.fromString(movement),
                ).single()
        assertEquals(LocalDate.of(2026, 6, 15), (dates["original"] as java.sql.Date).toLocalDate())
        assertEquals(LocalDate.of(2026, 6, 15), (dates["document"] as java.sql.Date).toLocalDate())
        assertEquals(LocalDate.of(2026, 7, 10), (dates["reversal"] as java.sql.Date).toLocalDate())
        assertEquals("ACTIVO", w.c.row(id, "status")["status"])
    }

    // ---- UC-AST-010, UC-PAY-004 --------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-010-09 the book keeps a written-off asset until its date`() {
        val w = WriteOffs()
        w.asset()
        val id = w.asset()
        w.generateJune()
        w.approved(id)
        val reader = signedIn(w.tenant, ASSET_READ)
        reader
            .get("/api/v1/fixed-assets/book", "date" to "2026-06-14")
            .andExpect(jsonPath("$.classes[?(@.class.code == 'COMP')].assets[*].code", contains("AF-2026-000001", "AF-2026-000002")))
        reader
            .get("/api/v1/fixed-assets/book", "date" to "2026-06-15")
            .andExpect(jsonPath("$.classes[?(@.class.code == 'COMP')].assets[*].code", contains("AF-2026-000001")))
    }

    @Test
    fun `TC-PAY-004-20 an invoice whose asset is written off is not voided`() {
        val k = InvoiceCompany { tenant, perms -> signedIn(tenant, *perms) }
        k.c.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${k.tenant}', 'ASSET_WRITE_OFF', " +
                "'${k.c.chart.getValue("613010106")}')",
        )
        val invoice = k.invoice(listOf(k.assetLine(1, 560_000)), LocalDate.of(2026, 6, 10))
        val id = k.assetsOf(invoice).single()["id"] as UUID
        val comp = k.c.classes.getValue("COMP")
        k.c.admin
            .post(
                "/api/v1/fixed-assets/$id/complete",
                """{"classId":"$comp","branchId":"${k.c.b1}","costCenterId":"${k.c.cc06}","startMonth":"2026-07"}""",
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
        val requester = signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
        val movement =
            requester
                .post(
                    movements,
                    """{"assetId":"$id","kind":"BAJA","reason":"x","cause":"OTRO","occurredOn":"2026-06-12"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        signedIn(k.tenant, ASSET_READ, ASSET_MOVE)
            .post("$movements/$movement/approve", "", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        k
            .void(invoice)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AST_ASSET_DISPOSED"))
            .andExpect(jsonPath("$.params.code").value("AF-2026-000001"))
    }

    // ---- the database ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-AST-013-12 the database keeps a write-off, its asset and its entry in step`() {
        val w = WriteOffs()
        val id = w.asset()
        val other = w.asset()
        w.generateJune()
        val movement = w.approved(id)

        fun refused(
            fragment: String,
            vararg sql: String,
        ) {
            val error = TestTenants.ownerAttempt(w.tenant, "SET CONSTRAINTS ALL IMMEDIATE", *sql)
            assertNotNull(error, sql.joinToString())
            assertTrue(error!!.contains(fragment), "$fragment not in: $error")
        }
        val v = "version = version + 1"
        // An asset becomes BAJA only by an approved write-off, and a BAJA asset changes only back by its void.
        refused(
            "only by an approved write-off",
            "UPDATE fixed_asset SET status = 'BAJA', disposed_on = '2026-06-15', $v WHERE id = '$other'",
        )
        refused("changes only back to ACTIVO", "UPDATE fixed_asset SET description = 'x', $v WHERE id = '$id'")
        refused("changes only back to ACTIVO", "UPDATE fixed_asset SET status = 'ACTIVO', disposed_on = NULL, $v WHERE id = '$id'")
        // A void by its requester; one that changes the amounts; one without its entry's; one that leaves the asset BAJA; the entry
        // voided alone (the ledger's own guard first).
        val requester = w.c.idOf(w.requester)
        val voided = "status = 'ANULADO', void_reason = 'x', voided_at = now()"
        refused("does not void it", "UPDATE fixed_asset_movement SET $voided, voided_by = '$requester', $v WHERE id = '$movement'")
        val someone = UUID.randomUUID()
        refused(
            "changes nothing else",
            "UPDATE fixed_asset_movement SET $voided, voided_by = '$someone', book_value = 0, accumulated = cost, $v WHERE id = '$movement'",
        )
        refused("voided once it is", "UPDATE fixed_asset_movement SET $voided, voided_by = '$someone', $v WHERE id = '$movement'")
        refused(
            "the reversal named by a void",
            "UPDATE journal_entry SET status = 'VOIDED', $v WHERE id = (SELECT entry_id FROM fixed_asset_movement WHERE id = '$movement')",
        )
        // A run's line of a BAJA asset stays live (BR-AST-011): this guard runs before the line's own.
        refused("keeps its depreciation", "UPDATE depreciation_line SET live = false WHERE asset_id = '$id'")
        // Approved another business day than its date; a live depreciation of a later month; a void's reason alone (BR-AST-015,
        // BR-AST-018; db-reviewer 2026-12-08). The movement's own guard is lifted so the deferred agreement is what refuses.
        val noGuard = "ALTER TABLE fixed_asset_movement DISABLE TRIGGER fixed_asset_movement_guard_tg"
        refused(
            "the business day of its approval",
            noGuard,
            "UPDATE fixed_asset_movement SET decided_at = decided_at - interval '1 day', status = status WHERE id = '$movement'",
        )
        refused(
            "the business day of its approval",
            noGuard,
            "ALTER TABLE depreciation_line DISABLE TRIGGER USER",
            "UPDATE depreciation_line SET month = 7 WHERE asset_id = '$id'",
            "UPDATE fixed_asset_movement SET status = status WHERE id = '$movement'",
        )
        refused("fixed_asset_movement_void_ck", noGuard, "UPDATE fixed_asset_movement SET void_reason = 'x' WHERE id = '$movement'")
        // A write-off's shape: no destination.
        refused(
            "only the decision of a movement changes",
            "UPDATE fixed_asset_movement SET to_branch_id = '${w.c.b2}', $v WHERE id = '$movement'",
        )
        assertEquals("BAJA", w.c.row(id, "status")["status"])
    }
}
