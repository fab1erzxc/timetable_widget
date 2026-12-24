package com.makar1.timetable.ui.grades

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import androidx.core.content.ContextCompat
import com.makar1.timetable.R
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.CourseCardGoalSummary
import com.makar1.timetable.data.CourseCardGoalTone
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.GradeTermNormalizer
import com.makar1.timetable.databinding.ItemGradeCourseBinding
import com.makar1.timetable.databinding.ItemGradeRowBinding
import com.makar1.timetable.databinding.ScreenGradesBinding
import com.makar1.timetable.util.EventFormat

/**
 * Renders the Final SIS Grades tab (connect prompt, GPA/semester summary,
 * payment/network error card, and deduplicated course grade cards).
 */
class GradesScreen(
    private val binding: ScreenGradesBinding,
    private val onRefreshClicked: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onEnableNotificationsClicked: () -> Unit,
    private val onDismissNotificationsClicked: () -> Unit,
    private val onSortByRiskChanged: (Boolean) -> Unit,
    private val onCourseClicked: (CourseGrades) -> Unit,
    calculatorCallbacks: CourseCalculatorCallbacks
) {

    private var isBindingSortChip = false

    private val calculatorDialog = CourseCalculatorDialog(
        context = binding.root.context,
        callbacks = calculatorCallbacks
    )

    init {
        binding.gradesRefreshButton.setOnClickListener { onRefreshClicked() }
        binding.gradesOpenSettingsButton.setOnClickListener { onOpenSettings() }
        binding.gradesEnableNotificationsButton.setOnClickListener { onEnableNotificationsClicked() }
        binding.gradesDismissNotificationsButton.setOnClickListener { onDismissNotificationsClicked() }
        binding.gradesSortRiskChip.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingSortChip) {
                onSortByRiskChanged(isChecked)
            }
        }
    }

    fun dismissDialogs() {
        calculatorDialog.dismiss()
    }

    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun setNotificationBannerVisible(visible: Boolean) {
        binding.gradesNotificationCard.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun render(state: GradesUiState) {
        if (!state.hasCredentials) {
            binding.gradesConnectCard.visibility = View.VISIBLE
            binding.gradesSummaryCard.visibility = View.GONE
            binding.gradesNotificationCard.visibility = View.GONE
            binding.gradesErrorCard.visibility = View.GONE
            binding.gradesRiskToolbar.visibility = View.GONE
            binding.gradesCoursesContainer.removeAllViews()
            binding.gradesEmptyCourses.visibility = View.GONE
            calculatorDialog.dismiss()
            return
        }

        binding.gradesConnectCard.visibility = View.GONE
        binding.gradesSummaryCard.visibility = View.VISIBLE

        renderSummary(state)
        renderError(state)
        renderRiskToolbar(state)
        renderCourses(state)
        calculatorDialog.render(state.calculator)
    }

    private fun renderSummary(state: GradesUiState) {
        val context = binding.root.context
        val snapshot = state.snapshot
        binding.gradesStudentTitle.text = snapshot?.studentName?.takeIf { it.isNotBlank() }
            ?: state.studentLogin

        binding.gradesRefreshButton.isEnabled = !state.isLoading
        binding.gradesRefreshButton.text = if (state.isLoading) {
            context.getString(R.string.grades_refreshing)
        } else {
            context.getString(R.string.action_refresh)
        }

        binding.gradesGanoValue.text = snapshot?.gano ?: "—"
        binding.gradesSemesterText.text = snapshot?.semesterLabel
            ?.let(GradeTermNormalizer::normalizeSemesterLabel)
            ?.takeIf { it.isNotBlank() }
            ?: if (state.isLoading) "Загрузка данных СИС…" else "Текущий семестр"

        val metaParts = buildList {
            snapshot?.ganoEcts?.takeIf { it.isNotBlank() }?.let { add("ECTS: $it") }
            snapshot?.updatedAt?.takeIf { it > 0L }?.let {
                add("обновлено ${EventFormat.formatTime(it)}")
            }
        }
        binding.gradesMetaText.text = metaParts.joinToString(" · ")
        binding.gradesMetaText.visibility = if (metaParts.isEmpty()) View.GONE else View.VISIBLE

        val attendanceUpdatedAt = state.attendanceUpdatedAt
        val attendanceMeta = when {
            attendanceUpdatedAt != null && state.attendanceAuthRequired ->
                context.getString(
                    R.string.grades_attendance_updated_auth_required,
                    EventFormat.formatDateTime(attendanceUpdatedAt)
                )
            attendanceUpdatedAt != null ->
                context.getString(
                    R.string.grades_attendance_updated,
                    EventFormat.formatDateTime(attendanceUpdatedAt)
                )
            state.attendanceAuthRequired ->
                context.getString(R.string.grades_attendance_auth_required)
            else -> ""
        }
        binding.gradesAttendanceMetaText.text = attendanceMeta
        binding.gradesAttendanceMetaText.visibility =
            if (attendanceMeta.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderError(state: GradesUiState) {
        val message = state.errorMessage
        if (message.isNullOrBlank()) {
            binding.gradesErrorCard.visibility = View.GONE
            return
        }
        val context = binding.root.context
        binding.gradesErrorCard.visibility = View.VISIBLE
        val accent = ContextCompat.getColor(context, R.color.error)
        binding.gradesErrorCard.strokeColor = accent
        binding.gradesErrorTitle.setTextColor(accent)
        binding.gradesErrorTitle.text = context.getString(
            if (state.isPaymentError) R.string.grades_error_payment_title else R.string.grades_error_title
        )
        binding.gradesErrorBody.text = message
    }

    private fun renderRiskToolbar(state: GradesUiState) {
        val context = binding.root.context
        val showRiskSummary = state.hasAttendanceRisks
        if (showRiskSummary) {
            val parts = buildList {
                if (state.alertCount > 0) add("${state.alertCount} ALERT")
                if (state.warningCount > 0) add("${state.warningCount} WARNING")
            }
            val (fgRes, bgRes) = if (state.alertCount > 0) {
                R.color.error to R.color.error_soft
            } else {
                R.color.work to R.color.work_soft
            }
            binding.gradesRiskSummaryBadge.visibility = View.VISIBLE
            binding.gradesRiskSummaryBadge.text = parts.joinToString(" · ")
            binding.gradesRiskSummaryBadge.setTextColor(ContextCompat.getColor(context, fgRes))
            binding.gradesRiskSummaryBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(context, bgRes))
        } else {
            binding.gradesRiskSummaryBadge.visibility = View.GONE
        }

        val showSortChip = state.displayedCourses.isNotEmpty() &&
            (state.attendanceByCourse.isNotEmpty() || state.sortByRisk)
        binding.gradesSortRiskChip.visibility = if (showSortChip) View.VISIBLE else View.GONE
        if (binding.gradesSortRiskChip.isChecked != state.sortByRisk) {
            isBindingSortChip = true
            binding.gradesSortRiskChip.isChecked = state.sortByRisk
            isBindingSortChip = false
        }

        binding.gradesRiskToolbar.visibility =
            if (showRiskSummary || showSortChip) View.VISIBLE else View.GONE
    }

    private fun renderCourses(state: GradesUiState) {
        val snapshot = state.snapshot
        val container = binding.gradesCoursesContainer
        container.removeAllViews()

        val courses = state.displayedCourses
        binding.gradesEmptyCourses.visibility =
            if (snapshot != null && courses.isEmpty() && !state.isLoading && state.errorMessage == null) {
                View.VISIBLE
            } else {
                View.GONE
            }

        val inflater = LayoutInflater.from(container.context)
        for (course in courses) {
            val card = ItemGradeCourseBinding.inflate(inflater, container, false)
            bindCourseCard(card, course, state.attendanceFor(course), state.goalFor(course), inflater)
            container.addView(card.root)
        }
    }

    private fun bindCourseCard(
        card: ItemGradeCourseBinding,
        course: CourseGrades,
        attendance: CourseAttendanceUi?,
        goal: CourseCardGoalSummary?,
        inflater: LayoutInflater
    ) {
        val context = card.root.context
        card.root.setOnClickListener { onCourseClicked(course) }
        card.courseCodeBadge.text = course.code.ifBlank { "Курс" }
        card.courseTitle.text = course.title.ifBlank { course.code }

        if (!course.letterGrade.isNullOrBlank()) {
            card.courseLetterBadge.visibility = View.VISIBLE
            card.courseLetterBadge.text = course.letterGrade
        } else {
            card.courseLetterBadge.visibility = View.GONE
        }

        if (attendance != null) {
            val (fgRes, bgRes) = when (attendance.risk) {
                AttendanceRisk.NORMAL -> R.color.sync to R.color.sync_soft
                AttendanceRisk.WARNING -> R.color.work to R.color.work_soft
                AttendanceRisk.ALERT -> R.color.error to R.color.error_soft
            }
            card.courseAttendancePill.visibility = View.VISIBLE
            card.courseAttendancePill.text = attendance.displayText
            card.courseAttendancePill.setTextColor(ContextCompat.getColor(context, fgRes))
            card.courseAttendancePill.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(context, bgRes))
        } else {
            card.courseAttendancePill.visibility = View.GONE
        }

        if (goal != null) {
            val colorRes = when (goal.tone) {
                CourseCardGoalTone.SECURED,
                CourseCardGoalTone.COMPLETED -> R.color.sync
                CourseCardGoalTone.ACHIEVABLE -> R.color.study
                CourseCardGoalTone.UNREACHABLE -> R.color.error
            }
            card.courseGoalSummary.visibility = View.VISIBLE
            card.courseGoalSummary.text = goal.text
            card.courseGoalSummary.setTextColor(ContextCompat.getColor(context, colorRes))
        } else {
            card.courseGoalSummary.visibility = View.GONE
        }

        card.gradeItemsContainer.removeAllViews()
        if (course.items.isEmpty()) {
            card.courseNoItems.visibility = View.VISIBLE
            return
        }
        card.courseNoItems.visibility = View.GONE
        val textColor = ContextCompat.getColor(context, R.color.text)
        val mutedColor = ContextCompat.getColor(context, R.color.muted)
        for (item in course.items) {
            val row = ItemGradeRowBinding.inflate(inflater, card.gradeItemsContainer, false)
            row.gradeItemName.text = item.name
            row.gradeItemScore.text = item.score ?: "—"
            row.gradeItemScore.setTextColor(if (item.score != null) textColor else mutedColor)
            card.gradeItemsContainer.addView(row.root)
        }
    }
}
