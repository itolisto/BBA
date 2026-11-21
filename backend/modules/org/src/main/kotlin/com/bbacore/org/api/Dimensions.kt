package com.bbacore.org.api

import java.util.UUID

/**
 * The kinds of dimension value (ADR-0015, UC-DIM). The name is the code the API sends for a kind, as in
 * `JRN_LINE_DIMENSION_INACTIVE`'s `params.dimension`.
 */
enum class DimensionKind {
    REGION,
    BRANCH,
    COST_CENTER,
    BUSINESS_LINE,
    PROJECT,
}

/** One dimension value as other modules see it. */
data class DimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

/**
 * The dimension values of the request's tenant, for the modules that store references to them (`ledger`: the lines of an entry
 * and the defaults of an account). It joins the caller's transaction.
 */
interface Dimensions {
    /**
     * The values of [kind] among [ids]; an id that is not a value of that kind in the tenant is missing from the answer. With
     * [forShare] the rows are locked shared, in id order, until the end of the caller's transaction: a change of a value (its
     * inactivation) waits for the caller, and one in progress is waited for and then read as it committed.
     */
    fun find(
        kind: DimensionKind,
        ids: Collection<UUID>,
        forShare: Boolean = false,
    ): Map<UUID, DimensionRef>

    /**
     * Every value of [kind] in the tenant, in code order: the columns of the stock page (UC-INV-006) and the branch pickers of
     * inventory. A kind has tens of values per company (ADR-0015), so it is one unpaged read.
     */
    fun all(kind: DimensionKind): List<DimensionRef>

    /**
     * [find] for several kinds in one statement, one round trip whatever the number of kinds: the posting reads the values of
     * its lines this way (UC-JRN-001), and the entry's answer too. A kind with no id is answered empty without being read.
     */
    fun findAll(
        ids: Map<DimensionKind, Collection<UUID>>,
        forShare: Boolean = false,
    ): Map<DimensionKind, Map<UUID, DimensionRef>>
}

/**
 * What uses a dimension value, answered by the modules that reference the values (`ledger` implements it): `org` cannot read
 * their tables (backend/CLAUDE.md, "Modules"). Used by UC-DIM-001 ("N mov.") and UC-DIM-004 (a value in use is not deleted).
 */
interface DimensionUsage {
    /**
     * For each of [ids] of [kind], how many journal lines carry it, counted up to [LIMIT]: [LIMIT] means "more than
     * `LIMIT - 1`". A value no line carries may be missing from the answer.
     */
    fun lineCounts(
        kind: DimensionKind,
        ids: Collection<UUID>,
    ): Map<UUID, Int>

    /** The code of the first account, in code order, that names [id] as its default, or null. */
    fun defaultOf(
        kind: DimensionKind,
        id: UUID,
    ): String?

    companion object {
        /** The bound of [lineCounts] (db/CLAUDE.md, "Counters": a bounded count shown "1,000+"). */
        const val LIMIT = 1001
    }
}
