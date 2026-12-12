package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** UC-SAL-003 E29, BR-INT-013 (slice 23e): with the simulated certifier nothing is refused, and the sale records what it finds. */
class SaleIssuerSimulatedApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-003-77 the simulated certifier needs neither the profile nor the establishment`() {
        assertFalse(certifier.real)
        val c = company()
        val bare = c.issued()
        c.query("SELECT * FROM sale WHERE id = ?::uuid", bare).single().let {
            assertNull(it["issuer_nit"])
            assertNull(it["establishment_code"])
        }
        assertEquals("CERTIFICADO", c.felStatus(bare))
        c.owner(
            "INSERT INTO company_profile (tenant_id, legal_name, nit, fiscal_address) VALUES " +
                "('${c.tenant}', 'Empresa de Prueba, S.A.', '1234567K', '5a. avenida 1-23')",
        )
        val withProfile = c.issued()
        c.query("SELECT * FROM sale WHERE id = ?::uuid", withProfile).single().let {
            assertEquals("1234567K", it["issuer_nit"])
            assertNull(it["issuer_trade_name"])
            assertNull(it["issuer_dte_email"])
            assertNull(it["establishment_code"])
        }
    }
}
