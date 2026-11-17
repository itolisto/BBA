package com.bbacore.kernel

import java.security.SecureRandom
import java.time.Instant
import java.util.UUID

/**
 * Ids are UUID version 7 (ADR-0009): the first 48 bits are the millisecond the id was made, so new rows land
 * at the end of their index, and the rest is random. Used when the application has to know an id before the
 * row exists (a session id that is also a token claim); otherwise the database's `uuidv7()` default is enough.
 */
object UuidV7 {
    private val random = SecureRandom()

    fun generate(at: Instant = Instant.now()): UUID {
        val bytes = ByteArray(16).also(random::nextBytes)
        val millis = at.toEpochMilli()
        for (i in 0 until 6) bytes[i] = (millis shr (8 * (5 - i))).toByte()
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x70).toByte() // version 7
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte() // RFC 9562 variant
        var high = 0L
        var low = 0L
        for (i in 0 until 8) high = (high shl 8) or (bytes[i].toLong() and 0xFF)
        for (i in 8 until 16) low = (low shl 8) or (bytes[i].toLong() and 0xFF)
        return UUID(high, low)
    }
}
