package com.makar1.timetable.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the widget height budget.
 *
 * The bug these protect against: the composition gets the *snapped* size bucket from
 * `SizeMode.Responsive`, a coarse ladder reported a 4x3 (≈224dp) as 180dp, the row budget came
 * out as 2, and the widget printed "Ещё 1 →" while half of the card stayed empty.
 */
class WidgetBudgetTest {

    /** The fixed cost of a two-day body: two section titles, the gap, and the safety margin. */
    private fun twoDayFixedDp(): Float =
        WidgetBudget.SECTION_TITLE * 2 + WidgetBudget.SECTION_GAP + WidgetBudget.SAFETY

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
    fun `4x3 two-day body fits today and both tomorrow events`() {
        // The reported widget: 4x3 on a 3-row launcher grid, one past event today, two tomorrow.
        val bodyDp = WidgetBudget.bodyHeight(224f, hasStatusLine = false)
        val capacity = WidgetBudget.rowCapacity(bodyDp - twoDayFixedDp())
        assertEquals(4, capacity)

        val (todayRows, tomorrowRows) = WidgetBudget.twoDayRows(capacity, todayNeed = 1, tomorrowNeed = 2)
        assertEquals(1, todayRows)
        assertEquals(2, tomorrowRows)
    }

    @Test
    fun `two-day split never starves tomorrow when it has events`() {
        val (today, tomorrow) = WidgetBudget.twoDayRows(total = 2, todayNeed = 3, tomorrowNeed = 3)
        assertTrue(tomorrow >= 1)
        assertEquals(2, today + tomorrow)
    }

    @Test
    fun `two-day split gives today everything when tomorrow is empty`() {
        assertEquals(3 to 0, WidgetBudget.twoDayRows(total = 4, todayNeed = 3, tomorrowNeed = 0))
    }

    @Test
    fun `two-day split never assigns more rows than needed`() {
        val (today, tomorrow) = WidgetBudget.twoDayRows(total = 6, todayNeed = 1, tomorrowNeed = 2)
        assertEquals(1, today)
        assertEquals(2, tomorrow)
    }

    @Test
    fun `two-day split survives a single row`() {
        assertEquals(1 to 0, WidgetBudget.twoDayRows(total = 1, todayNeed = 0, tomorrowNeed = 3))
        assertEquals(0 to 0, WidgetBudget.twoDayRows(total = 0, todayNeed = 2, tomorrowNeed = 2))
    }

    @Test
    fun `week rows follow the body height and stay readable`() {
        assertEquals(3, WidgetBudget.weekRows(166f))
        assertEquals(2, WidgetBudget.weekRows(40f))
        assertEquals(7, WidgetBudget.weekRows(400f))
    }

    @Test
    fun `two-day layout fits a 4x3 without any hint`() {
        val layout = WidgetBudget.twoDayLayout(bodyDp = 166f, todayNeed = 1, tomorrowNeed = 2)
        assertEquals(1, layout.todayRows)
        assertEquals(2, layout.tomorrowRows)
        assertEquals(false, layout.todayHasMore)
        assertEquals(false, layout.tomorrowHasMore)
    }

    @Test
    fun `two-day layout prints a hint only when the line fits on top of the rows`() {
        // space = 148 - 48 = 100 => 3 whole rows (78dp) + 22dp spare for one "Ещё" line.
        val layout = WidgetBudget.twoDayLayout(bodyDp = 148f, todayNeed = 1, tomorrowNeed = 5)
        assertEquals(1, layout.todayRows)
        assertEquals(2, layout.tomorrowRows)
        assertEquals(true, layout.tomorrowHasMore)
    }

    @Test
    fun `two-day layout hides the tail silently when there is no room for a hint`() {
        // space = 110 - 48 = 62 => 2 rows, 10dp spare, which is not enough for "Ещё N →".
        val layout = WidgetBudget.twoDayLayout(bodyDp = 110f, todayNeed = 2, tomorrowNeed = 2)
        assertEquals(1, layout.todayRows)
        assertEquals(1, layout.tomorrowRows)
        assertEquals(false, layout.todayHasMore)
        assertEquals(false, layout.tomorrowHasMore)
    }

    @Test
    fun `two-day layout gives everything to today when tomorrow is empty`() {
        val layout = WidgetBudget.twoDayLayout(bodyDp = 166f, todayNeed = 3, tomorrowNeed = 0)
        assertEquals(3, layout.todayRows)
        assertEquals(0, layout.tomorrowRows)
        assertEquals(false, layout.todayHasMore)
        assertEquals(false, layout.tomorrowHasMore)
    }

    @Test
    fun `two-day layout renders nothing for an empty body`() {
        val layout = WidgetBudget.twoDayLayout(bodyDp = 0f, todayNeed = 2, tomorrowNeed = 2)
        assertEquals(0, layout.tomorrowRows)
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
