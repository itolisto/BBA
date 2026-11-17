package com.bbacore.platform.web

import jakarta.servlet.http.HttpServletRequest
import java.net.InetAddress

/**
 * The network address a request comes from (BR-AUTH-003).
 *
 * It is the connection's address. `X-Forwarded-For` is read only when the connection comes from a configured
 * proxy, and then the right-most entry that is not itself a proxy is taken: entries to the left of it are
 * whatever the client chose to send. Without this rule a client could name a new address on every attempt
 * and the sign-in lock would never fire.
 */
internal class ClientAddressResolver(
    trustedProxies: List<String>,
) {
    private val trusted = trustedProxies.filter { it.isNotBlank() }.map { Block.parse(it.trim()) }

    fun resolve(request: HttpServletRequest): String {
        val remote = literal(request.remoteAddr) ?: return request.remoteAddr
        if (!isTrusted(remote)) return remote.hostAddress
        val forwarded =
            request
                .getHeaders("X-Forwarded-For")
                .asSequence()
                .flatMap { it.split(",") }
                .map { it.trim() }
                .toList()
        for (entry in forwarded.asReversed()) {
            val address = literal(entry) ?: break
            if (!isTrusted(address)) return address.hostAddress
        }
        return remote.hostAddress
    }

    private fun isTrusted(address: InetAddress) = trusted.any { it.contains(address) }

    private class Block(
        private val network: ByteArray,
        private val prefixBits: Int,
    ) {
        fun contains(address: InetAddress): Boolean {
            val bytes = address.address
            if (bytes.size != network.size) return false
            for (bit in 0 until prefixBits) {
                val mask = 0x80 shr (bit % 8)
                if ((bytes[bit / 8].toInt() and mask) != (network[bit / 8].toInt() and mask)) return false
            }
            return true
        }

        companion object {
            fun parse(text: String): Block {
                val address = requireNotNull(literal(text.substringBefore("/"))) { "bba.http.trusted-proxies: '$text' is not an address" }
                val bits = address.address.size * 8
                val prefix = if ("/" in text) text.substringAfter("/").toInt() else bits
                require(prefix in 0..bits) { "bba.http.trusted-proxies: '$text' has a wrong prefix length" }
                return Block(address.address, prefix)
            }
        }
    }

    private companion object {
        private val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        private val ipv6 = Regex("^[0-9a-fA-F:.]{2,45}$")

        /** Parses an address written as digits. A host name is never resolved: that would be a DNS lookup per request. */
        fun literal(text: String?): InetAddress? {
            if (text == null) return null
            val isLiteral = ipv4.matches(text) || (":" in text && ipv6.matches(text))
            return if (isLiteral) runCatching { InetAddress.getByName(text) }.getOrNull() else null
        }
    }
}
