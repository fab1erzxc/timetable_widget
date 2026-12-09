package com.makar1.timetable

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.TextView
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
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.FinalSyncResult
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.databinding.ActivityMainBinding
import com.makar1.timetable.ui.schedule.ScheduleScreen
import com.makar1.timetable.ui.schedule.ScheduleUiEvent
import com.makar1.timetable.ui.schedule.ScheduleUiState
import com.makar1.timetable.ui.schedule.ScheduleViewModel
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.widget.WidgetMode
import com.makar1.timetable.widget.WidgetUpdater
import com.makar1.timetable.work.RefreshScheduler
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val scheduleViewModel: ScheduleViewModel by viewModels {
        ScheduleViewModel.factory(this)
    }
    private lateinit var scheduleScreen: ScheduleScreen

    private lateinit var repo: ScheduleRepository
    private lateinit var studyRepo: StudyScheduleRepository
    private lateinit var prefs: AppPrefs

    private lateinit var widgetModeGroup: MaterialButtonToggleGroup
    private lateinit var intervalGroup: MaterialButtonToggleGroup
    private lateinit var showClientsSwitch: MaterialSwitch

    private lateinit var accountStatus: TextView
    private lateinit var sonlineConnectedGroup: View
    private lateinit var sonlineAuthGroup: View
    private lateinit var placeDropdown: MaterialAutoCompleteTextView
    private lateinit var changeAccountButton: Button
    private lateinit var cancelAuthEditButton: Button
    private lateinit var loginInput: TextInputEditText
    private lateinit var passwordInput: TextInputEditText
    private lateinit var loginButton: Button
    private lateinit var logoutButton: Button
    private lateinit var syncStatus: TextView

    private lateinit var finalStudentInput: TextInputEditText
    private lateinit var finalPasswordInput: TextInputEditText
    private lateinit var finalSemesterStartInput: TextInputEditText
    private lateinit var finalSemesterEndInput: TextInputEditText
    private lateinit var finalSyncButton: Button
    private lateinit var finalStatus: TextView
    private lateinit var studyInfo: TextView

    private val placeOptions = ArrayList<SonlinePlace>()
    private var editingAccount = false
    private var loggingIn = false
    private var lastRenderedSnapshot: WidgetSnapshot? = null

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importStudy(uri)
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportStudy(uri)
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

        repo = ScheduleRepository(this)
        studyRepo = StudyScheduleRepository(this)
        prefs = AppPrefs(this)
        studyRepo.ensureSeeded()

        bindSettingsViews()
        scheduleScreen = ScheduleScreen(
            binding = binding.schedulePage,
            onModeSelected = scheduleViewModel::selectMode,
            onFilterSelected = scheduleViewModel::selectFilter,
            onOpenSettings = { binding.tabGroup.check(R.id.tabSettings) }
        )
        setupTabs()
        setupWidgetControls()
        setupPlaceDropdown()
        setupFinalSection()

        renderAccount()
        renderStudyInfo()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    scheduleViewModel.uiState.collect { state ->
                        renderScheduleState(state)
                    }
                }
                launch {
                    scheduleViewModel.events.collect { event ->
                        handleScheduleEvent(event)
                    }
                }
            }
        }

        binding.refreshButton.setOnClickListener { scheduleViewModel.refresh() }
        loginButton.setOnClickListener { doLogin() }
        logoutButton.setOnClickListener { doLogout() }
        changeAccountButton.setOnClickListener {
            editingAccount = true
            renderAccount()
        }
        cancelAuthEditButton.setOnClickListener {
            editingAccount = false
            passwordInput.setText("")
            renderAccount()
        }
        findViewById<Button>(R.id.importButton).setOnClickListener {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        findViewById<Button>(R.id.exportButton).setOnClickListener {
            exportLauncher.launch("study_schedule.json")
        }
        findViewById<Button>(R.id.resetButton).setOnClickListener {
            studyRepo.resetToSample()
            RefreshScheduler.scheduleMidnight(this)
            renderStudyInfo()
            scheduleViewModel.refresh()
            toast("Расписание учёбы сброшено к примеру")
        }
        findViewById<Button>(R.id.widgetHelpButton).setOnClickListener {
            toast("Долгое нажатие на рабочем столе → Виджеты → «Расписание»")
        }
    }

    override fun onResume() {
        super.onResume()
        renderAccount()
        syncWidgetModeButtons(WidgetMode.from(prefs.widgetMode))
        scheduleViewModel.reload()
        lifecycleScope.launch {
            runCatching { WidgetUpdater.publish(this@MainActivity) }
        }
    }

    private fun bindSettingsViews() {
        widgetModeGroup = findViewById(R.id.widgetModeGroup)
        intervalGroup = findViewById(R.id.intervalGroup)
        showClientsSwitch = findViewById(R.id.showClientsSwitch)

        accountStatus = findViewById(R.id.accountStatus)
        sonlineConnectedGroup = findViewById(R.id.sonlineConnectedGroup)
        sonlineAuthGroup = findViewById(R.id.sonlineAuthGroup)
        placeDropdown = findViewById(R.id.placeDropdown)
        changeAccountButton = findViewById(R.id.changeAccountButton)
        cancelAuthEditButton = findViewById(R.id.cancelAuthEditButton)
        loginInput = findViewById(R.id.loginInput)
        passwordInput = findViewById(R.id.passwordInput)
        loginButton = findViewById(R.id.loginButton)
        logoutButton = findViewById(R.id.logoutButton)
        syncStatus = findViewById(R.id.syncStatus)

        finalStudentInput = findViewById(R.id.finalStudentInput)
        finalPasswordInput = findViewById(R.id.finalPasswordInput)
        finalSemesterStartInput = findViewById(R.id.finalSemesterStartInput)
        finalSemesterEndInput = findViewById(R.id.finalSemesterEndInput)
        finalSyncButton = findViewById(R.id.finalSyncButton)
        finalStatus = findViewById(R.id.finalStatus)
        studyInfo = findViewById(R.id.studyInfo)
    }

    private fun setupTabs() {
        binding.tabGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val isSchedule = checkedId == R.id.tabSchedule
            scheduleScreen.setVisible(isSchedule)
            binding.settingsPage.visibility = if (isSchedule) View.GONE else View.VISIBLE
        }
    }

    private fun renderScheduleState(state: ScheduleUiState) {
        scheduleScreen.render(state)
        updateBusyControls(state.isRefreshing)

        if (state.isRefreshing) {
            binding.topSyncText.text = "Обновление…"
        } else if (!loggingIn) {
            renderSyncHeader(state.snapshot)
        }

        if (lastRenderedSnapshot !== state.snapshot) {
            lastRenderedSnapshot = state.snapshot
            renderPlaces()
        }
    }

    private fun handleScheduleEvent(event: ScheduleUiEvent) {
        when (event) {
            is ScheduleUiEvent.RefreshError -> {
                val message = "Ошибка обновления: ${event.message}"
                binding.topSyncDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.work))
                binding.topSyncText.text = message
                syncStatus.text = message
                syncStatus.visibility = View.VISIBLE
            }
        }
    }

    private fun setupWidgetControls() {
        syncWidgetModeButtons(WidgetMode.from(prefs.widgetMode))
        widgetModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.widgetModeWeek -> WidgetMode.WEEK
                else -> WidgetMode.TODAY
            }
            if (prefs.widgetMode != mode.name) {
                prefs.widgetMode = mode.name
                lifecycleScope.launch {
                    runCatching { WidgetUpdater.publish(this@MainActivity) }
                }
            }
        }

        val intervalBtn = when (prefs.intervalMinutes) {
            15L -> R.id.interval15
            60L -> R.id.interval60
            120L -> R.id.interval120
            else -> R.id.interval30
        }
        intervalGroup.check(intervalBtn)
        intervalGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val minutes = when (checkedId) {
                R.id.interval15 -> 15L
                R.id.interval60 -> 60L
                R.id.interval120 -> 120L
                else -> 30L
            }
            if (prefs.intervalMinutes != minutes) {
                prefs.intervalMinutes = minutes
                RefreshScheduler.schedule(this, minutes)
                toast("Автообновление: каждые $minutes мин")
            }
        }

        showClientsSwitch.isChecked = prefs.showClientsInWidget
        showClientsSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.showClientsInWidget = checked
            lifecycleScope.launch {
                runCatching { WidgetUpdater.publish(this@MainActivity) }
            }
        }
    }

    private fun syncWidgetModeButtons(mode: WidgetMode) {
        val targetId = when (mode) {
            WidgetMode.TODAY -> R.id.widgetModeToday
            WidgetMode.WEEK -> R.id.widgetModeWeek
        }
        if (widgetModeGroup.checkedButtonId != targetId) {
            widgetModeGroup.check(targetId)
        }
    }

    private fun setupPlaceDropdown() {
        placeDropdown.setOnItemClickListener { _, _, position, _ ->
            val place = placeOptions.getOrNull(position) ?: return@setOnItemClickListener
            if (place.id != repo.currentPlaceId()) {
                repo.selectPlace(place.id, place.title)
                prefs.lastMessage = ""
                scheduleViewModel.refresh()
            }
        }
        renderPlaces()
    }

    private fun setupFinalSection() {
        val today = LocalDate.now()
        val defaultStart = today.minusWeeks(11)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val defaultEnd = today.plusWeeks(9)
            .with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))

        finalStudentInput.setText(prefs.finalStudent)
        finalSemesterStartInput.setText(prefs.semesterStart.ifBlank { defaultStart.toString() })
        finalSemesterEndInput.setText(prefs.semesterEnd.ifBlank { defaultEnd.toString() })

        finalSemesterStartInput.setOnClickListener {
            pickDate("Начало семестра", finalSemesterStartInput)
        }
        finalSemesterEndInput.setOnClickListener {
            pickDate("Конец семестра", finalSemesterEndInput)
        }

        finalStatus.text = if (prefs.finalLastSync > 0L) {
            "Последняя загрузка: ${formatSyncTime(prefs.finalLastSync)}"
        } else {
            "Расписание ещё не загружалось (показывается пример)"
        }

        finalSyncButton.setOnClickListener { syncFinalSchedule() }
    }

    private fun pickDate(title: String, target: TextInputEditText) {
        val current = runCatching { LocalDate.parse(target.text?.toString()?.trim()) }.getOrNull()
            ?: LocalDate.now()
        val millis = current.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(title)
            .setSelection(millis)
            .build()
        picker.addOnPositiveButtonClickListener { selectedMillis ->
            val date = Instant.ofEpochMilli(selectedMillis).atZone(ZoneOffset.UTC).toLocalDate()
            target.setText(date.toString())
        }
        picker.show(supportFragmentManager, "date_picker_$title")
    }

    private fun syncFinalSchedule() {
        val student = finalStudentInput.text?.toString()?.trim().orEmpty()
        val password = finalPasswordInput.text?.toString().orEmpty()
        val start = runCatching {
            LocalDate.parse(finalSemesterStartInput.text?.toString()?.trim())
        }.getOrNull()
        val end = runCatching {
            LocalDate.parse(finalSemesterEndInput.text?.toString()?.trim())
        }.getOrNull()

        if (student.isBlank() || password.isBlank()) {
            toast("Введите логин и пароль СИС")
            return
        }
        if (start == null || end == null || end.isBefore(start)) {
            toast("Проверьте даты семестра")
            return
        }

        finalSyncButton.isEnabled = false
        finalStatus.text = "Вход в СИС и загрузка расписания…"
        lifecycleScope.launch {
            runCatching { studyRepo.syncFromFinal(student, password, start, end) }
                .onSuccess { result ->
                    when (result) {
                        FinalSyncResult.Empty -> {
                            finalStatus.text = "СИС вернул пустое расписание (каникулы?). Старое сохранено."
                        }
                        is FinalSyncResult.Imported -> {
                            RefreshScheduler.scheduleMidnight(this@MainActivity)
                            prefs.finalStudent = student
                            prefs.semesterStart = start.toString()
                            prefs.semesterEnd = end.toString()
                            prefs.finalLastSync = System.currentTimeMillis()
                            finalPasswordInput.setText("")
                            finalStatus.text = buildString {
                                append("Загружено: ")
                                append(result.schedule.lessons.size)
                                append(" пар · ")
                                append(result.student.name)
                                if (result.student.department.isNotBlank()) {
                                    append(" · ")
                                    append(result.student.department)
                                }
                            }
                            renderStudyInfo()
                            scheduleViewModel.refresh()
                        }
                    }
                }
                .onFailure { error ->
                    finalStatus.text = "Ошибка: ${error.message}"
                    toast("Не удалось загрузить: ${error.message}")
                }
            finalSyncButton.isEnabled = true
        }
    }

    private fun renderPlaces() {
        val places = repo.places()
        placeOptions.clear()
        placeOptions.addAll(places)

        val labels = places.map { place ->
            if (place.address.isBlank()) place.title else "${place.title} — ${place.address}"
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        placeDropdown.setAdapter(adapter)

        val index = places.indexOfFirst { it.id == repo.currentPlaceId() }
        if (index >= 0) {
            placeDropdown.setText(labels[index], false)
        } else {
            placeDropdown.setText("", false)
        }
    }

    private fun renderAccount() {
        val loggedIn = repo.isLoggedIn()
        if (loggedIn) {
            val name = prefs.userName.ifBlank { prefs.userLogin }
            accountStatus.text = "Подключено: $name"
            loginInput.setText(prefs.userLogin)
            loginButton.text = getString(R.string.action_relogin)
            sonlineConnectedGroup.visibility = if (editingAccount) View.GONE else View.VISIBLE
            sonlineAuthGroup.visibility = if (editingAccount) View.VISIBLE else View.GONE
            cancelAuthEditButton.visibility = if (editingAccount) View.VISIBLE else View.GONE
            if (placeOptions.isEmpty()) loadPlaces()
        } else {
            editingAccount = false
            accountStatus.text = getString(R.string.not_connected)
            loginButton.text = getString(R.string.action_login)
            sonlineConnectedGroup.visibility = View.GONE
            sonlineAuthGroup.visibility = View.VISIBLE
            cancelAuthEditButton.visibility = View.GONE
        }
    }

    private fun renderStudyInfo() {
        val schedule = studyRepo.load()
        val lessons = schedule.lessons.size
        val semester = if (schedule.semesterStart.isBlank()) {
            "семестр не задан"
        } else {
            "${schedule.semesterStart} → ${schedule.semesterEnd}"
        }
        val source = if (prefs.finalLastSync > 0L) {
            "Final · ${formatSyncTime(prefs.finalLastSync)}"
        } else {
            "пример"
        }
        studyInfo.text = "$semester · занятий: $lessons · $source"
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

        val detail = when {
            snapshot.sonlineOk -> "Данные Sonline актуальны (${EventFormat.formatTime(snapshot.updatedAt)})"
            !snapshot.message.isNullOrBlank() -> snapshot.message
            else -> ""
        }
        syncStatus.text = detail
        syncStatus.visibility = if (detail.isBlank()) View.GONE else View.VISIBLE
    }

    private fun loadPlaces() {
        lifecycleScope.launch {
            runCatching { repo.loadPlaces() }
                .onSuccess {
                    renderPlaces()
                    syncStatus.text = "Салонов: ${it.size}"
                    syncStatus.visibility = View.VISIBLE
                }
                .onFailure {
                    syncStatus.text = "Не удалось загрузить салоны: ${it.message}"
                    syncStatus.visibility = View.VISIBLE
                }
        }
    }

    private fun doLogin() {
        val login = loginInput.text?.toString()?.trim().orEmpty()
        val password = passwordInput.text?.toString().orEmpty()
        if (login.isBlank() || password.isBlank()) {
            toast("Введите логин и пароль Sonline")
            return
        }

        loggingIn = true
        updateBusyControls()
        binding.topSyncText.text = "Вход в Sonline…"
        lifecycleScope.launch {
            runCatching { repo.login(login, password) }
                .onSuccess {
                    passwordInput.setText("")
                    editingAccount = false
                    renderAccount()
                    renderPlaces()
                    loggingIn = false
                    scheduleViewModel.refresh()
                }
                .onFailure { error ->
                    loggingIn = false
                    updateBusyControls()
                    syncStatus.text = "Ошибка входа: ${error.message}"
                    syncStatus.visibility = View.VISIBLE
                    binding.topSyncText.text = "Ошибка входа"
                    toast("Не удалось войти: ${error.message}")
                }
        }
    }

    private fun doLogout() {
        repo.logout()
        passwordInput.setText("")
        editingAccount = false
        renderAccount()
        scheduleViewModel.refresh()
    }

    private fun importStudy(uri: Uri) {
        runCatching {
            val text = contentResolver.openInputStream(uri)
                ?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
            val parsed = studyRepo.save(text)
            RefreshScheduler.scheduleMidnight(this)
            renderStudyInfo()
            scheduleViewModel.refresh()
            toast("Импортировано занятий: ${parsed.lessons.size}")
        }.onFailure {
            toast("Ошибка импорта: ${it.message}")
        }
    }

    private fun exportStudy(uri: Uri) {
        runCatching {
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                it.write(studyRepo.rawJson())
            } ?: error("Не удалось открыть файл для записи")
            toast("Расписание сохранено")
        }.onFailure {
            toast("Ошибка экспорта: ${it.message}")
        }
    }

    private fun updateBusyControls(refreshing: Boolean = scheduleViewModel.uiState.value.isRefreshing) {
        val busy = loggingIn || refreshing
        loginButton.isEnabled = !busy
        binding.refreshButton.isEnabled = !busy
        binding.refreshButton.text = if (busy) "…" else getString(R.string.action_refresh)
    }

    private fun formatSyncTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
