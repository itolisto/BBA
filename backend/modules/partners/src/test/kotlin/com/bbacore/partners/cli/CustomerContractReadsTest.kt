package com.bbacore.partners.cli

import com.bbacore.partners.api.ContractLineRef
import com.bbacore.partners.api.CustomerContracts
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 21a: the reads `partners.api.CustomerContracts` gives batch billing (UC-BIL-001, UC-BIL-004, UC-BIL-008, UC-BIL-012): the
 * contracts with their customer, a frequency's and a customer's contracts, the lines of contracts, the posts in force over a range
 * and the rates on a date. Fixtures written as the owner; every read in the company's transaction, as its callers run it.
 */
class CustomerContractReadsTest : AbstractApiTest() {
    @Autowired private lateinit var contracts: CustomerContracts

    @Autowired private lateinit var tenants: TenantTransaction

    private class Company {
        val tenant: UUID = TestTenants.create()
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val project: UUID = TestDimensions.project(tenant, "001")
        val product: UUID = UUID.randomUUID()
        private var customers = 0

        init {
            owner(
                "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$product', '$tenant', " +
                    "'SEG-1', 'Servicio de seguridad', 'SERVICIO', false, false)",
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$product', 0, 4500)",
            )
        }

        fun owner(vararg sql: String) {
            TestTenants.asOwner(tenant) { connection -> connection.createStatement().use { s -> sql.forEach { s.executeUpdate(it) } } }
        }

        /** An institutional customer at its round's first step (the reads carry its status as it stands). */
        fun customer(name: String): UUID {
            val (id, round) = UUID.randomUUID() to UUID.randomUUID()
            val n = ++customers
            owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
                "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                    "fiscal_verified, vat_exempt, exemption_document, exemption_valid_until, segment, created_by, updated_by) " +
                    "VALUES ('$id', '$tenant', 'CLI-2026-00000$n', 'PENDIENTE_VALIDACION', '$round', '$name', '${5_900_000 + n}', " +
                    "'NIT', 'EMPRESA', true, " +
                    "true, 'EXE-$n', '2026-12-31', 'INSTITUCIONAL', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            return id
        }

        fun contract(
            customer: UUID,
            reference: String,
            frequency: String?,
            validTo: LocalDate? = null,
        ): UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id, frequency, branch_id, " +
                        "valid_to) VALUES ('$it', '$tenant', '$customer', '$reference', 'Sede', '$project', " +
                        "${frequency?.let { f -> "'$f'" } ?: "NULL"}, '$branch', ${validTo?.let { d -> "'$d'" } ?: "NULL"})",
                )
            }

        fun line(
            contract: UUID,
            number: Int,
            kind: String,
            validFrom: LocalDate? = null,
            validTo: LocalDate? = null,
        ): UUID =
            UUID.randomUUID().also {
                val hours = if (kind == ContractLineRef.PUESTO) "'24x24', 24000, 360000, NULL" else "NULL, NULL, NULL, 2000"
                owner(
                    "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, schedule, " +
                        "shift_hours, monthly_hours, quantity, valid_from, valid_to) " +
                        "VALUES ('$it', '$tenant', '$contract', $number, '$kind', '$product', " +
                        "'Línea $number', $hours, ${validFrom?.let { d -> "'$d'" } ?: "NULL"}, ${validTo?.let { d -> "'$d'" } ?: "NULL"})",
                )
            }

        fun rate(
            line: UUID,
            from: String,
            rate: Long,
        ) = owner(
            "INSERT INTO customer_contract_rate (id, tenant_id, contract_line_id, valid_from, rate) " +
                "VALUES ('${UUID.randomUUID()}', '$tenant', '$line', '$from', $rate)",
        )
    }

    @Test
    fun `the contracts, by frequency and by customer, with their customer`() {
        val c = Company()
        val first = c.customer("Banco Uno, S.A.")
        val second = c.customer("Banco Dos, S.A.")
        val q = c.contract(first, "CT-B", "QUINCENAL")
        val m = c.contract(first, "CT-A", "MENSUAL")
        val none = c.contract(second, "CT-C", null)
        val other = Company()
        val foreign = other.contract(other.customer("Otra, S.A."), "CT-X", "QUINCENAL")
        tenants.execute(c.tenant) {
            val read = contracts.contracts(listOf(q, m, none, foreign))
            assertEquals(setOf(q, m, none), read.keys, "another company's contract is never read")
            val ref = read.getValue(q)
            assertEquals("CT-B", ref.reference)
            assertEquals("QUINCENAL", ref.frequency)
            assertEquals(c.branch, ref.branchId)
            assertEquals(c.project, ref.projectId)
            assertEquals(first, ref.customerId)
            assertEquals("Banco Uno, S.A.", ref.customerLegalName)
            assertEquals("PENDIENTE_VALIDACION", ref.customerStatus)
            assertEquals(ContractLineRef.INSTITUCIONAL, ref.customerSegment)
            assertTrue(ref.customerVatExempt)
            assertEquals(LocalDate.of(2026, 12, 31), ref.customerExemptionValidUntil)
            assertEquals(read, contracts.shareContracts(listOf(q, m, none, foreign)))
            assertEquals(listOf(q), contracts.contractsOfFrequency("QUINCENAL").map { it.id })
            assertEquals(listOf(m, q), contracts.contractsOf(first).map { it.id }, "by reference")
            assertEquals(emptyMap<UUID, Any>(), contracts.contracts(emptyList()))
        }
    }

    @Test
    fun `the lines, the posts in force over a range and the rates on a date`() {
        val c = Company()
        val customer = c.customer("Banco Uno, S.A.")
        val ct1 = c.contract(customer, "CT-1", "QUINCENAL")
        val ended = c.contract(customer, "CT-2", "QUINCENAL", validTo = LocalDate.of(2026, 10, 31))
        val other = c.contract(c.customer("Banco Dos, S.A."), "CT-3", "MENSUAL")
        val post1 = c.line(ct1, 1, ContractLineRef.PUESTO)
        val rental = c.line(ct1, 2, ContractLineRef.RENTA)
        val late = c.line(ct1, 3, ContractLineRef.PUESTO, validFrom = LocalDate.of(2026, 11, 20))
        val old = c.line(ended, 1, ContractLineRef.PUESTO)
        val post3 = c.line(other, 1, ContractLineRef.PUESTO)
        c.rate(post1, "2026-01-01", 10_000)
        c.rate(post1, "2026-11-10", 11_000)
        c.rate(rental, "2026-12-01", 45_000)
        tenants.execute(c.tenant) {
            assertEquals(listOf(post1, rental, late), contracts.contractLines(listOf(ct1)).map { it.id })
            assertEquals(listOf(old, post1, rental, late).toSet(), contracts.contractLines(listOf(ct1, ended)).map { it.id }.toSet())
            val first = LocalDate.of(2026, 11, 1)
            val fifteenth = LocalDate.of(2026, 11, 15)
            assertEquals(setOf(post1, post3), contracts.postsInForce(first, fifteenth, null).map { it.id }.toSet())
            assertEquals(setOf(post1), contracts.postsInForce(first, fifteenth, customer).map { it.id }.toSet())
            assertEquals(
                setOf(post1, late, post3),
                contracts.postsInForce(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 30), null).map { it.id }.toSet(),
            )
            assertEquals(mapOf(post1 to 10_000L), contracts.ratesOn(listOf(post1, rental), LocalDate.of(2026, 11, 9)))
            assertEquals(mapOf(post1 to 11_000L), contracts.ratesOn(listOf(post1, rental), LocalDate.of(2026, 11, 30)))
            assertEquals(
                mapOf(post1 to 11_000L, rental to 45_000L),
                contracts.ratesOn(listOf(post1, rental), LocalDate.of(2026, 12, 1)),
            )
            assertFalse(contracts.ratesOn(emptyList(), LocalDate.of(2026, 12, 1)).isNotEmpty())
        }
        val b = Company()
        tenants.execute(b.tenant) {
            assertEquals(emptyList<Any>(), contracts.contractLines(listOf(ct1)))
            assertEquals(emptyMap<UUID, Long>(), contracts.ratesOn(listOf(post1), LocalDate.of(2026, 12, 1)))
            assertEquals(emptyList<Any>(), contracts.postsInForce(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 15), null))
        }
    }
}
