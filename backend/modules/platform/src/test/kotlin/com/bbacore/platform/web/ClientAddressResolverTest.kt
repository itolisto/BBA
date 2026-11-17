package com.bbacore.platform.web

import org.junit.jupiter.api.Assertions.assertEquals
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
}
