package com.canonbridge.g2770.engine

import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet

object PageSelector {
    private val rangeTokenRegex = Regex("""^\d+(?:-\d+)?$""")

    /**
     * Parses a user-entered page specification (e.g. "1-5, 8") into 1-based page indices.
     * Throws IllegalArgumentException for malformed inputs.
     */
    fun parseRangeSpec(spec: String, totalPages: Int): List<Int> {
        require(totalPages >= 1) { "Document has no pages" }
        val cleaned = spec.replace(Regex("""\s+"""), "")
        if (cleaned.isEmpty()) {
            return (1..totalPages).toList()
        }

        val selected = LinkedHashSet<Int>()
        for (part in cleaned.split(",")) {
            require(rangeTokenRegex.matches(part)) { "Invalid page range '$part' (use e.g. 1-5, 8)" }
            if ("-" in part) {
                val (sStr, eStr) = part.split("-", limit = 2)
                val start = sStr.toInt()
                val end = eStr.toInt()
                require(start >= 1 && end >= start) { "Invalid range '$part'" }
                val clampedEnd = end.coerceAtMost(totalPages)
                for (p in start..clampedEnd) {
                    if (p in 1..totalPages) selected.add(p)
                }
            } else {
                val page = part.toInt()
                require(page >= 1) { "Page numbers start at 1" }
                if (page <= totalPages) selected.add(page)
            }
        }
        return selected.toList()
    }

    /**
     * Selects 0-based page indices matching [rangeSpec], [pageSet] (All/Odd/Even), and [pageOrder].
     */
    fun selectZeroBasedPages(
        totalPages: Int,
        rangeSpec: String,
        pageSet: PageSet,
        pageOrder: PageOrder
    ): List<Int> {
        val oneBased = parseRangeSpec(rangeSpec, totalPages)
        val filtered = when (pageSet) {
            PageSet.ALL -> oneBased
            PageSet.ODD -> oneBased.filter { it % 2 == 1 }
            PageSet.EVEN -> oneBased.filter { it % 2 == 0 }
        }
        val ordered = if (pageOrder == PageOrder.REVERSE) filtered.reversed() else filtered
        return ordered.map { it - 1 }
    }
}
