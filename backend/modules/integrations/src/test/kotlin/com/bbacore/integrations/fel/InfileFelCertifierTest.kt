package com.bbacore.integrations.fel

import com.bbacore.sales.api.FelCertifier
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.util.UUID

/** UC-SAL-003 (slice 23e, BR-INT-013, ADR-0018 amendment 3): the INFILE switch that refuses to start, and the setting table. */
class InfileFelCertifierTest : AbstractApiTest() {
    @Test
    fun `TC-SAL-003-86 bba fel certifier infile refuses to start, and unset adds no certifier`() {
        ApplicationContextRunner()
            .withUserConfiguration(InfileFelCertifier::class.java)
            .withPropertyValues("bba.fel.certifier=infile")
            .run { context ->
                val failure = context.startupFailure
                assertNotNull(failure)
                val causes = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
                assertTrue(
                    causes.any { it.contains("a-11") && it.contains("BR-INT-013") },
                    "the failure names the missing mapping: $causes",
                )
            }
        ApplicationContextRunner()
            .withUserConfiguration(InfileFelCertifier::class.java)
            .run { context ->
                assertNull(context.startupFailure)
                assertEquals(0, context.getBeanNamesForType(FelCertifier::class.java).size)
            }
    }

    @Test
    fun `TC-SAL-003-86 the setting table holds a reference to the secret store and nothing writes it yet`() {
        val tenant = TestTenants.create()
        val other = TestTenants.create()
        val privileges =
            TestTenants
                .query(
                    tenant,
                    "SELECT has_table_privilege('bba_app', 'fel_certifier_setting', 'SELECT') AS r, " +
                        "has_table_privilege('bba_app', 'fel_certifier_setting', 'INSERT') AS i, " +
                        "has_table_privilege('bba_app', 'fel_certifier_setting', 'UPDATE') AS u, " +
                        "has_table_privilege('bba_app', 'fel_certifier_setting', 'DELETE') AS d",
                ).single()
        assertEquals(listOf(true, false, false, false), listOf(privileges["r"], privileges["i"], privileges["u"], privileges["d"]))

        fun insert(
            provider: String = "INFILE",
            reference: String = "secrets/astra/infile",
        ) = "INSERT INTO fel_certifier_setting (tenant_id, provider, secret_ref) VALUES ('$tenant', '$provider', '${reference.replace(
            "'",
            "''",
        )}')"
        assertNull(TestTenants.ownerAttempt(tenant, insert()))
        assertTrue(TestTenants.ownerAttempt(tenant, insert("OTRO"))!!.contains("fel_certifier_setting_provider_ck"))
        // A pasted credential is not a reference: a space, a quote or an equals sign never pass.
        listOf("user=abc", "pass word", "'quoted'", "").forEach {
            assertTrue(TestTenants.ownerAttempt(tenant, insert(reference = it))!!.contains("fel_certifier_setting_secret_ref_ck"), it)
        }
        assertTrue(TestTenants.ownerAttempt(tenant, insert(reference = "x".repeat(201)))!!.contains("fel_certifier_setting_secret_ref_ck"))
        assertTrue(TestTenants.ownerAttempt(tenant, insert(), insert())!!.contains("fel_certifier_setting_tenant_provider_uq"))
        TestTenants.asOwner(tenant) { c -> c.createStatement().use { it.executeUpdate(insert()) } }
        assertTrue(
            TestTenants
                .ownerAttempt(tenant, "DELETE FROM fel_certifier_setting WHERE tenant_id = '$tenant'")!!
                .contains("never deleted"),
        )
        assertTrue(TestTenants.ownerAttempt(tenant, "TRUNCATE fel_certifier_setting")!!.isNotEmpty())
        // Another company's row is not visible, nor writable under the wrong tenant (RLS, forced).
        assertEquals(0, TestTenants.query(other, "SELECT 1 FROM fel_certifier_setting").size)
        assertTrue(
            TestTenants.ownerAttempt(other, insert().replace(tenant.toString(), UUID.randomUUID().toString()))!!.isNotEmpty(),
        )
    }
}
