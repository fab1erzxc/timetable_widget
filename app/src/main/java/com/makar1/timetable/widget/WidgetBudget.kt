package com.makar1.timetable.widget

/**
 * Vertical budget of the widget body, in dp.
 *
 * Glance hands the composition the *snapped* size bucket from [TimetableWidget.sizeMode], not the
 * real widget size, and it snaps down. Estimating the height of every block here keeps the body
 * honest: rows are counted from what actually fits, so the widget neither hides an event behind
 * "Ещё N →" while half the card is empty, nor clips the last row.
 */
internal object WidgetBudget {

    /** 14dp top + 14dp bottom padding of `FullContent`. */
    const val OUTER_VERTICAL = 28f

    /** Date line (16.5sp bold). */
    const val HEADER = 20f

    /** Optional sync/error line under the date (10.5sp + 1dp spacer). */
    const val HEADER_STATUS = 14f

    const val HEADER_GAP = 10f

    /** Day section title (11sp) plus the 6dp gap under it. */
    const val SECTION_TITLE = 19f

    const val SECTION_GAP = 10f

    /** One single-line slot row: 13sp title, 2dp padding, 6dp gap. */
    const val ROW = 26f

    /** A slot row that also renders a secondary line (course code, teacher, service). */
    const val ROW_META = 39f

    /** "Ещё N →" line. */
    const val MORE = 20f

    /** Hero card without title lines: padding, meta row, spacers, bottom line. */
    const val HERO_BASE = 62f
    const val HERO_LINE = 19f
    const val HERO_PROGRESS = 11f

    /** Week row: two text lines, the 6dp timeline bar and the gap under the row. */
    const val WEEK_ROW = 42f

    /** Slack for rounding and font metrics we cannot measure. */
    const val SAFETY = 4f

    /** Upper bound of the extra padding added per row side to fill leftover height. */
    const val MAX_ROW_PADDING = 8f

    /** Height available to the mode body after the header has been laid out. */
    fun bodyHeight(widgetHeightDp: Float, hasStatusLine: Boolean): Float {
        val height = if (widgetHeightDp.isFinite() && widgetHeightDp > 0f) widgetHeightDp else 250f
        val status = if (hasStatusLine) HEADER_STATUS else 0f
        return (height - OUTER_VERTICAL - HEADER - status - HEADER_GAP).coerceAtLeast(40f)
    }

    /**
     * Height of the hero card. [textWidthDp] is the inner width of the card, so the title wrap is
     * estimated instead of assumed: a one-line hero must not eat a whole extra row.
     */
    fun heroHeight(titleChars: Int, textWidthDp: Float, hasProgress: Boolean): Float {
        val charsPerLine = (textWidthDp / 8.6f).toInt().coerceAtLeast(10)
        val lines = if (titleChars > charsPerLine) 2 else 1
        val progress = if (hasProgress) HERO_PROGRESS else 0f
        return HERO_BASE + lines * HERO_LINE + progress
    }

    /** Full rows of [stepDp] that fit into [spaceDp]; 0 when even one row does not. */
    fun rowCapacity(spaceDp: Float, stepDp: Float = ROW): Int =
        ((spaceDp - SAFETY) / stepDp).toInt().coerceAtLeast(0)

    /**
     * Splits a row budget between "Сегодня" and "Завтра". Today keeps its events, tomorrow is
     * never starved while it has events, and no row is left unassigned when there is content.
     */
    fun twoDayRows(total: Int, todayNeed: Int, tomorrowNeed: Int): Pair<Int, Int> {
        if (total <= 0) return 0 to 0
        val reserveForTomorrow = if (tomorrowNeed > 0) 1 else 0
        val maxToday = (total - reserveForTomorrow).coerceAtLeast(1).coerceAtMost(total)
        val today = todayNeed.coerceIn(1.coerceAtMost(total), maxToday)
        val tomorrow = (total - today).coerceIn(0, tomorrowNeed.coerceAtLeast(0))
        return today to tomorrow
    }

    fun weekRows(bodyDp: Float): Int = (bodyDp / WEEK_ROW).toInt().coerceIn(2, 7)

    /** Rows and "Ещё N →" hints of a two-day body, already paid for out of [bodyDp]. */
    class TwoDayLayout(
        val todayRows: Int,
        val tomorrowRows: Int,
        val todayHasMore: Boolean,
        val tomorrowHasMore: Boolean
    )

    /**
     * Plans the two-day body end to end: rows first, then whatever height is left over for the
     * "Ещё N →" lines. A hidden event only gets a hint when the line fits on top of the rows, so
     * the widget never clips a row to print "Ещё".
     */
    fun twoDayLayout(bodyDp: Float, todayNeed: Int, tomorrowNeed: Int): TwoDayLayout {
        val fixed = SECTION_TITLE * 2 + SECTION_GAP
        val space = (bodyDp - fixed).coerceAtLeast(0f)
        val rows = ((space - SAFETY) / ROW).toInt().coerceAtLeast(1)
        val (todayRows, tomorrowRows) = twoDayRows(rows, todayNeed, tomorrowNeed)
        val todayHidden = (todayNeed - todayRows).coerceAtLeast(0)
        val tomorrowHidden = (tomorrowNeed - tomorrowRows).coerceAtLeast(0)
        var spare = space - (todayRows + tomorrowRows) * ROW
        val todayMore = todayHidden > 0 && spare >= MORE
        if (todayMore) spare -= MORE
        val tomorrowMore = tomorrowHidden > 0 && spare >= MORE
        return TwoDayLayout(todayRows, tomorrowRows, todayMore, tomorrowMore)
    }

    /**
     * Extra padding per side of a row that eats leftover height, so a short day spreads over the
     * card instead of leaving a hole under the last line. Capped by [MAX_ROW_PADDING].
     */
    fun rowPaddingBonus(surplusDp: Float, rows: Int): Float {
        if (rows <= 0) return 0f
        val usable = surplusDp - SAFETY
        if (usable <= 0f) return 0f
        return (usable / rows / 2f).coerceIn(0f, MAX_ROW_PADDING)
    }
}
