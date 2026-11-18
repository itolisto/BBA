package com.bbacore.platform.api.list

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.fasterxml.jackson.annotation.JsonInclude

/**
 * What a list endpoint accepts (API_CONVENTIONS.md, sections 5 and 6), declared once per endpoint from its
 * use case: the sortable fields, the default sort, the filter parameters, and whether it is paged.
 *
 * [sortable] and [filters] are whitelists. A client value never reaches SQL: the endpoint maps each
 * [SortKey.field] to a column it knows, and appends the unique id as the last key (CLAUDE.md, "Lists always
 * have a sort").
 */
class ListSpec(
    private val sortable: Set<String>,
    private val defaultSort: List<SortKey>,
    private val filters: Set<String> = emptySet(),
    private val paged: Boolean = true,
) {
    init {
        require(defaultSort.isNotEmpty() && defaultSort.all { it.field in sortable }) { "the default sort uses the whitelist" }
    }

    /** Reads the query string. [parameters] is the servlet's parameter map. */
    fun parse(parameters: Map<String, Array<String>>): ListRequest {
        val accepted = filters + SORT + if (paged) setOf(PAGE, SIZE) else emptySet()
        parameters.keys
            .sorted()
            .firstOrNull { it !in accepted }
            ?.let { throw invalidParam(it) }

        val page = single(parameters, PAGE)?.let { it.toIntOrNull()?.takeIf { n -> n in 1..MAX_PAGE } ?: throw invalidParam(PAGE) } ?: 1
        val size =
            single(parameters, SIZE)?.let {
                val n = it.toIntOrNull() ?: throw invalidParam(SIZE)
                if (n !in 1..MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to MAX_SIZE))
                n
            } ?: DEFAULT_SIZE
        val sort = single(parameters, SORT)?.let { parseSort(it) } ?: defaultSort
        val filterValues = filters.associateWith { parameters[it]?.toList() ?: emptyList() }
        return ListRequest(page, size, sort, filterValues)
    }

    private fun parseSort(text: String): List<SortKey> {
        val keys =
            text.split(",").map { part ->
                val descending = part.startsWith("-")
                val field = part.removePrefix("-")
                if (field !in sortable) {
                    throw ApiException(
                        GenericErrorCode.SORT_FIELD_INVALID,
                        mapOf("field" to field, "allowed" to sortable.sorted()),
                    )
                }
                SortKey(field, descending)
            }
        if (keys.map { it.field }.distinct().size != keys.size) throw invalidParam(SORT)
        return keys
    }

    private fun single(
        parameters: Map<String, Array<String>>,
        name: String,
    ): String? {
        val values = parameters[name] ?: return null
        if (values.size != 1) throw invalidParam(name)
        return values[0]
    }

    private fun invalidParam(name: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to name))

    companion object {
        const val DEFAULT_SIZE = 50
        const val MAX_SIZE = 200

        /** A page this far in is a scan, not browsing (keyset paging is the way past it); it also keeps `offset` inside an Int. */
        const val MAX_PAGE = 100_000
        private const val PAGE = "page"
        private const val SIZE = "size"
        private const val SORT = "sort"
    }
}

/** A parsed list request. [filter] returns the values of a repeated parameter (OR), empty when it was not sent. */
class ListRequest(
    val page: Int,
    val size: Int,
    val sort: List<SortKey>,
    private val filterValues: Map<String, List<String>>,
) {
    val offset: Int get() = (page - 1) * size

    fun filter(name: String): List<String> = filterValues[name] ?: emptyList()
}

/** The list shape of the wire contract (API_CONVENTIONS.md, section 5). */
data class ListResponse<T>(
    val items: List<T>,
    val page: PageInfo,
) {
    companion object {
        /** From a query that fetched one row more than [size], which is how `hasNext` is known without a count. */
        fun <T> ofFetched(
            fetched: List<T>,
            size: Int,
        ): ListResponse<T> = ListResponse(fetched.take(size), PageInfo(size = size, hasNext = fetched.size > size))

        /** A fixed, unpaged set: everything is on the one page. */
        fun <T> ofAll(items: List<T>): ListResponse<T> = ListResponse(items, PageInfo(size = items.size, hasNext = false))
    }
}

/** `nextCursor` exists only in cursor mode and `total` only where the use case allows a count, so both are left out when null. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class PageInfo(
    val size: Int,
    val hasNext: Boolean,
    val nextCursor: String? = null,
    val total: Long? = null,
)
