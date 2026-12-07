package com.makar1.timetable

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.FinalApi
import com.makar1.timetable.data.FinalScheduleConverter
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.widget.WidgetMode
import com.makar1.timetable.widget.WidgetUpdater
import com.makar1.timetable.work.RefreshScheduler
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

class MainActivity : AppCompatActivity() {

    private enum class EventFilter { ALL, STUDY, WORK }

    private lateinit var repo: ScheduleRepository
    private lateinit var studyRepo: StudyScheduleRepository
    private lateinit var prefs: AppPrefs

    private lateinit var topSyncDot: View
    private lateinit var topSyncText: TextView
    private lateinit var refreshButton: Button
    private lateinit var tabGroup: MaterialButtonToggleGroup
    private lateinit var schedulePage: View
    private lateinit var settingsPage: View

    private lateinit var setupBanner: MaterialCardView
    private lateinit var setupBannerText: TextView
    private lateinit var scheduleModeGroup: MaterialButtonToggleGroup
    private lateinit var filterGroup: MaterialButtonToggleGroup
    private lateinit var scheduleContainer: LinearLayout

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
    private var viewMode = WidgetMode.TODAY
    private var eventFilter = EventFilter.ALL
    private var currentSnapshot = WidgetSnapshot()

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
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        repo = ScheduleRepository(this)
        studyRepo = StudyScheduleRepository(this)
        prefs = AppPrefs(this)
        studyRepo.ensureSeeded()
        viewMode = WidgetMode.from(prefs.widgetMode)

        bindViews()
        setupTabs()
        setupScheduleControls()
        setupWidgetControls()
        setupPlaceDropdown()
        setupFinalSection()

        renderAccount()
        renderStudyInfo()
        currentSnapshot = repo.snapshotForToday()
        renderSchedule()
        renderSyncHeader(currentSnapshot)

        refreshButton.setOnClickListener { refreshNow() }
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
        setupBanner.setOnClickListener {
            tabGroup.check(R.id.tabSettings)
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
        syncWidgetModeButtons(WidgetMode.from(prefs.widgetMode))
        currentSnapshot = repo.snapshotForToday()
        renderSchedule()
        renderSyncHeader(currentSnapshot)
        lifecycleScope.launch {
            runCatching { WidgetUpdater.publish(this@MainActivity) }
        }
    }

    private fun bindViews() {
        topSyncDot = findViewById(R.id.topSyncDot)
        topSyncText = findViewById(R.id.topSyncText)
        refreshButton = findViewById(R.id.refreshButton)
        tabGroup = findViewById(R.id.tabGroup)
        schedulePage = findViewById(R.id.schedulePage)
        settingsPage = findViewById(R.id.settingsPage)

        setupBanner = findViewById(R.id.setupBanner)
        setupBannerText = findViewById(R.id.setupBannerText)
        scheduleModeGroup = findViewById(R.id.scheduleModeGroup)
        filterGroup = findViewById(R.id.filterGroup)
        scheduleContainer = findViewById(R.id.scheduleContainer)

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
        tabGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val isSchedule = checkedId == R.id.tabSchedule
            schedulePage.visibility = if (isSchedule) View.VISIBLE else View.GONE
            settingsPage.visibility = if (isSchedule) View.GONE else View.VISIBLE
        }
    }

    private fun setupScheduleControls() {
        val initialModeBtn = when (viewMode) {
            WidgetMode.TODAY -> R.id.modeTodayBtn
            WidgetMode.TWO_DAYS -> R.id.modeTwoDaysBtn
            WidgetMode.WEEK -> R.id.modeWeekBtn
        }
        scheduleModeGroup.check(initialModeBtn)
        scheduleModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            viewMode = when (checkedId) {
                R.id.modeTwoDaysBtn -> WidgetMode.TWO_DAYS
                R.id.modeWeekBtn -> WidgetMode.WEEK
                else -> WidgetMode.TODAY
            }
            renderSchedule()
        }

        filterGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            eventFilter = when (checkedId) {
                R.id.filterStudyBtn -> EventFilter.STUDY
                R.id.filterWorkBtn -> EventFilter.WORK
                else -> EventFilter.ALL
            }
            renderSchedule()
        }
    }

    private fun setupWidgetControls() {
        syncWidgetModeButtons(WidgetMode.from(prefs.widgetMode))
        widgetModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.widgetModeTwoDays -> WidgetMode.TWO_DAYS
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
            WidgetMode.TWO_DAYS -> R.id.widgetModeTwoDays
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
                refreshNow()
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
            runCatching { FinalApi().fetch(student, password) }
                .onSuccess { schedule ->
                    if (schedule.slots.isEmpty()) {
                        finalStatus.text = "СИС вернул пустое расписание (каникулы?). Старое сохранено."
                        return@onSuccess
                    }
                    val study = FinalScheduleConverter.toStudySchedule(schedule, start, end)
                    studyRepo.save(study)
                    RefreshScheduler.scheduleMidnight(this@MainActivity)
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
        updateSetupBanner()
    }

    private fun updateSetupBanner() {
        val missingSonline = !repo.isLoggedIn()
        val missingFinal = prefs.finalLastSync == 0L
        if (missingSonline && missingFinal) {
            setupBanner.visibility = View.VISIBLE
            setupBannerText.text = "Подключите Sonline Pro и Final University в настройках →"
        } else if (missingSonline) {
            setupBanner.visibility = View.VISIBLE
            setupBannerText.text = "Подключите аккаунт Sonline Pro, чтобы видеть рабочие записи →"
        } else {
            setupBanner.visibility = View.GONE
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
        updateSetupBanner()
    }

    private fun renderSyncHeader(snapshot: WidgetSnapshot) {
        val syncColor = ContextCompat.getColor(
            this,
            if (snapshot.sonlineOk) R.color.sync else R.color.work
        )
        topSyncDot.backgroundTintList = ColorStateList.valueOf(syncColor)

        topSyncText.text = when {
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

    private fun renderSchedule() {
        scheduleContainer.removeAllViews()
        val zone = runCatching { ZoneId.of(currentSnapshot.timezone) }.getOrDefault(ZoneId.systemDefault())
        val now = LocalDateTime.now(zone)
        val inflater = LayoutInflater.from(this)

        val days: List<DayEvents> = when (viewMode) {
            WidgetMode.TODAY -> listOf(DayEvents(currentSnapshot.date, currentSnapshot.events))
            WidgetMode.TWO_DAYS -> {
                val tomorrowDate = currentSnapshot.tomorrow.firstOrNull()?.start?.take(10)
                    ?: runCatching { LocalDate.parse(currentSnapshot.date).plusDays(1).toString() }.getOrDefault("")
                listOf(
                    DayEvents(currentSnapshot.date, currentSnapshot.events),
                    DayEvents(tomorrowDate, currentSnapshot.tomorrow)
                )
            }
            WidgetMode.WEEK -> currentSnapshot.week.ifEmpty {
                listOf(DayEvents(currentSnapshot.date, currentSnapshot.events))
            }
        }

        var renderedAnyEvent = false
        for ((index, day) in days.withIndex()) {
            val filtered = day.events.filter { event ->
                when (eventFilter) {
                    EventFilter.ALL -> true
                    EventFilter.STUDY -> event.isStudy
                    EventFilter.WORK -> !event.isStudy
                }
            }

            if (viewMode != WidgetMode.TODAY || index == 0) {
                val headerView = inflater.inflate(R.layout.item_schedule_day, scheduleContainer, false)
                val title = when {
                    day.date == currentSnapshot.date -> "Сегодня · ${EventFormat.dayLabelFull(day.date)}"
                    index == 1 && viewMode == WidgetMode.TWO_DAYS -> "Завтра · ${EventFormat.dayLabelFull(day.date)}"
                    else -> EventFormat.dayLabelFull(day.date)
                }
                headerView.findViewById<TextView>(R.id.dayHeaderTitle).text = title
                headerView.findViewById<TextView>(R.id.dayHeaderCount).text =
                    if (filtered.isEmpty()) "Свободно" else EventFormat.countsLabel(filtered)
                scheduleContainer.addView(headerView)
            }

            if (filtered.isEmpty()) {
                if (viewMode == WidgetMode.TODAY) {
                    addEmptyCard(inflater, "На сегодня событий нет", "Можно отдохнуть или проверить завтрашний день.")
                }
                continue
            }

            renderedAnyEvent = true
            filtered.forEach { event ->
                val card = inflater.inflate(R.layout.item_schedule_event, scheduleContainer, false)
                bindEventCard(card, event, now)
                scheduleContainer.addView(card)
            }
        }

        if (!renderedAnyEvent && viewMode != WidgetMode.TODAY) {
            addEmptyCard(inflater, "Событий не найдено", "В выбранном периоде и фильтре пусто.")
        }
    }

    private fun bindEventCard(card: View, event: ScheduleEvent, now: LocalDateTime) {
        val past = !EventFormat.isUpcoming(event, now)
        val canceled = EventFormat.isCanceled(event)
        val mutedColor = ContextCompat.getColor(this, R.color.muted)
        val textColor = ContextCompat.getColor(this, R.color.text)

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
        val accentColor = ContextCompat.getColor(this, accentColorRes)
        val softColor = ContextCompat.getColor(this, softColorRes)

        card.findViewById<TextView>(R.id.eventStartTime).apply {
            text = EventFormat.hhmm(event.start)
            setTextColor(if (past || canceled) mutedColor else textColor)
        }
        card.findViewById<TextView>(R.id.eventEndTime).text = EventFormat.hhmm(event.end)
        card.findViewById<View>(R.id.eventAccentBar).backgroundTintList =
            ColorStateList.valueOf(accentColor)

        val kind = if (event.isStudy) "Учёба" else "Работа"
        val timing = EventFormat.countdown(event, now)
        card.findViewById<TextView>(R.id.eventKicker).apply {
            text = if (timing.isBlank()) kind else "$kind · $timing"
            setTextColor(accentColor)
        }

        card.findViewById<TextView>(R.id.eventTitle).apply {
            text = EventFormat.displayTitle(event)
            setTextColor(if (past || canceled) mutedColor else textColor)
        }

        val details = EventFormat.metaLine(event, showClient = true, includeClientInLine = true)
        card.findViewById<TextView>(R.id.eventDetails).apply {
            if (details.isNullOrBlank()) {
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                text = details
            }
        }

        val rightPrimary = card.findViewById<TextView>(R.id.eventRightPrimary)
        val rightSecondary = card.findViewById<TextView>(R.id.eventRightSecondary)
        val rightBox = card.findViewById<View>(R.id.eventRightBox)

        val primaryText = if (event.isStudy) {
            event.location?.takeIf { it.isNotBlank() }
        } else {
            event.price?.takeIf { it.isNotBlank() } ?: event.location?.takeIf { it.isNotBlank() }
        }
        val secondaryText = if (!event.isStudy && !event.price.isNullOrBlank()) {
            event.statusText?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        if (primaryText == null && secondaryText == null) {
            rightBox.visibility = View.GONE
        } else {
            rightBox.visibility = View.VISIBLE
            if (primaryText != null) {
                rightPrimary.visibility = View.VISIBLE
                rightPrimary.text = primaryText
                rightPrimary.setTextColor(accentColor)
                rightPrimary.backgroundTintList = ColorStateList.valueOf(softColor)
            } else {
                rightPrimary.visibility = View.GONE
            }
            if (secondaryText != null) {
                rightSecondary.visibility = View.VISIBLE
                rightSecondary.text = secondaryText
            } else {
                rightSecondary.visibility = View.GONE
            }
        }

        card.alpha = if (past || canceled) 0.72f else 1f
    }

    private fun addEmptyCard(inflater: LayoutInflater, title: String, subtitle: String) {
        val card = inflater.inflate(R.layout.item_schedule_event, scheduleContainer, false)
        card.findViewById<TextView>(R.id.eventStartTime).text = "—"
        card.findViewById<TextView>(R.id.eventEndTime).text = ""
        card.findViewById<View>(R.id.eventAccentBar).backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, R.color.stroke))
        card.findViewById<TextView>(R.id.eventKicker).apply {
            text = "Расписание"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.muted))
        }
        card.findViewById<TextView>(R.id.eventTitle).text = title
        card.findViewById<TextView>(R.id.eventDetails).apply {
            visibility = View.VISIBLE
            text = subtitle
        }
        card.findViewById<View>(R.id.eventRightBox).visibility = View.GONE
        scheduleContainer.addView(card)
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

        setBusy(true)
        topSyncText.text = "Вход в Sonline…"
        lifecycleScope.launch {
            runCatching { repo.login(login, password) }
                .onSuccess {
                    passwordInput.setText("")
                    editingAccount = false
                    renderAccount()
                    renderPlaces()
                    refreshNow()
                }
                .onFailure { error ->
                    syncStatus.text = "Ошибка входа: ${error.message}"
                    syncStatus.visibility = View.VISIBLE
                    topSyncText.text = "Ошибка входа"
                    toast("Не удалось войти: ${error.message}")
                }
            setBusy(false)
        }
    }

    private fun doLogout() {
        repo.logout()
        passwordInput.setText("")
        editingAccount = false
        renderAccount()
        refreshNow()
    }

    private fun refreshNow() {
        setBusy(true)
        topSyncText.text = "Обновление…"
        lifecycleScope.launch {
            runCatching { repo.refresh() }
                .onSuccess { snapshot ->
                    currentSnapshot = snapshot
                    renderSchedule()
                    renderSyncHeader(snapshot)
                    renderPlaces()
                    runCatching { WidgetUpdater.publish(this@MainActivity) }
                }
                .onFailure { error ->
                    topSyncText.text = "Ошибка обновления: ${error.message}"
                    syncStatus.text = "Ошибка обновления: ${error.message}"
                    syncStatus.visibility = View.VISIBLE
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
            RefreshScheduler.scheduleMidnight(this)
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
        refreshButton.text = if (busy) "…" else getString(R.string.action_refresh)
    }

    private fun formatSyncTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
