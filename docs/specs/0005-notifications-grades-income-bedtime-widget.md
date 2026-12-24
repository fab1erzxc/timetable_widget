# Спека: Центр уведомлений и режим планшета, риски и цели на «Оценках», аналитика «Дохода» и время отбоя в виджете

Статус: ready-for-agent (`v2.4.0`)

## Problem Statement

После выхода `v2.3.0` приложение умеет показывать расписание, считать **Доход**, синхронизировать **Оценки** и **Пропуски** из СИС Final, планировать выход на работу и вечернее превью сна. В ежедневном использовании студента-мастера остались пять конкретных пробелов поверх уже собранных данных:

1. **Неполное управление уведомлениями и отсутствие режима планшета:** в Настройках есть тумблеры только для части каналов, нет отдельного переключателя уведомлений об **Оценках** и нет единого мастер-тумблера, чтобы на втором устройстве (планшете) одним действием полностью выключить любые пуши, локальные будильники и запросы разрешения на уведомления.
2. **Невидимые риски по Пропускам и отсутствие напоминаний об Экзаменах:** фоновый синк уже молча обновляет **Пропуски**, но приближение к лимиту 30% или появление статуса `Absent` видны только при ручном открытии вкладки «Оценки». Аналогично, **Экзамены** видны в ленте и вечернем превью, но отдельного напоминания за час до начала **Экзамена** с **Аудиторией** нет; кроме того, при переносе времени или аудитории ручной **Экзамен** приходится удалять и создавать заново.
3. **Нераскрытый потенциал вкладки «Оценки»:** курсы отображаются строго в порядке СИС без сводки по рисковым **Пропускам**, а сохранённая **Развесовка** и расчёт целевого балла видны только после открытия диалога-калькулятора для каждого курса отдельно.
4. **Плоская лента «Дохода» без ключевых метрик смены:** вкладка «Доход» показывает плоский список всех **Записей** за период без разбивки по дням, без оценки потраченных часов, ставки в час, среднего чека и без сравнения с прошлым периодом; а в шапке дня на вкладке «Расписание» не видно заработка за день (при этом сама шапка дня всё ещё использует слова «пары/смены» вместо терминов глоссария «занятия/записи»).
5. **Время отбоя теряется после смахивания вечернего пуша:** вечером, когда сегодняшних **Событий** больше нет и крупный виджет `4×3+` переключается на «Завтра», рассчитанное время отбоя не отображается на рабочем столе.

## Solution

Реализовать четыре согласованных блока на существующих архитектурных границах (`ADR-0001`: XML Views + ViewBinding + `ViewModel`; `ADR-0002`: JSON и `SharedPreferences` без Room; `ADR-0003`: независимый кэш **Пропусков**):

### Блок 1 — Единый центр уведомлений, риски Пропусков и напоминания об Экзаменах
1. **Мастер-тумблер «Все уведомления» (режим планшета) и тумблер Оценок:** добавить в Настройки верхний рубильник, который полностью отключает все 6 каналов уведомлений (**Записи**, выход на работу, вечернее превью, **Оценки**, **Пропуски в зоне риска**, **Экзамены**), отменяет локальные будильники и не запрашивает разрешение `POST_NOTIFICATIONS`. Частные тумблеры при этом становятся неактивными, но сохраняют свои значения; фоновые синки продолжают тихо обновлять данные для экранов/виджета и baseline-ы, чтобы при повторном включении уведомлений не было залпа старых изменений.
2. **Пуш «Пропуски в зоне риска»:** добавить детектор ухудшения риска по **Пропускам** с тихим baseline на первом синке и при смене студента. Уведомление отправляется только при переходе курса в более опасную зону риска (`NORMAL → WARNING/ALERT`, `WARNING → ALERT`) или при появлении статуса `ABSENT`; рост процента внутри одной зоны риска не шумит.
3. **Напоминания об Экзаменах и редактирование ручного Экзамена:** добавить локальный будильник за настраиваемое число минут до начала каждого **Экзамена** (по умолчанию `60` мин, диапазон `15–180` мин) с названием курса, временем и **Аудиторией** на отдельном высокоприоритетном канале и с ключом дедупликации по идентификатору, дате и времени начала. В Настройках сделать существующие ручные **Экзамены** кликабельными для редактирования на месте с сохранением идентификатора и перепланированием будильника.

### Блок 2 — Сводка рисков и цели по Развесовке на вкладке «Оценки»
1. **Сводка и сортировка «Сначала риск»:** при наличии хотя бы одного курса в `WARNING` или `ALERT` показывать компактную сводку над списком (`N ALERT · M WARNING`) и запоминаемый чип-переключатель сортировки «Сначала риск» (`ALERT → WARNING → NORMAL → без данных`, сохраняя порядок СИС внутри группы; по умолчанию — порядок СИС).
2. **Цель по курсу в карточке:** если пользователь явно сохранил **Развесовку** курса, выводить в карточке одну компактную строку с уже посчитанным ориентиром (приоритет у `customTargetScore`, иначе высшая достижимая буква шкалы FIU — например, «Для A нужно 84 на Final», «A гарантирована» или итог завершённого курса). Неподтверждённый автопресет `40/60` на карточку не выносится.

### Блок 3 — Группировка по дням, метрики и Δ в «Доходе» + шапка дня «Расписания»
1. **Группировка по дням и дневной Доход:** сгруппировать **Записи** на вкладке «Доход» по дням с заголовком и подитогом смены (`24 дек, чт · 3 записи · +48 €`). В шапке дня на вкладке «Расписание» дописывать дневной **Доход** (`· +48 €`, именно долю мастера) для дней, где есть неотменённые **Записи** с ценой и фильтр не равен «Учёба», а заодно выровнять счётчик дня под глоссарий (`занятия · записи` вместо `пары · смены`).
2. **Часы, ставка/ч и средний чек:** вывести в шапке периода «Дохода» компактную строку по **Итого (`Факт + Прогноз`)** в доле мастера (`12 записей · 18.5 ч · 26 €/ч · ср. 40 €`), суммируя длительность только по **Записям** с корректным `end > start`.
3. **Δ к прошлому периоду:** при обновлении «Дохода» автоматически подгружать данные предыдущего периода (фиксируя загруженные диапазоны в локальном кэше, чтобы отличать «пустой период» от «не загружено»). Для текущего/незавершённого периода сравнивать **Итого (`Факт + Прогноз`)** с **Итого** прошлого периода с явной пометкой `(с прогнозом)`, а для завершённого — **Фактический доход** с **Фактическим доходом** прошлого периода; при нулевом прошлом периоде Δ не выводить.

### Блок 4 — Время отбоя в вечернем виджете `4×3+`
1. Когда сегодня предстоящих **Событий** больше нет и крупный виджет `4×3+` отображает план на «Завтра», показывать в подзаголовке шапки расчётное `Отбой ~HH:mm` по настройкам сна — независимо от состояния тумблеров уведомлений (скрывать, если на завтра нет активных **Событий** или время отбоя неактуально / выходит за вечерний потолок).

## User Stories

### Центр уведомлений и режим планшета
1. As a user with a second device (tablet), I want a single master toggle for all notifications in Settings, so that I can silence every push, cancel all local notification alarms, and suppress notification permission prompts with one tap.
2. As a user, I want disabling the master notification toggle to preserve my individual channel toggle states (shown as disabled), so that re-enabling notifications later restores my exact preferences.
3. As a user with notifications disabled via the master toggle, I want background syncs to keep updating cached schedules, grades, attendance, and notification baselines silently, so that the widget stays fresh and re-enabling notifications never causes a burst of old alerts.
4. As a student, I want an independent toggle for grade-change notifications in Settings, so that I can silence grade pushes without turning off work reminders or evening previews.
5. As a user, I want toggling any notification preference (master or individual) to immediately re-plan or cancel local scheduled alarms, so that Settings changes take effect right away.

### Пропуски в зоне риска
6. As a student, I want a push notification whenever a course's **Пропуски** deteriorate into a higher risk tier (`NORMAL → WARNING`, `NORMAL → ALERT`, `WARNING → ALERT`) or transition to `Absent`, so that I notice attendance danger before losing exam eligibility.
7. As a student, I want the first attendance sync (and any switch of student credentials) to establish a silent baseline without sending notifications, so that existing attendance states never spam me on setup.
8. As a student, I want attendance percentage increases within the same risk band (such as `22% → 27%`, both `WARNING`) not to fire duplicate notifications, so that alerts stay meaningful and quiet.
9. As a student, I want multiple courses deteriorating during a single background attendance sync grouped into one summary notification, so that my notification shade is not flooded.
10. As a student, I want a dedicated toggle in Settings to enable or disable attendance-risk notifications independently (governed by the master toggle), so that I control whether attendance pushes are active.

### Напоминания об Экзаменах и редактирование
11. As a student, I want a high-priority reminder notification before each upcoming **Экзамен** showing the course, start time, and **Аудитория**, so that I never miss an exam or walk to the wrong room.
12. As a student, I want to configure the exam reminder lead time in Settings (default `60` minutes, range `15–180` minutes) and toggle exam reminders on or off, so that the timing fits my commute.
13. As a student, I want to tap an existing manual **Экзамен** in Settings to edit its date, time, course, title, or **Аудитория** in place while keeping its identifier, so that I do not have to delete and recreate an exam when the university reschedules it.
14. As a student, I want editing an exam's date or start time to re-arm its reminder with a new deduplication key (`examId|date|start`), so that a rescheduled exam still triggers a timely reminder.
15. As a student, I want deleting an exam or turning off exam reminders to cancel any pending exam alarm immediately, so that stale alarms never fire.

### Вкладка «Оценки»: риски и цели по Развесовке
16. As a student, I want a compact risk summary banner above the course list on the Grades tab (e.g., `2 ALERT · 1 WARNING`) whenever at least one course is at risk, so that I see my attendance health immediately upon opening the tab.
17. As a student, I want the risk summary banner hidden when all courses are `NORMAL` or attendance has not been synced yet, so that the Grades screen stays clean when there is no risk.
18. As a student, I want a persisted sort chip («Сначала риск») on the Grades tab that orders courses `ALERT → WARNING → NORMAL → no data` (preserving SIS order within each group) and lets me toggle back to original SIS order, so that courses needing attention float to the top.
19. As a student, I want each course card with a user-saved **Развесовка** to display a single compact goal line directly on the card (using my `customTargetScore` if set, otherwise the highest still-achievable FIU letter grade, or the final score/letter if completed), so that I see what I need on `Final` without opening every calculator dialog.
20. As a student, I want courses without an explicitly saved **Развесовка** not to show a guessed auto-preset goal line on the card, so that cards only display targets backed by my syllabus weights.
21. As a student, I want tapping a course card to continue opening the target grade calculator and immediately refresh the card's goal line after saving updated weights or a custom target, so that the card and calculator stay in sync.

### Вкладка «Доход» и шапка дня «Расписания»
22. As a master, I want **Записи** on the Income tab grouped under day headers showing the date, visit count, and daily **Доход** subtotal, so that I can reconcile each shift at a glance.
23. As a master, I want the Income period header to display total visit count, total worked hours (from entries with `end > start`), effective hourly rate, and average master share per visit across the period total (`Факт + Прогноз`), so that I understand my time-to-earnings efficiency without opening a spreadsheet.
24. As a master, I want entries with missing or invalid durations (`end <= start`) excluded from hour accumulation (and hourly rate hidden when total hours is zero), so that malformed times never produce division-by-zero or negative rates.
25. As a master, I want the Income period header to show the percentage delta (`Δ`) compared to the immediately preceding period (`+12% к 1–15 дек (с прогнозом)` for an in-progress period comparing totals, or `+12% к ноябрю` comparing actuals for a completed period), so that I can see whether earnings are trending up or down without a misleading mid-period drop.
26. As a master, I want refreshing the Income tab to ensure the previous period is fetched and cached with explicit fetched-range tracking, so that a genuinely empty previous period is distinguished from an unfetched one and `Δ` is hidden cleanly when the previous period total is zero.
27. As a master, I want each day header on the Schedule tab to append my daily **Доход** (`· +48 €`) whenever that day has non-canceled priced **Записи** and the active filter is not «Учёба», so that I see daily earnings right inside my schedule.
28. As a user, I want the Schedule day header counters to follow our project glossary (`занятия · записи` instead of `пары · смены`), so that terminology is consistent across the entire app.

### Вечерний виджет
29. As a student-master, I want the large `4×3+` home screen widget to show `Отбой ~HH:mm` in its header subtitle in the evening when today has no remaining upcoming **События** and the widget previews tomorrow, so that my bedtime cue stays visible even after dismissing the evening notification.
30. As a user on a tablet or with evening notifications muted, I want the widget's bedtime indicator to follow my saved sleep settings independently of notification toggles (hiding only when tomorrow has no active **События** or bedtime is past cutoff/irrelevant), so that the quiet visual cue still works without pushes.

## Implementation Decisions

- **Архитектурные границы (`ADR-0001`, `ADR-0002`, `ADR-0003`):** все UI-изменения выполняются на XML Views + ViewBinding + `ViewModel`; все новые настройки, baseline-ы, кэш загруженных диапазонов **Дохода** и состояние сортировки хранятся в JSON-файлах и `SharedPreferences` без Room.

- **Мастер-тумблер уведомлений и унификация настроек (`AppPrefs`, `SettingsViewModel`, `SettingsScreen`, `BackgroundSyncCoordinator`):**
  - Добавить булевы настройки: `notificationsEnabled` (мастер-тумблер, дефолт `true`), `notifyGrades` (дефолт `true`), `notifyAttendanceRisk` (дефолт `true`), `notifyExamReminders` (дефолт `true`) и числовую `examReminderLeadMinutes` (дефолт `60`, диапазон `15..180`).
  - Ввести единую точку проверки активности канала (`effectiveNotifyX = notificationsEnabled && notifyX`), применяемую в репозиториях, планировщике будильников и при показе баннера запроса `POST_NOTIFICATIONS` на вкладке «Оценки».
  - Когда `notificationsEnabled == false`:
    - `RefreshScheduler` отменяет будильники выхода на работу, вечернего превью и напоминания об **Экзаменах** (оставляя будильник полночи для обновления виджета);
    - детекторы диффов **Записей**, **Оценок** и **Пропусков** всё равно обновляют сохранённые baseline-ы на успешном синке, но не вызывают системный нотификатор;
    - в UI Настроек частные тумблеры и их поля отображаются неактивными (`isEnabled = false`), но их сохранённые значения не перезаписываются.
  - Прокинуть `notifyGrades` и `notificationsEnabled` в `GradesRepository` (или обёртку нотификатора), чтобы отключение тумблера не мешало обновлению `GradesBaseline`.

- **Детектор ухудшения Пропусков (`AttendanceRiskDiffDetector`, `AttendanceBaselineStore`, `AttendanceRepository`, `AndroidAttendanceNotifier`):**
  - По образцу `GradeDiffDetector` ввести чистый модуль сравнения предыдущего и текущего `FinalAttendanceSnapshot` (ключ — нормализованный `courseCode` + `studentLogin`).
  - Тихий baseline при отсутствии предыдущей базы или смене `studentLogin`.
  - Критерий события ухудшения: `newRisk > oldRisk` по порядку `NORMAL < WARNING < ALERT`, либо переход `oldStatus != ABSENT && newStatus == ABSENT` (даже если оба были `ALERT` по проценту `>= 30%`, переход в формальный `Absent` важен). Рост процента внутри одной зоны риска без смены статуса не порождает уведомление.
  - Новый канал уведомлений `attendance_risk` (`IMPORTANCE_DEFAULT`), группировка нескольких курсов в одно уведомление (`InboxStyle` / `BigTextStyle`). Вызывается из `AttendanceRepository.sync()` и `syncSilently()` при включённом `effectiveNotifyAttendanceRisk`.

- **Напоминания об Экзаменах и редактирование (`ScheduleNotificationPlanner`, `RefreshScheduler`, `ExamReminderReceiver`, `AndroidExamReminderNotifier`, `ExamRepository`, `SettingsViewModel`):**
  - В `ScheduleNotificationPlanner` добавить чистый расчёт `planExamReminders` / `nextExamReminder` / `resolveDueExamReminder` по активным **Экзаменам** (`isExam == true && !isCanceled`) из `WidgetSnapshot` (и/или `ExamStore` на горизонте снимка) за `examReminderLeadMinutes` до старта.
  - Ключ дедупликации `examReminderKey = "$examId|$date|$start"` (хранить в `AppPrefs` набор последних отправленных ключей или последний ключ с очисткой прошедших, чтобы несколько экзаменов в один день и перенос времени одного экзамена обрабатывались чисто).
  - Выделить фиксированный `PendingIntent` request code и ресивер `ExamReminderReceiver` по образцу `WorkDepartureReceiver` (с `setExactAndAllowWhileIdle` и фоллбэком на `setAndAllowWhileIdle`), отдельный канал `exam_reminders` (`IMPORTANCE_HIGH`).
  - В `ExamStore` / `ExamRepository` добавить метод `update(entry: ExamEntry)` (сохраняющий существующий `id`, нормализующий поля и пересортировывающий список). В `SettingsScreen` сделать строки ручных **Экзаменов** кликабельными для открытия того же диалога добавления в режиме редактирования, после сохранения обновлять **Снимок**, виджет и перевзводить будильники через `BackgroundSyncCoordinator`.

- **Вкладка «Оценки»: сводка, сортировка и цель по Развесовке (`GradesViewModel`, `GradesScreen`, `CourseGradeCalculator`, `AppPrefs`):**
  - В `CourseGradeCalculator` добавить чистый форматер однострочной сводки цели по курсу (`CourseCardGoalSummary`), вызываемый только при наличии явно сохранённой записи в `CourseWeightsStore` для данного курса:
    - для `Completed`: итоговый балл и буква (например, `Итог: 88.4 (A-)`);
    - для `InProgress`: если задан `customTargetScore` — цель по нему; иначе — первая (наивысшая) цель из `KEY_TARGETS`, у которой статус `ALREADY_SECURED` или `ACHIEVABLE` (если все `UNREACHABLE` — краткая пометка, что цель `D` недостижима при текущих весах);
    - для `InvalidWeights`: строку в карточке не показывать (или показать нейтральную пометку о сумме весов).
  - В `GradesUiState` добавить агрегат риска (`alertCount`, `warningCount`), флаг сортировки `sortByRisk: Boolean` (персистится в `AppPrefs`) и отсортированный/исходный список курсов с предвычисленной строкой цели.
  - В `GradesScreen` добавить компактную сводку рисков (видима только при `alertCount + warningCount > 0`), чип-переключатель сортировки и строку цели в шаблоне карточки курса.

- **Вкладка «Доход» и шапка «Расписания» (`IncomeCalculator`, `IncomeRepository`, `IncomeViewModel`, `IncomeScreen`, `ScheduleProjection`, `ScheduleViewModel`, `EventFormat`):**
  - **Метрики периода (`IncomeCalculator`):** расширить `IncomeSummary` вычисляемыми полями: `totalDurationMinutes` (сумма `(end - start)` по `items`, где `end > start`), `hourlyRateCents: Long?` (`totalCents * 60 / totalDurationMinutes` при `totalDurationMinutes > 0`), `averageMasterShareCents: Long?` (`totalCents / totalCount` при `totalCount > 0`), а также списком сгруппированных дневных секций `IncomeDayGroup(date, items, actualCents, forecastCents, totalCents)` в стабильном хронологическом порядке (сохраняя текущий порядок направления списка).
  - **Δ к прошлому периоду (`IncomeRepository`, `IncomeCalculator`, `IncomeViewModel`):**
    - В `IncomeHistoryCache` добавить обратно-совместимое опциональное поле `fetchedRanges: List<FetchedDateRange> = emptyList()` (каждый диапазон `from..to`), фиксируемое при каждом успешном сетевом запросе к Sonline.
    - При `refreshPeriod(period)` запрашивать `period.previous().from..period.to` одним расширенным запросом `timelineRange` (или отдельным запросом только если `period.previous()` ещё не покрыт `fetchedRanges` либо является текущим/незакрытым) и сливать дни обоих периодов в кэш.
    - Вычислять `IncomePeriodDelta(percentChange: Int, previousPeriodLabel: String, includesForecast: Boolean)` по правилу: для завершённого периода (`period.to < today`) сравнивать `actualCents` текущего с `actualCents` прошлого; для незавершённого (`period.to >= today`) сравнивать `totalCents` (`Факт + Прогноз`) текущего с `totalCents` прошлого с `includesForecast = true`. Если прошлый период не загружен или его база `<= 0` — `delta = null`.
  - **Дневной Доход и словарь в «Расписании» (`ScheduleProjection`, `ScheduleViewModel`, `EventFormat`):**
    - Передать в `projectSchedule` параметры `masterSharePercent: Int` и `currencySymbol: String` (получая `currencySymbol` из `WorkSource` / `SonlineMaps` и `masterSharePercent` из `AppPrefs`).
    - Для каждого дня при активном фильтре `ALL` или `WORK` считать сумму доли мастера по неотменённым **Записям** с валидной ценой (через ту же формулу `IncomeCalculator`, без дублирования расчёта центов); если сумма `> 0`, дописывать `· +<сумма>` в `countText` шапки дня.
    - Обновить `EventFormat.countsLabel()` на термины глоссария: `занятие/занятия/занятий` и `запись/записи/записей` (вместо `пара` и `смена`).

- **Время отбоя в вечернем виджете `4×3+` (`ScheduleNotificationPlanner`, `WidgetState`/`WidgetUpdater`, `WidgetFullContent`):**
  - Добавить в `ScheduleNotificationPlanner` чистый хелпер расчёта времени отбоя для виджета (`resolveWidgetEveningBedtime`), использующий `EveningPreviewSettings` (параметры сна, сборов и `cutoff`), **игнорируя** `settings.enabled` и мастер-тумблер уведомлений.
  - Условие показа: в текущий момент сегодняшних активных предстоящих **Событий** больше нет (`today` завершён), виджет `4×3+` отображает «Завтра», завтра есть хотя бы одно активное **Событие**, расчётное `bedtime` существует (`floatingTrigger <= cutoff`) и текущее время ещё не позже `bedtime` (или в разумном вечернем окне до полуночи).
  - В `WidgetUpdater.loadPayload()` считывать `EveningPreviewSettings` из `AppPrefs` и передавать вычисленную компактную строку/параметры сна в Glance `Preferences` (не читая `AppPrefs` напрямую из composable-функций виджета); в `WidgetFullContent` выводить `Отбой ~HH:mm` в подзаголовке шапки `4×3+`.

## Testing Decisions

- **Что делает тест хорошим:** тестируем только внешне наблюдаемое поведение модулей на чистой JVM (без Android-контекста, без моков `NotificationManager`/`AlarmManager`), проверяя доменные контракты, граничные значения и переходы `UiState`.
- **Швы тестирования (опора на существующие высокие швы, минимум новых):**
  1. **Существующий шов уведомлений и фона (`BackgroundSyncCoordinatorTest`, `AttendanceRepositoryTest`, `ScheduleNotificationPlannerTest`, `RefreshSchedulerTest`, `GradesRepositoryTest`):**
     - Мастер-тумблер `OFF` (режим планшета): все 6 каналов молчат, будильники уведомлений отменяются (полночь остаётся), но baseline-ы **Оценок**, **Пропусков** и **Записей** обновляются тихо; при последующем включении старые события не триггерят пуш.
     - Частный тумблер **Оценок** `OFF` глушит только **Оценки**.
     - **Детектор Пропусков** (внутри `AttendanceRepositoryTest` по образцу `GradeDiffDetectorTest`): тихий первый синк и смена студента, срабатывание на `NORMAL → WARNING`, `WARNING → ALERT`, `PRESENT → ABSENT`, тишина при росте `22% → 27%` внутри `WARNING` и при улучшении.
     - **Напоминания об Экзаменах** (`ScheduleNotificationPlannerTest` + `ExamRepositoryTest` + `SettingsViewModelTest`): расчёт триггера за `N` мин, ключ `examId|date|start`, повторное срабатывание после редактирования времени через `ExamRepository.update()`, игнорирование отменённых/прошедших **Экзаменов**.
  2. **Существующий шов вкладки «Оценки» (`CourseGradeCalculatorTest`, `GradesViewModelTest`):**
     - Генерация однострочной цели для сохранённой **Развесовки** (`customTargetScore`, высшая достижимая буква, гарантированная буква, недостижимая, завершённый курс) и её отсутствие при несохранённых весах.
     - Агрегат сводки рисков (`alertCount`, `warningCount`), сортировка «Сначала риск» с сохранением порядка СИС внутри групп и персистентность флага сортировки.
  3. **Существующий шов «Дохода» и «Расписания» (`IncomeCalculatorTest`, `IncomeViewModelTest`, `ScheduleProjectionTest`, `EventFormatTest`):**
     - Подсчёт часов (`end > start`, пропуск битых интервалов), ставка/ч, средний чек (в доле мастера), группировка по дням с подитогами.
     - Расчёт `Δ` к прошлому периоду: незавершённый период (`Итого` vs `Итого` + `includesForecast = true`), завершённый (`Факт` vs `Факт`), нулевой прошлый период → `null`, незагруженный прошлый период vs загруженный пустой (через `fetchedRanges`).
     - Дневной **Доход** в шапке `ScheduleProjection` для фильтров `ALL`/`WORK` и его скрытие при фильтре `STUDY` или сумме `0`; обновлённый словарь `занятие/запись` в `EventFormatTest`.
  4. **Существующий шов виджета (`WidgetStateTest`, `ScheduleNotificationPlannerTest`):**
     - Расчёт `Отбой ~HH:mm` при завершённом «Сегодня» и наличии «Завтра», независимость от выключенных пушей/мастер-тумблера, скрытие при пустом «Завтра» или позднем старте сверх `cutoff`.
- **Обязательная проверка:** полный прогон JVM-тестов (`./gradlew testDebugUnitTest`) и сборка debug APK (`./gradlew assembleDebug`).

## Out of Scope

Сознательно **не входят** в эту спеку:
- Интерактивность вкладки «Расписание» и режим приватности (бейдж **Пропусков** на **Занятии**, шторка деталей **События**, быстрая отмена/перенос **Занятия**, Swipe-to-Refresh, прогресс-бар активного **События**, глазок приватности, баннер конца семестра) — вынесены в отдельную спеку `0006` (`v2.5.0`).
- Живой источник **Экзаменов** Final (`sinavlist2.php` / `online.final.edu.tr/exam/`, тикет `06`) — остаётся запаркованным до живой экзаменационной сессии.
- Напоминания о первом **Занятии** дня (в `0005` делаем напоминания только для **Экзаменов**).
- Отдельный мини-виджет «Учёба», deep link из виджета, будильник из вечернего превью и «Поделиться занятостью» — отложены на будущее.
- Поурочные пропуски (конфликт с глоссарием `CONTEXT.md`), дедлайны СИС, What-If калькулятор пропусков, карточка клиента / CRM, адаптивный воркер, DND-кнопка в пуше, App Shortcuts, плашка ColorOS и snooze 10 мин — сознательно отсеяны (`future-work.md` §3.7).

## Further Notes

- Все термины соответствуют [CONTEXT.md](../../CONTEXT.md); при реализации Блока 3 устраняется единственное расхождение в `EventFormat.countsLabel()` (`пары/смены` → `занятия/записи`).
- Рекомендуемый порядок реализации: **Блок 1 (мастер-тумблер + риски Пропусков + Экзамены и их редактирование) → Блок 2 (Оценки: сводка, сортировка и цель в карточке) → Блок 3 (Доход: группировка, метрики, Δ + шапка Расписания) → Блок 4 (время отбоя в вечернем виджете)**.
