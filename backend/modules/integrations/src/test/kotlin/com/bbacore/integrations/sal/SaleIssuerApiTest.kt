package com.bbacore.integrations.sal

import com.bbacore.sales.api.FelAuthorization
import com.bbacore.sales.api.FelCancellation
import com.bbacore.sales.api.FelCertification
import com.bbacore.sales.api.FelCertifier
import com.bbacore.sales.api.FelDocument
import com.bbacore.sales.api.FelLookup
import com.bbacore.sales.api.FelOutboxJob
import com.bbacore.sales.api.FelUnreachableException
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * UC-SAL-003 E29 and BR-INT-013 (slice 23e): with a real certifier, the issuer and the branch's establishment are checked before
 * anything is posted, recorded on the sale, and the DTE built again on each attempt is the one recorded. A stand-in certifier whose
 * `real` is true takes the place of the simulated one (switched off by the empty setting), since INFILE's own cannot be built yet.
 */
@TestPropertySource(properties = ["bba.fel.certifier="])
@Import(SaleIssuerApiTest.RealCertifier::class)
class SaleIssuerApiTest : AbstractApiTest() {
    /** The stand-in: a real certifier (the default of the interface) that keeps the documents it is sent. */
    object Stand : FelCertifier {
        val documents = mutableListOf<FelDocument>()

        @Volatile var unreachable = false

        override fun certify(document: FelDocument): FelCertification {
            if (unreachable) throw FelUnreachableException("down")
            documents += document
            return FelCertification.Certified(FelAuthorization(UUID.randomUUID(), "A", "1${documents.size}", Instant.now()))
        }

        override fun cancel(
            reference: UUID,
            reason: String,
        ): FelCancellation = FelCancellation.Cancelled(Instant.now())

        override fun find(reference: UUID): FelLookup = FelLookup.None
    }

    @TestConfiguration
    class RealCertifier {
        @Bean
        fun realCertifier(): FelCertifier = Stand
    }

    @Autowired
    private lateinit var worker: FelOutboxJob

    @BeforeEach
    fun reset() {
        Stand.documents.clear()
        Stand.unreachable = false
    }

    private fun company() = SalesCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun profile(c: SalesCompany) =
        c.owner(
            "INSERT INTO company_profile (tenant_id, legal_name, trade_name, nit, fiscal_address, dte_email) VALUES " +
                "('${c.tenant}', 'Empresa de Prueba, S.A.', 'Prueba', '1234567K', '5a. avenida 1-23, zona 10', 'dte@prueba.test')",
        )

    private fun establishment(c: SalesCompany) =
        c.owner(
            "INSERT INTO fel_establishment (tenant_id, code, name, address) VALUES ('${c.tenant}', 7, 'Sucursal Siete', '6a. calle 4-56')",
            "UPDATE branch SET establishment_id = (SELECT id FROM fel_establishment WHERE tenant_id = '${c.tenant}' AND code = 7), " +
                "version = version + 1 WHERE id = '${c.b1}'",
        )

    @Test
    fun `TC-SAL-003-77 a real certifier needs the issuer and the establishment, and the sale records them`() {
        val c = company()
        // No profile, no establishment: both are missing, nothing is saved and no number is taken.
        c
            .issue(c.body())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("SAL_FEL_ISSUER_INCOMPLETE"))
            .andExpect(jsonPath("$.params.missing[0]").value("ISSUER"))
            .andExpect(jsonPath("$.params.missing[1]").value("ESTABLISHMENT"))
        assertEquals(0L, c.saleCount())
        assertNull(c.counter("VTA"))

        profile(c)
        c
            .issue(c.body())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.params.missing[0]").value("ESTABLISHMENT"))
            .andExpect(jsonPath("$.params.missing[1]").doesNotExist())
        // The branch without an establishment is the one refused; the other branch is checked on its own.
        assertEquals(0L, c.saleCount())

        establishment(c)
        val id = c.issued()
        val row = c.query("SELECT * FROM sale WHERE id = ?::uuid", id).single()
        assertEquals("1234567K", row["issuer_nit"])
        assertEquals("Empresa de Prueba, S.A.", row["issuer_legal_name"])
        assertEquals("Prueba", row["issuer_trade_name"])
        assertEquals("5a. avenida 1-23, zona 10", row["issuer_fiscal_address"])
        assertEquals("dte@prueba.test", row["issuer_dte_email"])
        assertEquals(7, row["establishment_code"])
        assertEquals("Sucursal Siete", row["establishment_name"])
        assertEquals("6a. calle 4-56", row["establishment_address"])
        val sent = Stand.documents.single()
        assertEquals("1234567K", sent.issuer!!.nit)
        assertEquals("Empresa de Prueba, S.A.", sent.issuer!!.legalName)
        assertEquals(7, sent.establishment!!.code)
        assertEquals("CERTIFICADO", c.felStatus(id))

        // As the owner: the snapshot is frozen with the sale (the guard compares whole rows) ...
        assertTrue(
            c
                .ownerError("UPDATE sale SET issuer_legal_name = 'Otra', version = version + 1 WHERE id = '$id'")!!
                .contains("is not a change of BR-SAL-010"),
        )

        // ... and, the guard set aside in a rolled-back transaction, each check breaks on its own.
        fun checked(sql: String) = TestTenants.ownerAttempt(c.tenant, "ALTER TABLE sale DISABLE TRIGGER sale_guard_tg", sql)
        assertTrue(checked("UPDATE sale SET issuer_nit = NULL WHERE id = '$id'")!!.contains("sale_issuer_snapshot_ck"))
        assertTrue(
            checked(
                "UPDATE sale SET issuer_trade_name = NULL, issuer_nit = NULL, issuer_legal_name = NULL, issuer_fiscal_address = NULL WHERE id = '$id'",
            )!!.contains("sale_issuer_snapshot_ck"),
        )
        assertTrue(checked("UPDATE sale SET issuer_nit = '012' WHERE id = '$id'")!!.contains("sale_issuer_snapshot_ck"))
        assertTrue(checked("UPDATE sale SET establishment_name = NULL WHERE id = '$id'")!!.contains("sale_establishment_snapshot_ck"))
        assertTrue(checked("UPDATE sale SET establishment_code = 1000 WHERE id = '$id'")!!.contains("sale_establishment_snapshot_ck"))
    }

    @Test
    fun `TC-SAL-003-77 a retry sends the document as it was recorded, not the profile as it is now`() {
        val c = company()
        profile(c)
        establishment(c)
        Stand.unreachable = true
        val id = c.issued()
        assertEquals("PENDIENTE", c.felStatus(id))
        c.owner(
            "UPDATE company_profile SET legal_name = 'Nombre Cambiado', version = version + 1 WHERE tenant_id = '${c.tenant}'",
            "UPDATE fel_establishment SET name = 'Otro Nombre', version = version + 1 WHERE tenant_id = '${c.tenant}' AND code = 7",
        )
        Stand.unreachable = false
        clock.advance(Duration.ofMinutes(61))
        val attempted =
            try {
                worker.runFor(c.tenant)
            } finally {
                clock.advance(Duration.ofMinutes(-61))
            }
        assertEquals(1, attempted)
        assertEquals("CERTIFICADO", c.felStatus(id))
        val sent = Stand.documents.single()
        assertEquals("Empresa de Prueba, S.A.", sent.issuer!!.legalName)
        assertEquals("Sucursal Siete", sent.establishment!!.name)
    }
}
