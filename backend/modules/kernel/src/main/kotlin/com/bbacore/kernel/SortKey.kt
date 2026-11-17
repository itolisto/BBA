package com.bbacore.kernel

/** One key of a list's order: a field of the endpoint's sort whitelist and its direction. */
data class SortKey(
    val field: String,
    val descending: Boolean = false,
)
