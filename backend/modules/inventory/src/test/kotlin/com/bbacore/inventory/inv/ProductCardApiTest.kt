package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * UC-INV-002, 004 and 005 as revised by slice 12a-2 stage 1: a product's origin, main supplier and coverage days, and the code
 * generated from its class and family (BR-INV-018, BR-SUP-003).
 */
class ProductCardApiTest : AbstractApiTest() {
    private val products = "/api/v1/products"
    private val classes = "/api/v1/item-classes"

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val admin = signedIn(tenant, PRODUCT_READ, PRODUCT_CREATE, PRODUCT_UPDATE, CLASS_CREATE, SUPPLIER_READ)
        private var suppliers = 0
        private var codes = 0

        /** A supplier through its approval round, as purchasing's fixture writes it, ACTIVO unless [status] says otherwise. */
        fun supplier(status: String = "ACTIVO"): String {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            val n = ++suppliers
            owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '$tenant', 'SUPPLIER', '$id', 1, now())",
                step(round, "SUBMIT"),
                "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime, " +
                    "isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, created_by, updated_by) " +
                    "VALUES ('$id', '$tenant', 'PRV-2026-${"%06d".format(n)}', 'PENDIENTE_VALIDACION', '$round', " +
                    "'Proveedor $n, S.A.', '${1000 + n}', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', " +
                    "'MONETARIA', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            if (status != "PENDIENTE_VALIDACION") {
                owner(
                    step(round, "VALIDATE"),
                    "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                    step(round, "APPROVE"),
                    "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
                )
            }
            if (status == "BLOQUEADO") block(id.toString())
            return id.toString()
        }

        fun block(supplier: String) =
            owner(
                "UPDATE supplier SET status = 'BLOQUEADO', stop_reason = 'Prueba', stopped_at = now(), version = version + 1 " +
                    "WHERE id = '$supplier'",
            )

        fun node(
            code: String,
            parent: String? = null,
        ): String =
            admin
                .post(classes, """{"code":"$code","name":"Nodo $code"${parent?.let { ",\"parentId\":\"$it\"" } ?: ""}}""", key())
                .andExpect(status().isCreated)
                .read("$.id")

        fun create(
            fields: String,
            by: TestClient = admin,
        ) = by.post(products, """{"name":"Producto ${++codes}"${if (fields.isEmpty()) "" else ",$fields"}}""", key())

        fun owner(vararg sql: String) {
            TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { st -> sql.forEach { st.execute(it) } } }
        }

        private fun step(
            round: UUID,
            kind: String,
        ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
            "VALUES ('$tenant', '$round', '$kind', '${UUID.randomUUID()}', now())"
    }

    @Test
    fun `TC-INV-004-11 the card's fields, audit`() {
        val c = Company()
        val supplier = c.supplier()
        val good =
            c
                .create(""""code":"G-1","origin":"IMPORTADO","mainSupplierId":"$supplier","coverageDays":45""")
                .andExpect(status().isCreated)
        assertEquals("IMPORTADO", good.read<String>("$.origin"))
        assertEquals(supplier, good.read<String>("$.mainSupplier.id"))
        assertEquals("ACTIVO", good.read<String>("$.mainSupplier.status"))
        assertEquals("Proveedor 1, S.A.", good.read<String>("$.mainSupplier.name"))
        assertEquals(45, good.read<Int>("$.coverageDays"))
        val service = c.create(""""code":"S-1","kind":"SERVICIO","origin":"LOCAL"""").andExpect(status().isCreated)
        assertNull(service.read<Any?>("$.mainSupplier"))
        assertNull(service.read<Any?>("$.coverageDays"))
        val after = auditEvents(c.tenant, "product.create").first().after!!
        assertTrue(after.contains("\"origin\": \"IMPORTADO\""), after)
        assertTrue(after.contains("\"mainSupplierId\": \"$supplier\""), after)
        assertTrue(after.contains("\"coverageDays\": 45"), after)
    }

    @Test
    fun `TC-INV-004-12 validation of the card`() {
        val c = Company()
        val pending = c.supplier("PENDIENTE_VALIDACION")
        val foreign = Company().supplier()
        assertEquals(listOf("REQUIRED"), c.create(""""code":"V-1"""").expectError(400, "VALIDATION_FAILED").fieldCodes())
        assertEquals(
            listOf("NOT_ALLOWED_VALUE"),
            c.create(""""code":"V-2","origin":"OTRO"""").expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        listOf(-1, 1000).forEach {
            assertEquals(
                listOf("OUT_OF_RANGE"),
                c.create(""""code":"V-3","origin":"LOCAL","coverageDays":$it""").expectError(400, "VALIDATION_FAILED").fieldCodes(),
            )
        }
        assertEquals(
            listOf("REFERENCE_INACTIVE"),
            c.create(""""code":"V-4","origin":"LOCAL","mainSupplierId":"$pending"""").expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            c.create(""""code":"V-5","origin":"LOCAL","mainSupplierId":"$foreign"""").expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        val blind = signedIn(c.tenant, PRODUCT_READ, PRODUCT_CREATE)
        val refused =
            c
                .create(
                    """"code":"V-6","origin":"LOCAL","mainSupplierId":"${c.supplier()}"""",
                    blind,
                ).expectError(403, "AUTH_FORBIDDEN")
        assertEquals("supplier.read", refused.read<String>("$.params.permission"))
        c.create(""""code":"V-7","origin":"LOCAL","mainSupplierId":null""", blind).andExpect(status().isCreated)
        assertEquals(1, auditEvents(c.tenant, "product.create").size, "nothing saved by a refusal")
    }

    @Test
    fun `TC-INV-004-13 the generated code`() {
        val c = Company()
        val ab = c.node("AB")
        val beb = c.node("BEB", ab)
        val gas = c.node("GAS", beb)
        val so = c.node("SO")
        c.create(""""code":"AB-BEB-00002","origin":"LOCAL","classId":"$ab"""").andExpect(status().isCreated)
        val code = { node: String ->
            c.create(""""origin":"LOCAL","classId":"$node"""").andExpect(status().isCreated).read<String>("$.code")
        }
        assertEquals("AB-BEB-00001", code(beb))
        assertEquals("AB-BEB-00003", code(beb), "the code typed by hand is skipped")
        assertEquals("AB-BEB-00004", code(gas), "a subfamily takes its family's counter")
        assertEquals(
            listOf("REQUIRED"),
            c.create(""""origin":"LOCAL","classId":"$so"""").expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        assertEquals(listOf("REQUIRED"), c.create(""""origin":"LOCAL"""").expectError(400, "VALIDATION_FAILED").fieldCodes())
        assertEquals(listOf(CODE), c.create(""""origin":"LOCAL"""").fieldNames())

        // A number taken in a transaction that rolls back is given back.
        TestTenants.asOwner(c.tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use {
                it.execute(
                    "UPDATE item_code_counter SET last_number = last_number + 1 WHERE family_id = '$beb'",
                )
            }
            connection.rollback()
        }
        assertEquals("AB-BEB-00005", code(beb))

        // Two creations at once in a new family wait for each other and take two numbers.
        val bot = c.node("BOT", so)
        val two = listOf(c.admin, signedIn(c.tenant, PRODUCT_READ, PRODUCT_CREATE))
        val codes =
            two.map { by ->
                CompletableFuture.supplyAsync { c.create(""""origin":"LOCAL","classId":"$bot"""", by).read<String>("$.code") }
            }
        assertEquals(setOf("SO-BOT-00001", "SO-BOT-00002"), codes.map { it.get() }.toSet())

        // Another company's family counts on its own.
        val other = Company()
        val otherBeb = other.node("BEB", other.node("AB"))
        assertEquals(
            "AB-BEB-00001",
            other.create(""""origin":"LOCAL","classId":"$otherBeb"""").andExpect(status().isCreated).read<String>("$.code"),
        )

        // The database: a counter belongs to a family and only goes up by one.
        assertRefused { c.owner("INSERT INTO item_code_counter (tenant_id, family_id, last_number) VALUES ('${c.tenant}', '$so', 1)") }
        assertRefused { c.owner("UPDATE item_code_counter SET last_number = last_number + 2 WHERE family_id = '$beb'") }
    }

    @Test
    fun `TC-INV-005-20 the card's fields on a change`() {
        val c = Company()
        val supplier = c.supplier()
        // A product from before 12a-2, with no origin, as the owner writes it.
        val id = UUID.randomUUID().toString()
        c.owner(
            "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$id', '${c.tenant}', 'C-1', 'Antiguo', 'PRODUCTO')",
            "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('${c.tenant}', '$id', 0, 100)",
        )
        val patch = { body: String, version: Int, by: TestClient -> by.patch("$products/$id", body, "\"$version\"") }
        patch("""{"mainSupplierId":"$supplier","coverageDays":20}""", 1, c.admin).andExpect(status().isOk)
        c.block(supplier)
        val renamed = patch("""{"name":"Otro nombre"}""", 2, c.admin).andExpect(status().isOk)
        assertEquals("BLOQUEADO", renamed.read<String>("$.mainSupplier.status"), "a product keeps a supplier stopped after it was named")
        assertNull(renamed.read<Any?>("$.origin"), "a product from before 12a-2 keeps no origin")
        assertEquals(
            listOf("REQUIRED"),
            patch("""{"origin":null}""", 3, c.admin).expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        patch("""{"origin":"LOCAL"}""", 3, c.admin).andExpect(status().isOk)
        assertEquals(
            listOf("REQUIRED"),
            patch("""{"origin":null}""", 4, c.admin).expectError(400, "VALIDATION_FAILED").fieldCodes(),
        )
        val blind = signedIn(c.tenant, PRODUCT_READ, PRODUCT_UPDATE)
        val other = c.supplier()
        assertEquals(
            "supplier.read",
            patch("""{"mainSupplierId":"$other"}""", 4, blind).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"),
        )
        val same = patch("""{"mainSupplierId":"$supplier"}""", 4, blind).andExpect(status().isOk)
        assertEquals(4, same.read<Int>("$.version"), "repeating the stored supplier, even stopped since, is no change")
        val cleared = patch("""{"mainSupplierId":null,"coverageDays":null}""", 4, blind).andExpect(status().isOk)
        assertNull(cleared.read<Any?>("$.coverageDays"))
        assertEquals(4, auditEvents(c.tenant, "product.update").size)
        assertTrue(auditEvents(c.tenant, "product.update").first().after!!.contains("mainSupplierId"))

        // The database: an origin once set is not cleared; a newly named supplier is ACTIVO.
        assertRefused { c.owner("UPDATE product SET origin = NULL, version = version + 1 WHERE id = '$id'") }
        assertRefused { c.owner("UPDATE product SET main_supplier_id = '$supplier', version = version + 1 WHERE id = '$id'") }
    }

    @Test
    fun `TC-INV-002-06 the card's fields and the main supplier's visibility`() {
        val c = Company()
        val supplier = c.supplier()
        val id: String =
            c
                .create(""""code":"D-1","origin":"IMPORTADO","coverageDays":30,"mainSupplierId":"$supplier"""")
                .andExpect(status().isCreated)
                .read("$.id")
        val seen = c.admin.get("$products/$id").andExpect(status().isOk)
        assertEquals("IMPORTADO", seen.read<String>("$.origin"))
        assertEquals(30, seen.read<Int>("$.coverageDays"))
        assertEquals("PRV-2026-000001", seen.read<String>("$.mainSupplier.code"))
        assertEquals("ACTIVO", seen.read<String>("$.mainSupplier.status"))
        val reader = signedIn(c.tenant, PRODUCT_READ)
        assertNull(reader.get("$products/$id").andExpect(status().isOk).read<Any?>("$.mainSupplier"))
        assertNull(reader.get(products).andExpect(status().isOk).read<Any?>("$.items[0].mainSupplier"))
        assertEquals(
            supplier,
            c.admin
                .get(products)
                .andExpect(status().isOk)
                .read<String>("$.items[0].mainSupplier.id"),
        )
        c.block(supplier)
        assertEquals("BLOQUEADO", c.admin.get("$products/$id").read<String>("$.mainSupplier.status"))
    }

    @Test
    fun `TC-INV-004-12 the database refuses what the service refuses`() {
        val c = Company()
        val pending = c.supplier("PENDIENTE_VALIDACION")
        val foreign = Company().supplier()
        val insert = { columns: String, values: String ->
            val id = UUID.randomUUID()
            c.owner(
                "INSERT INTO product (id, tenant_id, code, name, kind$columns) VALUES ('$id', '${c.tenant}', 'DB-${id.toString().take(
                    6,
                )}', " +
                    "'x', 'PRODUCTO'$values)",
            )
        }
        assertRefused { insert(", main_supplier_id", ", '$pending'") }
        assertRefused { insert(", coverage_days", ", 1000") }
        assertRefused { insert(", origin", ", 'OTRO'") }
        assertRefused { insert(", main_supplier_id", ", '$foreign'") } // the guard, before the foreign key, finds no such supplier
    }

    private fun assertRefused(
        state: String = "23514",
        block: () -> Unit,
    ) {
        val failure = runCatching(block).exceptionOrNull()
        val refusal = generateSequence(failure) { it.cause }.filterIsInstance<java.sql.SQLException>().firstOrNull()
        assertTrue(refusal != null, "the database should have refused it, but got $failure")
        assertEquals(state, refusal!!.sqlState, refusal.message)
    }

    private companion object {
        const val CLASS_CREATE = "item_class.create"
        const val SUPPLIER_READ = "supplier.read"
        const val CODE = "code"
    }
}
