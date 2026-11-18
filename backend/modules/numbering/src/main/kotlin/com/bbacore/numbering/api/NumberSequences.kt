package com.bbacore.numbering.api

/**
 * The document counters of the tenant bound to the transaction (BR-NUM-001).
 *
 * [next] belongs to the transaction of the document that takes the number: if that transaction rolls back, the counter
 * moves back with it, so no number is skipped and none is reused. Two postings of one type and year queue on the counter
 * row until the first commits, which is what makes the numbers gap-free; a wait longer than the database's lock timeout
 * surfaces as `503 SERVICE_UNAVAILABLE` and the caller retries.
 */
interface NumberSequences {
    /** The next number of [type] (two to four capital letters) for [year], formatted `TIPO-YYYY-NNNNNN`. Needs a transaction. */
    fun next(
        type: String,
        year: Int,
    ): String
}
