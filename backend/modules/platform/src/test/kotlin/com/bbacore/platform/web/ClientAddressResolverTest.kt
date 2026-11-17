package com.bbacore.platform.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

/** BR-AUTH-003: the address a request counts under is the connection's, unless a configured proxy forwards one. */
class ClientAddressResolverTest {
    private fun request(
        remote: String,
        vararg forwardedFor: String,
    ) = MockHttpServletRequest().apply {
        remoteAddr = remote
        forwardedFor.forEach { addHeader("X-Forwarded-For", it) }
    }

    @Test
    fun `without a configured proxy the forwarded header is ignored`() {
        val resolver = ClientAddressResolver(emptyList())

        assertEquals("203.0.113.50", resolver.resolve(request("203.0.113.50", "198.51.100.1")))
        assertEquals("203.0.113.50", resolver.resolve(request("203.0.113.50")))
    }

    @Test
    fun `a connection that is not a configured proxy cannot name its own address`() {
        val resolver = ClientAddressResolver(listOf("10.0.0.0/8"))

        assertEquals("203.0.113.50", resolver.resolve(request("203.0.113.50", "198.51.100.1")))
    }

    @Test
    fun `from a configured proxy the right-most address that is not a proxy counts`() {
        val resolver = ClientAddressResolver(listOf("10.0.0.0/8", "192.0.2.7"))

        // What the client itself wrote sits to the left and is never believed.
        assertEquals("203.0.113.9", resolver.resolve(request("10.1.2.3", "198.51.100.1, 203.0.113.9")))
        assertEquals("203.0.113.9", resolver.resolve(request("10.1.2.3", "198.51.100.1", "203.0.113.9, 192.0.2.7, 10.9.9.9")))
    }

    @Test
    fun `from a configured proxy with nothing usable the proxy's own address counts`() {
        val resolver = ClientAddressResolver(listOf("10.0.0.0/8"))

        assertEquals("10.1.2.3", resolver.resolve(request("10.1.2.3")))
        assertEquals("10.1.2.3", resolver.resolve(request("10.1.2.3", "203.0.113.9, not-an-address")))
        assertEquals("10.1.2.3", resolver.resolve(request("10.1.2.3", "10.4.4.4")))
    }

    @Test
    fun `IPv6 proxies and clients`() {
        val resolver = ClientAddressResolver(listOf("fd00::/8"))

        assertEquals("2001:db8:0:0:0:0:0:5", resolver.resolve(request("fd00::1", "2001:db8::5")))
        assertEquals("2001:db8:0:0:0:0:0:1", resolver.resolve(request("2001:db8::1", "198.51.100.1")))
    }

    // --- the setting every deployment must state, and the first sight of the misconfiguration it prevents ---

    @Test
    fun `the setting must be stated, and an empty one is refused with the reason`() {
        listOf(emptyList(), listOf(""), listOf(" ", "")).forEach { setting ->
            val failure = assertThrows(IllegalStateException::class.java) { ClientAddressResolver.fromSetting(setting) }
            assertTrue(failure.message!!.contains("BBA_TRUSTED_PROXIES") && failure.message!!.contains("none"), failure.message)
        }
    }

    @Test
    fun `none means clients connect directly, and cannot be mixed with addresses`() {
        val direct = ClientAddressResolver.fromSetting(listOf("none"))
        assertEquals("203.0.113.50", direct.resolve(request("203.0.113.50", "198.51.100.1")))

        assertThrows(IllegalStateException::class.java) { ClientAddressResolver.fromSetting(listOf("none", "10.0.0.0/8")) }
    }

    @Test
    fun `addresses and blocks are accepted, a bad one is refused`() {
        val behindBalancer = ClientAddressResolver.fromSetting(listOf("10.0.0.0/8"))
        assertEquals("203.0.113.9", behindBalancer.resolve(request("10.1.2.3", "203.0.113.9")))

        assertThrows(IllegalArgumentException::class.java) { ClientAddressResolver.fromSetting(listOf("not-an-address")) }
    }

    @Test
    fun `a forwarded header from an untrusted private address is reported once`() {
        val reports = mutableListOf<String>()
        val resolver = ClientAddressResolver(emptyList(), reports::add)

        repeat(3) { resolver.resolve(request("10.1.2.3", "203.0.113.9")) }
        resolver.resolve(request("10.1.2.4", "203.0.113.9"))
        resolver.resolve(request("fd00::7", "203.0.113.9"))
        resolver.resolve(request("100.64.1.1", "203.0.113.9"))
        resolver.resolve(request("127.0.0.1", "203.0.113.9"))

        assertEquals(listOf("10.1.2.3", "10.1.2.4", "fd00:0:0:0:0:0:0:7", "100.64.1.1", "127.0.0.1"), reports)
    }

    @Test
    fun `nothing is reported for a trusted proxy, a request without the header, or a public address`() {
        val reports = mutableListOf<String>()
        val resolver = ClientAddressResolver(listOf("10.0.0.0/8"), reports::add)

        resolver.resolve(request("10.1.2.3", "203.0.113.9"))
        resolver.resolve(request("172.16.0.5"))
        // An internet client sending a header of its own can neither trigger nor use up the report.
        repeat(100) { resolver.resolve(request("203.0.113.${it + 1}", "198.51.100.1")) }

        assertEquals(emptyList<String>(), reports)
    }

    @Test
    fun `at most 32 addresses are ever reported`() {
        val reports = mutableListOf<String>()
        val resolver = ClientAddressResolver(emptyList(), reports::add)

        repeat(100) { resolver.resolve(request("10.0.0.${it + 1}", "203.0.113.9")) }

        assertEquals(32, reports.size)
    }
}
