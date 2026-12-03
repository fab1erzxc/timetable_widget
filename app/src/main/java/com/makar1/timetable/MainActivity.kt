package com.makar1.timetable

import android.net.Uri
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.lifecycleScope
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.FinalApi
import com.makar1.timetable.data.FinalScheduleConverter
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.widget.TimetableWidget
import com.makar1.timetable.widget.WidgetMode
import com.makar1.timetable.work.RefreshScheduler
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

class MainActivity : AppCompatActivity() {

    private lateinit var repo: ScheduleRepository
    private lateinit var studyRepo: StudyScheduleRepository
    private lateinit var prefs: AppPrefs

    private lateinit var loginInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var loginButton: Button
    private lateinit var logoutButton: Button
    private lateinit var refreshButton: Button
    private lateinit var accountStatus: TextView
    private lateinit var syncStatus: TextView
    private lateinit var studyInfo: TextView
    private lateinit var previewText: TextView
    private lateinit var placeSpinner: Spinner
    private lateinit var intervalSpinner: Spinner
    private lateinit var modeSpinner: Spinner
    private lateinit var finalStudentInput: EditText
    private lateinit var finalPasswordInput: EditText
    private lateinit var finalSemesterStartInput: EditText
    private lateinit var finalSemesterEndInput: EditText
    private lateinit var finalSyncButton: Button
    private lateinit var finalStatus: TextView

    private val placeOptions = ArrayList<SonlinePlace>()
    private lateinit var placeAdapter: ArrayAdapter<String>
    private var suppressPlaceCallback = false

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importStudy(uri)
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportStudy(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = ScheduleRepository(this)
        studyRepo = StudyScheduleRepository(this)
        prefs = AppPrefs(this)
        studyRepo.ensureSeeded()

        bindViews()
        setupPlaceSpinner()
        setupIntervalSpinner()
        setupModeSpinner()
        setupFinalSection()
        renderAccount()
        renderStudyInfo()
        renderSnapshot(repo.snapshotForToday())

        loginButton.setOnClickListener { doLogin() }
        logoutButton.setOnClickListener { doLogout() }
        refreshButton.setOnClickListener { refreshNow() }
        findViewById<Button>(R.id.importButton).setOnClickListener {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        findViewById<Button>(R.id.exportButton).setOnClickListener {
            exportLauncher.launch("study_schedule.json")
        }
        findViewById<Button>(R.id.resetButton).setOnClickListener {
            studyRepo.resetToSample()
            renderStudyInfo()
            refreshNow()
            toast("Расписание учёбы сброшено к примеру")
        }
        findViewById<Button>(R.id.widgetHelpButton).setOnClickListener {
            toast("Долгое нажатие на рабочем столе → Виджеты → «Расписание»")
        }
    }

    override fun onResume() {
        super.onResume()
        renderAccount()
        val mode = WidgetMode.from(prefs.widgetMode)
        if (modeSpinner.selectedItemPosition != mode.ordinal) {
            modeSpinner.setSelection(mode.ordinal, false)
        }
        renderSnapshot(repo.snapshotForToday())
        // Opening the app is a reliable moment to push the current state to the widget:
        // taps and background refreshes can be deferred by OEM power management.
        lifecycleScope.launch {
            runCatching { TimetableWidget().updateAll(this@MainActivity) }
        }
    }

    private fun bindViews() {
        loginInput = findViewById(R.id.loginInput)
        passwordInput = findViewById(R.id.passwordInput)
        loginButton = findViewById(R.id.loginButton)
        logoutButton = findViewById(R.id.logoutButton)
        refreshButton = findViewById(R.id.refreshButton)
        accountStatus = findViewById(R.id.accountStatus)
        syncStatus = findViewById(R.id.syncStatus)
        studyInfo = findViewById(R.id.studyInfo)
        previewText = findViewById(R.id.previewText)
        placeSpinner = findViewById(R.id.placeSpinner)
        intervalSpinner = findViewById(R.id.intervalSpinner)
        modeSpinner = findViewById(R.id.modeSpinner)
        finalStudentInput = findViewById(R.id.finalStudentInput)
        finalPasswordInput = findViewById(R.id.finalPasswordInput)
        finalSemesterStartInput = findViewById(R.id.finalSemesterStartInput)
        finalSemesterEndInput = findViewById(R.id.finalSemesterEndInput)
        finalSyncButton = findViewById(R.id.finalSyncButton)
        finalStatus = findViewById(R.id.finalStatus)
    }

    private fun setupPlaceSpinner() {
        placeAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, ArrayList<String>())
        placeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        placeSpinner.adapter = placeAdapter
        placeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                if (suppressPlaceCallback) return
                val place = placeOptions.getOrNull(position) ?: return
                if (place.id != repo.currentPlaceId()) {
                    repo.selectPlace(place.id, place.title)
                    prefs.lastMessage = ""
                    refreshNow()
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        renderPlaces()
    }

    private fun setupIntervalSpinner() {
        val values = longArrayOf(15, 30, 60, 120)
        val labels = values.map { "$it минут" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        intervalSpinner.adapter = adapter

        val current = prefs.intervalMinutes.coerceIn(15L, 360L)
        val selected = values.indexOfFirst { it == current }.let { if (it >= 0) it else 1 }
        intervalSpinner.setSelection(selected, false)
        intervalSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val minutes = values.getOrElse(position) { 30L }
                if (prefs.intervalMinutes != minutes) {
                    prefs.intervalMinutes = minutes
                    RefreshScheduler.schedule(this@MainActivity, minutes)
                    toast("Автообновление: каждые $minutes мин")
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
    }

    private fun setupModeSpinner() {
        val modes = WidgetMode.entries
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, modes.map { it.label })
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        modeSpinner.adapter = adapter

        val current = WidgetMode.from(prefs.widgetMode)
        modeSpinner.setSelection(current.ordinal, false)
        modeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val mode = modes.getOrNull(position) ?: WidgetMode.TODAY
                if (prefs.widgetMode != mode.name) {
                    prefs.widgetMode = mode.name
                    lifecycleScope.launch {
                        runCatching { TimetableWidget().updateAll(this@MainActivity) }
                    }
                }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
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

        finalStatus.text = if (prefs.finalLastSync > 0L) {
            "Последняя загрузка: ${formatSyncTime(prefs.finalLastSync)}"
        } else {
            "Расписание ещё не загружалось"
        }

        finalSyncButton.setOnClickListener { syncFinalSchedule() }
    }

    private fun syncFinalSchedule() {
        val student = finalStudentInput.text.toString().trim()
        val password = finalPasswordInput.text.toString()
        val start = runCatching {
            LocalDate.parse(finalSemesterStartInput.text.toString().trim())
        }.getOrNull()
        val end = runCatching {
            LocalDate.parse(finalSemesterEndInput.text.toString().trim())
        }.getOrNull()

        if (student.isBlank() || password.isBlank()) {
            toast("Введите номер/логин и пароль СИС")
            return
        }
        if (start == null || end == null || end.isBefore(start)) {
            toast("Даты семестра в формате 2026-09-14")
            return
        }

        finalSyncButton.isEnabled = false
        finalStatus.text = "Вход в СИС и загрузка расписания…"
        lifecycleScope.launch {
            runCatching { FinalApi().fetch(student, password) }
                .onSuccess { schedule ->
                    if (schedule.slots.isEmpty()) {
                        finalStatus.text = "СИС вернул пустое расписание (каникулы?). Старое не изменено."
                        return@onSuccess
                    }
                    val study = FinalScheduleConverter.toStudySchedule(schedule, start, end)
                    studyRepo.save(study)
                    prefs.finalStudent = student
                    prefs.semesterStart = start.toString()
                    prefs.semesterEnd = end.toString()
                    prefs.finalLastSync = System.currentTimeMillis()
                    finalPasswordInput.setText("")
                    finalStatus.text = buildString {
                        append("Загружено: ")
                        append(study.lessons.size)
                        append(" пар · ")
                        append(schedule.student.name)
                        if (schedule.student.department.isNotBlank()) {
                            append(" · ")
                            append(schedule.student.department)
                        }
                    }
                    renderStudyInfo()
                    refreshNow()
                }
                .onFailure { error ->
                    finalStatus.text = "Ошибка: ${error.message}"
                    toast("Не удалось загрузить: ${error.message}")
                }
            finalSyncButton.isEnabled = true
        }
    }

    private fun formatSyncTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))

    private fun renderPlaces() {
        val places = repo.places()
        placeOptions.clear()
        placeOptions.addAll(places)

        suppressPlaceCallback = true
        placeAdapter.clear()
        placeAdapter.addAll(
            places.map { place ->
                if (place.address.isBlank()) place.title else "${place.title} — ${place.address}"
            }
        )
        placeAdapter.notifyDataSetChanged()
        val index = places.indexOfFirst { it.id == repo.currentPlaceId() }
        if (index >= 0) placeSpinner.setSelection(index, false)
        suppressPlaceCallback = false

        if (places.isEmpty() && repo.isLoggedIn()) {
            syncStatus.text = "Загружаю список салонов…"
        }
    }

    private fun renderAccount() {
        if (repo.isLoggedIn()) {
            val name = prefs.userName.ifBlank { prefs.userLogin }
            accountStatus.text = "Подключено: $name"
            loginInput.setText(prefs.userLogin)
            logoutButton.isEnabled = true
            loginButton.text = getString(R.string.action_relogin)
            if (placeOptions.isEmpty()) loadPlaces()
        } else {
            accountStatus.text = getString(R.string.not_connected)
            logoutButton.isEnabled = false
            loginButton.text = getString(R.string.action_login)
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

    private fun renderSnapshot(snapshot: WidgetSnapshot) {
        val builder = StringBuilder()
        if (snapshot.events.isEmpty()) {
            builder.append("На сегодня событий нет.")
        } else {
            snapshot.events.forEach { event ->
                builder.append(timeRange(event.start, event.end))
                builder.append(if (event.isStudy) "  [учёба] " else "  [работа] ")
                builder.append(event.title)
                val details = listOfNotNull(
                    event.client?.takeIf { it.isNotBlank() }?.let { "клиент: $it" },
                    event.location?.takeIf { it.isNotBlank() },
                    event.subtitle?.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (details.isNotBlank()) builder.append("  (").append(details).append(")")
                builder.append('\n')
            }
        }
        if (snapshot.tomorrow.isNotEmpty()) {
            builder.append("\nЗавтра: ").append(snapshot.tomorrow.size).append(" соб.")
        }
        previewText.text = builder.toString().trimEnd()

        syncStatus.text = when {
            snapshot.sonlineOk -> "Sonline: данные загружены"
            !snapshot.message.isNullOrBlank() -> snapshot.message
            else -> ""
        }
    }

    private fun loadPlaces() {
        lifecycleScope.launch {
            runCatching { repo.loadPlaces() }
                .onSuccess {
                    renderPlaces()
                    syncStatus.text = "Салонов: ${it.size}"
                }
                .onFailure {
                    syncStatus.text = "Не удалось загрузить салоны: ${it.message}"
                }
        }
    }

    private fun doLogin() {
        val login = loginInput.text.toString().trim()
        val password = passwordInput.text.toString()
        if (login.isBlank() || password.isBlank()) {
            toast("Введите логин и пароль Sonline")
            return
        }

        setBusy(true)
        syncStatus.text = "Вход в Sonline…"
        lifecycleScope.launch {
            runCatching { repo.login(login, password) }
                .onSuccess { user ->
                    passwordInput.setText("")
                    accountStatus.text = "Подключено: ${user.name}"
                    renderPlaces()
                    refreshNow()
                }
                .onFailure { error ->
                    syncStatus.text = "Ошибка входа: ${error.message}"
                    toast("Не удалось войти: ${error.message}")
                }
            setBusy(false)
        }
    }

    private fun doLogout() {
        repo.logout()
        passwordInput.setText("")
        accountStatus.text = getString(R.string.not_connected)
        logoutButton.isEnabled = false
        loginButton.text = getString(R.string.action_login)
        refreshNow()
    }

    private fun refreshNow() {
        setBusy(true)
        syncStatus.text = "Обновление…"
        lifecycleScope.launch {
            runCatching { repo.refresh() }
                .onSuccess { snapshot ->
                    renderSnapshot(snapshot)
                    renderPlaces()
                    runCatching { TimetableWidget().updateAll(this@MainActivity) }
                }
                .onFailure { error ->
                    syncStatus.text = "Ошибка обновления: ${error.message}"
                }
            setBusy(false)
        }
    }

    private fun importStudy(uri: Uri) {
        runCatching {
            val text = contentResolver.openInputStream(uri)
                ?.bufferedReader()?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
            val parsed = studyRepo.save(text)
            renderStudyInfo()
            refreshNow()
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

    private fun setBusy(busy: Boolean) {
        loginButton.isEnabled = !busy
        refreshButton.isEnabled = !busy
    }

    private fun timeRange(start: String, end: String): String {
        val formatter = DateTimeFormatter.ofPattern("HH:mm")
        val a = runCatching { LocalDateTime.parse(start).format(formatter) }.getOrDefault("--:--")
        val b = runCatching { LocalDateTime.parse(end).format(formatter) }.getOrDefault("--:--")
        return "$a–$b"
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
