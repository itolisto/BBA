package com.bbacore.platform.api.list

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * The opaque cursor of a keyset list (API_CONVENTIONS.md, section 5): the sort key of the last row a page returned, so the next
 * page starts right after it whatever was inserted meanwhile. The client sends it back untouched; anything this code did not write,
 * or a cursor issued for other filters, answers `400 CURSOR_INVALID`. It carries only the values the row already showed, so it needs no signature: a made-up one can only
 * start the same tenant's list somewhere else.
 */
object Cursor {
    private const val SEPARATOR = "\u001F"

    /** A cursor for the list identified by [scope] (the endpoint and the filters the page was read with). */
    fun encode(
        scope: String,
        vararg parts: String,
    ): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            (listOf(scope) + parts).joinToString(SEPARATOR).toByteArray(StandardCharsets.UTF_8),
        )

    /** The [count] parts of [cursor], or `CURSOR_INVALID` when it is malformed or was issued for another [scope]. */
    fun decode(
        cursor: String,
        scope: String,
        count: Int,
    ): List<String> {
        val parts =
            runCatching { String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(SEPARATOR) }
                .getOrElse { throw invalid() }
        if (parts.size != count + 1 || parts[0] != scope || parts.any { it.isEmpty() }) throw invalid()
        return parts.drop(1)
    }

    fun invalid() = ApiException(GenericErrorCode.CURSOR_INVALID)
}
