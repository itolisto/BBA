package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-INT-003: see a batch and its analysed rows (BR-INT-004, BR-INT-005; increment 10b, stage 1). */
class DteAnalysisApiTest : DteTestBase() {
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.issues(): List<Map<String, Any?>> = this["issues"] as List<Map<String, Any?>>

    private fun Map<String, Any?>.codes(): List<String> = issues().map { it["code"] as String }

    private fun Map<String, Any?>.issue(code: String): Map<*, *> = issues().first { it["code"] == code }["params"] as Map<*, *>

    /** Slice 14a, BR-PAY-010 as narrowed: only the profiles BR-PAY-025 does not cover stay blocked. */
    @Test
    fun `TC-INT-003-15 a supplier whose ISR is withheld at payment is no longer blocked`() {
        val c = company()
        val covered = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO")
        val manual = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "MANUAL")
        val none = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "NO_APLICA")
        val other = c.supplier(isrRegime = "UTILIDADES", mode = "AUTO")
        val batch = c.imported(c.file(listOf(covered, manual, none, other).map { c.row(c.nitOf(it)) }))
        val r = c.rows(batch)
        assertEquals("LISTA", r.getValue(1)["status"])
        assertEquals(true, r.getValue(1)["bulkReady"])
        assertEquals("LISTA", r.getValue(2)["status"])
        assertEquals("BLOQUEADA", r.getValue(3)["status"])
        assertEquals(mapOf("mode" to "NO_APLICA", "regime" to "OPCIONAL_SIMPLIFICADO"), r.getValue(3).issue("SUPPLIER_WITHHOLDING"))
        assertEquals("BLOQUEADA", r.getValue(4)["status"])
        assertEquals(mapOf("mode" to "AUTO", "regime" to "UTILIDADES"), r.getValue(4).issue("SUPPLIER_WITHHOLDING"))
    }

    @Test
    fun `TC-INT-003-02 each state and issue of the analysis`() {
        val c = company()
        val s1 = c.supplier()
        val pending = c.supplier(status = "PENDIENTE_VALIDACION")
        val withholding = c.supplier(mode = "AUTO")
        val ordered = c.supplier()
        val n1 = c.nitOf(s1)
        val date = c.today().minusDays(1)
        c.invoice(s1, "A1", "9", date = date)
        val u = UUID.randomUUID()
        c.invoice(s1, "X1", "Y1", date = date, authorization = u)
        val order = c.approvedOrder(ordered, 112_000)
        c.role("FUEL_IDP", DteCodes.FUEL_IDP)

        val rows =
            listOf(
                c.row(n1), // 1 ready
                c.row(n1, sat = "ANULADO"), // 2
                c.row(n1, series = "a1", number = "9"), // 3
                c.row(n1, authorization = u), // 4
                c.row(uniqueNit()), // 5
                c.row(n1, type = "NCRE"), // 6
                c.row(n1, type = "RDON"), // 7
                c.row(n1, currency = "USD"), // 8
                c.row(n1, idp = 4_700, vat = 4_318, total = 45_000), // 9 ready, its IDP outside the expense (slice 17-rest stage 5)
                c.row(c.nitOf(pending)), // 10
                c.row(c.nitOf(withholding)), // 11
                c.row(c.nitOf(ordered)), // 12
                c.row(n1), // 13, discarded below
                c.row(c.nitOf(pending), idp = 100), // 14
            )
        val batch = c.imported(c.file(rows))
        c.discard(batch, c.rowId(batch, 13)).andExpect(status().isOk)

        val answer = c.batch(batch, c.accountant, "size" to "200", "sort" to "position").andExpect(status().isOk)
        answer.andExpect(header().string("ETag", "\"${c.batchVersion(batch)}\""))
        val r = c.rows(batch)

        fun state(position: Int) = r.getValue(position)["status"]
        assertEquals("LISTA", state(1))
        assertEquals(true, r.getValue(1)["bulkReady"])
        assertEquals(emptyList<String>(), r.getValue(1).codes())
        assertEquals("ANULADA_SAT", state(2))
        assertEquals(listOf("SAT_ANNULLED"), r.getValue(2).codes())
        assertEquals("DUPLICADA", state(3))
        assertEquals("SERIES_NUMBER", r.getValue(3).issue("DUPLICATE_INVOICE")["by"])
        assertNotNull(r.getValue(3)["invoice"])
        assertEquals("DUPLICADA", state(4))
        assertEquals("AUTHORIZATION", r.getValue(4).issue("DUPLICATE_INVOICE")["by"])
        listOf(5 to "SUPPLIER_UNKNOWN", 6 to "NOTE_NOT_SUPPORTED", 7 to "TYPE_NOT_SUPPORTED", 8 to "CURRENCY_NOT_GTQ")
            .forEach { (position, code) ->
                assertEquals("EXCEPCION", state(position), "row $position")
                assertTrue(code in r.getValue(position).codes(), "$code in row $position")
            }
        assertNull(r.getValue(5)["supplier"])
        assertEquals("RDON", r.getValue(7).issue("TYPE_NOT_SUPPORTED")["type"])
        assertEquals("USD", r.getValue(8).issue("CURRENCY_NOT_GTQ")["currency"])
        // Row 9: the expense line is the total less the IDP, the IVA on it alone (BR-TAX-024, BR-TAX-030).
        assertEquals("LISTA", state(9))
        assertEquals(true, r.getValue(9)["bulkReady"])
        assertEquals(emptyList<String>(), r.getValue(9).codes())
        (r.getValue(9)["expense"] as Map<*, *>).also {
            assertEquals(35_982, (it["base"] as Number).toInt())
            assertEquals(4_318, (it["vat"] as Number).toInt())
        }
        assertEquals("BLOQUEADA", state(10))
        assertEquals("PENDIENTE_VALIDACION", r.getValue(10).issue("SUPPLIER_NOT_ACTIVE")["status"])
        assertEquals("BLOQUEADA", state(11))
        assertEquals(mapOf("mode" to "AUTO", "regime" to "UTILIDADES"), r.getValue(11).issue("SUPPLIER_WITHHOLDING"))
        assertEquals("CON_OC", state(12))
        assertEquals(listOf(order), (r.getValue(12)["orders"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertEquals(1, (r.getValue(12).issue("ORDER_MATCH")["count"] as Number).toInt())
        assertEquals("DESCARTADA", state(13))
        assertEquals("BLOQUEADA", state(14))
        assertEquals(listOf("SUPPLIER_NOT_ACTIVE"), r.getValue(14).codes())

        val counts = answer.read<Map<String, Int>>("$.counts")
        assertEquals(
            mapOf(
                "DESCARTADA" to 1,
                "REGISTRADA" to 0,
                "ANULADA_SAT" to 1,
                "DUPLICADA" to 2,
                "EXCEPCION" to 4,
                "BLOQUEADA" to 3,
                "CON_OC" to 1,
                "LISTA" to 2,
                "bulkReady" to 2,
                "alert" to 0,
            ),
            counts,
        )
    }

    @Test
    fun `TC-INT-003-03 the analysis follows the company's data`() {
        val c = company()
        val s1 = c.supplier()
        val pending = c.supplier(status = "PENDIENTE_VALIDACION")
        val ordered = c.supplier()
        val order = c.approvedOrder(ordered, 112_000)
        val unknownNit = uniqueNit()
        val date = c.today().minusDays(1)
        val batch =
            c.imported(
                c.file(
                    listOf(
                        c.row(c.nitOf(pending), date = date),
                        c.row(c.nitOf(s1), series = "R1", number = "1", date = date),
                        c.row(unknownNit, date = date),
                        c.row(c.nitOf(ordered), date = date),
                    ),
                ),
            )
        val versions = c.query("SELECT id, version FROM dte_import_row ORDER BY id") to c.batchVersion(batch)
        assertEquals(listOf("BLOQUEADA", "LISTA", "EXCEPCION", "CON_OC"), c.rows(batch).values.map { it["status"] })

        c.approve(pending)
        assertEquals("LISTA", c.rows(batch).getValue(1)["status"])

        val byHand = c.invoice(s1, "R1", "1", date = date)
        c.rows(batch).getValue(2).also {
            assertEquals("DUPLICADA", it["status"])
            assertEquals(byHand, (it["invoice"] as Map<*, *>)["id"])
        }
        c.voidInvoice(byHand)
        assertEquals("LISTA", c.rows(batch).getValue(2)["status"])

        c.supplier(nit = unknownNit)
        assertEquals("LISTA", c.rows(batch).getValue(3)["status"])

        c.invoice(
            ordered,
            "OC",
            unique(),
            date = date,
            order = order,
            lines = """{"kind":"GASTO","orderLineNo":1,"description":"Servicio","accountId":"${c.account(
                DteCodes.EXPENSE,
            )}","quantity":1000,"unitPrice":112000}""",
        )
        c.rows(batch).getValue(4).also {
            assertEquals("LISTA", it["status"])
            assertTrue("OPEN_ORDERS" !in it.codes() && "ORDER_MATCH" !in it.codes(), it.codes().toString())
        }
        assertEquals(
            versions,
            c.query("SELECT id, version FROM dte_import_row ORDER BY id") to c.batchVersion(batch),
            "the reads wrote nothing",
        )
    }

    @Test
    fun `TC-INT-003-04 the order suggestion is to the cent`() {
        val c = company()
        val s = c.supplier()
        val o1 = c.approvedOrder(s, 112_000)
        val o2 = c.approvedOrder(s, 112_000)
        val o3 = c.approvedOrder(s, 112_001)
        val nit = c.nitOf(s)
        val batch = c.imported(c.file(listOf(c.row(nit, 112_000), c.row(nit, 112_001, vat = null), c.row(nit, 99_900, vat = null))))
        val r = c.rows(batch)
        assertEquals("CON_OC", r.getValue(1)["status"])
        assertEquals(listOf(o1, o2), (r.getValue(1)["orders"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertEquals(112_000, ((r.getValue(1)["orders"] as List<*>).first() as Map<*, *>)["pendingAmount"].let { (it as Number).toInt() })
        assertEquals("CON_OC", r.getValue(2)["status"])
        assertEquals(listOf(o3), (r.getValue(2)["orders"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertEquals("LISTA", r.getValue(3)["status"])
        assertEquals(3, (r.getValue(3).issue("OPEN_ORDERS")["count"] as Number).toInt())
        assertEquals(true, r.getValue(3)["bulkReady"])
        // TC-INT-003-17, slice 17-rest stage 5 (BR-TAX-030): an order bills the lines, so a row with IDP matches on its total less the IDP.
        val fuel =
            c.imported(
                c.file(listOf(c.row(nit, 116_700, vat = 12_000, idp = 4_700), c.row(nit, 112_000, vat = 11_496, idp = 4_700))),
            )
        val f = c.rows(fuel)
        assertEquals("CON_OC", f.getValue(1)["status"])
        assertEquals(listOf(o1, o2), (f.getValue(1)["orders"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertEquals("LISTA", f.getValue(2)["status"], "112 000 with IDP is 107 300 of lines: no order")
    }

    @Test
    fun `TC-INT-003-05 what keeps a ready row out of bulk (BR-INT-005)`() {
        val c = company()
        val requiresCostCenter = "612010108"
        val requiresProject = DteCodes.OTHER_EXPENSE
        c.owner(
            "UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '${c.account(requiresCostCenter)}'",
            "UPDATE account SET require_project = true, version = version + 1 WHERE id = '${c.account(requiresProject)}'",
        )
        val inactive = TestDimensions.costCenter(c.tenant, "12", active = false)
        val noDebit = c.supplier(debit = null)
        val group = c.supplier(debit = DteCodes.GROUP)
        val project = c.supplier(debit = requiresProject)
        val withCc = c.supplier(debit = requiresCostCenter, costCenter = c.cc)
        val withoutCc = c.supplier(debit = requiresCostCenter)
        val inactiveCc = c.supplier(debit = requiresCostCenter, costCenter = inactive)
        val ownVat = c.supplier(vat = "112020105")
        val plain = c.supplier()
        val small = c.supplier(vatRegime = "PEQUENO")
        val batch =
            c.imported(
                c.file(
                    listOf(noDebit, group, project, withCc, withoutCc, inactiveCc, ownVat).map { c.row(c.nitOf(it)) } +
                        listOf(
                            c.row(c.nitOf(plain), vat = 11_999), // 8
                            c.row(c.nitOf(plain), vat = 0, type = "FPEQ"), // 9
                            c.row(c.nitOf(small), vat = 0), // 10
                            c.row(c.nitOf(small), vat = 12_000), // 11
                        ),
                ),
            )
        val r = c.rows(batch)
        r.values.forEach { assertEquals("LISTA", it["status"], it.toString()) }

        fun only(
            position: Int,
            code: String,
        ): Map<*, *> {
            assertEquals(false, r.getValue(position)["bulkReady"], "row $position")
            assertTrue(code in r.getValue(position).codes(), "$code in row $position: ${r.getValue(position).codes()}")
            return r.getValue(position).issue(code)
        }
        only(1, "NO_DEBIT_ACCOUNT")
        assertNull(r.getValue(1)["expense"])
        assertEquals(DteCodes.GROUP, only(2, "DEBIT_ACCOUNT_NOT_ALLOWED")["account"])
        assertEquals("PROJECT", only(3, "DIMENSION_REQUIRED")["dimension"])
        assertEquals(true, r.getValue(4)["bulkReady"])
        assertEquals("11", ((r.getValue(4)["expense"] as Map<*, *>)["costCenter"] as Map<*, *>)["code"])
        assertEquals("COST_CENTER", only(5, "DIMENSION_REQUIRED")["dimension"])
        assertEquals("12", only(6, "COST_CENTER_INACTIVE")["costCenter"])
        assertEquals("vatCreditAccountId", only(7, "SUPPLIER_ACCOUNT_NOT_ALLOWED")["field"])
        only(8, "VAT_DIFFERS").also {
            assertEquals(12_000, (it["computed"] as Number).toInt())
            assertEquals(11_999, (it["file"] as Number).toInt())
        }
        assertEquals(true, r.getValue(9)["bulkReady"])
        (r.getValue(9)["expense"] as Map<*, *>).also {
            assertEquals(false, it["vatCredit"])
            assertEquals(112_000, (it["base"] as Number).toInt())
            assertEquals(0, (it["vat"] as Number).toInt())
        }
        assertEquals(true, r.getValue(10)["bulkReady"])
        only(11, "VAT_DIFFERS")
        (r.getValue(4)["expense"] as Map<*, *>).also {
            assertEquals(true, it["vatCredit"])
            assertEquals(100_000, (it["base"] as Number).toInt())
            assertEquals(12_000, (it["vat"] as Number).toInt())
            assertEquals(requiresCostCenter, (it["account"] as Map<*, *>)["code"])
        }

        // The roles the posting uses: with no SUPPLIERS account a ready row is out of bulk.
        c.role("SUPPLIERS", null)
        assertEquals("SUPPLIERS", c.rows(batch).getValue(4).issue("SYSTEM_ACCOUNT_MISSING")["role"])
    }

    @Test
    fun `TC-INT-003-05 an inactive payables account keeps a ready row out of bulk`() {
        // Since 10b stage 2: the posting would refuse it (JRN_ACCOUNT_INACTIVE), so the analysis says so first and a bulk record
        // answers INT_ROW_NOT_READY instead of a refusal at posting.
        val c = company()
        val own = c.supplier(payables = DteCodes.SUPPLIERS_SIBLING)
        val plain = c.supplier()
        val (batch, rows) = c.batchOf(listOf(c.row(c.nitOf(own)), c.row(c.nitOf(plain)), c.row(c.nitOf(plain), vat = 0, type = "FPEQ")))
        assertEquals(listOf(true, true, true), c.rows(batch).values.map { it["bulkReady"] })
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(DteCodes.SUPPLIERS_SIBLING)}'")
        c.rows(batch).getValue(1).also {
            assertEquals("LISTA", it["status"])
            assertEquals(false, it["bulkReady"])
            assertEquals(DteCodes.SUPPLIERS_SIBLING, it.issue("ACCOUNT_INACTIVE")["account"])
        }
        c.bulk(batch, rows.take(2)).expectError(409, "INT_ROW_NOT_READY").also {
            assertEquals(1, it.read<Int>("$.params.row"))
            assertEquals(listOf("ACCOUNT_INACTIVE"), it.read<List<String>>("$.params.issues"))
        }
        // A role's account (SUPPLIERS, VAT_CREDIT) cannot be inactive while the role names it (BR-COA-007, account_system_role_guard),
        // and a supplier's own IVA account is the role's own (BR-SUP-010): the supplier's own payables account is the one case.
        assertTrue(
            c
                .ownerError(
                    "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(DteCodes.VAT_CREDIT)}'",
                )!!
                .contains("BR-COA-007"),
        )
        assertEquals(listOf(true, true), c.rows(batch).let { r -> listOf(r.getValue(2)["bulkReady"], r.getValue(3)["bulkReady"]) })
        c.bulk(batch, rows.drop(2)).andExpect(status().isOk)
    }

    @Test
    fun `TC-INT-003-06 an annulled DTE recorded as a live invoice`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(1)
        val live = c.invoice(s, "Z1", "1", date = date)
        // Row 1 recorded, then found annulled by a later import; row 2 imported annulled while a live invoice records it.
        val batch =
            c.imported(
                c.file(
                    listOf(
                        c.row(nit, series = "Z1", number = "2", date = date),
                        c.row(nit, series = "Z1", number = "1", date = date, sat = "ANULADO"),
                    ),
                ),
            )
        c.link(c.rowId(batch, 1), c.invoice(s, "Z1", "2", date = date))
        c.import(c.file(listOf(c.row(nit, series = "Z1", number = "2", date = date, sat = "ANULADO")))).andExpect(status().isCreated)

        val r = c.rows(batch)
        r.getValue(1).also {
            assertEquals("REGISTRADA", it["status"])
            assertEquals("ANULADA_SAT_REGISTRADA", it["alert"])
        }
        r.getValue(2).also {
            assertEquals("ANULADA_SAT", it["status"])
            assertEquals("ANULADA_SAT_REGISTRADA", it["alert"])
            assertEquals(live, (it["invoice"] as Map<*, *>)["id"])
        }
        assertEquals(2, c.batch(batch).read<Int>("$.counts.alert"))
        assertEquals(listOf(1, 2), c.batch(batch, c.accountant, "alert" to "true").read<List<Int>>("$.rows.items[*].position").sorted())
        assertEquals(0, c.batch(batch, c.accountant, "alert" to "false").read<List<Any>>("$.rows.items").size)
    }

    @Test
    fun `TC-INT-003-07 default order, tie, sort, filters and pages`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val d = c.today().minusDays(4)
        val batch =
            c.imported(
                c.file(
                    listOf(
                        c.row(nit, 30_000, null, date = d.plusDays(2), name = "Beta", series = "SERa"), // 1
                        c.row(nit, 10_000, null, date = d, name = "álvaro", series = "SERb"), // 2
                        c.row(uniqueNit(), 50_000, null, date = d.plusDays(1), name = "Gamma", series = "SERc"), // 3
                        c.row(nit, 20_000, null, date = d, name = "Delta", series = "SERd"), // 4
                        c.row(nit, 40_000, null, date = d.plusDays(3), name = "Épsilon", series = "SERe"), // 5
                    ),
                ),
            )

        fun positions(vararg query: Pair<String, String>) =
            c.batch(batch, c.accountant, *query).andExpect(status().isOk).read<List<Int>>("$.rows.items[*].position")
        assertEquals(listOf(2, 4, 3, 1, 5), positions())
        assertEquals(listOf(3, 5, 1, 4, 2), positions("sort" to "-total"))
        assertEquals(listOf(2, 1, 4, 5, 3), positions("sort" to "issuer"))
        assertEquals(listOf(2, 4, 1, 5), positions("status" to "LISTA", "status" to "CON_OC"))
        assertEquals(listOf(3), positions("status" to "EXCEPCION"))
        assertEquals(listOf(2, 4, 1, 5), positions("bulkReady" to "true"))
        assertEquals(listOf(4), positions("q" to "serd"))
        assertEquals(listOf(2), positions("q" to "ALVARO"))
        val page = c.batch(batch, c.accountant, "size" to "2", "page" to "2").andExpect(status().isOk)
        assertEquals(listOf(3, 1), page.read<List<Int>>("$.rows.items[*].position"))
        assertEquals(5, page.read<Number>("$.rows.page.total").toInt())
        assertEquals(true, page.read<Boolean>("$.rows.page.hasNext"))
        val filtered = c.batch(batch, c.accountant, "status" to "EXCEPCION").andExpect(status().isOk)
        assertEquals(1, filtered.read<Number>("$.rows.page.total").toInt())
        assertEquals(4, filtered.read<Int>("$.counts.LISTA"), "the counts are of the whole batch")
        assertEquals(1, filtered.read<Int>("$.counts.EXCEPCION"))
    }

    @Test
    fun `TC-INT-003-08 invalid parameters`() {
        val c = company()
        val batch = c.imported(c.file(listOf(c.row(uniqueNit()))))
        c.batch(batch, c.accountant, "status" to "OTRO").expectError(400, "QUERY_PARAM_INVALID").also {
            assertEquals("status", it.read<String>("$.params.param"))
        }
        c.batch(batch, c.accountant, "bulkReady" to "si").expectError(400, "QUERY_PARAM_INVALID")
        c.batch(batch, c.accountant, "alert" to "1").expectError(400, "QUERY_PARAM_INVALID")
        c.batch(batch, c.accountant, "sort" to "vat").expectError(400, "SORT_FIELD_INVALID").also {
            assertEquals(listOf("issueDate", "issuer", "position", "total"), it.read<List<String>>("$.params.allowed").sorted())
        }
        c.batch(batch, c.accountant, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.batch(batch, c.accountant, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        c.batch("no-es-un-id", c.accountant).expectError(404, "RESOURCE_NOT_FOUND")
        c.batch(UUID.randomUUID().toString(), c.accountant).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-INT-003-09 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val nit = uniqueNit()
        b.supplier(nit = nit)
        val batch = a.imported(a.file(listOf(a.row(nit))))
        a.batch(batch, b.accountant).expectError(404, "RESOURCE_NOT_FOUND")
        a.batch(batch, a.treasurer).expectError(403, "AUTH_FORBIDDEN").also { assertEquals(READ, it.read<String>("$.params.permission")) }
        a.rows(batch).getValue(1).also {
            assertEquals("EXCEPCION", it["status"])
            assertTrue("SUPPLIER_UNKNOWN" in it.codes())
            assertNull(it["supplier"])
        }

        // A reader without the codes dte_import.read assumes (Claude's choice, UseCase-INT.md silent): those fields are omitted,
        // the analysis is the same.
        val s = a.supplier()
        val order = a.approvedOrder(s, 112_000)
        val dup = a.supplier()
        a.invoice(dup, "V1", "1")
        val second = a.imported(a.file(listOf(a.row(a.nitOf(s)), a.row(a.nitOf(dup), series = "V1", number = "1"))))
        val bare = signedIn(a.tenant, READ)
        val full = a.rows(second)
        val limited = a.rows(second, bare)
        assertEquals(full.values.map { it["status"] }, limited.values.map { it["status"] })
        assertNotNull(full.getValue(1)["supplier"])
        assertNull(limited.getValue(1)["supplier"])
        assertEquals(listOf(order), (full.getValue(1)["orders"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertEquals(emptyList<Any>(), limited.getValue(1)["orders"])
        assertNotNull(full.getValue(2)["invoice"])
        assertNull(limited.getValue(2)["invoice"])
    }

    @Test
    fun `TC-INT-003-11 what a reader without the assumed codes sees (Claude's choice 2026-11-28, L2)`() {
        val c = company()
        val withOrders = c.supplier()
        c.approvedOrder(withOrders, 99_900)
        val ordered = c.supplier()
        c.approvedOrder(ordered, 112_000)
        val pending = c.supplier(status = "PENDIENTE_VALIDACION")
        val withholding = c.supplier(mode = "AUTO")
        val s = c.supplier(costCenter = c.cc)
        val date = c.today().minusDays(1)
        c.invoice(s, "W1", "1", date = date)
        c.invoice(s, "W2", "2", date = date)
        val batch =
            c.imported(
                c.file(
                    listOf(
                        c.row(c.nitOf(withOrders)), // 1 LISTA with OPEN_ORDERS and its expense
                        c.row(c.nitOf(ordered)), // 2 CON_OC
                        c.row(c.nitOf(pending)), // 3 BLOQUEADA, SUPPLIER_NOT_ACTIVE
                        c.row(c.nitOf(withholding)), // 4 BLOQUEADA, SUPPLIER_WITHHOLDING
                        c.row(c.nitOf(s), series = "W1", number = "1", date = date), // 5 DUPLICADA
                        c.row(c.nitOf(s), series = "W2", number = "2", date = date, sat = "ANULADO"), // 6 ANULADA_SAT with its alert
                        c.row(c.nitOf(s), vat = 11_999), // 7 LISTA, VAT_DIFFERS
                        c.row(c.nitOf(s), type = "RDON"), // 8 EXCEPCION, TYPE_NOT_SUPPORTED (the file's)
                        c.row(uniqueNit(), currency = "USD"), // 9 EXCEPCION, CURRENCY_NOT_GTQ (the file's)
                    ),
                ),
            )
        val bare = signedIn(c.tenant, READ)
        val suppliersOnly = signedIn(c.tenant, READ, "supplier.read")
        val full = c.rows(batch)
        val none = c.rows(batch, bare)
        val some = c.rows(batch, suppliersOnly)

        // The analysis is the same for every reader: states, issue codes, bulkReady and the batch's counts.
        listOf(none, some).forEach { seen ->
            assertEquals(full.mapValues { it.value["status"] }, seen.mapValues { it.value["status"] })
            assertEquals(full.mapValues { it.value["bulkReady"] }, seen.mapValues { it.value["bulkReady"] })
            assertEquals(full.mapValues { it.value.codes() }, seen.mapValues { it.value.codes() })
        }

        fun counts(by: com.bbacore.testsupport.TestClient) = c.batch(batch, by).andExpect(status().isOk).read<Map<String, Int>>("$.counts")
        assertEquals(counts(c.accountant), counts(bare))
        assertEquals(1, counts(bare)["alert"])
        assertEquals(
            listOf("LISTA", "CON_OC", "BLOQUEADA", "BLOQUEADA", "DUPLICADA", "ANULADA_SAT", "LISTA", "EXCEPCION", "EXCEPCION"),
            (1..9).map { full.getValue(it)["status"] },
        )

        // The full reader sees every fact.
        assertNotNull(full.getValue(1)["expense"])
        assertEquals(1, (full.getValue(1).issue("OPEN_ORDERS")["count"] as Number).toInt())
        assertEquals(1, (full.getValue(2).issue("ORDER_MATCH")["count"] as Number).toInt())
        assertEquals("PENDIENTE_VALIDACION", full.getValue(3).issue("SUPPLIER_NOT_ACTIVE")["status"])
        assertEquals("AUTO", full.getValue(4).issue("SUPPLIER_WITHHOLDING")["mode"])
        assertEquals("SERIES_NUMBER", full.getValue(5).issue("DUPLICATE_INVOICE")["by"])
        assertEquals("ANULADA_SAT_REGISTRADA", full.getValue(6)["alert"])
        assertEquals(12_000, (full.getValue(7).issue("VAT_DIFFERS")["computed"] as Number).toInt())

        // Without supplier.read, supplier_invoice.read and purchase_order.read: no supplier, expense, invoice, alert or orders, and
        // the issues of those facts without their params; the file's own facts stay.
        none.values.forEach {
            assertNull(it["supplier"])
            assertNull(it["expense"])
            assertNull(it["invoice"])
            assertNull(it["alert"])
            assertEquals(emptyList<Any>(), it["orders"])
        }
        listOf(
            1 to "OPEN_ORDERS",
            2 to "ORDER_MATCH",
            3 to "SUPPLIER_NOT_ACTIVE",
            4 to "SUPPLIER_WITHHOLDING",
            5 to "DUPLICATE_INVOICE",
            7 to "VAT_DIFFERS",
        ).forEach { (position, code) ->
            assertEquals(emptyMap<String, Any?>(), none.getValue(position).issue(code), "$code of row $position")
        }
        assertEquals("RDON", none.getValue(8).issue("TYPE_NOT_SUPPORTED")["type"])
        assertEquals("USD", none.getValue(9).issue("CURRENCY_NOT_GTQ")["currency"])

        // With supplier.read only: the supplier's facts and the expense, not the invoice's or the orders'.
        assertNotNull(some.getValue(1)["supplier"])
        assertNotNull(some.getValue(1)["expense"])
        assertEquals("PENDIENTE_VALIDACION", some.getValue(3).issue("SUPPLIER_NOT_ACTIVE")["status"])
        assertEquals(12_000, (some.getValue(7).issue("VAT_DIFFERS")["computed"] as Number).toInt())
        assertEquals(emptyMap<String, Any?>(), some.getValue(5).issue("DUPLICATE_INVOICE"))
        assertEquals(emptyMap<String, Any?>(), some.getValue(2).issue("ORDER_MATCH"))
        assertNull(some.getValue(5)["invoice"])
        assertNull(some.getValue(6)["alert"])
        assertEquals(emptyList<Any>(), some.getValue(2)["orders"])
    }

    @Test
    fun `TC-INT-003-12 a duplicate whose live invoice differs from the DTE is flagged (user 2026-11-30)`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(1)
        val u = UUID.randomUUID()
        // The invoices recorded by hand (UC-PAY-003), each of the DTE of the row of the same position.
        val invoices =
            listOf(
                c.invoice(s, "D1", "1", date = date), // FACT with credit; the file: FPEQ with IVA 0
                c.invoice(s, "D2", "2", date = date), // FACT with credit; the file: FACT with IVA 0
                c.invoice(s, "D3", "3", date = date, dteType = "FCAM"), // FCAM; the file: FACT
                c.invoice(s, "D4", "4", date = date), // FACT with credit; the file: the same
                c.invoice(s, "D5", "5", date = date, vatCredit = false), // FACT without credit; the file: FPEQ with IVA 0
                c.invoice(s, "D6", "6", date = date), // FACT with credit; the file gives no IVA
                c.invoice(s, "X7", "7", date = date, dteType = "FCAM", authorization = u), // by authorisation; the file: FACT
                c.invoice(s, "D8", "8", date = date, dteType = "FCAM"), // the file: FACT, annulled in SAT
            )

        fun versions() = invoices.map { c.query("SELECT version FROM supplier_invoice WHERE id = ?", UUID.fromString(it)).single() }
        val before = versions()
        val batch =
            c.imported(
                c.file(
                    listOf(
                        c.row(nit, series = "D1", number = "1", date = date, type = "FPEQ", vat = 0),
                        c.row(nit, series = "D2", number = "2", date = date, vat = 0),
                        c.row(nit, series = "D3", number = "3", date = date),
                        c.row(nit, series = "D4", number = "4", date = date),
                        c.row(nit, series = "D5", number = "5", date = date, type = "FPEQ", vat = 0),
                        c.row(nit, series = "D6", number = "6", date = date, vat = null),
                        c.row(nit, series = "Y7", number = "70", date = date, authorization = u),
                        c.row(nit, series = "D8", number = "8", date = date, sat = "ANULADO"),
                    ),
                ),
            )

        val r = c.rows(batch)
        assertEquals(List(7) { "DUPLICADA" } + "ANULADA_SAT", (1..8).map { r.getValue(it)["status"] })
        val type = listOf("dteType")
        val fields = listOf(type + "vatCredit", listOf("vatCredit"), type, null, type, null, type, null)
        fields.forEachIndexed { index, expected ->
            val row = r.getValue(index + 1)
            if (expected == null) {
                assertTrue("DUPLICATE_DIFFERS" !in row.codes(), "row ${index + 1}")
            } else {
                assertEquals(listOf("DUPLICATE_INVOICE", "DUPLICATE_DIFFERS"), row.codes(), "row ${index + 1}")
                assertEquals(expected, row.issue("DUPLICATE_DIFFERS")["fields"], "row ${index + 1}")
                assertEquals("DUPLICADA_DIFIERE", row["alert"], "row ${index + 1}")
                assertEquals(invoices[index], (row["invoice"] as Map<*, *>)["id"])
            }
        }
        assertEquals("AUTHORIZATION", r.getValue(7).issue("DUPLICATE_INVOICE")["by"])
        listOf(4, 6).forEach { assertNull(r.getValue(it)["alert"], "row $it") }
        assertEquals("ANULADA_SAT_REGISTRADA", r.getValue(8)["alert"])

        // The alert count and its filter take both kinds of alert.
        assertEquals(6, c.batch(batch).read<Int>("$.counts.alert"))
        assertEquals(
            listOf(1, 2, 3, 5, 7, 8),
            c.batch(batch, c.accountant, "alert" to "true").read<List<Int>>("$.rows.items[*].position").sorted(),
        )

        // A reader without supplier_invoice.read, with or without supplier.read: the code without its params, no alert.
        listOf(signedIn(c.tenant, READ), signedIn(c.tenant, READ, "supplier.read")).forEach { reader ->
            val seen = c.rows(batch, reader)
            assertEquals(r.mapValues { it.value.codes() }, seen.mapValues { it.value.codes() })
            assertEquals(emptyMap<String, Any?>(), seen.getValue(1).issue("DUPLICATE_DIFFERS"))
            seen.values.forEach { assertNull(it["alert"]) }
            assertEquals(6, c.batch(batch, reader).read<Int>("$.counts.alert"))
        }

        // The invoices are never changed.
        assertEquals(before, versions())
    }
}
