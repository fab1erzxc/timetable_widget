# Спека: Интерактивное «Расписание», быстрые правки Занятий и режим приватности

Статус: ready-for-agent (`v2.5.0`)

## Problem Statement

Даже после закрытия уведомлений, метрик «Дохода» и сводки на «Оценках» (`v2.4.0`), главный экран приложения — вкладка «Расписание» — остаётся статической витриной для чтения:

1. **Карточки Событий не кликабельны и скрывают важные детали:** длинный комментарий к рабочей **Записи** из Sonline обрезается до 50 символов, телефон клиента вообще не сохраняется, а чтобы увидеть свою долю **Дохода** с конкретной **Записи** или процент **Пропусков** и калькулятор **Развесовки** по сегодняшнему **Занятию**, приходится переключаться на другие вкладки и искать нужную строку заново.
2. **Риск Пропусков не виден в контексте дня:** утром студент смотрит именно вкладку «Расписание», но предупреждение о том, что по конкретному курсу уже `WARNING` (`20–29%`) или `ALERT` (`≥ 30%` / `Absent`), живёт только на вкладке «Оценки».
3. **Разовые отмены и переносы Занятий требуют правки JSON:** модель расписания уже поддерживает локальные исключения (`exceptions`) и выходные дни (`holidays`), но в интерфейсе нет способа быстро отменить или перенести сегодняшнее **Занятие**; более того, повторный импорт расписания из СИС Final сейчас полностью затирает `exceptions` и `holidays`.
4. **Экран ощущается статичным и не даёт скрыть суммы на людях:** нет привычного pull-to-refresh и автообновления при открытии после паузы, отсчёт активного **События** замирает без прогресс-бара, на стыке семестров все **Занятия** молча пропадают без пояснения, а суммы на «Доходе» и «Расписании» нельзя быстро прикрыть рядом с клиентом в салоне или одногруппником.

## Solution

Реализовать три связанных блока в рамках существующих архитектурных границ (`ADR-0001`: XML Views + ViewBinding + `ViewModel`; `ADR-0002`: JSON и `SharedPreferences` без Room; `ADR-0003`: независимый кэш **Пропусков**):

### Блок 1 — Контекст прямо на карточке и шторка деталей События
1. **Бейдж риска Пропусков на карточке Занятия:** сопоставлять **Занятия** в ленте «Расписания» с локальным кэшем **Пропусков** (по нормализованному коду курса, с фоллбэком по нормализованному названию). Если по курсу статус `WARNING` (`20–29%`) или `ALERT` (`≥ 30%` / `Absent`), отображать на карточке компактный янтарный/красный бейдж (например, `24%` или `37% · Absent`).
2. **Шторка деталей События по тапу:** сделать карточки **Событий** на вкладке «Расписание» кликабельными и открывать компактный `BottomSheetDialog`:
   - для **Записи**: полный комментарий без обрезки в 50 символов, список услуг, статус, расчётная доля **Дохода** мастера с этой **Записи** (учитывая режим приватности) и номер телефона клиента с действиями «Позвонить» / «Скопировать» (только справка по текущей **Записи**, без CRM-истории);
   - для **Занятия**: полное название курса, преподаватель, **Аудитория**, текущий процент и статус **Пропусков**, быстрые действия «Отменить / изменить сегодня» и «Открыть калькулятор Развесовки» (если курс найден в кэше **Оценок**);
   - для **Экзамена**: курс, время, **Аудитория** и быстрый переход к редактированию (если **Экзамен** ручной).
3. **Быстрая отмена / перенос Занятия в 2 тапа и защита от перезатирания:** из шторки деталей (или долгого тапа по **Занятию**) дать действия «Отменить сегодня», «Изменить время / Аудиторию сегодня», «Сделать день выходным» (и «Вернуть как в расписании» для уже отменённого/изменённого **Занятия**). Изменения пишутся в `exceptions` / `holidays` файла `study_schedule.json` с немедленным обновлением ленты, виджета и перепланированием будильников (включая время отбоя). Зафиксировать инвариант: повторная загрузка расписания из СИС Final **сохраняет** существующие локальные `exceptions` и `holidays`, попадающие в диапазон дат нового семестра `semesterStart..semesterEnd` (устаревшие даты прошлых семестров очищаются).

### Блок 2 — «Живая» вкладка «Расписание» и граница семестра
1. **Swipe-to-Refresh + тихий авто-синк при открытии:** добавить pull-to-refresh на вкладках с сетевым обновлением («Расписание», «Оценки», «Доход») и тихий фоновый авто-синк при возврате в приложение (`onResume`), если время с последнего успешного синка превышает cooldown (по умолчанию `15–20` минут).
2. **Прогресс-бар, авто-тик и авто-скролл:** пока вкладка «Расписание» в фокусе, раз в минуту пересчитывать текущее состояние ленты, рисовать тонкую полоску прогресса на активном **Событии** (аналогично виджету) и при открытии экрана мягко прокручивать ленту к текущему или ближайшему предстоящему **Событию** сегодняшнего дня.
3. **Баннер «Семестр закончился»:** когда `today > semesterEnd` (и учебное расписание настроено), показывать вверху «Расписания» короткий информационный баннер с датой окончания семестра и кнопкой перехода в Настройки, чтобы исчезновение регулярных **Занятий** не выглядело как баг.

### Блок 3 — Режим приватности
1. Добавить в шапку «Дохода» и «Расписания» компактную кнопку-глазок с запоминанием состояния в `AppPrefs`.
2. При включённом режиме приватности заменять на `•••` (с сохранением символа валюты, например `••• €`) все денежные суммы: итоги, подитоги дней, ставку/ч, средний чек и отдельные цены на вкладке «Доход», дневной **Доход** в шапке «Расписания», цену на карточке **Записи** и долю **Дохода** в шторке деталей.

## User Stories

### Бейдж Пропусков на Занятии
1. As a student, I want each **Занятие** card on the Schedule tab to display a compact warning/alert badge (e.g. `24%` amber or `37%` red) whenever my cached **Пропуски** for that course are in `WARNING` or `ALERT`, so that I immediately know in the morning which classes I cannot afford to skip.
2. As a student, I want courses with `NORMAL` attendance (`< 20%`) or without synced attendance data not to show a badge on Schedule cards, so that safe classes stay visually uncluttered.
3. As a student, I want course matching between **Занятия** and **Пропуски** to work reliably via normalized course code (and fallback by normalized title when a manual JSON schedule has no code prefix), so that badges appear accurately without false matches.

### Шторка деталей События
4. As a master, I want to tap any **Запись** card on the Schedule tab to open a detail bottom sheet showing the full untruncated Sonline comment, service list, booking status, and my calculated **Доход** share for that visit, so that I never miss important client notes cut off at 50 characters.
5. As a master, I want the **Запись** detail sheet to show the client's phone number (when provided by Sonline) with one-tap «Позвонить» and «Скопировать» actions, so that I can contact a late client immediately without leaving the app to search Sonline.
6. As a student, I want to tap any **Занятие** card on the Schedule tab to open a detail bottom sheet showing the full course title, instructor, **Аудитория**, current **Пропуски** summary, quick cancel/reschedule controls, and a button to jump directly to that course's target grade calculator, so that all context for a class is one tap away.
7. As a student, I want tapping an **Экзамен** card on the Schedule tab to open its detail sheet with course, time, **Аудитория**, and (for manual exams) a shortcut to edit it, so that all event types on the Schedule tab behave consistently.
8. As a user, I want newly added optional fields on cached `ScheduleEvent` items (full comment and client phone) to be 100% backwards-compatible with previously cached snapshots, so that updating the app never crashes or wipes offline data.

### Быстрая отмена / перенос Занятия и сохранность правок
9. As a student, I want to cancel a single **Занятие** for today (or any visible day) in two taps from its detail sheet, so that unexpected professor cancellations immediately reflect in my schedule.
10. As a student, I want to change the time or **Аудитория** of a single **Занятие** for a specific date without editing JSON manually, so that one-off make-up times or room swaps stay accurate.
11. As a student, I want to mark a specific date as a study holiday (`holidays`) in two taps, so that national or university holidays clear all regular **Занятия** for that day without deleting my semester timetable.
12. As a student, I want to undo a manual cancellation, one-off change, or holiday for a date and restore the regular **Занятие**, so that mistakes are instantly reversible.
13. As a student, I want every quick cancellation, reschedule, or holiday edit to immediately rebuild the **Снимок**, refresh the home screen widget, and re-arm notifications (including recalculating evening bedtime), so that sleeping late after a canceled morning class works automatically.
14. As a student, I want re-importing my timetable from Final SIS to preserve existing local `exceptions` and `holidays` that fall within the new semester's `semesterStart..semesterEnd` range (while pruning expired dates from prior semesters), so that syncing the official timetable never wipes my manual overrides.

### Живое «Расписание», Pull-to-Refresh и конец семестра
15. As a user, I want standard pull-to-refresh (Swipe-to-Refresh) on the Schedule, Grades, and Income tabs, so that refreshing data feels natural on Android without reaching for top header buttons.
16. As a user, I want opening or resuming the app to trigger a quiet automatic sync if the last successful sync is older than a cooldown period (15–20 minutes), so that my data stays fresh automatically without hammering Sonline or Final SIS on every tab switch.
17. As a user, I want an active in-progress **Событие** on the Schedule tab to display a thin progress bar and update its remaining-time countdown automatically once per minute while the screen is visible, so that the tab feels alive rather than frozen at open time.
18. As a user, I want the Schedule tab to scroll gently to the currently active or next upcoming **Событие** of today when opened in day/week view, so that I do not have to scroll past finished morning events.
19. As a student, I want a concise «Семестр закончился» banner at the top of the Schedule tab whenever `today > semesterEnd` (with a button to open Settings), so that I immediately understand why regular **Занятия** disappeared and can update semester dates or re-sync Final SIS.

### Режим приватности
20. As a master working around clients or classmates, I want an eye toggle button in the Income and Schedule headers that masks all monetary figures (`••• €`) across both tabs and the event detail sheet, so that I can check my schedule or shift count without exposing my earnings.
21. As a user, I want the privacy mode state persisted across app restarts, so that amounts stay hidden until I explicitly reveal them again.

## Implementation Decisions

- **Архитектурные границы (`ADR-0001`, `ADR-0002`, `ADR-0003`):** все UI-компоненты (шторка деталей `BottomSheetDialog`, диалог переноса, баннер семестра, кнопка приватности, `SwipeRefreshLayout`) строятся на XML Views + ViewBinding + `ViewModel`; локальные исключения остаются в `study_schedule.json`, настройки приватности и cooldown — в `AppPrefs` без Room.

- **Расширение данных Записи (`SonlineApi`, `ScheduleEvent`):**
  - Добавить на `ScheduleEvent` два опциональных сериализуемых поля с дефолтами `null`: `fullComment: String? = null` (полный текст комментария с сохранением переносов/пробелов без `.take(50)`) и `clientPhone: String? = null` (нормализованный телефон клиента из Sonline).
  - Сохранить существующее `subtitle` (с краткой обрезкой) для компактного отображения в карточке ленты и виджете, чтобы не ломать геометрию карточек и обратную совместимость старого кэша `WidgetSnapshot` / `IncomeHistoryCache`.

- **Стыковка курсов между Расписанием, Пропусками и Оценками (`CourseMatcher`):**
  - Вынести единый чистый матчер курсов, который извлекает нормализованный код курса из `ScheduleEvent.title` (исправив ограничение текущего regex так, чтобы поддерживались и заголовки вида `"COMP101 Intro"`, и голые коды `"COMP101"`), сопоставляя его с `CourseAttendance.courseCode` и `CourseGrades.code` через единую нормализацию (верхний регистр без пробелов).
  - При отсутствии кода курса (ручной JSON) использовать безопасный фоллбэк по нормализованному названию курса (точное совпадение после case/whitespace folding).
  - В `ScheduleProjection` передавать карту `attendanceByCourse` и прикреплять к учебным карточкам компактный объект риска (только для `WARNING` / `ALERT`).

- **Шторка деталей События и навигация к калькулятору (`ScheduleScreen`, `EventDetailsBottomSheet`, `MainActivity` / навигационный коллбэк):**
  - Сделать карточки **Событий** в `ScheduleScreen` кликабельными; по тапу открывать `BottomSheetDialog` с ветвлением по типу (`WORK` / `STUDY` / `EXAM`).
  - Для **Записи**: вычислять долю мастера по той же формуле `IncomeCalculator` (маскируя в режиме приватности); показывать полный `fullComment`, список услуг, статус, а для `clientPhone` — системный `ACTION_DIAL` (не `ACTION_CALL`, чтобы не требовать `CALL_PHONE`) и копирование в буфер обмена.
  - Для **Занятия**: при нажатии «Калькулятор Развесовки» открывать существующий `CourseCalculatorDialog` для сматченного курса из кэша **Оценок** (скрывать кнопку, если кэш **Оценок** пуст или курс не найден).

- **Быстрые исключения Занятий и инвариант синка Final (`StudyScheduleRepository`, `ScheduleViewModel`, `BackgroundSyncCoordinator`):**
  - Добавить в `StudyScheduleRepository` атомарные операции модификации локальных правок поверх `study_schedule.json`:
    - `cancelLessonOnDate(date, lesson)` — добавляет/обновляет `StudyException(date, start, end, title, canceled = true)`;
    - `overrideLessonOnDate(date, originalLesson, newStart, newEnd, newRoom)` — фиксирует отмену исходного слота (если время сместилось) или перезапись на ту же дату с новыми временем/**Аудиторией**;
    - `toggleHoliday(date)` — добавляет или удаляет `date` в `holidays`;
    - `clearExceptionOnDate(date, lesson)` — удаляет ручную правку для восстановления исходного **Занятия**.
  - После любой локальной правки вызывать локальную пересборку **Снимка**, публикацию виджета и перепланирование будильников (`BackgroundSyncCoordinator` без сетевого запроса).
  - **Инвариант `StudyScheduleRepository.syncFromFinal()`:** перед сохранением нового `StudySchedule` из СИС Final читать текущий сохранённый `StudySchedule` (если есть) и переносить из него существующие `exceptions` и `holidays`, чьи даты попадают в новый диапазон `semesterStart..semesterEnd` (с дедупликацией), отбрасывая даты прошлых семестров.

- **Живой экран, Swipe-to-Refresh, авто-синк и баннер семестра (`ScheduleScreen`, `GradesScreen`, `IncomeScreen`, `ScheduleViewModel`, `MainActivity`):**
  - Подключить стандартную зависимость `androidx.swiperefreshlayout:swiperefreshlayout` и обернуть прокручиваемый контент вкладок «Расписание», «Оценки» и «Доход», связав жест обновления с существующими методами `refresh()`.
  - Ввести чистую проверку авто-синка с cooldown (`AUTO_SYNC_COOLDOWN_MS = 15–20 min`, опирающуюся на `effectiveLastSync` и время последней попытки, чтобы оффлайн-ошибка не вызывала бесконечный цикл запросов при каждом `onResume`).
  - На «Расписании» добавить жизненно-цикловый минутный тикер (`repeatOnLifecycle(STARTED)`), обновляющий прогресс (`0..100%`) активного **События** и текстовый отсчёт; добавить одноразовый авто-скролл к активному/ближайшему **Событию** при первом рендере «Сегодня» (не дёргать позицию после ручного скролла пользователя).
  - Вычислять флаг `isSemesterEnded = semesterEnd != null && today.isAfter(semesterEnd) && lessons.isNotEmpty()` в `ScheduleViewModel` и показывать компактный баннер с переходом на вкладку Настроек.

- **Режим приватности (`AppPrefs`, `IncomeViewModel`/`IncomeScreen`, `ScheduleViewModel`/`ScheduleScreen`, `EventDetailsBottomSheet`):**
  - Добавить булеву настройку `privacyModeEnabled` (дефолт `false`) в `AppPrefs` и прокинуть её в `IncomeUiState` и `ScheduleUiState` (общий наблюдаемый флаг, чтобы переключение глазка на одной вкладке сразу отражалось на другой).
  - Ввести чистый форматер маскирования сумм (`••• <currencySymbol>`), применяемый ко всем денежным строкам на «Доходе», в шапке дня и карточках «Расписания», а также в шторке деталей **Записи**.

## Testing Decisions

- **Что делает тест хорошим:** тестируем только внешне наблюдаемое поведение модулей на чистой JVM (парсинг Sonline, матчинг курсов, модификация и сохранение `exceptions`/`holidays`, расчёт прогресса, cooldown авто-синка, баннер конца семестра, маскирование приватности), без зависимости от Android-вьюшек и `BottomSheetDialog`.
- **Швы тестирования (предпочтение существующим высоким швам):**
  1. **Существующий шов `SonlineApiTest`:**
     - Извлечение полного `fullComment` (без обрезки в 50 символов) и `clientPhone` при сохранении прежнего компактного `subtitle`, а также обратная совместимость десериализации старого JSON `ScheduleEvent` без этих полей.
  2. **Существующий шов `StudyScheduleRepositoryTest` и `StudyEventsTest`:**
     - Отмена одного **Занятия** на дату, перенос времени/**Аудитории**, добавление/снятие `holiday`, откат правки (`clearExceptionOnDate`) и точное влияние на сгенерированный список **Занятий** дня.
     - Инвариант `syncFromFinal()`: локальные `exceptions` и `holidays` внутри нового `semesterStart..semesterEnd` сохраняются после повторного синка из Final, а устаревшие даты вне диапазона семестра удаляются.
  3. **Существующий шов `ScheduleProjectionTest` и `ScheduleViewModelTest`:**
     - Матчинг **Занятий** с **Пропусками** по нормализованному коду (включая голый код) и фоллбэку названия; отображение бейджа только для `WARNING`/`ALERT`.
     - Флаг `isSemesterEnded` при `today <= semesterEnd` vs `today > semesterEnd`.
     - Логика cooldown авто-синка (свежий кэш → пропуск, устаревший → тихий синк, недавняя ошибка → пауза до истечения cooldown).
     - Расчёт прогресса активного **События** (`0%`, середина, `100%`, неактивное **Событие** → `null`).
  4. **Существующий шов `IncomeViewModelTest` и `ScheduleViewModelTest`:**
     - Маскирование всех денежных полей при `privacyModeEnabled = true` и восстановление реальных значений при `false`, включая синхронность состояния между вкладками «Доход» и «Расписание».
- **Обязательная проверка:** полный прогон JVM-тестов (`./gradlew testDebugUnitTest`) и сборка debug APK (`./gradlew assembleDebug`).

## Out of Scope

Сознательно **не входят** в эту спеку:
- Отдельная CRM-карточка клиента с историей прошлых визитов — в шторке показывается только текущая **Запись** и её телефон.
- Редактирование регулярного повторяющегося расписания семестра целиком (только разовые `exceptions` и `holidays` на конкретные даты).
- Звонок напрямую без системной звонилки (`CALL_PHONE` permission) — используется только безопасный `ACTION_DIAL`.
- Изменение логики уведомлений, метрик «Дохода» и виджета — они покрыты в спеке `0005` (`v2.4.0`).
- Deep link из виджета, «Поделиться занятостью», мини-виджет «Учёба», будильник из пуша и живой источник **Экзаменов** Final (тикет `06`).

## Further Notes

- При старте реализации Блока 1 (быстрые отмены/переносы) рекомендуется добавить в [CONTEXT.md](../../CONTEXT.md) краткий термин **Исключение расписания** (разовая отмена, перенос или выходной день поверх регулярных **Занятий**), когда UI-сущность появится в коде.
- Рекомендуемый порядок реализации: **Блок 1 (поля `SonlineApi` + матчинг Пропусков + шторка деталей + быстрые исключения и инвариант `syncFromFinal`) → Блок 3 (режим приватности, чтобы шторка и оба экрана сразу поддержали маскирование) → Блок 2 (Swipe-to-Refresh, авто-синк с cooldown, живой прогресс-бар/авто-скролл и баннер конца семестра)**.
