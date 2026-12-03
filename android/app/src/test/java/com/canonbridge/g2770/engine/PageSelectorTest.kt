package com.canonbridge.g2770.engine

import com.canonbridge.g2770.model.PageOrder
import com.canonbridge.g2770.model.PageSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PageSelectorTest {
    @Test
    fun `odd and even selection handles ranges and reverse order`() {
        assertEquals(
            listOf(6, 4, 2, 0),
            PageSelector.selectZeroBasedPages(7, "", PageSet.ODD, PageOrder.REVERSE)
        )
        assertEquals(
            listOf(1, 3, 5),
            PageSelector.selectZeroBasedPages(7, "", PageSet.EVEN, PageOrder.NORMAL)
        )
        assertEquals(
            listOf(2, 4),
            PageSelector.selectZeroBasedPages(10, "2-5, 8", PageSet.ODD, PageOrder.NORMAL)
        )
    }

    @Test
    fun `custom range parses and clamps cleanly`() {
        assertEquals(
            listOf(2, 3, 4, 5, 8),
            PageSelector.parseRangeSpec("2-5, 8", 10)
        )
        assertEquals(
            listOf(2, 3, 4, 5),
            PageSelector.parseRangeSpec("2-15, 99", 5)
        )
        assertEquals(
            listOf(0, 2, 4),
            PageSelector.selectZeroBasedPages(6, "1-6", PageSet.ODD, PageOrder.NORMAL)
        )
        assertEquals(
            listOf(1, 3, 5),
            PageSelector.selectZeroBasedPages(6, "1-6", PageSet.EVEN, PageOrder.NORMAL)
        )
    }

    @Test
    fun `rejects invalid page range syntax`() {
        assertThrows(IllegalArgumentException::class.java) {
            PageSelector.parseRangeSpec("5-2", 10)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PageSelector.parseRangeSpec("abc", 10)
        }
    }

    @Test
    fun `formats remaining pages into compact resume range`() {
        assertEquals("4-7", PageSelector.formatPageRangeSpec(listOf(4, 5, 6, 7)))
        assertEquals("4, 6-8, 10", PageSelector.formatPageRangeSpec(listOf(10, 8, 6, 7, 4, 4)))
        assertEquals("", PageSelector.formatPageRangeSpec(emptyList()))
    }
}
