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

    /**
     * The number [next] would give now for [type] and [year], without taking it: the counter does not move and no lock is held, so a
     * concurrent document may take it first. For a preview a person confirms (an issue that shows its number); the number is taken
     * with [next] in the transaction of the confirmation, the only call that guarantees the series has no gap.
     */
    fun peek(
        type: String,
        year: Int,
    ): String
}
