package com.bbacore.platform.api.request

/**
 * What is known about the HTTP request being served, for the audit log and the error envelope.
 *
 * [clientAddress] is the address the connection comes from; a forwarded header counts only when the
 * connection comes from a configured proxy (BR-AUTH-003). It is the one value used for the sign-in lock and
 * for `audit_event.ip`.
 */
data class RequestMetadata(
    val traceId: String,
    val clientAddress: String?,
    val userAgent: String?,
) {
    companion object {
        private val holder = ThreadLocal<RequestMetadata?>()

        /** Null outside a request (a job, a test that calls a service directly). */
        fun currentOrNull(): RequestMetadata? = holder.get()

        internal fun <T> runWith(
            metadata: RequestMetadata,
            block: () -> T,
        ): T {
            val previous = holder.get()
            holder.set(metadata)
            try {
                return block()
            } finally {
                if (previous == null) holder.remove() else holder.set(previous)
            }
        }
    }
}
