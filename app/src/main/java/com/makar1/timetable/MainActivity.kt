package com.makar1.timetable

import android.Manifest
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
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
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.databinding.ActivityMainBinding
import com.makar1.timetable.notifications.AndroidGradeNotifier
import com.makar1.timetable.ui.grades.CourseCalculatorCallbacks
import com.makar1.timetable.ui.grades.GradesScreen
import com.makar1.timetable.ui.grades.GradesUiState
import com.makar1.timetable.ui.grades.GradesViewModel
import com.makar1.timetable.ui.income.IncomeScreen
import com.makar1.timetable.ui.income.IncomeUiState
import com.makar1.timetable.ui.income.IncomeViewModel
import com.makar1.timetable.ui.schedule.EventDetailsCallbacks
import com.makar1.timetable.ui.schedule.ScheduleScreen
import com.makar1.timetable.ui.schedule.ScheduleUiEvent
import com.makar1.timetable.ui.schedule.ScheduleUiState
import com.makar1.timetable.ui.schedule.ScheduleViewModel
import com.makar1.timetable.ui.settings.SettingsScreen
import com.makar1.timetable.ui.settings.SettingsUiEvent
import com.makar1.timetable.ui.settings.SettingsUiState
import com.makar1.timetable.ui.settings.SettingsViewModel
import com.makar1.timetable.util.EventFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Thin top-level activity shell hosting window insets, the sync status header,
 * bottom navigation between [ScheduleScreen], [GradesScreen], [IncomeScreen], and [SettingsScreen],
 * and SAF file launchers.
 */
class MainActivity : AppCompatActivity() {

    private enum class MainTab(val menuId: Int) {
        SCHEDULE(R.id.navSchedule),
        GRADES(R.id.navGrades),
        INCOME(R.id.navIncome),
        SETTINGS(R.id.navSettings);

        companion object {
            fun fromName(name: String?): MainTab =
                entries.firstOrNull { it.name == name } ?: SCHEDULE

            fun fromMenuId(menuId: Int): MainTab? =
                entries.firstOrNull { it.menuId == menuId }
        }
    }

    private lateinit var binding: ActivityMainBinding
    private val scheduleViewModel: ScheduleViewModel by viewModels {
        ScheduleViewModel.factory(this)
    }
    private val gradesViewModel: GradesViewModel by viewModels {
        GradesViewModel.factory(this)
    }
    private val incomeViewModel: IncomeViewModel by viewModels {
        IncomeViewModel.factory(this)
    }
    private val settingsViewModel: SettingsViewModel by viewModels {
        SettingsViewModel.factory(this)
    }

    private lateinit var scheduleScreen: ScheduleScreen
    private lateinit var gradesScreen: GradesScreen
    private lateinit var incomeScreen: IncomeScreen
    private lateinit var settingsScreen: SettingsScreen

    private var currentTab: MainTab = MainTab.SCHEDULE
    private var wasScheduleRefreshing = false
    private var headerErrorOverride: String? = null
    private var lastObservedAttendanceUpdatedAt: Long? = null
    private val appPrefs by lazy { AppPrefs(applicationContext) }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            updateNotificationBanner()
            if (!granted) {
                toast("Уведомления отключены — данные продолжат обновляться тихо")
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importStudyFromUri(uri)
        }

    private val examsImportLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importExamsFromUri(uri)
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
            view.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomNav) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, 0, 0, bars.bottom)
            insets
        }

        scheduleScreen = ScheduleScreen(
            binding = binding.schedulePage,
            onModeSelected = scheduleViewModel::selectMode,
            onFilterSelected = scheduleViewModel::selectFilter,
            onOpenSettings = { binding.bottomNav.selectedItemId = R.id.navSettings },
            onEventClicked = scheduleViewModel::openEventDetails,
            isStudyEventModified = scheduleViewModel::isStudyEventModified,
            isStudyHoliday = scheduleViewModel::isStudyHoliday,
            onCancelStudyEvent = scheduleViewModel::cancelStudyEvent,
            onOverrideStudyEvent = scheduleViewModel::overrideStudyEvent,
            onToggleStudyHoliday = scheduleViewModel::toggleStudyHoliday,
            onRestoreStudyEvent = scheduleViewModel::restoreStudyEvent,
            onRestoreCanceledException = scheduleViewModel::restoreCanceledException,
            detailsCallbacks = EventDetailsCallbacks(
                onDismissed = scheduleViewModel::closeEventDetails,
                onOpenCourseCalculator = { course ->
                    scheduleViewModel.closeEventDetails()
                    gradesViewModel.openCourseCalculator(course)
                },
                onEditManualExam = { exam ->
                    scheduleViewModel.closeEventDetails()
                    settingsScreen.openEditExamDialog(exam)
                },
                onCancelStudyEvent = scheduleViewModel::cancelStudyEvent,
                onOverrideStudyEvent = scheduleViewModel::overrideStudyEvent,
                onToggleStudyHoliday = scheduleViewModel::toggleStudyHoliday,
                onRestoreStudyEvent = scheduleViewModel::restoreStudyEvent
            ),
            scrollHost = binding.mainScroll
        )
        gradesScreen = GradesScreen(
            binding = binding.gradesPage,
            onRefreshClicked = gradesViewModel::refresh,
            onOpenSettings = { binding.bottomNav.selectedItemId = R.id.navSettings },
            onEnableNotificationsClicked = ::requestOrOpenNotificationSettings,
            onDismissNotificationsClicked = {
                appPrefs.notificationPromptDismissed = true
                updateNotificationBanner()
            },
            onSortByRiskChanged = gradesViewModel::setSortByRisk,
            onCourseClicked = gradesViewModel::openCourseCalculator,
            calculatorCallbacks = CourseCalculatorCallbacks(
                onDismissed = gradesViewModel::closeCourseCalculator,
                onPresetSelected = gradesViewModel::applyCalculatorPreset,
                onWeightChanged = gradesViewModel::updateCalculatorWeight,
                onUngradedChanged = gradesViewModel::setCalculatorUngraded,
                onCustomTargetChanged = gradesViewModel::updateCalculatorCustomTarget
            )
        )
        incomeScreen = IncomeScreen(
            binding = binding.incomePage,
            onModeSelected = incomeViewModel::selectMode,
            onPrevClicked = incomeViewModel::previousPeriod,
            onNextClicked = incomeViewModel::nextPeriod,
            onRefreshClicked = incomeViewModel::refresh,
            onSharePercentChanged = settingsViewModel::updateMasterSharePercent,
            onOpenSettings = { binding.bottomNav.selectedItemId = R.id.navSettings }
        )

        settingsScreen = SettingsScreen(
            binding = binding.settingsPage,
            fragmentManager = supportFragmentManager,
            onWidgetModeSelected = settingsViewModel::selectWidgetMode,
            onIntervalSelected = settingsViewModel::selectInterval,
            onShowClientsChanged = settingsViewModel::setShowClientsInWidget,
            onNotificationsEnabledChanged = settingsViewModel::setNotificationsEnabled,
            onNotifyGradesChanged = settingsViewModel::setNotifyGrades,
            onNotifyAttendanceRiskChanged = settingsViewModel::setNotifyAttendanceRisk,
            onNotifyWorkBookingsChanged = settingsViewModel::setNotifyWorkBookingChanges,
            onNotifyWorkDepartureChanged = settingsViewModel::setNotifyWorkDeparture,
            onWorkDepartureLeadSaved = settingsViewModel::updateWorkDepartureLeadMinutes,
            onNotifyEveningPreviewChanged = settingsViewModel::setNotifyEveningPreview,
            onEveningPreviewSaved = settingsViewModel::updateEveningPreviewSettings,
            onNotifyExamRemindersChanged = settingsViewModel::setNotifyExamReminders,
            onExamReminderLeadSaved = settingsViewModel::updateExamReminderLeadMinutes,
            onEnableExactAlarmsClicked = ::openExactAlarmSettings,
            onWidgetHelpClicked = settingsViewModel::onWidgetHelpClicked,
            onPlaceSelected = settingsViewModel::selectPlace,
            onLoginClicked = settingsViewModel::login,
            onLogoutClicked = settingsViewModel::logout,
            onEditAccountClicked = settingsViewModel::startEditingAccount,
            onCancelEditAccountClicked = settingsViewModel::cancelEditingAccount,
            onMasterShareSaved = settingsViewModel::updateMasterSharePercent,
            onSemesterStartPicked = settingsViewModel::updateSemesterStart,
            onSemesterEndPicked = settingsViewModel::updateSemesterEnd,
            onFinalSyncClicked = settingsViewModel::syncFinalSchedule,
            onFinalSaveClicked = settingsViewModel::saveFinalCredentials,
            onFinalLogoutClicked = settingsViewModel::logoutFinal,
            onAddExam = settingsViewModel::addExam,
            onUpdateExam = settingsViewModel::updateExam,
            onDeleteExamClicked = settingsViewModel::deleteExam,
            onImportExamsClicked = { examsImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            onImportClicked = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            onExportClicked = { exportLauncher.launch("study_schedule.json") },
            onResetClicked = settingsViewModel::resetStudyToSample
        )

        val initialTab = MainTab.fromName(
            savedInstanceState?.getString(KEY_SELECTED_TAB) ?: intent?.getStringExtra(EXTRA_OPEN_TAB)
        )
        binding.swipeRefresh.setColorSchemeColors(
            ContextCompat.getColor(this, R.color.study),
            ContextCompat.getColor(this, R.color.work)
        )
        binding.swipeRefresh.setProgressBackgroundColorSchemeColor(
            ContextCompat.getColor(this, R.color.card)
        )
        binding.swipeRefresh.setOnRefreshListener { triggerRefreshForCurrentTab() }
        setupTabs(initialTab)
        binding.privacyToggleButton.setOnClickListener { togglePrivacyMode() }
        binding.refreshButton.setOnClickListener { triggerRefreshForCurrentTab() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { scheduleViewModel.uiState.collect(::onScheduleState) }
                launch { scheduleViewModel.events.collect(::onScheduleEvent) }
                launch { gradesViewModel.uiState.collect(::onGradesState) }
                launch { incomeViewModel.uiState.collect(::onIncomeState) }
                launch { settingsViewModel.uiState.collect(::onSettingsState) }
                launch { settingsViewModel.events.collect(::onSettingsEvent) }
                launch {
                    while (true) {
                        val nowMs = System.currentTimeMillis()
                        val delayMs = (60_000L - (nowMs % 60_000L)).coerceAtLeast(1_000L)
                        delay(delayMs)
                        if (currentTab == MainTab.SCHEDULE) {
                            scheduleViewModel.tick()
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SELECTED_TAB, currentTab.name)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requested = intent.getStringExtra(EXTRA_OPEN_TAB)
        if (!requested.isNullOrBlank()) {
            val tab = MainTab.fromName(requested)
            binding.bottomNav.selectedItemId = tab.menuId
            showTab(tab)
        }
    }

    override fun onResume() {
        super.onResume()
        settingsViewModel.onResume()
        gradesViewModel.reload()
        incomeViewModel.reload()
        updateNotificationBanner()
        scheduleViewModel.reload(publishWidget = true)
        scheduleViewModel.autoSyncIfStale()
        gradesViewModel.autoSyncIfStale()
    }

    override fun onDestroy() {
        if (::scheduleScreen.isInitialized) {
            scheduleScreen.dismissDialogs()
        }
        if (::gradesScreen.isInitialized) {
            gradesScreen.dismissDialogs()
        }
        super.onDestroy()
    }

    private fun setupTabs(initialTab: MainTab) {
        binding.bottomNav.setOnItemSelectedListener { item ->
            val tab = MainTab.fromMenuId(item.itemId) ?: return@setOnItemSelectedListener false
            if (tab != currentTab) {
                binding.mainScroll.scrollTo(0, 0)
            }
            showTab(tab)
            true
        }
        binding.bottomNav.selectedItemId = initialTab.menuId
        showTab(initialTab)
    }

    private fun showTab(tab: MainTab) {
        currentTab = tab
        scheduleScreen.setVisible(tab == MainTab.SCHEDULE)
        gradesScreen.setVisible(tab == MainTab.GRADES)
        incomeScreen.setVisible(tab == MainTab.INCOME)
        settingsScreen.setVisible(tab == MainTab.SETTINGS)
        if (tab == MainTab.SCHEDULE) {
            scheduleViewModel.reload()
        } else if (tab == MainTab.GRADES) {
            gradesViewModel.refreshIfNeeded()
            maybeRequestNotificationPermission()
            updateNotificationBanner()
        } else if (tab == MainTab.INCOME) {
            incomeViewModel.refreshIfNeeded()
        }
        updateSwipeRefreshState()
        renderTopBar()
    }

    private fun togglePrivacyMode() {
        val next = !appPrefs.privacyModeEnabled
        appPrefs.privacyModeEnabled = next
        scheduleViewModel.setPrivacyMode(next)
        incomeViewModel.setPrivacyMode(next)
    }

    private fun triggerRefreshForCurrentTab() {
        headerErrorOverride = null
        when (currentTab) {
            MainTab.GRADES -> gradesViewModel.refresh()
            MainTab.INCOME -> {
                incomeViewModel.refresh()
                gradesViewModel.refreshSilently()
            }
            MainTab.SCHEDULE,
            MainTab.SETTINGS -> {
                scheduleViewModel.refresh()
                incomeViewModel.refresh()
                gradesViewModel.refreshSilently()
            }
        }
        updateSwipeRefreshState()
    }

    private fun updateSwipeRefreshState() {
        val enabled = currentTab != MainTab.SETTINGS
        if (binding.swipeRefresh.isEnabled != enabled) {
            binding.swipeRefresh.isEnabled = enabled
        }
        val refreshing = when (currentTab) {
            MainTab.SCHEDULE -> scheduleViewModel.uiState.value.isRefreshing
            MainTab.GRADES -> gradesViewModel.uiState.value.isLoading
            MainTab.INCOME -> incomeViewModel.uiState.value.isLoading
            MainTab.SETTINGS -> false
        }
        if (binding.swipeRefresh.isRefreshing != refreshing) {
            binding.swipeRefresh.isRefreshing = refreshing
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
        updateSwipeRefreshState()
        renderTopBar()
    }

    private fun onGradesState(state: GradesUiState) {
        if (state.isLoading) {
            headerErrorOverride = null
        }
        val attendanceUpdatedAt = state.attendanceSnapshot?.updatedAt?.takeIf { it > 0L }
        val attendanceChanged = attendanceUpdatedAt != null &&
            attendanceUpdatedAt != lastObservedAttendanceUpdatedAt
        lastObservedAttendanceUpdatedAt = attendanceUpdatedAt
        if (attendanceChanged) {
            scheduleViewModel.reload()
        }
        gradesScreen.render(state)
        updateNotificationBanner(state.hasCredentials)
        updateSwipeRefreshState()
        renderTopBar()
    }

    private fun onIncomeState(state: IncomeUiState) {
        if (state.isLoading) {
            headerErrorOverride = null
        }
        incomeScreen.render(state)
        updateSwipeRefreshState()
        renderTopBar()
    }

    private fun onScheduleEvent(event: ScheduleUiEvent) {
        when (event) {
            is ScheduleUiEvent.RefreshError -> {
                headerErrorOverride = "Ошибка обновления: ${event.message}"
                settingsViewModel.onRefreshFailed(event.message)
                renderTopBar()
            }
        }
    }

    private fun onSettingsState(state: SettingsUiState) {
        if (state.isLoggingIn) {
            headerErrorOverride = null
        }
        val scheduleState = scheduleViewModel.uiState.value
        settingsScreen.render(state, scheduleState.isRefreshing)
        updateNotificationBanner()
        renderTopBar()
    }

    private fun onSettingsEvent(event: SettingsUiEvent) {
        when (event) {
            is SettingsUiEvent.ShowToast -> toast(event.message)
            SettingsUiEvent.ClearSonlinePassword ->
                settingsScreen.clearSonlinePassword(settingsViewModel.uiState.value.accountLogin)
            SettingsUiEvent.ClearFinalPassword -> settingsScreen.clearFinalPassword()
            SettingsUiEvent.FinalCredentialsChanged -> {
                gradesViewModel.reload()
                if (settingsViewModel.uiState.value.hasFinalCredentials) {
                    maybeRequestNotificationPermission()
                }
                updateNotificationBanner()
                if (currentTab == MainTab.GRADES) {
                    gradesViewModel.refreshIfNeeded()
                }
            }
            SettingsUiEvent.MasterShareChanged -> {
                incomeViewModel.reload()
                scheduleViewModel.reload()
            }
            SettingsUiEvent.ExamsChanged -> scheduleViewModel.reload(publishWidget = true)
            SettingsUiEvent.ScheduleNeedsRefresh -> {
                scheduleViewModel.refresh()
                incomeViewModel.onAccountOrPlaceChanged()
                val settingsState = settingsViewModel.uiState.value
                if (settingsState.isLoggedIn &&
                    (settingsState.effectiveNotifyWorkBookingChanges || settingsState.effectiveNotifyWorkDeparture)
                ) {
                    maybeRequestNotificationPermission()
                }
                if (currentTab == MainTab.INCOME) {
                    incomeViewModel.refreshIfNeeded()
                }
            }
            SettingsUiEvent.LoginFailed -> {
                headerErrorOverride = "Ошибка входа"
                renderTopBar()
            }
            SettingsUiEvent.RequestNotificationPermission ->
                requestNotificationPermissionIfNeeded()
        }
    }

    private fun renderTopBar() {
        val scheduleState = scheduleViewModel.uiState.value
        val settingsState = settingsViewModel.uiState.value
        val gradesState = gradesViewModel.uiState.value
        val incomeState = incomeViewModel.uiState.value
        val busy = scheduleState.isRefreshing ||
            settingsState.isLoggingIn ||
            (currentTab == MainTab.GRADES && gradesState.isLoading) ||
            (currentTab == MainTab.INCOME && incomeState.isLoading)
        binding.refreshButton.isEnabled = !busy
        binding.refreshButton.text = if (busy) "…" else getString(R.string.action_refresh)

        val showPrivacyToggle = currentTab == MainTab.SCHEDULE || currentTab == MainTab.INCOME
        binding.privacyToggleButton.visibility = if (showPrivacyToggle) View.VISIBLE else View.GONE
        if (showPrivacyToggle) {
            val privacyEnabled = if (currentTab == MainTab.INCOME) {
                incomeState.privacyModeEnabled
            } else {
                scheduleState.privacyModeEnabled
            }
            binding.privacyToggleButton.setIconResource(
                if (privacyEnabled) R.drawable.ic_visibility_off else R.drawable.ic_visibility
            )
            binding.privacyToggleButton.contentDescription = getString(
                if (privacyEnabled) R.string.privacy_mode_show else R.string.privacy_mode_hide
            )
            val bgRes = if (privacyEnabled) R.color.work_soft else R.color.card_subtle
            val fgRes = if (privacyEnabled) R.color.work else R.color.text
            binding.privacyToggleButton.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
            binding.privacyToggleButton.iconTint =
                ColorStateList.valueOf(ContextCompat.getColor(this, fgRes))
        }

        when {
            settingsState.isLoggingIn -> binding.topSyncText.text = "Вход в Sonline…"
            currentTab == MainTab.GRADES && gradesState.isLoading ->
                binding.topSyncText.text = "Загрузка оценок…"
            currentTab == MainTab.INCOME && incomeState.isLoading ->
                binding.topSyncText.text = "Загрузка дохода…"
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

        val lastSync = snapshot.effectiveLastSync
        binding.topSyncText.text = when {
            snapshot.sonlineOk && lastSync > 0L ->
                "Sonline · обновлено ${EventFormat.formatTime(lastSync)}"
            !snapshot.message.isNullOrBlank() -> snapshot.message
            else -> getString(R.string.not_connected)
        }
    }

    private fun importStudyFromUri(uri: Uri) =
        importTextFromUri(uri, "Ошибка импорта", settingsViewModel::importStudyJson)

    private fun importExamsFromUri(uri: Uri) =
        importTextFromUri(uri, "Ошибка импорта экзаменов", settingsViewModel::importExamsJson)

    private fun importTextFromUri(uri: Uri, errorPrefix: String, onLoaded: (String) -> Unit) {
        runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
        }.onSuccess(onLoaded).onFailure { error ->
            toast("$errorPrefix: ${error.message}")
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

    private fun maybeRequestNotificationPermission() {
        if (!canPromptNotifications()) return
        if (!appPrefs.notificationPermissionPrompted) {
            launchNotificationPermissionPrompt()
        }
    }

    private fun requestOrOpenNotificationSettings() {
        if (!canPromptNotifications()) {
            updateNotificationBanner()
            return
        }
        requestNotificationPermissionIfNeeded()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (!settingsViewModel.uiState.value.notificationsEnabled) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (AndroidGradeNotifier.hasPermission(this)) return
        if (!appPrefs.notificationPermissionPrompted ||
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            launchNotificationPermissionPrompt()
        } else {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            runCatching { startActivity(intent) }
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            toast("Откройте «Будильники и напоминания» в системных настройках приложения")
        }
    }

    private fun canPromptNotifications(): Boolean {
        val settingsState = settingsViewModel.uiState.value
        if (!settingsState.notificationsEnabled) return false
        val hasNotifiableSource = (gradesViewModel.uiState.value.hasCredentials &&
            (settingsState.effectiveNotifyGrades || settingsState.effectiveNotifyAttendanceRisk)) ||
            settingsState.effectiveNotifyEveningPreview ||
            (settingsState.effectiveNotifyExamReminders && settingsState.exams.isNotEmpty()) ||
            (settingsState.isLoggedIn &&
                (settingsState.effectiveNotifyWorkBookingChanges || settingsState.effectiveNotifyWorkDeparture))
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            hasNotifiableSource &&
            !AndroidGradeNotifier.hasPermission(this)
    }

    private fun launchNotificationPermissionPrompt() {
        appPrefs.notificationPermissionPrompted = true
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun updateNotificationBanner(hasCredentials: Boolean = gradesViewModel.uiState.value.hasCredentials) {
        val settingsState = settingsViewModel.uiState.value
        val visible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            hasCredentials &&
            (settingsState.effectiveNotifyGrades || settingsState.effectiveNotifyAttendanceRisk) &&
            !AndroidGradeNotifier.hasPermission(this) &&
            !appPrefs.notificationPromptDismissed
        gradesScreen.setNotificationBannerVisible(visible)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val EXTRA_OPEN_TAB = "open_tab"
        private const val KEY_SELECTED_TAB = "selected_tab"

        fun openScheduleIntent(context: android.content.Context): Intent =
            openTabIntent(context, MainTab.SCHEDULE)

        fun openGradesIntent(context: android.content.Context): Intent =
            openTabIntent(context, MainTab.GRADES)

        private fun openTabIntent(context: android.content.Context, tab: MainTab): Intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_OPEN_TAB, tab.name)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
    }
}
