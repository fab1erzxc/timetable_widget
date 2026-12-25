package com.makar1.timetable.ui.schedule

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.makar1.timetable.R
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.databinding.DialogEventDetailsBinding
import com.makar1.timetable.databinding.DialogOverrideStudyLessonBinding
import com.makar1.timetable.util.EventFormat

data class EventDetailsCallbacks(
    val onDismissed: () -> Unit,
    val onOpenCourseCalculator: (CourseGrades) -> Unit,
    val onEditManualExam: (ExamEntry) -> Unit,
    val onCancelStudyEvent: (ScheduleEvent) -> Unit = {},
    val onOverrideStudyEvent: (ScheduleEvent, String, String, String) -> Boolean = { _, _, _, _ -> false },
    val onToggleStudyHoliday: (String) -> Unit = {},
    val onRestoreStudyEvent: (ScheduleEvent) -> Unit = {}
)

/**
 * Compact Material 3 BottomSheetDialog displaying full context and quick actions
 * for a tapped Schedule event (Work booking, Study lesson, or Exam).
 */
internal class EventDetailsBottomSheet(
    private val context: Context,
    private val callbacks: EventDetailsCallbacks
) {

    private var dialog: BottomSheetDialog? = null
    private var overrideDialog: AlertDialog? = null
    private var binding: DialogEventDetailsBinding? = null
    private var dismissingProgrammatically = false

    fun render(state: EventDetailsUiState?) {
        if (state == null) {
            dismiss()
            return
        }

        ensureDialog()
        val b = binding ?: return

        b.eventDetailsDateTime.text = "${state.dateLabel} · ${state.timeRange}"
        b.eventDetailsInfoContainer.removeAllViews()
        b.eventDetailsCommentCard.visibility = View.GONE
        b.eventDetailsPhoneCard.visibility = View.GONE
        b.eventDetailsStudyActionsCard.visibility = View.GONE
        b.eventDetailsRestoreLessonButton.visibility = View.GONE
        b.eventDetailsActionButton.visibility = View.GONE
        b.eventDetailsCodeBadge.visibility = View.GONE

        when (state) {
            is EventDetailsUiState.Work -> bindWork(b, state)
            is EventDetailsUiState.Study -> bindStudy(b, state)
            is EventDetailsUiState.Exam -> bindExam(b, state)
        }

        b.eventDetailsInfoCard.visibility =
            if (b.eventDetailsInfoContainer.childCount > 0) View.VISIBLE else View.GONE
    }

    fun dismiss() {
        runCatching { overrideDialog?.dismiss() }
        overrideDialog = null
        val current = dialog ?: return
        dismissingProgrammatically = true
        runCatching { current.dismiss() }
        dismissingProgrammatically = false
        clearRefs()
    }

    private fun ensureDialog() {
        if (dialog?.isShowing == true) return
        val b = DialogEventDetailsBinding.inflate(LayoutInflater.from(context))
        val sheet = BottomSheetDialog(context)
        sheet.setContentView(b.root)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true

        b.eventDetailsCloseButton.setOnClickListener { sheet.dismiss() }
        sheet.setOnDismissListener {
            clearRefs()
            if (!dismissingProgrammatically) {
                callbacks.onDismissed()
            }
        }

        dialog = sheet
        binding = b
        sheet.show()
    }

    private fun clearRefs() {
        dialog = null
        binding = null
    }

    private fun bindWork(b: DialogEventDetailsBinding, state: EventDetailsUiState.Work) {
        val (fgRes, bgRes) = if (state.isCanceled) {
            R.color.error to R.color.error_soft
        } else {
            R.color.work to R.color.work_soft
        }
        styleKindBadge(b, context.getString(R.string.event_details_kind_work), fgRes, bgRes)
        b.eventDetailsTitle.text = state.services

        state.clientName?.let {
            addInfoRow(b.eventDetailsInfoContainer, context.getString(R.string.event_details_client_label), it)
        }
        state.statusText?.let {
            val valueColor = if (state.isCanceled) R.color.error else R.color.text
            addInfoRow(
                b.eventDetailsInfoContainer,
                context.getString(R.string.event_details_status_label),
                it,
                valueColorRes = valueColor,
                boldValue = state.isCanceled
            )
        }
        state.clientPriceText?.let {
            addInfoRow(b.eventDetailsInfoContainer, context.getString(R.string.event_details_price_label), it)
        }
        state.masterShareText?.let {
            addInfoRow(
                b.eventDetailsInfoContainer,
                context.getString(R.string.event_details_master_share_label, state.masterSharePercent),
                it,
                valueColorRes = R.color.sync,
                boldValue = true
            )
        }
        state.employeeName?.let {
            addInfoRow(b.eventDetailsInfoContainer, context.getString(R.string.event_details_employee_label), it)
        }

        if (!state.fullComment.isNullOrBlank()) {
            b.eventDetailsCommentCard.visibility = View.VISIBLE
            b.eventDetailsCommentText.text = state.fullComment
        }

        val phone = state.clientPhone
        if (!phone.isNullOrBlank()) {
            b.eventDetailsPhoneCard.visibility = View.VISIBLE
            b.eventDetailsPhoneText.text = phone
            b.eventDetailsCallButton.setOnClickListener { dialPhone(phone) }
            b.eventDetailsCopyPhoneButton.setOnClickListener { copyPhone(phone) }
        }
    }

    private fun bindStudy(b: DialogEventDetailsBinding, state: EventDetailsUiState.Study) {
        styleKindBadge(
            b,
            context.getString(R.string.event_details_kind_study),
            R.color.study,
            R.color.study_soft
        )
        bindCodeBadge(b, state.courseCode)
        b.eventDetailsTitle.text = state.courseTitle

        state.teacher?.let {
            addInfoRow(b.eventDetailsInfoContainer, context.getString(R.string.event_details_teacher_label), it)
        }
        state.room?.let {
            addInfoRow(b.eventDetailsInfoContainer, context.getString(R.string.event_details_room_label), it)
        }
        state.attendanceSummaryText?.let { summary ->
            val valueColor = when (state.attendanceRisk) {
                AttendanceRisk.ALERT -> R.color.error
                AttendanceRisk.WARNING -> R.color.work
                AttendanceRisk.NORMAL -> R.color.sync
                null -> R.color.text
            }
            addInfoRow(
                b.eventDetailsInfoContainer,
                context.getString(R.string.event_details_attendance_label),
                summary,
                valueColorRes = valueColor,
                boldValue = state.attendanceRisk != AttendanceRisk.NORMAL
            )
        }

        b.eventDetailsStudyActionsCard.visibility = View.VISIBLE
        b.eventDetailsCancelLessonButton.setOnClickListener {
            callbacks.onCancelStudyEvent(state.event)
            Toast.makeText(context, R.string.study_action_canceled_toast, Toast.LENGTH_SHORT).show()
        }
        b.eventDetailsOverrideLessonButton.setOnClickListener {
            overrideDialog?.dismiss()
            overrideDialog = showOverrideStudyLessonDialog(
                context = context,
                event = state.event,
                onSave = { start, end, room ->
                    val saved = callbacks.onOverrideStudyEvent(state.event, start, end, room)
                    if (saved) {
                        Toast.makeText(context, R.string.study_action_overridden_toast, Toast.LENGTH_SHORT).show()
                    }
                    saved
                }
            )
        }
        b.eventDetailsToggleHolidayButton.text = context.getString(
            if (state.isHoliday) R.string.event_details_remove_holiday else R.string.event_details_make_holiday
        )
        b.eventDetailsToggleHolidayButton.setOnClickListener {
            val wasHoliday = state.isHoliday
            callbacks.onToggleStudyHoliday(state.dateIso)
            Toast.makeText(
                context,
                if (wasHoliday) R.string.study_action_holiday_removed_toast else R.string.study_action_holiday_added_toast,
                Toast.LENGTH_SHORT
            ).show()
        }
        if (state.isModified) {
            b.eventDetailsRestoreLessonButton.visibility = View.VISIBLE
            b.eventDetailsRestoreLessonButton.setOnClickListener {
                callbacks.onRestoreStudyEvent(state.event)
                Toast.makeText(context, R.string.study_action_restored_toast, Toast.LENGTH_SHORT).show()
            }
        }

        val course = state.matchedGradeCourse
        if (course != null) {
            b.eventDetailsActionButton.visibility = View.VISIBLE
            b.eventDetailsActionButton.text = context.getString(R.string.event_details_open_calculator)
            b.eventDetailsActionButton.setOnClickListener {
                callbacks.onOpenCourseCalculator(course)
            }
        }
    }

    private fun bindExam(b: DialogEventDetailsBinding, state: EventDetailsUiState.Exam) {
        styleKindBadge(
            b,
            context.getString(R.string.event_details_kind_exam),
            R.color.study,
            R.color.study_soft
        )
        bindCodeBadge(b, state.courseCode)
        b.eventDetailsTitle.text = state.courseTitle

        state.room?.let {
            addInfoRow(b.eventDetailsInfoContainer, context.getString(R.string.event_details_room_label), it)
        }

        val editable = state.editableExam
        if (editable != null) {
            b.eventDetailsActionButton.visibility = View.VISIBLE
            b.eventDetailsActionButton.text = context.getString(R.string.event_details_edit_exam)
            b.eventDetailsActionButton.setOnClickListener {
                callbacks.onEditManualExam(editable)
            }
        }
    }

    private fun styleKindBadge(
        b: DialogEventDetailsBinding,
        label: String,
        fgColorRes: Int,
        bgColorRes: Int
    ) {
        b.eventDetailsKindBadge.text = label
        b.eventDetailsKindBadge.setTextColor(ContextCompat.getColor(context, fgColorRes))
        b.eventDetailsKindBadge.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(context, bgColorRes))
    }

    private fun bindCodeBadge(b: DialogEventDetailsBinding, code: String?) {
        if (!code.isNullOrBlank()) {
            b.eventDetailsCodeBadge.visibility = View.VISIBLE
            b.eventDetailsCodeBadge.text = code
        }
    }

    private fun addInfoRow(
        container: LinearLayout,
        label: String,
        value: String,
        valueColorRes: Int = R.color.text,
        boldValue: Boolean = false
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (container.childCount > 0) {
                    topMargin = dp(8)
                }
            }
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
                marginEnd = dp(12)
            }
        }

        val valueView = TextView(context).apply {
            text = value
            setTextColor(ContextCompat.getColor(context, valueColorRes))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            fontFeatureSettings = "tnum"
            gravity = Gravity.END
            if (boldValue) {
                setTypeface(typeface, Typeface.BOLD)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        row.addView(labelView)
        row.addView(valueView)
        container.addView(row)
    }

    private fun dialPhone(phone: String) {
        val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null))
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, R.string.event_details_no_dialer, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyPhone(phone: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Телефон клиента", phone))
        Toast.makeText(context, R.string.event_details_phone_copied, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}

internal fun showOverrideStudyLessonDialog(
    context: Context,
    event: ScheduleEvent,
    onSave: (newStart: String, newEnd: String, newRoom: String) -> Boolean
): AlertDialog {
    val b = DialogOverrideStudyLessonBinding.inflate(LayoutInflater.from(context))
    b.overrideStartInput.setText(EventFormat.hhmm(event.start))
    b.overrideEndInput.setText(EventFormat.hhmm(event.end))
    b.overrideRoomInput.setText(event.location.orEmpty())

    val dialog = MaterialAlertDialogBuilder(context)
        .setTitle(R.string.study_override_dialog_title)
        .setView(b.root)
        .setNegativeButton(R.string.calc_close, null)
        .setPositiveButton(R.string.action_save, null)
        .create()

    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val start = b.overrideStartInput.text?.toString()?.trim().orEmpty()
            val end = b.overrideEndInput.text?.toString()?.trim().orEmpty()
            val room = b.overrideRoomInput.text?.toString()?.trim().orEmpty()
            if (onSave(start, end, room)) {
                dialog.dismiss()
            } else {
                Toast.makeText(context, R.string.study_override_invalid_time, Toast.LENGTH_SHORT).show()
            }
        }
    }
    dialog.show()
    return dialog
}
