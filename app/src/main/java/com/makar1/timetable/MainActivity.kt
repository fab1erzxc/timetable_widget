package com.makar1.timetable

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.databinding.ActivityMainBinding
import com.makar1.timetable.ui.schedule.ScheduleScreen
import com.makar1.timetable.ui.schedule.ScheduleUiEvent
import com.makar1.timetable.ui.schedule.ScheduleUiState
import com.makar1.timetable.ui.schedule.ScheduleViewModel
import com.makar1.timetable.ui.settings.SettingsScreen
import com.makar1.timetable.ui.settings.SettingsUiEvent
import com.makar1.timetable.ui.settings.SettingsUiState
import com.makar1.timetable.ui.settings.SettingsViewModel
import com.makar1.timetable.util.EventFormat
import kotlinx.coroutines.launch

/**
 * Thin top-level activity shell hosting window insets, the sync status header,
 * tab switching between [ScheduleScreen] and [SettingsScreen], and SAF file launchers.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val scheduleViewModel: ScheduleViewModel by viewModels {
        ScheduleViewModel.factory(this)
    }
    private val settingsViewModel: SettingsViewModel by viewModels {
        SettingsViewModel.factory(this)
    }

    private lateinit var scheduleScreen: ScheduleScreen
    private lateinit var settingsScreen: SettingsScreen

    private var wasScheduleRefreshing = false
    private var headerErrorOverride: String? = null

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importStudyFromUri(uri)
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportStudyToUri(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        scheduleScreen = ScheduleScreen(
            binding = binding.schedulePage,
            onModeSelected = scheduleViewModel::selectMode,
            onFilterSelected = scheduleViewModel::selectFilter,
            onOpenSettings = { binding.tabGroup.check(R.id.tabSettings) }
        )

        settingsScreen = SettingsScreen(
            binding = binding.settingsPage,
            fragmentManager = supportFragmentManager,
            onWidgetModeSelected = settingsViewModel::selectWidgetMode,
            onIntervalSelected = settingsViewModel::selectInterval,
            onShowClientsChanged = settingsViewModel::setShowClientsInWidget,
            onWidgetHelpClicked = settingsViewModel::onWidgetHelpClicked,
            onPlaceSelected = settingsViewModel::selectPlace,
            onLoginClicked = settingsViewModel::login,
            onLogoutClicked = settingsViewModel::logout,
            onEditAccountClicked = settingsViewModel::startEditingAccount,
            onCancelEditAccountClicked = settingsViewModel::cancelEditingAccount,
            onSemesterStartPicked = settingsViewModel::updateSemesterStart,
            onSemesterEndPicked = settingsViewModel::updateSemesterEnd,
            onFinalSyncClicked = settingsViewModel::syncFinalSchedule,
            onImportClicked = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            onExportClicked = { exportLauncher.launch("study_schedule.json") },
            onResetClicked = settingsViewModel::resetStudyToSample
        )

        setupTabs()
        binding.refreshButton.setOnClickListener { scheduleViewModel.refresh() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { scheduleViewModel.uiState.collect(::onScheduleState) }
                launch { scheduleViewModel.events.collect(::onScheduleEvent) }
                launch { settingsViewModel.uiState.collect(::onSettingsState) }
                launch { settingsViewModel.events.collect(::onSettingsEvent) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        settingsViewModel.onResume()
        scheduleViewModel.reload(publishWidget = true)
    }

    private fun setupTabs() {
        binding.tabGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val isSchedule = checkedId == R.id.tabSchedule
            scheduleScreen.setVisible(isSchedule)
            settingsScreen.setVisible(!isSchedule)
        }
    }

    private fun onScheduleState(state: ScheduleUiState) {
        if (state.isRefreshing) {
            headerErrorOverride = null
        } else if (wasScheduleRefreshing) {
            headerErrorOverride = null
            settingsViewModel.syncSnapshotStatus(state.snapshot)
        }
        wasScheduleRefreshing = state.isRefreshing

        scheduleScreen.render(state)
        settingsScreen.render(settingsViewModel.uiState.value, state.isRefreshing)
        renderTopBar(state, settingsViewModel.uiState.value)
    }

    private fun onScheduleEvent(event: ScheduleUiEvent) {
        when (event) {
            is ScheduleUiEvent.RefreshError -> {
                headerErrorOverride = "Ошибка обновления: ${event.message}"
                settingsViewModel.onRefreshFailed(event.message)
                renderTopBar(scheduleViewModel.uiState.value, settingsViewModel.uiState.value)
            }
        }
    }

    private fun onSettingsState(state: SettingsUiState) {
        if (state.isLoggingIn) {
            headerErrorOverride = null
        }
        val scheduleState = scheduleViewModel.uiState.value
        settingsScreen.render(state, scheduleState.isRefreshing)
        renderTopBar(scheduleState, state)
    }

    private fun onSettingsEvent(event: SettingsUiEvent) {
        when (event) {
            is SettingsUiEvent.ShowToast -> toast(event.message)
            SettingsUiEvent.ClearSonlinePassword ->
                settingsScreen.clearSonlinePassword(settingsViewModel.uiState.value.accountLogin)
            SettingsUiEvent.ClearFinalPassword -> settingsScreen.clearFinalPassword()
            SettingsUiEvent.ScheduleNeedsRefresh -> scheduleViewModel.refresh()
            SettingsUiEvent.LoginFailed -> {
                headerErrorOverride = "Ошибка входа"
                renderTopBar(scheduleViewModel.uiState.value, settingsViewModel.uiState.value)
            }
        }
    }

    private fun renderTopBar(scheduleState: ScheduleUiState, settingsState: SettingsUiState) {
        val busy = scheduleState.isRefreshing || settingsState.isLoggingIn
        binding.refreshButton.isEnabled = !busy
        binding.refreshButton.text = if (busy) "…" else getString(R.string.action_refresh)

        when {
            settingsState.isLoggingIn -> binding.topSyncText.text = "Вход в Sonline…"
            scheduleState.isRefreshing -> binding.topSyncText.text = "Обновление…"
            headerErrorOverride != null -> {
                binding.topSyncDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.work))
                binding.topSyncText.text = headerErrorOverride
            }
            else -> renderSyncHeader(scheduleState.snapshot)
        }
    }

    private fun renderSyncHeader(snapshot: WidgetSnapshot) {
        val syncColor = ContextCompat.getColor(
            this,
            if (snapshot.sonlineOk) R.color.sync else R.color.work
        )
        binding.topSyncDot.backgroundTintList = ColorStateList.valueOf(syncColor)

        binding.topSyncText.text = when {
            snapshot.sonlineOk && snapshot.updatedAt > 0L ->
                "Sonline · обновлено ${EventFormat.formatTime(snapshot.updatedAt)}"
            !snapshot.message.isNullOrBlank() -> snapshot.message
            else -> getString(R.string.not_connected)
        }
    }

    private fun importStudyFromUri(uri: Uri) {
        runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
        }.onSuccess { text ->
            settingsViewModel.importStudyJson(text)
        }.onFailure { error ->
            toast("Ошибка импорта: ${error.message}")
        }
    }

    private fun exportStudyToUri(uri: Uri) {
        runCatching {
            val raw = settingsViewModel.exportStudyJson()
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(raw) }
                ?: error("Не удалось открыть файл для записи")
        }.onSuccess {
            toast("Расписание сохранено")
        }.onFailure { error ->
            toast("Ошибка экспорта: ${error.message}")
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
