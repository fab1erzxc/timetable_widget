package com.makar1.timetable.widget

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression tests for the widget height budget in the remaining modes (`TODAY` and `WEEK`).
 */
class WidgetBudgetTest {

    @Test
    fun `body height subtracts header, paddings and status line`() {
        assertEquals(166f, WidgetBudget.bodyHeight(224f, hasStatusLine = false), 0.01f)
        assertEquals(152f, WidgetBudget.bodyHeight(224f, hasStatusLine = true), 0.01f)
    }

    @Test
    fun `body height falls back when glance reports no size`() {
        assertEquals(250f - 28f - 20f - 10f, WidgetBudget.bodyHeight(Float.NaN, false), 0.01f)
        assertEquals(192f, WidgetBudget.bodyHeight(0f, false), 0.01f)
    }

    @Test
    fun `row capacity counts only rows that fully fit`() {
        assertEquals(0, WidgetBudget.rowCapacity(0f))
        assertEquals(0, WidgetBudget.rowCapacity(26f))
        assertEquals(1, WidgetBudget.rowCapacity(45.5f))
        assertEquals(2, WidgetBudget.rowCapacity(60f))
        assertEquals(2, WidgetBudget.rowCapacity(82f, WidgetBudget.ROW_META))
    }

    @Test
    fun `hero grows by a line only when the title wraps`() {
        val oneLine = WidgetBudget.heroHeight(titleChars = 18, textWidthDp = 190f, hasProgress = false)
        val twoLines = WidgetBudget.heroHeight(titleChars = 40, textWidthDp = 190f, hasProgress = false)
        assertEquals(WidgetBudget.HERO_BASE + WidgetBudget.HERO_LINE, oneLine, 0.01f)
        assertEquals(WidgetBudget.HERO_BASE + 2 * WidgetBudget.HERO_LINE, twoLines, 0.01f)
        assertEquals(
            WidgetBudget.HERO_BASE + WidgetBudget.HERO_LINE + WidgetBudget.HERO_PROGRESS,
            WidgetBudget.heroHeight(titleChars = 18, textWidthDp = 190f, hasProgress = true),
            0.01f
        )
    }

    @Test
    fun `today body fits hero and remaining today rows on 4x3 and spills into tomorrow on 4x4`() {
        val compactBody = WidgetBudget.bodyHeight(224f, hasStatusLine = false)
        val heroDp = WidgetBudget.heroHeight(titleChars = 18, textWidthDp = 190f, hasProgress = false)
        assertEquals(2, WidgetBudget.rowCapacity(compactBody - heroDp - WidgetBudget.SECTION_GAP))

        val tallBody = WidgetBudget.bodyHeight(290f, hasStatusLine = false)
        val usedByToday = heroDp + WidgetBudget.SECTION_GAP + WidgetBudget.ROW
        val tomorrowSpace = tallBody - usedByToday - WidgetBudget.SECTION_GAP - WidgetBudget.SECTION_TITLE
        assertEquals(3, WidgetBudget.rowCapacity(tomorrowSpace))
    }

    @Test
    fun `week rows follow the body height and reserve space for more link`() {
        assertEquals(3, WidgetBudget.weekRows(166f))
        assertEquals(3, WidgetBudget.weekRows(166f - WidgetBudget.MORE))
        assertEquals(2, WidgetBudget.weekRows(40f))
        assertEquals(7, WidgetBudget.weekRows(400f))
    }

    @Test
    fun `leftover height becomes row padding instead of a hole`() {
        assertEquals(0f, WidgetBudget.rowPaddingBonus(surplusDp = 0f, rows = 3), 0.01f)
        assertEquals(0f, WidgetBudget.rowPaddingBonus(surplusDp = 3f, rows = 3), 0.01f)
        // 22dp spare over 3 rows => 18dp per row => 3dp per side.
        assertEquals(3f, WidgetBudget.rowPaddingBonus(surplusDp = 22f, rows = 3), 0.01f)
        // The per-side cap keeps a tall widget from turning into a sparse list.
        assertEquals(WidgetBudget.MAX_ROW_PADDING, WidgetBudget.rowPaddingBonus(surplusDp = 200f, rows = 3), 0.01f)
        assertEquals(0f, WidgetBudget.rowPaddingBonus(surplusDp = 60f, rows = 0), 0.01f)
    }
}
