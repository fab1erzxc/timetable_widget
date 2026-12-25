package com.makar1.timetable.ui.schedule

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Rect
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.makar1.timetable.AttendanceRiskBadge
import com.makar1.timetable.EventFilter
import com.makar1.timetable.R
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.StudyException
import com.makar1.timetable.databinding.ItemScheduleDayBinding
import com.makar1.timetable.databinding.ItemScheduleEventBinding
import com.makar1.timetable.databinding.ScreenScheduleBinding
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.util.TimeUtils
import com.makar1.timetable.widget.WidgetMode
import java.time.LocalDateTime

/**
 * Renders the Schedule tab (setup banner, semester-ended banner, mode/category toggles,
 * and projected event cards) using XML Views + ViewBinding.
 */
@SuppressLint("ClickableViewAccessibility")
class ScheduleScreen(
    private val binding: ScreenScheduleBinding,
    private val onModeSelected: (WidgetMode) -> Unit,
    private val onFilterSelected: (EventFilter) -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onEventClicked: (ScheduleEvent) -> Unit = {},
    private val isStudyEventModified: (ScheduleEvent) -> Boolean = { false },
    private val isStudyHoliday: (String) -> Boolean = { false },
    private val onCancelStudyEvent: (ScheduleEvent) -> Unit = {},
    private val onOverrideStudyEvent: (ScheduleEvent, String, String, String) -> Boolean = { _, _, _, _ -> false },
    private val onToggleStudyHoliday: (String) -> Unit = {},
    private val onRestoreStudyEvent: (ScheduleEvent) -> Unit = {},
    private val onRestoreCanceledException: (StudyException) -> Unit = {},
    detailsCallbacks: EventDetailsCallbacks? = null,
    private val scrollHost: ScrollView? = null
) {

    private var rendering = false
    private var hasAutoScrolled = false
    private var quickActionDialog: AlertDialog? = null
    private val detailsSheet: EventDetailsBottomSheet? = detailsCallbacks?.let {
        EventDetailsBottomSheet(binding.root.context, it)
    }

    init {
        binding.setupBanner.setOnClickListener { onOpenSettings() }
        binding.semesterEndedBanner.setOnClickListener { onOpenSettings() }
        binding.semesterEndedSettingsBtn.setOnClickListener { onOpenSettings() }

        scrollHost?.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_MOVE) {
                hasAutoScrolled = true
            }
            false
        }

        binding.scheduleModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || rendering) return@addOnButtonCheckedListener
            val mode = MODE_BUTTONS.firstOrNull { it.first == checkedId }?.second ?: WidgetMode.TODAY
            onModeSelected(mode)
        }

        binding.filterGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || rendering) return@addOnButtonCheckedListener
            val filter = FILTER_BUTTONS.firstOrNull { it.first == checkedId }?.second ?: EventFilter.ALL
            onFilterSelected(filter)
        }
    }

    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun dismissDialogs() {
        runCatching { quickActionDialog?.dismiss() }
        quickActionDialog = null
        detailsSheet?.dismiss()
    }

    fun render(state: ScheduleUiState) {
        rendering = true
        try {
            renderBanner(state.setupBannerText)
            renderSemesterEndedBanner(state.isSemesterEnded, state.semesterEndDate)
            syncToggleGroups(state.mode, state.filter)
            renderSections(state)
            detailsSheet?.render(state.selectedEventDetails)
        } finally {
            rendering = false
        }
    }

    private fun renderBanner(bannerText: String?) {
        if (bannerText.isNullOrBlank()) {
            binding.setupBanner.visibility = View.GONE
        } else {
            binding.setupBanner.visibility = View.VISIBLE
            binding.setupBannerText.text = bannerText
        }
    }

    private fun renderSemesterEndedBanner(isSemesterEnded: Boolean, semesterEndDate: String?) {
        if (!isSemesterEnded || semesterEndDate.isNullOrBlank()) {
            binding.semesterEndedBanner.visibility = View.GONE
            return
        }
        binding.semesterEndedBanner.visibility = View.VISIBLE
        val formattedDate = EventFormat.shortDate(semesterEndDate)
        binding.semesterEndedSubtitle.text = binding.root.context.getString(
            R.string.semester_ended_subtitle,
            formattedDate
        )
    }

    private fun syncToggleGroups(mode: WidgetMode, filter: EventFilter) {
        val modeBtn = MODE_BUTTONS.first { it.second == mode }.first
        if (binding.scheduleModeGroup.checkedButtonId != modeBtn) {
            binding.scheduleModeGroup.check(modeBtn)
        }

        val filterBtn = FILTER_BUTTONS.first { it.second == filter }.first
        if (binding.filterGroup.checkedButtonId != filterBtn) {
            binding.filterGroup.check(filterBtn)
        }
    }

    private fun renderSections(state: ScheduleUiState) {
        val container = binding.scheduleContainer
        container.removeAllViews()
        val zone = TimeUtils.zone(state.snapshot.timezone)
        val now = state.now ?: LocalDateTime.now(zone)
        val inflater = LayoutInflater.from(container.context)
        val projection = state.projection
        val targetEventId = projection.autoScrollTargetEventId
        var autoScrollTargetView: View? = null
        var autoScrollTargetIndex = -1

        for (section in projection.sections) {
            val headerBinding = ItemScheduleDayBinding.inflate(inflater, container, false)
            headerBinding.dayHeaderTitle.text = section.title
            headerBinding.dayHeaderCount.text = section.countText
            container.addView(headerBinding.root)

            if (section.isStudyHoliday && section.date.isNotBlank()) {
                addRestoreRow(
                    container = container,
                    label = container.context.getString(R.string.study_day_holiday_banner),
                    onRestore = {
                        onToggleStudyHoliday(section.date)
                        Toast.makeText(
                            container.context,
                            R.string.study_action_holiday_removed_toast,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            } else {
                for (canceled in section.canceledStudyLessons) {
                    val summary = listOf(canceled.start, canceled.title)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifBlank { container.context.getString(R.string.event_details_kind_study) }
                    addRestoreRow(
                        container = container,
                        label = container.context.getString(R.string.study_day_canceled_lesson, summary),
                        onRestore = {
                            onRestoreCanceledException(canceled)
                            Toast.makeText(
                                container.context,
                                R.string.study_action_restored_toast,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }

            section.events.forEachIndexed { index, event ->
                val cardBinding = ItemScheduleEventBinding.inflate(inflater, container, false)
                val progressPercent = projection.activeProgressByEventId[event.id]
                bindEventCard(
                    card = cardBinding,
                    event = event,
                    workPriceText = projection.workCardPriceText(event),
                    attendanceBadge = section.attendanceBadgeFor(event),
                    now = now,
                    progressPercent = progressPercent
                )
                container.addView(cardBinding.root)
                if (targetEventId != null && event.id == targetEventId && autoScrollTargetView == null) {
                    autoScrollTargetView = cardBinding.root
                    autoScrollTargetIndex = index
                }
            }
        }

        if (projection.isEmpty) {
            addEmptyCard(inflater, container, projection.emptyTitle, projection.emptySubtitle)
        }

        maybeAutoScroll(projection.isEmpty, autoScrollTargetView, autoScrollTargetIndex)
    }

    private fun maybeAutoScroll(isEmpty: Boolean, targetView: View?, targetIndex: Int) {
        if (hasAutoScrolled || isEmpty || binding.root.visibility != View.VISIBLE) return
        hasAutoScrolled = true
        val host = scrollHost ?: return
        if (targetView == null || targetIndex <= 0) return
        host.post {
            if (!targetView.isAttachedToWindow) return@post
            val rect = Rect()
            targetView.getDrawingRect(rect)
            runCatching {
                host.offsetDescendantRectToMyCoords(targetView, rect)
            }.onSuccess {
                val topMarginPx = (12 * host.resources.displayMetrics.density).toInt()
                val targetY = (rect.top - topMarginPx).coerceAtLeast(0)
                host.smoothScrollTo(0, targetY)
            }
        }
    }

    private fun bindEventCard(
        card: ItemScheduleEventBinding,
        event: ScheduleEvent,
        workPriceText: String?,
        attendanceBadge: AttendanceRiskBadge?,
        now: LocalDateTime,
        progressPercent: Int?
    ) {
        val context = card.root.context
        val past = !EventFormat.isUpcoming(event, now)
        val canceled = EventFormat.isCanceled(event)
        val mutedColor = ContextCompat.getColor(context, R.color.muted)
        val textColor = ContextCompat.getColor(context, R.color.text)

        val accentColorRes = when {
            canceled || past -> R.color.muted
            event.isStudy -> R.color.study
            else -> R.color.work
        }
        val softColorRes = when {
            canceled || past -> R.color.card_subtle
            event.isStudy -> R.color.study_soft
            else -> R.color.work_soft
        }
        val accentColor = ContextCompat.getColor(context, accentColorRes)
        val softColor = ContextCompat.getColor(context, softColorRes)

        card.eventStartTime.apply {
            text = EventFormat.hhmm(event.start)
            setTextColor(if (past || canceled) mutedColor else textColor)
        }
        card.eventEndTime.text = EventFormat.hhmm(event.end)
        card.eventAccentBar.backgroundTintList = ColorStateList.valueOf(accentColor)

        val kind = EventFormat.kindLabel(event)
        val timing = EventFormat.countdown(event, now)
        card.eventKicker.apply {
            text = if (timing.isBlank()) kind else "$kind · $timing"
            setTextColor(accentColor)
        }

        card.eventTitle.apply {
            text = EventFormat.displayTitle(event)
            setTextColor(if (past || canceled) mutedColor else textColor)
        }

        val details = EventFormat.metaLine(event, showClient = true, includeClientInLine = true)
        card.eventDetails.apply {
            if (details.isNullOrBlank()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = details
            }
        }

        bindRightBox(card, event, workPriceText, attendanceBadge, accentColor, softColor)
        if (progressPercent != null) {
            card.eventProgressBar.visibility = View.VISIBLE
            card.eventProgressBar.setIndicatorColor(accentColor)
            card.eventProgressBar.trackColor = softColor
            card.eventProgressBar.setProgressCompat(progressPercent, false)
        } else {
            card.eventProgressBar.visibility = View.GONE
        }
        card.root.alpha = if (past || canceled) 0.72f else 1f
        card.root.setOnClickListener { onEventClicked(event) }
        if (event.isStudy && !event.isExam) {
            card.root.setOnLongClickListener {
                showStudyQuickActionsDialog(event)
                true
            }
        } else {
            card.root.setOnLongClickListener(null)
        }
    }

    private fun showStudyQuickActionsDialog(event: ScheduleEvent) {
        val context = binding.root.context
        val dateIso = event.start.take(10)
        val modified = isStudyEventModified(event)
        val holiday = isStudyHoliday(dateIso)

        val labels = mutableListOf(
            context.getString(R.string.event_details_cancel_lesson),
            context.getString(R.string.event_details_override_lesson),
            context.getString(
                if (holiday) R.string.event_details_remove_holiday else R.string.event_details_make_holiday
            )
        )
        if (modified) {
            labels += context.getString(R.string.event_details_restore_lesson)
        }

        quickActionDialog?.dismiss()
        quickActionDialog = MaterialAlertDialogBuilder(context)
            .setTitle(EventFormat.displayTitle(event))
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        onCancelStudyEvent(event)
                        Toast.makeText(context, R.string.study_action_canceled_toast, Toast.LENGTH_SHORT).show()
                    }
                    1 -> {
                        quickActionDialog = showOverrideStudyLessonDialog(
                            context = context,
                            event = event,
                            onSave = { start, end, room ->
                                val saved = onOverrideStudyEvent(event, start, end, room)
                                if (saved) {
                                    Toast.makeText(context, R.string.study_action_overridden_toast, Toast.LENGTH_SHORT).show()
                                }
                                saved
                            }
                        )
                    }
                    2 -> {
                        onToggleStudyHoliday(dateIso)
                        Toast.makeText(
                            context,
                            if (holiday) R.string.study_action_holiday_removed_toast else R.string.study_action_holiday_added_toast,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    3 -> {
                        onRestoreStudyEvent(event)
                        Toast.makeText(context, R.string.study_action_restored_toast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun addRestoreRow(
        container: LinearLayout,
        label: String,
        onRestore: () -> Unit
    ) {
        val context = container.context
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val card = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            radius = dp(12).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_subtle))
            strokeColor = ContextCompat.getColor(context, R.color.stroke)
            strokeWidth = dp(1)
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val labelView = TextView(context).apply {
            text = label
            setTextColor(ContextCompat.getColor(context, R.color.muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = dp(8)
            }
        }

        val actionView = TextView(context).apply {
            text = context.getString(R.string.study_day_restore_action)
            setTextColor(ContextCompat.getColor(context, R.color.study))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { onRestore() }
        }

        row.addView(labelView)
        row.addView(actionView)
        card.addView(row)
        card.setOnClickListener { onRestore() }
        container.addView(card)
    }

    private fun bindRightBox(
        card: ItemScheduleEventBinding,
        event: ScheduleEvent,
        workPriceText: String?,
        attendanceBadge: AttendanceRiskBadge?,
        accentColor: Int,
        softColor: Int
    ) {
        val context = card.root.context
        val primaryText = if (event.isStudy) {
            event.location?.takeIf { it.isNotBlank() }
        } else {
            workPriceText ?: event.location?.takeIf { it.isNotBlank() }
        }
        val secondaryText = if (!event.isStudy && !event.price.isNullOrBlank()) {
            event.statusText?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        if (primaryText == null && secondaryText == null && attendanceBadge == null) {
            card.eventRightBox.visibility = View.GONE
            return
        }

        card.eventRightBox.visibility = View.VISIBLE
        if (primaryText != null) {
            card.eventRightPrimary.visibility = View.VISIBLE
            card.eventRightPrimary.text = primaryText
            card.eventRightPrimary.setTextColor(accentColor)
            card.eventRightPrimary.backgroundTintList = ColorStateList.valueOf(softColor)
        } else {
            card.eventRightPrimary.visibility = View.GONE
        }
        if (secondaryText != null) {
            card.eventRightSecondary.visibility = View.VISIBLE
            card.eventRightSecondary.text = secondaryText
        } else {
            card.eventRightSecondary.visibility = View.GONE
        }
        if (attendanceBadge != null) {
            val (fgRes, bgRes) = when (attendanceBadge.risk) {
                AttendanceRisk.ALERT -> R.color.error to R.color.error_soft
                AttendanceRisk.WARNING -> R.color.work to R.color.work_soft
                AttendanceRisk.NORMAL -> R.color.sync to R.color.sync_soft
            }
            card.eventAttendanceBadge.visibility = View.VISIBLE
            card.eventAttendanceBadge.text = attendanceBadge.label
            card.eventAttendanceBadge.setTextColor(ContextCompat.getColor(context, fgRes))
            card.eventAttendanceBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(context, bgRes))
        } else {
            card.eventAttendanceBadge.visibility = View.GONE
        }
    }

    private fun addEmptyCard(
        inflater: LayoutInflater,
        container: LinearLayout,
        title: String,
        subtitle: String
    ) {
        val context = container.context
        val card = ItemScheduleEventBinding.inflate(inflater, container, false)
        card.eventStartTime.text = "—"
        card.eventEndTime.text = ""
        card.eventAccentBar.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(context, R.color.stroke))
        card.eventKicker.apply {
            text = "Расписание"
            setTextColor(ContextCompat.getColor(context, R.color.muted))
        }
        card.eventTitle.text = title
        card.eventDetails.apply {
            visibility = View.VISIBLE
            text = subtitle
        }
        card.eventRightBox.visibility = View.GONE
        card.root.isClickable = false
        card.root.isFocusable = false
        container.addView(card.root)
    }

    private companion object {
        val MODE_BUTTONS = listOf(
            R.id.modeTodayBtn to WidgetMode.TODAY,
            R.id.modeWeekBtn to WidgetMode.WEEK
        )
        val FILTER_BUTTONS = listOf(
            R.id.filterAllBtn to EventFilter.ALL,
            R.id.filterStudyBtn to EventFilter.STUDY,
            R.id.filterWorkBtn to EventFilter.WORK
        )
    }
}
