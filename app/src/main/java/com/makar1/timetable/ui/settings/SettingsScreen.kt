package com.makar1.timetable.ui.settings

import android.view.View
import android.widget.ArrayAdapter
import androidx.fragment.app.FragmentManager
import com.google.android.material.datepicker.MaterialDatePicker
import com.makar1.timetable.R
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.databinding.ScreenSettingsBinding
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
    private val onImportClicked: () -> Unit,
    private val onExportClicked: () -> Unit,
    private val onResetClicked: () -> Unit
) {

    private var rendering = false
    private var renderedPlaces: List<SonlinePlace>? = null
    private var renderedPlaceId: Long = -1L
    private var lastSyncedAccountLogin: String? = null
    private var lastSyncedFinalStudent: String? = null
    private var lastSyncedMasterShare: Int = -1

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
