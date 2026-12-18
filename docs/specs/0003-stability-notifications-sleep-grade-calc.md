# Спека: Стабильность и CI, уведомления по расписанию и сну, калькулятор баллов по курсу

Статус: ready-for-agent

## Problem Statement

После выхода `v2.1.0` приложение объединяет регулярные Занятия, Экзамены, рабочие Записи Sonline, вкладку «Оценки» и раздел «Доход». В ежедневном использовании студента-мастера остались три конкретные незакрытые потребности:

1. **Надёжность базы и страховка от регрессий:** в репозитории уже есть 89 JVM unit-тестов, но нет автоматической проверки на push/PR в GitHub; при этом накопился пакет мелких дефектов (`RefreshWorker` перехватывает отмену как retry, `updatedAt` не отличает пересборку Снимка от успешного сетевого синка, ручной импорт/сброс учебного JSON не сбрасывает `finalLastSync` и даты семестра, гонка в `withAuth`, лишний сетевой запрос на каждый холодный старт в `TimetableApp`, жёсткий разделитель времени в `FinalApi` и мёртвый код).
2. **Проактивные уведомления по расписанию и режиму сна:** рабочие Записи ставит и меняет салон в Sonline, а до работы идти 10 минут — легко пропустить новую/перенесённую/отменённую Запись или засидеться дома перед выходом. Кроме того, перед ранними Событиями следующего дня удобно получать автоматический вечерний сигнал, во сколько лучше лечь, чтобы выспаться.
3. **Расчёт целевого балла по курсу:** на вкладке «Оценки» видны выставленные в СИС Final баллы (`Midterm`, `Quiz`, `Activity`, `Final`), но не видно, сколько именно нужно набрать на оставшемся `Final`, чтобы выйти на `A`, `A-`, `B+`, `B`, `C` или проходной `D` по официальной шкале Final International University.

## Solution

Выполнить работу в три последовательных этапа с соблюдением принятых архитектурных границ (`ADR-0001`: XML Views + ViewBinding + `ViewModel`; `ADR-0002`: JSON и `SharedPreferences` без Room) и принципа YAGNI (рефакторим только те швы, на которые опираются новые фичи):

### Этап 1 — Страховка и багфиксы (`v2.1.1`)
1. Добавить CI-workflow GitHub Actions на `push` и `pull_request` в `main`, запускающий JVM-тесты (`testDebugUnitTest`) и сборку debug APK (`assembleDebug`).
2. Закрыть пакет дефектов и мелкой гигиены: проброс `CancellationException` в `RefreshWorker`, разделение `updatedAt` и `lastSuccessfulSync`, сброс `finalLastSync` и дат семестра при ручном импорте/сбросе учебного JSON, `authMutex` в `withAuth`, убрать лишний сетевой синк из `TimetableApp.onCreate`, принимать оба разделителя `' '` и `'T'` в `FinalApi`, перенести доменное правило `isCanceled` (константы статусов `25`/`30`) на `ScheduleEvent`, удалить мёртвые поля (`lastMessage`, `ScheduleEvent.color`) и неиспользуемые функции `TimeUtils`.

### Этап 2 — Уведомления о расписании, сне и углубление фонового планировщика (`v2.2.0`)
1. Вынести цикл фоновой синхронизации, обновления виджета и перепланирования будильников в единый тестируемый координатор (убрав дублирование между `RefreshWorker`, `TimeChangeReceiver` и `WidgetUpdater`).
2. Добавить **дифф-уведомления об изменениях рабочих Записей Sonline** на горизонте 7-дневного Снимка (новая Запись, перенос даты/времени, отмена `25`/`30` или исчезновение предстоящей Записи), с тихой фиксацией базового Снимка и группировкой нескольких изменений в один пуш.
3. Добавить **напоминание «пора выходить на работу»** (только для Записей) за настраиваемое время до старта (по умолчанию `20 мин`) перед первой неотменённой Записью дня и перед любой следующей Записью после перерыва `≥ 1 часа` (или после Занятия/Экзамена), с опциональной поддержкой `SCHEDULE_EXACT_ALARM` и мягким фоллбэком.
4. Добавить **плавающее вечернее уведомление (превью завтра + расписание сна)** без добавления новых карточек на экран «Расписание»: время отбоя считается от первого неотменённого События завтра (`отбой = старт − утренние сборы − длительность сна`), пуш приходит за настраиваемое время до отбоя (по умолчанию `8 ч` сна + `1 ч` сборы + пуш за `2 ч` до отбоя = за `11 ч` до старта). В пустой выходной день приложение молчит; если расчётное время пуша вылетает позже вечернего потолка (по умолчанию `22:00`), в `22:00` приходит короткое превью завтрашних Событий без совета про отбой.

### Этап 3 — Калькулятор баллов по курсу на вкладке «Оценки» (`v2.3.0`)
1. По тапу на карточку курса на вкладке «Оценки» открывать калькулятор целевых баллов по официальной шкале Final International University (`A` 90–100, `A-` 85–89, `B+` 80–84, `B` 75–79, `B-` 70–74, `C+` 65–69, `C` 60–64, `C-` 57–59, `D+` 54–56, `D` 50–53, `D-` 45–49, `F` 0–44) с дополнительным полем произвольной цели в баллах.
2. Дать быстрый ввод локальной **Развесовки** курса (кнопки-пресеты `40/60`, `30/20/50`, `30/30/40`, `50/50` + ручная правка процентов с проверкой суммы `100%` и пометкой компонентов, которым СИС выставил `0` авансом как ещё не сданным) с локальным сохранением на курс.
3. Подставлять актуальные Оценки курса из СИС и сразу показывать необходимый балл на оставшемся `Final` (или средний балл по оставшимся несданным компонентам) для каждой ключевой буквы, отмечая «уже обеспечено» (`≤ 0`) и «недостижимо» (`> 100`).

## User Stories

### Этап 1 — CI и багфиксы
1. As a developer, I want GitHub Actions CI to run `testDebugUnitTest` and `assembleDebug` on every push and pull request to `main`, so that regressions and broken builds are caught automatically.
2. As a user, I want background refresh cancellation by WorkManager to terminate cleanly instead of triggering unnecessary retries, so that background work respects OS lifecycle and battery limits.
3. As a user, I want the stale-sync indicator to reflect the timestamp of the last successful network sync rather than the last local snapshot rebuild, so that I accurately see when Sonline data is outdated after offline failures.
4. As a student, I want manual import or reset of the study schedule JSON to clear `finalLastSync` and update semester dates from the imported JSON, so that Settings no longer displays stale Final University sync status or outdated semester ranges.
5. As a user, I want concurrent Sonline authentication refreshes serialized safely, so that loading salon places and refreshing the timeline never race on token renewal.
6. As a user, I want cold app or widget process starts not to fire an immediate redundant network request from application initialization, so that tapping a widget mode segment stays fast and light on battery.
7. As a student, I want the Final University schedule parser to accept both space and `T` date-time separators, so that valid raw slots are never silently dropped if the server format changes.
8. As a developer, I want cancellation status rules (`25`/`30`) centralized on `ScheduleEvent` and dead fields/utility helpers removed, so that cancellation checks stay consistent across the schedule, income, and notification modules.

### Этап 2 — Уведомления о Записях, выходе на работу и сне
9. As a master, I want to receive a notification whenever Sonline adds a new upcoming Запись within the 7-day Снимок window, so that I immediately know when the salon books a client for me.
10. As a master, I want to receive a notification whenever an existing upcoming Запись is rescheduled to a different date or time (tracked by its stable Sonline order identifier), so that I notice time shifts without manually checking Sonline.
11. As a master, I want to receive a notification whenever an upcoming Запись is canceled (`25`/`30`) or disappears from Sonline, so that I do not show up for a canceled client.
12. As a master, I want past Записи and routine non-schedule status changes (such as client arrived or paid) excluded from booking-change notifications, so that notifications contain only actionable schedule changes.
13. As a master, I want the very first Sonline sync after installation, login, or switching salons to capture a silent baseline without spamming notifications for existing bookings, so that onboarding stays clean.
14. As a master, I want multiple booking changes detected during a single sync grouped into one compact summary notification, so that my notification shade is not flooded.
15. As a master, I want a departure reminder notification before an upcoming Запись (default `20` minutes before start, configurable in Settings), so that I know when to leave home for my 10-minute walk to the salon.
16. As a master, I want the departure reminder to trigger before the first non-canceled Запись of the day and again before any later Запись preceded by a break of at least `1` hour or by a Занятие/Экзамен, so that I am not alerted while already at the salon for back-to-back clients, yet I am reminded when returning after going home or attending class.
17. As a master, I want canceled Записи (`25`/`30`) never to schedule or fire a departure reminder, and rescheduled/canceled bookings to automatically update or cancel pending reminders on the next sync, so that reminders stay accurate.
18. As a user on Android 12+ / ColorOS, I want work departure reminders to use exact alarms when permitted and fall back gracefully to inexact Doze-safe alarms otherwise, so that departure timing stays reliable without breaking if the permission is not granted.
19. As a student-master, I want a floating evening notification calculated from the first non-canceled Событие of tomorrow (`bedtime = firstEventStart − morningPrep − sleepDuration`, sent `windDown` hours before bedtime, defaulting to `8 h` sleep + `1 h` morning prep + `2 h` wind-down), so that I get a timely cue to wrap up and go to bed before early days.
20. As a student-master, I want the evening sleep notification to live purely as a notification (with configuration controls in Settings) without adding extra cards to the Schedule screen or widget, so that the Schedule UI stays uncluttered.
21. As a student-master, I want the evening notification suppressed completely when tomorrow has no non-canceled События, so that free days stay silent.
22. As a student-master, I want late-start days (where the computed floating push time would fall after the evening cutoff, defaulting to `22:00`) to send a concise preview of tomorrow's События at `22:00` without a bedtime recommendation, so that I never get woken up at night or told to go to bed at 4 AM while still seeing tomorrow's plan.
23. As a user, I want independent toggles and settings for each notification group (booking changes, work departure reminder, evening preview/sleep) in Settings, along with clean Android 13+ notification permission handling, so that I stay in full control of what notifies me.
24. As a user, I want midnight rollovers, timezone/date changes, device reboots, and manual refreshes to re-arm all pending schedule alarms and update the widget through one unified background coordinator, so that reminders and widget state never drift out of sync.

### Этап 3 — Калькулятор баллов по курсу (FIU)
25. As a student, I want to tap any course card on the «Оценки» tab to open a per-course target grade calculator pre-filled with my live Final SIS scores, so that I do not have to retype scores already fetched by the app.
26. As a student, I want the calculator to use the official Final International University grading scale (`A` 90–100, `A-` 85–89, `B+` 80–84, `B` 75–79, `B-` 70–74, `C+` 65–69, `C` 60–64, `C-` 57–59, `D+` 54–56, `D` 50–53, `D-` 45–49, `F` 0–44) plus an optional custom target score field, so that thresholds match my university transcript exactly.
27. As a student, I want one-tap weight presets (such as `40/60`, `30/20/50`, `30/30/40`, `50/50`) and per-component percentage editing with clear total-weight validation (`= 100%`), so that entering a course's Развесовка from its syllabus PDF takes seconds once per semester.
28. As a student, I want my course Развесовка saved locally per course (identified by course code/ID) so that I only configure it once per semester and future SIS syncs automatically recalculate my targets.
29. As a student, I want to mark components where Final SIS displays a placeholder `"0"` (such as ungraded `Activity` or `Quiz`) as not yet graded (remaining), so that placeholder zeros do not falsely drag down my calculated target.
30. As a student, I want the calculator to show the exact score required on the remaining `Final` (or average required across remaining ungraded components) for each key letter grade (`A`, `A-`, `B+`, `B`, `C`, `D`), clearly flagging targets as already secured (`≤ 0`) or mathematically unreachable (`> 100`), so that I immediately know where I stand before exams.

## Implementation Decisions

- **Архитектурные границы (не нарушаем):** все новые диалоги/экраны и настройки строятся на XML Views + ViewBinding + `ViewModel` (`ADR-0001`); всё хранение базовых снимков уведомлений, настроек и локальных Развесовок курсов остаётся на JSON-файлах и `SharedPreferences` без Room (`ADR-0002`). Крупный рефакторинг `MainActivity` (Арх №1) и перестройка адаптеров `AppPrefs` (Арх №2) сознательно не выполняются (YAGNI).

- **Этап 1 — CI и пакет фиксов:**
  - Настроить GitHub Actions workflow на `ubuntu-latest` (JDK 21 + встроенный Android SDK) с шагами `./gradlew testDebugUnitTest assembleDebug` на `push` и `pull_request` в `main`.
  - В `RefreshWorker` перехватывать `CancellationException` и пробрасывать его наверх до общего `catch (e: Exception)`.
  - В `WidgetSnapshot` добавить опциональное поле `lastSuccessfulSync: Long = 0L` (обратно совместимое со старым кэшем благодаря значению по умолчанию); обновлять его только при успешном сетевом получении данных из Sonline, а проверку устаревания (`syncIsStale`) перевести на `lastSuccessfulSync` (с фоллбэком на `updatedAt`, если `lastSuccessfulSync == 0L` в старом кэше). `snapshotForToday()` сохраняет `lastSuccessfulSync` из кэша.
  - При ручном импорте или сбросе учебного JSON сбрасывать `finalLastSync = 0L` и синхронизировать сохранённые даты семестра с загруженным `StudySchedule`.
  - В `SonlineWorkSource` сериализовать перелогин внутри `withAuth` отдельным `authMutex`.
  - Убрать `RefreshScheduler.refreshNow` из `TimetableApp.onCreate` (периодический worker и `MainActivity.onResume` уже покрывают синхронизацию).
  - В `FinalApi` парсить время слота с поддержкой обоих разделителей `' '` и `'T'`.
  - Перенести правило `isCanceled` (с именованными константами `STATUS_CANCELED_CLIENT = 25` и `STATUS_CANCELED_SALON = 30`, а также утилиту парсинга границ времени) на `ScheduleEvent`, убрать обратную зависимость `IncomeCalculator` от UI-форматтера `EventFormat`, удалить неиспользуемые `AppPrefs.lastMessage`, `ScheduleEvent.color` (плюс константы цветов) и 8 мёртвых функций `TimeUtils`.

- **Этап 2 — Единый фоновый координатор (Арх №4) и три вида уведомлений:**
  - **Координатор фонового цикла (`BackgroundSyncCoordinator`):** единый тестируемый класс, который инкапсулирует: (1) сетевой refresh Снимка через `ScheduleRepository` + дифф рабочих Записей; (2) локальную публикацию состояния виджета (устранив дублирование между `WidgetUpdater.publish` и `seed` и лишнее чтение `AppPrefs` в композиции); (3) тихий синк Оценок через `GradesRepository`; (4) перепланирование будильников (полночь, ближайший выход на работу, ближайший вечерний превью/сон). `RefreshWorker` и `TimeChangeReceiver` становятся тонкими Android-обёртками вокруг этого координатора.
  - **Детектор изменений Записей (`WorkBookingDiffDetector` + `WorkBaselineStore`):**
    - Хранит в JSON/Prefs базовый список предстоящих Записей за окно Снимка вместе с ключом активного аккаунта/салона (`placeId`, `staffId`).
    - Извлекает стабильный идентификатор заказа из `ScheduleEvent` (поле `orderId` или извлечение из стабильного префикса идентификатора Sonline; при необходимости добавить опциональное поле `sourceOrderId: String? = null` в `ScheduleEvent` для полной надёжности при переносе времени).
    - При отсутствии базы или смене аккаунта/салона сохраняет базу молча без уведомлений.
    - При последующих синках сравнивает только **предстоящие** Записи (`start > now` или в сегодняшнем/будущих днях до конца окна 7 дней) и порождает три типа изменений: `ADDED` (появилась новая неотменённая Запись), `RESCHEDULED` (тот же `orderId`, изменились `start`/`end`), `CANCELED` (перешла в `isCanceled` или исчезла из будущего окна, причём дата Записи всё ещё входит в текущий 7-дневный горизонт).
    - Группирует несколько изменений за один синк в одно уведомление (по аналогии с `AndroidGradeNotifier`), используя отдельный Android notification channel (`work_booking_updates`).
  - **Планировщик локальных напоминаний (`ScheduleNotificationPlanner`):** чистая функция над `(WidgetSnapshot, NotificationSettings, ZonedDateTime)` → список конкретных запланированных триггеров (`WorkDepartureReminder`, `EveningSleepPreview`):
    - **Выход на работу (`WorkDepartureReminder`):** выбирает все неотменённые Записи дня в хронологическом порядке. Первая неотменённая Запись дня всегда получает напоминание за `workReminderMinutes` (дефолт `20`, диапазон например `5..90`). Каждая следующая неотменённая Запись дня получает напоминание, только если: (а) разрыв между концом предыдущей неотменённой Записи и началом этой Записи `>= 60` минут, ИЛИ (б) между ними в этот день стоит неотменённое `Занятие` или `Экзамен`. Отменённые Записи исключаются. В `AlarmManager` ставится один ближайший будущий будильник; при срабатывании показывается уведомление (канал `work_reminders`) и сразу перепланируется следующий.
    - **Точность будильников:** объявляется разрешение `SCHEDULE_EXACT_ALARM` (опционально для пользователя на Android 12+); если `AlarmManager.canScheduleExactAlarms()` возвращает `true` — используется `setExactAndAllowWhileIdle`, иначе — мягкий фоллбэк на `setAndAllowWhileIdle` (с подсказкой-кнопкой в Настройках при желании включить точность).
    - **Плавающее вечернее уведомление (`EveningSleepPreview`):** для завтрашнего дня (`snapshot.tomorrow`, а если текущее время уже за полночь — следующего дня) фильтрует неотменённые События. Если список пуст — триггер не создаётся (молчим). Иначе берёт самое раннее `firstEventStart`, вычисляет `bedtime = firstEventStart − morningPrepMinutes − sleepHours` и `floatingTrigger = bedtime − windDownHours` (дефолты: `8.0 ч` сна, `60 мин` утренние сборы, `2.0 ч` до отбоя; вечерний потолок — `22:00`).
      - Если `floatingTrigger <= today at cutoff (22:00)` → планирует пуш на `floatingTrigger` с текстом превью завтрашних Событий **и** рекомендацией времени отбоя («Завтра N Событий, первое — … в HH:mm. Лечь до HH:mm»).
      - Если `floatingTrigger > today at cutoff (22:00)` (поздний старт завтра) → планирует пуш ровно на потолок `today at 22:00` с коротким превью завтрашних Событий **без** фразы про сон/отбой.
      - Канал уведомлений: `evening_preview`.
  - **Настройки (`SettingsViewModel` / `SettingsScreen` / `AppPrefs`):** компактный блок «Уведомления» с отдельными тумблерами для 3 типов (изменения Записей, выход на работу + минуты до выхода, вечернее превью/сон + часы сна / утренние сборы / запас до отбоя / потолок вечера) и перепланированием будильников при любом изменении настроек.

- **Этап 3 — Калькулятор баллов по курсу (FIU):**
  - **Модель шкалы (`FiuGradeScale`):** неизменяемая таблица официальных порогов FIU (`A: 90`, `A-: 85`, `B+: 80`, `B: 75`, `B-: 70`, `C+: 65`, `C: 60`, `C-: 57`, `D+: 54`, `D: 50`, `D-: 45`, `F: 0`) и коэффициентов (`4.00 .. 0.00`).
  - **Хранилище Развесовок (`CourseWeightsStore`):** JSON-карта в `AppPrefs` (или отдельный `course_weights.json` в `filesDir`), индексированная стабильным ключом курса (`course.code` или `course.id`). Для каждого курса хранит пары `(название компонента → вес в процентах, флаг treatAsUngraded: Boolean)` — флаг нужен, чтобы пользователь одним тапом мог пометить компонент со значением `"0"` из СИС как ещё не сданный.
  - **Движок расчёта (`CourseGradeCalculator`):** чистый доменный модуль без зависимостей от Android.
    - Принимает `CourseGrades`, сохранённую `Развесовку` (или пресет по умолчанию: если 2 компонента `Midterm` + `Final` → `40% / 60%`) и целевые пороги (`FiuGradeScale` + опциональная пользовательская цель `0..100`).
    - Проверяет валидность весов (сумма активных весов должна равняться `100%`, иначе возвращает понятное состояние валидации).
    - Вычисляет уже набранный взвешенный вклад по сданным компонентам (`earnedPoints = sum(score_i * weight_i / 100)`) и суммарный оставшийся вес несданных компонентов (`remainingWeight = sum(weight_j)`).
    - Если `remainingWeight > 0`, для каждой целевой буквы `T` рассчитывает `requiredAvg = (T - earnedPoints) * 100.0 / remainingWeight` с классификацией: `ALREADY_SECURED` (`requiredAvg <= 0`), `ACHIEVABLE` (`0 < requiredAvg <= 100`, округление вверх до десятых или целого), `UNREACHABLE` (`requiredAvg > 100`).
    - Если все компоненты сданы (`remainingWeight == 0`), вычисляет итоговый балл `earnedPoints` и соответствующую букву по `FiuGradeScale`.
  - **UI (`GradesScreen` + диалог/bottom sheet калькулятора):** клик по карточке курса на вкладке «Оценки» открывает калькулятор с подтянутыми баллами СИС, строкой быстрых пресетов (`40/60`, `30/20/50`, `30/30/40`, `50/50`), полями весов и чекбоксом/переключателем «ещё не сдано» на компонентах, таблицей нужных баллов до `A / A- / B+ / B / C / D` и полем произвольной цели.

## Testing Decisions

- **Что делает тест хорошим:** тестируем только внешне наблюдаемое поведение модулей на чистой JVM без Android-контекста (входные Снимки, события, настройки, оценки и развесовки → выходные диффы, расписания будильников, тексты/структуры уведомлений, расчёты целевых баллов и переходы `UiState`), не привязываясь к приватным методам или деталям вёрстки.
- **Швы тестирования (предпочтение существующим и минимальному числу высоких швов):**
  1. **Существующий шов `ScheduleRepository` + `ScheduleEvent` / `FinalApi` (по образцу `ScheduleRepositoryTest`, `SonlineApiTest`, `SonlineWorkSourceTest`, `TimeUtilsTest`):**
     - Разделение `updatedAt` и `lastSuccessfulSync` при сетевом успехе, сетевой ошибке и `snapshotForToday()`.
     - Централизованный `ScheduleEvent.isCanceled` и согласованность его использования в `IncomeCalculator` и расписании.
     - Парсинг дат Final со `' '` и `'T'`, сериализация конкурентных вызовов `withAuth`, сброс `finalLastSync` и дат семестра при ручном импорте/сбросе через `SettingsViewModelTest`.
  2. **Новый высокий шов фонового цикла и уведомлений — `BackgroundSyncCoordinator` + `WorkBookingDiffDetector` + `ScheduleNotificationPlanner` (по образцу `GradeDiffDetectorTest` и `RefreshSchedulerTest`):**
     - Фейковые источники расписания, оценок, издатель виджета, нотификаторы и планировщик алармов: проверяем проброс `CancellationException`, порядок обновления виджета и перепланирования будильников, устойчивость к сетевой ошибке.
     - `WorkBookingDiffDetector`: тихий первый синк, тихий сброс при смене салона/аккаунта, детект добавления, переноса по `orderId`, отмены `25`/`30` и исчезновения в пределах 7-дневного окна, игнорирование прошедших Записей и технических смен статуса.
     - `ScheduleNotificationPlanner`: напоминание перед первой Записью дня, пропуск следующей при зазоре `< 60 мин`, повторное напоминание при зазоре `>= 60 мин` или после Занятия/Экзамена, исключение отменённых Записей; вечерний плавающий расчёт (`8 ч + 1 ч + 2 ч`), тишина в пустой выходной день, обрезка на вечернем потолке `22:00` без фразы про сон для позднего старта.
  3. **Новый высокий шов калькулятора оценок — `CourseGradeCalculator` + интеграция с `GradesViewModel` (по образцу `GradesViewModelTest` и `IncomeCalculatorTest`):**
     - Все пороги `FiuGradeScale` (включая граничные `44/45`, `49/50`, `56/57`, `59/60`, `89/90`).
     - Пресеты весов, ошибка валидации при сумме весов `!= 100%`, обработка нулей-заглушек СИС (`treatAsUngraded`), классификация `ALREADY_SECURED` / `ACHIEVABLE` / `UNREACHABLE`, итоговая буква при 100% сданных компонентов и сохранение/восстановление Развесовки через in-memory `CourseWeightsStore`.
- **Обязательная проверка после каждого этапа:** прогон всей JVM-сюиты (`testDebugUnitTest`) и сборка debug APK (`assembleDebug`).

## Out of Scope

Сознательно **не делаем** в рамках этой спеки (зафиксировано по итогам ревизии идей `2026-12-18`):
- Карта свободных окон «Дыры» (#1) и детектор стыков/конфликтов «учёба ↔ работа» (#2) — расписание задают вуз и салон, накладок нет.
- Вынос межэкранной координации из `MainActivity` (#3 / Арх №1) и перестройка адаптеров `AppPrefs`/`GradesRepository` (#7 / Арх №2) — YAGNI.
- Аналитика упущенного дохода от отмен (#4) и цель по доходу с прогресс-баром (#9).
- Валидация/бэкап `*.bak`/экспорт всех данных (#6) и дизайн-полировка контраста/тап-таргетов из `HANDOFF` §10 (#11).
- Настроение виджета (#13), детектор изменений расписания Final (#16), чётность недель (#17), Weekly Wrapped (#18).
- Симулятор общего среднего балла `GANO` (в калькуляторе считаем только целевые баллы внутри отдельного курса) и автоматический парсинг PDF-силлабусов из LMS.
- Отдельные карточки расписания сна на экране «Расписание» или в виджете (сон живёт только как вечернее уведомление + блок в Настройках).
- CRM-радар клиентов (#21), сплайн-прогноз (#22), тепловая карта дохода (#23), учёт расходов и чек-листы (#24), экспорт `.ics` (#25), `bus-tracker` и `ios-scriptable` (#26).
- Запаркованные до экзаменационной сессии задачи: объединение клиента СИС Final (#14 / Арх №3), живой источник экзаменов Final (#15 / Тикет 06) и упрощённый радар экзаменов (#19).

## Further Notes

- Глоссарий проекта в `CONTEXT.md` обновлён (добавлен термин **Развесовка** и актуализировано описание контекста).
- Официальная шкала FIU верифицирована по скриншоту из СИС Final и сайту `final.edu.tr`; нечисловые коды (`NG`, `I`, `W`, `S`, `U`, `CS`, `M`, `T`, `E`) в числовом калькуляторе не участвуют.
- Рекомендуемый порядок реализации: строго **Этап 1 (`v2.1.1`) → Этап 2 (`v2.2.0`) → Этап 3 (`v2.3.0`)**, по завершении каждого пункта Этапа 1 удалять закрытые позиции из `docs/future-work.md`.
