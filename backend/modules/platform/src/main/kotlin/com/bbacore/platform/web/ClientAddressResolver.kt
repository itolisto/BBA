package com.bbacore.platform.web

import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * The network address a request comes from (BR-AUTH-003).
 *
 * It is the connection's address. `X-Forwarded-For` is read only when the connection comes from a configured
 * proxy, and then the right-most entry that is not itself a proxy is taken: entries to the left of it are
 * whatever the client chose to send. Without this rule a client could name a new address on every attempt
 * and the sign-in lock would never fire.
 *
 * The opposite mistake is worse, because the lock counts per address (BR-AUTH-003): behind a load balancer that is
 * not listed, every caller has the balancer's address and five failures by anyone lock everybody. So the setting
 * has no default ([fromSetting] refuses to start without a decision), and the first forwarded request that
 * arrives from an untrusted private address is reported once ([onUntrustedForwarding]).
 */
internal class ClientAddressResolver(
    trustedProxies: List<String>,
    private val onUntrustedForwarding: (String) -> Unit = {},
) {
    private val trusted = trustedProxies.filter { it.isNotBlank() }.map { Block.parse(it.trim()) }
    private val reported = ConcurrentHashMap.newKeySet<String>()

    fun resolve(request: HttpServletRequest): String {
        val remote = literal(request.remoteAddr) ?: return request.remoteAddr
        if (!isTrusted(remote)) {
            if (request.getHeaders("X-Forwarded-For").hasMoreElements()) noticeUntrustedForwarding(remote)
            return remote.hostAddress
        }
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

    /**
     * A forwarded header from a connection that is not a configured proxy is what a missing `trusted-proxies` looks like.
     * Reported once per address, only for private addresses (a load balancer is one; an internet client sending a
     * header of its own is noise), and for at most [MAX_REPORTED] addresses, so no client can fill the log or the set.
     */
    private fun noticeUntrustedForwarding(remote: InetAddress) {
        if (!isPrivate(remote) || reported.size >= MAX_REPORTED) return
        if (reported.add(remote.hostAddress)) onUntrustedForwarding(remote.hostAddress)
    }

    private fun isPrivate(address: InetAddress): Boolean {
        val bytes = address.address
        val uniqueLocal = bytes.size == IPV6_BYTES && (bytes[0].toInt() and ULA_MASK) == ULA_PREFIX
        val sharedSpace =
            bytes.size == IPV4_BYTES && bytes[0].toInt() == SHARED_FIRST && (bytes[1].toInt() and SHARED_MASK) == SHARED_SECOND
        return address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress || uniqueLocal || sharedSpace
    }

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

    companion object {
        const val NO_PROXY = "none"
        private const val MAX_REPORTED = 32
        private const val IPV4_BYTES = 4
        private const val IPV6_BYTES = 16
        private const val ULA_MASK = 0xFE
        private const val ULA_PREFIX = 0xFC
        private const val SHARED_FIRST = 100
        private const val SHARED_MASK = 0xC0
        private const val SHARED_SECOND = 0x40
        private val logger = LoggerFactory.getLogger("com.bbacore.security")

        /**
         * The resolver for the `bba.http.trusted-proxies` setting, which every deployment must state: the addresses or
         * CIDR blocks of its load balancers, or `none` when the API is reached directly. Empty is refused.
         */
        fun fromSetting(setting: List<String>): ClientAddressResolver {
            val entries = setting.map { it.trim() }.filter { it.isNotEmpty() }
            check(entries.isNotEmpty()) {
                "bba.http.trusted-proxies (BBA_TRUSTED_PROXIES) is not set. The sign-in lock counts failures per network address, " +
                    "so the API must know whether a load balancer sits in front of it: list the balancer's addresses or CIDR blocks, " +
                    "or write '$NO_PROXY' when clients connect directly. Left unsaid, every caller behind a balancer would share " +
                    "its address and five failed sign-ins by anyone would lock everybody out (BR-AUTH-003)."
            }
            if (NO_PROXY in entries) {
                check(entries.size == 1) { "bba.http.trusted-proxies: '$NO_PROXY' cannot be combined with addresses: $entries" }
                return ClientAddressResolver(emptyList(), ::warnUntrusted)
            }
            return ClientAddressResolver(entries, ::warnUntrusted)
        }

        private fun warnUntrusted(address: String) {
            logger.warn(
                "X-Forwarded-For arrived from {}, which is not in bba.http.trusted-proxies, so it was ignored and every caller " +
                    "behind {} shares one address for the sign-in lock (BR-AUTH-003). If {} is your load balancer, add its " +
                    "address range to bba.http.trusted-proxies (BBA_TRUSTED_PROXIES).",
                address,
                address,
                address,
            )
        }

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
