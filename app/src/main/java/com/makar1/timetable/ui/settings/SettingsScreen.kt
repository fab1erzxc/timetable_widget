package com.makar1.timetable.ui.settings

import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentManager
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.makar1.timetable.R
import com.makar1.timetable.data.EveningPreviewSettings
import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.databinding.DialogAddExamBinding
import com.makar1.timetable.databinding.ItemExamEntryBinding
import com.makar1.timetable.databinding.ScreenSettingsBinding
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.widget.WidgetMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Renders the Settings tab (widget options, Sonline Pro auth & salon picker,
 * Final University SIS sync with date picker, and study JSON import/export/reset)
 * using XML Views + ViewBinding.
 */
class SettingsScreen(
    private val binding: ScreenSettingsBinding,
    private val fragmentManager: FragmentManager,
    private val onWidgetModeSelected: (WidgetMode) -> Unit,
    private val onIntervalSelected: (Long) -> Unit,
    private val onShowClientsChanged: (Boolean) -> Unit,
    private val onNotificationsEnabledChanged: (Boolean) -> Unit,
    private val onNotifyGradesChanged: (Boolean) -> Unit,
    private val onNotifyAttendanceRiskChanged: (Boolean) -> Unit,
    private val onNotifyWorkBookingsChanged: (Boolean) -> Unit,
    private val onNotifyWorkDepartureChanged: (Boolean) -> Unit,
    private val onWorkDepartureLeadSaved: (String) -> Unit,
    private val onNotifyEveningPreviewChanged: (Boolean) -> Unit,
    private val onEveningPreviewSaved: (sleepHours: String, morningPrepMinutes: String, windDownHours: String, cutoff: String) -> Unit,
    private val onNotifyExamRemindersChanged: (Boolean) -> Unit,
    private val onExamReminderLeadSaved: (String) -> Unit,
    private val onEnableExactAlarmsClicked: () -> Unit,
    private val onWidgetHelpClicked: () -> Unit,
    private val onPlaceSelected: (SonlinePlace) -> Unit,
    private val onLoginClicked: (login: String, password: String) -> Unit,
    private val onLogoutClicked: () -> Unit,
    private val onEditAccountClicked: () -> Unit,
    private val onCancelEditAccountClicked: () -> Unit,
    private val onMasterShareSaved: (String) -> Unit,
    private val onSemesterStartPicked: (LocalDate) -> Unit,
    private val onSemesterEndPicked: (LocalDate) -> Unit,
    private val onFinalSyncClicked: (student: String, password: String, start: String, end: String) -> Unit,
    private val onFinalSaveClicked: (student: String, password: String) -> Unit,
    private val onFinalLogoutClicked: () -> Unit,
    private val onAddExam: (ExamDraft) -> Boolean,
    private val onUpdateExam: (id: String, draft: ExamDraft) -> Boolean,
    private val onDeleteExamClicked: (id: String) -> Unit,
    private val onImportExamsClicked: () -> Unit,
    private val onImportClicked: () -> Unit,
    private val onExportClicked: () -> Unit,
    private val onResetClicked: () -> Unit
) {

    private var rendering = false
    private var renderedPlaces: List<SonlinePlace>? = null
    private var renderedPlaceId: Long = -1L
    private var renderedExams: List<ExamEntry>? = null
    private var lastSyncedAccountLogin: String? = null
    private var lastSyncedFinalStudent: String? = null
    private var lastSyncedMasterShare: Int = -1
    private var lastSyncedWorkDepartureLead: Int = -1
    private var lastSyncedExamReminderLead: Int = -1
    private var lastSyncedEveningSleep: Int = -1
    private var lastSyncedEveningMorningPrep: Int = -1
    private var lastSyncedEveningWindDown: Int = -1
    private var lastSyncedEveningCutoff: Int = -1

    init {
        binding.widgetModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || rendering) return@addOnButtonCheckedListener
            val mode = WIDGET_MODE_BUTTONS.firstOrNull { it.first == checkedId }?.second ?: WidgetMode.TODAY
            onWidgetModeSelected(mode)
        }

        binding.intervalGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || rendering) return@addOnButtonCheckedListener
            val minutes = INTERVAL_BUTTONS.firstOrNull { it.first == checkedId }?.second ?: 30L
            onIntervalSelected(minutes)
        }

        binding.showClientsSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onShowClientsChanged(checked)
        }

        binding.notificationsEnabledSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotificationsEnabledChanged(checked)
        }

        binding.notifyGradesSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotifyGradesChanged(checked)
        }

        binding.notifyAttendanceRiskSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotifyAttendanceRiskChanged(checked)
        }

        binding.notifyWorkBookingsSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotifyWorkBookingsChanged(checked)
        }

        binding.notifyWorkDepartureSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotifyWorkDepartureChanged(checked)
        }

        binding.workDepartureLeadSaveButton.setOnClickListener {
            onWorkDepartureLeadSaved(binding.workDepartureLeadInput.text?.toString().orEmpty())
        }

        binding.notifyEveningPreviewSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotifyEveningPreviewChanged(checked)
        }

        binding.eveningPreviewSaveButton.setOnClickListener {
            onEveningPreviewSaved(
                binding.eveningSleepHoursInput.text?.toString().orEmpty(),
                binding.eveningMorningPrepInput.text?.toString().orEmpty(),
                binding.eveningWindDownInput.text?.toString().orEmpty(),
                binding.eveningCutoffInput.text?.toString().orEmpty()
            )
        }

        binding.notifyExamRemindersSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering) onNotifyExamRemindersChanged(checked)
        }

        binding.examReminderLeadSaveButton.setOnClickListener {
            onExamReminderLeadSaved(binding.examReminderLeadInput.text?.toString().orEmpty())
        }

        binding.enableExactAlarmsButton.setOnClickListener { onEnableExactAlarmsClicked() }

        binding.widgetHelpButton.setOnClickListener { onWidgetHelpClicked() }

        binding.placeDropdown.setOnItemClickListener { _, _, position, _ ->
            val place = renderedPlaces?.getOrNull(position) ?: return@setOnItemClickListener
            onPlaceSelected(place)
        }

        binding.loginButton.setOnClickListener {
            val login = binding.loginInput.text?.toString().orEmpty()
            val password = binding.passwordInput.text?.toString().orEmpty()
            onLoginClicked(login, password)
        }
        binding.logoutButton.setOnClickListener { onLogoutClicked() }
        binding.changeAccountButton.setOnClickListener { onEditAccountClicked() }
        binding.cancelAuthEditButton.setOnClickListener { onCancelEditAccountClicked() }
        binding.masterShareSaveButton.setOnClickListener {
            onMasterShareSaved(binding.masterShareInput.text?.toString().orEmpty())
        }

        binding.finalSemesterStartInput.setOnClickListener {
            pickDate("Начало семестра", binding.finalSemesterStartInput.text?.toString().orEmpty(), onSemesterStartPicked)
        }
        binding.finalSemesterEndInput.setOnClickListener {
            pickDate("Конец семестра", binding.finalSemesterEndInput.text?.toString().orEmpty(), onSemesterEndPicked)
        }
        binding.finalSyncButton.setOnClickListener {
            val student = binding.finalStudentInput.text?.toString().orEmpty()
            val password = binding.finalPasswordInput.text?.toString().orEmpty()
            val start = binding.finalSemesterStartInput.text?.toString().orEmpty()
            val end = binding.finalSemesterEndInput.text?.toString().orEmpty()
            onFinalSyncClicked(student, password, start, end)
        }
        binding.finalSaveButton.setOnClickListener {
            val student = binding.finalStudentInput.text?.toString().orEmpty()
            val password = binding.finalPasswordInput.text?.toString().orEmpty()
            onFinalSaveClicked(student, password)
        }
        binding.finalLogoutButton.setOnClickListener { onFinalLogoutClicked() }

        binding.addExamButton.setOnClickListener { showExamDialog() }
        binding.importExamsButton.setOnClickListener { onImportExamsClicked() }

        binding.importButton.setOnClickListener { onImportClicked() }
        binding.exportButton.setOnClickListener { onExportClicked() }
        binding.resetButton.setOnClickListener { onResetClicked() }
    }

    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun clearSonlinePassword(login: String? = null) {
        if (login != null) {
            binding.loginInput.setText(login)
            lastSyncedAccountLogin = login
        }
        binding.passwordInput.setText("")
    }

    fun clearFinalPassword() {
        binding.finalPasswordInput.setText("")
    }

    fun render(state: SettingsUiState, scheduleBusy: Boolean) {
        rendering = true
        try {
            renderWidgetSection(state)
            renderSonlineSection(state, scheduleBusy)
            renderIncomeSection(state)
            renderFinalSection(state)
            renderExamsSection(state)
            binding.studyInfo.text = state.studyInfo
        } finally {
            rendering = false
        }
    }

    private fun renderWidgetSection(state: SettingsUiState) {
        val modeBtn = WIDGET_MODE_BUTTONS.first { it.second == state.widgetMode }.first
        if (binding.widgetModeGroup.checkedButtonId != modeBtn) {
            binding.widgetModeGroup.check(modeBtn)
        }

        val intervalBtn = INTERVAL_BUTTONS.firstOrNull { it.second == state.intervalMinutes }?.first
            ?: R.id.interval30
        if (binding.intervalGroup.checkedButtonId != intervalBtn) {
            binding.intervalGroup.check(intervalBtn)
        }

        if (binding.showClientsSwitch.isChecked != state.showClientsInWidget) {
            binding.showClientsSwitch.isChecked = state.showClientsInWidget
        }

        if (binding.notificationsEnabledSwitch.isChecked != state.notificationsEnabled) {
            binding.notificationsEnabledSwitch.isChecked = state.notificationsEnabled
        }

        if (binding.notifyGradesSwitch.isChecked != state.notifyGrades) {
            binding.notifyGradesSwitch.isChecked = state.notifyGrades
        }

        if (binding.notifyAttendanceRiskSwitch.isChecked != state.notifyAttendanceRisk) {
            binding.notifyAttendanceRiskSwitch.isChecked = state.notifyAttendanceRisk
        }

        if (binding.notifyWorkBookingsSwitch.isChecked != state.notifyWorkBookingChanges) {
            binding.notifyWorkBookingsSwitch.isChecked = state.notifyWorkBookingChanges
        }

        if (binding.notifyWorkDepartureSwitch.isChecked != state.notifyWorkDeparture) {
            binding.notifyWorkDepartureSwitch.isChecked = state.notifyWorkDeparture
        }

        binding.workDepartureOptionsGroup.visibility =
            if (state.notifyWorkDeparture) View.VISIBLE else View.GONE

        if (binding.notifyEveningPreviewSwitch.isChecked != state.notifyEveningPreview) {
            binding.notifyEveningPreviewSwitch.isChecked = state.notifyEveningPreview
        }
        binding.eveningPreviewOptionsGroup.visibility =
            if (state.notifyEveningPreview) View.VISIBLE else View.GONE

        if (binding.notifyExamRemindersSwitch.isChecked != state.notifyExamReminders) {
            binding.notifyExamRemindersSwitch.isChecked = state.notifyExamReminders
        }
        binding.examReminderOptionsGroup.visibility =
            if (state.notifyExamReminders) View.VISIBLE else View.GONE

        val channelsEnabled = state.notificationsEnabled
        binding.notificationChannelsContainer.alpha = if (channelsEnabled) 1f else 0.5f
        binding.notifyGradesSwitch.isEnabled = channelsEnabled
        binding.notifyAttendanceRiskSwitch.isEnabled = channelsEnabled
        binding.notifyWorkBookingsSwitch.isEnabled = channelsEnabled
        binding.notifyWorkDepartureSwitch.isEnabled = channelsEnabled
        binding.workDepartureLeadInput.isEnabled = channelsEnabled
        binding.workDepartureLeadSaveButton.isEnabled = channelsEnabled
        binding.notifyEveningPreviewSwitch.isEnabled = channelsEnabled
        binding.eveningSleepHoursInput.isEnabled = channelsEnabled
        binding.eveningMorningPrepInput.isEnabled = channelsEnabled
        binding.eveningWindDownInput.isEnabled = channelsEnabled
        binding.eveningCutoffInput.isEnabled = channelsEnabled
        binding.eveningPreviewSaveButton.isEnabled = channelsEnabled
        binding.notifyExamRemindersSwitch.isEnabled = channelsEnabled
        binding.examReminderLeadInput.isEnabled = channelsEnabled
        binding.examReminderLeadSaveButton.isEnabled = channelsEnabled

        binding.exactAlarmPromptGroup.visibility =
            if ((state.effectiveNotifyWorkDeparture || state.effectiveNotifyEveningPreview || state.effectiveNotifyExamReminders) &&
                !state.canScheduleExactAlarms
            ) {
                View.VISIBLE
            } else {
                View.GONE
            }

        if (lastSyncedWorkDepartureLead != state.workDepartureLeadMinutes &&
            !binding.workDepartureLeadInput.hasFocus()
        ) {
            binding.workDepartureLeadInput.setText(state.workDepartureLeadMinutes.toString())
            lastSyncedWorkDepartureLead = state.workDepartureLeadMinutes
        }

        if (lastSyncedExamReminderLead != state.examReminderLeadMinutes &&
            !binding.examReminderLeadInput.hasFocus()
        ) {
            binding.examReminderLeadInput.setText(state.examReminderLeadMinutes.toString())
            lastSyncedExamReminderLead = state.examReminderLeadMinutes
        }

        if (lastSyncedEveningSleep != state.eveningSleepMinutes &&
            !binding.eveningSleepHoursInput.hasFocus()
        ) {
            binding.eveningSleepHoursInput.setText(EveningPreviewSettings.formatHours(state.eveningSleepMinutes))
            lastSyncedEveningSleep = state.eveningSleepMinutes
        }
        if (lastSyncedEveningMorningPrep != state.eveningMorningPrepMinutes &&
            !binding.eveningMorningPrepInput.hasFocus()
        ) {
            binding.eveningMorningPrepInput.setText(state.eveningMorningPrepMinutes.toString())
            lastSyncedEveningMorningPrep = state.eveningMorningPrepMinutes
        }
        if (lastSyncedEveningWindDown != state.eveningWindDownMinutes &&
            !binding.eveningWindDownInput.hasFocus()
        ) {
            binding.eveningWindDownInput.setText(EveningPreviewSettings.formatHours(state.eveningWindDownMinutes))
            lastSyncedEveningWindDown = state.eveningWindDownMinutes
        }
        if (lastSyncedEveningCutoff != state.eveningCutoffMinutes &&
            !binding.eveningCutoffInput.hasFocus()
        ) {
            binding.eveningCutoffInput.setText(EveningPreviewSettings.formatCutoff(state.eveningCutoffMinutes))
            lastSyncedEveningCutoff = state.eveningCutoffMinutes
        }
    }

    private fun renderSonlineSection(state: SettingsUiState, scheduleBusy: Boolean) {
        val context = binding.root.context
        if (state.isLoggedIn) {
            binding.accountStatus.text = "Подключено: ${state.accountName}"
            if (lastSyncedAccountLogin != state.accountLogin) {
                binding.loginInput.setText(state.accountLogin)
                lastSyncedAccountLogin = state.accountLogin
            }
            binding.loginButton.text = context.getString(R.string.action_relogin)
            binding.sonlineConnectedGroup.visibility = if (state.editingAccount) View.GONE else View.VISIBLE
            binding.sonlineAuthGroup.visibility = if (state.editingAccount) View.VISIBLE else View.GONE
            binding.cancelAuthEditButton.visibility = if (state.editingAccount) View.VISIBLE else View.GONE
        } else {
            lastSyncedAccountLogin = null
            binding.accountStatus.text = context.getString(R.string.not_connected)
            binding.loginButton.text = context.getString(R.string.action_login)
            binding.sonlineConnectedGroup.visibility = View.GONE
            binding.sonlineAuthGroup.visibility = View.VISIBLE
            binding.cancelAuthEditButton.visibility = View.GONE
        }

        binding.loginButton.isEnabled = !(scheduleBusy || state.isLoggingIn)

        if (renderedPlaces != state.places || renderedPlaceId != state.selectedPlaceId) {
            renderPlaces(state.places, state.selectedPlaceId)
        }

        binding.syncStatus.text = state.sonlineSyncStatus
        binding.syncStatus.visibility = if (state.sonlineSyncStatus.isBlank()) View.GONE else View.VISIBLE
    }

    private fun renderIncomeSection(state: SettingsUiState) {
        if (lastSyncedMasterShare != state.masterSharePercent) {
            if (!binding.masterShareInput.hasFocus()) {
                binding.masterShareInput.setText(state.masterSharePercent.toString())
            }
            lastSyncedMasterShare = state.masterSharePercent
        }
    }

    private fun renderPlaces(places: List<SonlinePlace>, selectedPlaceId: Long) {
        renderedPlaces = places
        renderedPlaceId = selectedPlaceId

        val labels = places.map { place ->
            if (place.address.isBlank()) place.title else "${place.title} — ${place.address}"
        }
        val adapter = ArrayAdapter(binding.root.context, android.R.layout.simple_list_item_1, labels)
        binding.placeDropdown.setAdapter(adapter)

        val index = places.indexOfFirst { it.id == selectedPlaceId }
        binding.placeDropdown.setText(if (index >= 0) labels[index] else "", false)
    }

    private fun renderFinalSection(state: SettingsUiState) {
        if (lastSyncedFinalStudent != state.finalStudent) {
            if (!binding.finalStudentInput.hasFocus()) {
                binding.finalStudentInput.setText(state.finalStudent)
            }
            lastSyncedFinalStudent = state.finalStudent
        }
        if (binding.finalSemesterStartInput.text?.toString() != state.semesterStart) {
            binding.finalSemesterStartInput.setText(state.semesterStart)
        }
        if (binding.finalSemesterEndInput.text?.toString() != state.semesterEnd) {
            binding.finalSemesterEndInput.setText(state.semesterEnd)
        }
        binding.finalSyncButton.isEnabled = !state.isFinalSyncing
        binding.finalSaveButton.isEnabled = !state.isFinalSyncing
        binding.finalLogoutButton.visibility = if (state.hasFinalCredentials) View.VISIBLE else View.GONE
        binding.finalPasswordLayout.hint = if (state.hasFinalCredentials) {
            "Пароль сохранён (оставьте пустым, чтобы не менять)"
        } else {
            binding.root.context.getString(R.string.hint_final_password)
        }
        binding.finalStatus.text = state.finalStatus
    }

    private fun renderExamsSection(state: SettingsUiState) {
        if (renderedExams == state.exams) return
        renderedExams = state.exams

        val container = binding.examsListContainer
        container.removeAllViews()
        binding.examsEmptyText.visibility = if (state.exams.isEmpty()) View.VISIBLE else View.GONE
        if (state.exams.isEmpty()) return

        val inflater = LayoutInflater.from(container.context)
        for (exam in state.exams) {
            val row = ItemExamEntryBinding.inflate(inflater, container, false)
            row.examDateAndTime.text = EventFormat.examDateAndTime(exam)
            row.examTitle.text = EventFormat.examDisplayTitle(exam)
            if (exam.room.isNotBlank()) {
                row.examRoom.visibility = View.VISIBLE
                row.examRoom.text = "Ауд. ${exam.room}"
            } else {
                row.examRoom.visibility = View.GONE
            }
            row.root.setOnClickListener { showExamDialog(existing = exam) }
            row.examDeleteButton.setOnClickListener { onDeleteExamClicked(exam.id) }
            container.addView(row.root)
        }
    }

    fun openEditExamDialog(exam: ExamEntry) {
        showExamDialog(existing = exam)
    }

    private fun showExamDialog(existing: ExamEntry? = null) {
        val context = binding.root.context
        val dialogBinding = DialogAddExamBinding.inflate(LayoutInflater.from(context))
        if (existing != null) {
            dialogBinding.examDateInput.setText(existing.date)
            dialogBinding.examStartInput.setText(existing.start)
            dialogBinding.examEndInput.setText(existing.end)
            dialogBinding.examCourseCodeInput.setText(existing.courseCode)
            dialogBinding.examTitleInput.setText(existing.title)
            dialogBinding.examRoomInput.setText(existing.room)
        } else {
            dialogBinding.examDateInput.setText(LocalDate.now().toString())
        }
        dialogBinding.examDateInput.setOnClickListener {
            pickDate(
                title = "Дата экзамена",
                currentRaw = dialogBinding.examDateInput.text?.toString().orEmpty()
            ) { date ->
                dialogBinding.examDateInput.setText(date.toString())
            }
        }

        val titleRes = if (existing != null) R.string.dialog_edit_exam_title else R.string.dialog_add_exam_title
        val positiveRes = if (existing != null) R.string.action_save else R.string.action_add_exam
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(titleRes)
            .setView(dialogBinding.root)
            .setPositiveButton(positiveRes, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val draft = ExamDraft(
                date = dialogBinding.examDateInput.text?.toString().orEmpty(),
                start = dialogBinding.examStartInput.text?.toString().orEmpty(),
                end = dialogBinding.examEndInput.text?.toString().orEmpty(),
                courseCode = dialogBinding.examCourseCodeInput.text?.toString().orEmpty(),
                title = dialogBinding.examTitleInput.text?.toString().orEmpty(),
                room = dialogBinding.examRoomInput.text?.toString().orEmpty()
            )
            val saved = if (existing != null) {
                onUpdateExam(existing.id, draft)
            } else {
                onAddExam(draft)
            }
            if (saved) {
                dialog.dismiss()
            }
        }
    }

    private fun pickDate(title: String, currentRaw: String, onPicked: (LocalDate) -> Unit) {
        val current = runCatching { LocalDate.parse(currentRaw.trim()) }.getOrNull() ?: LocalDate.now()
        val millis = current.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(title)
            .setSelection(millis)
            .build()
        picker.addOnPositiveButtonClickListener { selectedMillis ->
            val date = Instant.ofEpochMilli(selectedMillis).atZone(ZoneOffset.UTC).toLocalDate()
            onPicked(date)
        }
        picker.show(fragmentManager, "date_picker_$title")
    }

    private companion object {
        val WIDGET_MODE_BUTTONS = listOf(
            R.id.widgetModeToday to WidgetMode.TODAY,
            R.id.widgetModeWeek to WidgetMode.WEEK
        )
        val INTERVAL_BUTTONS = listOf(
            R.id.interval15 to 15L,
            R.id.interval30 to 30L,
            R.id.interval60 to 60L,
            R.id.interval120 to 120L
        )
    }
}
