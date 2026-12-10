# Спека: Экзамены Final, вкладка «Оценки» с уведомлениями и раздел «Доход»

Статус: ready-for-agent

## Problem Statement

После подготовительного рефакторинга (спека `0001-architecture-cleanup`) приложение и виджет «Расписание» уверенно объединяют регулярные учебные Занятия и рабочие Записи из Sonline Pro, но в повседневном использовании студенту-мастеру не хватает трёх ключевых возможностей:

1. **Экзамены сессии (`Экзамен`):** в период сессии регулярная недельная сетка Занятий больше неактуальна, а разовые Экзамены приходится держать в голове или вручную править JSON учебного расписания. При этом старый URL мобильного приложения университета (`sinavlist2.php`) на обновлённом сайте Final сейчас отдаёт HTTP 404, а актуальная страница экзаменов перенесена за Google OAuth (`online.final.edu.tr/exam/`).
2. **Успеваемость и уведомления об оценках (`Оценка`):** чтобы узнать о выставлении нового балла или итогового грейда, приходится каждый раз вручную заходить в портал СИС Final, хотя приложение уже работает с эндпоинтами СИС.
3. **Учёт личного заработка (`Доход`):** видя список рабочих Записей в приложении, мастер не видит готовый расчёт своей доли (по умолчанию 40% от оплаты клиента со скидками) раздельно на уже прошедшие и предстоящие Записи за расчётный период (`2 нед` / `Месяц`).

## Solution

Последовательно выполнить два явных этапа: сначала зафиксировать и закрыть оставшиеся исследовательские вопросы по внешним API, затем реализовать 4-вкладочную навигацию и все три продуктовые фичи без поломки существующей ленты, виджета и локального хранения.

### Этап 1 — Исследование (Research & Verification)

1. **Ревизия источников Final (`FIU app SRC` + живые хосты):**
   - Подтвердить по исходникам Final Mobile и живым запросам статус `sinavlist2.php?no=<номер>` (сейчас HTTP 404), редиректа `sinavlist.php` на `online.final.edu.tr/exam/` (Google OAuth) и доступных эндпоинтов `sis.final.edu.tr`.
   - Зафиксировать ожидаемую схему `Exam` (`derskod`, `dersad`, `gosterilentarih`, `gun`, `zaman`, `sinif`) на случай восстановления `sinavlist2.php` к сессии и проверить, нужен ли для `online.final.edu.tr/exam/` отдельный WebView-импорт таблицы экзаменов или достаточно мягкого опроса `sinavlist2.php` + ручного добавления/импорта в приложении.
2. **Верификация контракта оценок Final SIS:**
   - Проверить по `FIU app SRC` и реальному снимку `/api/ogrenciders` и `/api/ogrenci/` структуру курсов, дедупликацию по `Id`, формат строк оценок (`"<Название> <br/> <Балл>"` в `Vize1Adi..Vize10Adi`, `FinalAdi`, `ButunlemeAdi`, `EkSinavAdi`), наличие `HarfNotKarsilik`, `OgrenciGano` и сообщение об ошибке оплаты.
   - Проверить требования к системным уведомлениям на `compileSdk`/`targetSdk 35` (разрешение `POST_NOTIFICATIONS` на Android 13+).
3. **Проверка исторических данных Sonline Pro через `tools/sonline_probe.py` (выполнено):**
   - Подтверждено на живом прогоне (`01–14.12.2026`), что `timeline_get_day_data` отдаёт прошлые дни месяца со статусом `20` и точной суммой со скидками `discount_price` (включая скидки кассира вроде `10%`), валюта `€` (`EUR`) приходит в `global_data`, а пустые технические брони приходят с `services = []` и `discount_price = "0.00"`.
   - Проверить при реализации граничные случаи статусов отмены/неявки, если в истории появятся новые коды помимо `25` и `30`.

### Этап 2 — Реализация (Implementation)

1. **Навигационный каркас на 4 вкладки:** перенести переключение разделов из верхней панели в нижний `BottomNavigationView` (`Расписание`, `Оценки`, `Доход`, `Настройки`), оставив вверху компактный заголовок с точкой/текстом статуса синка и кнопкой «Обновить».
2. **Хранение доступа Final SIS:** сохранять логин и пароль СИС Final в `SecurePrefs` (с возможностью выхода/очистки в Настройках) для автономного фонового опроса оценок.
3. **Раздел «Оценки» и уведомления:** добавить экран «Оценки» со сводкой (`GANO` и текущий семестр) и карточками курсов, а также тихую фиксацию первого снимка оценок с последующими системными уведомлениями при появлении новой непустой оценки или изменении балла/буквенной оценки в `RefreshWorker` и при ручном обновлении.
4. **Раздел «Доход»:** добавить экран «Доход» с переключателем расчётного периода `2 нед | Месяц` (в режиме `2 нед` — полумесяцы `1–15` и `16–конец месяца`), листанием `< / >`, настраиваемой долей мастера (по умолчанию `40%`), расчётом по `discount_price` неотменённых Записей (`end <= сейчас` → **Фактический доход**, `end > сейчас` → **Прогноз дохода**), скрытием нулевых техслотов и локальным кэшем периода.
5. **Экзамены (`Экзамен`) в расписании и виджете:** ввести отдельное от `study_schedule.json` хранилище экзаменов, объединить их с лентой в `ScheduleRepository` (скрывая регулярные `Занятие` в любой день, где есть хотя бы один `Экзамен`, но не трогая рабочие `Запись` и ручные `StudyException`), визуально выделить `Экзамен` в приложении и виджете и подключить выбранный по итогам Этапа 1 источник экзаменов.

## User Stories

1. As a student-master, I want a clean bottom navigation bar with four tabs (`Расписание`, `Оценки`, `Доход`, `Настройки`), so that switching between features is effortless and the top header stays compact.
2. As a user, I want all existing schedule, filter, mode, and widget behaviors to remain unchanged when navigating between the new tabs, so that daily workflow has zero regressions.
3. As a student, I want my Final SIS credentials stored encrypted in `SecurePrefs` (with a clear/logout action), so that background workers can poll my grades automatically without asking for my password every time.
4. As a student, I want a dedicated «Оценки» tab showing my current `GANO`, active semester, and each course's graded components and letter grade (`HarfNotKarsilik`), so that I do not need to open the slow university portal.
5. As a student, I want duplicate course rows from the Final API deduplicated automatically by course ID, so that each course appears only once in «Оценки».
6. As a student, I want empty future exam placeholders (such as `"Final <br/> "`) displayed cleanly as ungraded rather than treated as real scores, so that I see at a glance which grades are still pending.
7. As a student, I want my first grade sync to save a silent baseline without spamming notifications, so that connecting my account does not trigger a flood of alerts for old grades.
8. As a student, I want to receive an Android system notification whenever a new non-empty score (including `0`), an updated score, or a letter grade appears during background or manual refresh, so that I know about new grades immediately.
9. As a student on Android 13+, I want the app to request notification permission cleanly with a clear fallback if denied, so that grade syncing works reliably even without notifications granted.
10. As a master, I want a dedicated «Доход» tab showing my earnings for the selected period based on a configurable percentage (default 40%) of client payments after discounts (`discount_price`) for non-canceled Записи, so that I always know my actual and expected pay.
11. As a master, I want «Доход» split clearly into **Фактический доход** (appointments with `end <= now`) and **Прогноз дохода** (upcoming appointments with `end > now`), plus a combined period total, so that I can separate earned money from upcoming bookings.
12. As a master, I want a period toggle `2 нед | Месяц` with `< / >` navigation, where `2 нед` defaults to half-month payout windows (`1–15` and `16–end of month`), so that the totals match my two-week payout rhythm while still allowing a full-month overview.
13. As a master, I want empty zero-price booking holds (`0.00 €`) hidden from the «Доход» financial breakdown while keeping them visible in the Schedule feed, so that my earnings list is not cluttered with non-billable time blocks.
14. As a master, I want the currency symbol resolved from Sonline salon metadata (`€` by default) and my chosen share percentage persisted locally, so that calculations stay accurate across restarts.
15. As a master, I want full-period work history fetched on demand when opening «Доход» or tapping «Обновить» and cached locally in JSON, while the widget's background worker keeps fetching only the 7-day window, so that battery and network usage stay low.
16. As a student, I want `Экзамен` events stored separately from `study_schedule.json`, so that importing, exporting, or resetting regular study JSON never deletes my exam schedule.
17. As a student, I want regular `Занятие`s automatically hidden on any day that has at least one `Экзамен`, while keeping all work `Запись`s and manual non-canceled `StudyException`s visible, so that exam-week schedules stay uncluttered without hiding work shifts.
18. As a student, I want `Экзамен` events to appear under the «Учёба» filter in both the app and the home widget with a distinct `Экзамен` label/badge, so that exams stand out immediately from regular classes.
19. As a developer and user, I want the exam ingestion layer verified first against `FIU app SRC` and live university endpoints (handling HTTP 404 on `sinavlist2.php` gracefully and offering manual entry/import plus optional `online.final.edu.tr/exam/` integration if feasible), so that exam scheduling works reliably even if the legacy university endpoint stays offline.

## Implementation Decisions

- **Сохранение базовых архитектурных границ:** все экраны остаются на XML Views + ViewBinding с выделением `*Screen` и `*ViewModel` (`ADR-0001`), а всё локальное хранение остаётся на JSON-файлах, `SharedPreferences` и `EncryptedSharedPreferences` без Room и KSP (`ADR-0002`). Единый словарь домена поддерживается по корневому глоссарию проекта.

- **Навигация (4 вкладки):**
  - Верхняя панель в `MainActivity` теряет `TabGroup` и оставляет только заголовок приложения, индикатор/текст статуса синка и кнопку «Обновить».
  - Переключение между `ScheduleScreen`, новым `GradesScreen`, новым `IncomeScreen` и `SettingsScreen` выполняется через `BottomNavigationView` (состояние выбранной вкладки переживает пересоздание Activity).
  - Кнопка в баннере настройки на экране «Расписание» программно переключает нижнюю навигацию на «Настройки».

- **Этап 1 (Исследование) как обязательный гейт перед кодированием парсера экзаменов:**
  - Перед реализацией автоматического загрузчика экзаменов выполняется проверка: (а) ревизия `FIU app SRC` подтвердила вызов `sinavlist2.php?no=<номер>` с моделью `{ derskod, dersad, gosterilentarih, gun, zaman, sinif }` и отсутствие других exam-эндпоинтов; (б) живой запрос показал HTTP 404 на `sinavlist2.php` и ссылку с `sinavlist.php` на `online.final.edu.tr/exam/` (Google OAuth).
  - При реализации парсера экзаменов сначала фиксируется результат проверки: поддерживает ли `online.final.edu.tr/exam/` извлечение расписания через WebView-авторизацию (или жив ли `sinavlist2.php` при появлении сессии), и закладывается устойчивый контракт `ExamSource` (мягкий запрос `sinavlist2.php` с игнорированием 404 + ручное добавление/удаление и JSON-импорт экзаменов, а при подтверждении — опциональный импорт с `online.final.edu.tr/exam/`).

- **Учётные данные Final SIS и опрос оценок:**
  - `SecurePrefs` расширяется полями `finalStudent` и `finalPassword` (с очисткой при нажатии «Выйти / забыть пароль» в Настройках и миграцией уже введённого `finalStudent` из настроек).
  - `FinalApi` расширяется методом загрузки оценок, который использует уже существующие `GET /api/ogrenci/` (откуда берётся `OgrenciGano` / `OgrenciGanoAkts`) и `GET /api/ogrenciders` с Basic Auth и праймингом cookie.
  - Дедупликация курсов выполняется по `Id`; сообщение `"Öğretim ücretinizi ödeyiniz."` преобразуется в понятную пользователю ошибку доступа к оценкам.
  - Парсер оценок обрабатывает поля `Vize1Adi..Vize10Adi`, `FinalAdi`, `ButunlemeAdi`, `EkSinavAdi` через разделитель `" <br/> "` и `HarfNotKarsilik`. Форма оценочного компонента:

    ```kotlin
    // Форма распарсенного компонента оценки из /api/ogrenciders
    data class GradeItem(
        val name: String,   // например, "Midterm", "Activity", "Final"
        val score: String?  // null, если после "<br/>" пусто; "0", "77" и т.д. если выставлено
    )
    ```

- **Уведомления об оценках:**
  - Создаётся хранилище последнего снимка оценок в JSON/SharedPreferences (карта ключ курса → компоненты оценок и `HarfNotKarsilik` + флаг завершения первичного снимка).
  - Детектор изменений `GradeDiffDetector` сравнивает новый снимок с предыдущим: если базовый снимок ещё не зафиксирован, сохраняет его **без уведомлений**; далее при появлении новой непустой оценки (`score != null`, включая `"0"`), изменении существующего балла или появлении/изменении `HarfNotKarsilik` формирует события уведомлений.
  - В `RefreshWorker` (и при ручном обновлении из `MainActivity`) при наличии сохранённых кредов Final запускается тихая проверка оценок: сетевая ошибка оценки не роняет обновление расписания и виджета.
  - Системные уведомления отправляются через `NotificationCompat` (отдельный канал уведомлений об оценках); в манифест добавляется `POST_NOTIFICATIONS`, а запрос разрешения на Android 13+ запрашивается мягко при включении/подключении Final в Настройках или на вкладке «Оценки».

- **Раздел «Доход»:**
  - Создаётся `IncomePeriod` (два режима: `HALF_MONTH` — `1–15` и `16–конец месяца`, и `MONTH` — полный календарный месяц) с операциями сдвига `previous()` / `next()` и границами `from..to`.
  - Создаётся `IncomeRepository` / `IncomeCalculator`:
    - Принимает рабочий `WorkSource`, локальный JSON-кэш записей по датам (`income_history.json`) и процент доли мастера из `AppPrefs` (`masterSharePercent`, по умолчанию `40`, допустимый диапазон например `1..100`).
    - При обновлении выбранного периода запрашивает `WorkSource.fetchRange(from, to)`, обновляет локальный кэш для этих дат и при офлайне берёт закэшированные Записи периода.
    - Включает в расчёт только Записи со статусами, отличными от отменённых (`statusCode` не `25` и не `30`), парсит `price` (`discount_price`) как число с точностью до копейки/цента и отбрасывает Записи с нулевой или нераспознанной суммой (`<= 0.0`) из финансовой разбивки.
    - Разделяет суммы на **Фактический доход** (`event.end <= now`) и **Прогноз дохода** (`event.end > now`), умножая на `masterSharePercent / 100.0`.
  - Валюта берётся из `SonlineMaps` (`global_data`: `lang.place.currency_symbol` или `lang.currency`, по умолчанию `"€"`).
  - `RefreshWorker` виджета по-прежнему запрашивает только 7 дней вперёд (чтобы не тратить фон на прошлые недели), а `IncomeViewModel` подгружает полный активный период при открытии вкладки «Доход» или общем обновлении.

- **Экзамены в общей ленте и виджете:**
  - `ScheduleEvent` расширяется необязательным флагом/подтипом `isExam: Boolean = false` (при этом `kind` остаётся `STUDY` или `isStudy` возвращает `true` для обоих — чтобы старые фильтры, цвета и кэшируемый `WidgetSnapshot` декодировались без поломки совместимости).
  - Хранилище `ExamStorage` (локальный `exams.json`, изолированный от `study_schedule.json`) хранит список `ExamEntry` (`id`, `date`, `start`, `end`, `courseCode`, `title`, `room`, `source`).
  - `ScheduleRepository` при сборке каждого дня в `mergeWeek` и `snapshotForToday` применяет правило: если на дату есть хотя бы один `Экзамен`, регулярные `Занятие` (`StudySchedule.lessons`) на эту дату **исключаются**, при этом ручные не-отменённые `StudyException` и рабочие `Запись` сохраняются без изменений.
  - `EventFormat` и карточки приложения/виджета отображают для `isExam == true` кикер/метку `Экзамен` вместо `Учёба` (в `countsLabel` / `countsCompact` учитывается в учебной части или как `экз.`, без поломки бюджета высоты виджета).

## Testing Decisions

- **Философия тестов:** тестируем только внешне наблюдаемое поведение модулей (входные данные, вычисляемые суммы/проекции, диффы оценок, скрытие занятий в день экзамена, переходы `UiState`), не привязываясь к приватным деталям и без Android-контекста на чистой JVM.
- **Предлагаемые швы тестирования (минимальный набор высоких швов):**
  1. **Существующий шов `ScheduleRepository` + `ScheduleProjection` / `EventFormat` (по образцу `ScheduleRepositoryTest`, `StudyEventsTest`, `EventFormatTest`):**
     - Подключаем фейковый `ExamSource` в `ScheduleRepository`: проверяем, что в день с `Экзамен` регулярные `lessons` скрываются, ручные `StudyException` (`canceled = false`) и рабочие `Запись` остаются, а при отсутствии экзаменов всё работает как раньше.
     - Проверяем отображение метки `Экзамен` в `EventFormat` и фильтрацию категорией «Учёба» в `ScheduleProjection`.
  2. **Новый верхний шов «Оценок» — `GradesViewModel` + `GradeDiffDetector` (по образцу `SettingsViewModelTest`):**
     - Фейковый `FinalGradesClient`, in-memory `GradesStore` и фейковый `GradeNotifier`: проверяем дедупликацию по `Id`, парсинг `"Midterm <br/> 77"` / `"Activity <br/> 0"` / `"Final <br/> "`, отсутствие уведомлений при самом первом снимке, генерацию уведомлений при новой/изменённой оценке или появлении `HarfNotKarsilik`, а также ошибку оплаты.
  3. **Новый верхний шов «Дохода» — `IncomeViewModel` / `IncomeCalculator` (по образцу `ScheduleViewModelTest` / `ScheduleRepositoryTest`):**
     - Фейковый `WorkSource` + in-memory `IncomeHistoryStore` + фиксированные `clock`/`todayProvider`: проверяем расчёт периодов `1–15`, `16–конец месяца` и `Месяц` (включая февраль/31-дневные месяцы и листание `< / >`), настраиваемую долю (40% по умолчанию и изменённый %), учёт `discount_price`, исключение статусов `25`/`30` и нулевых `0 €` слотов, точное разделение `end <= now` (Фактический доход) vs `end > now` (Прогноз дохода) и офлайн-фоллбэк на локальный кэш.
  4. **Существующий шов `SettingsViewModel` (`SettingsViewModelTest`):**
     - Проверяем сохранение/очистку пароля Final в `SecurePrefs` и сохранение процента доли мастера.
- **Проверка сборки и прогона:** после этапов реализации прогон всей JVM-сюиты (`testDebugUnitTest`) и сборка debug APK (`assembleDebug`).

## Out of Scope

- Переписывание UI на Jetpack Compose (`ADR-0001`).
- Подключение SQLite/Room или KSP (`ADR-0002`).
- Ручной ввод чаевых, учёт расходов/расходников или разные проценты по разным услугам в «Доходе».
- Автоматический расчёт прогнозируемого итогового балла/GPA «что если» по весам силлабусов в «Оценках» (веса экзаменов СИС API не отдаёт).
- Поддержка iOS-скрипта (`ios-scriptable/`) и `bus-tracker/` (оба остаются замороженными согласно `docs/future-work.md`).
- Рефакторинг контрастности виджета из дизайн-ревью (`docs/design.md`), если он не связан напрямую с отображением метки `Экзамен`.

## Further Notes

- Глоссарий проекта в `CONTEXT.md` уже обновлён под уточнённую семантику `Экзамен` и расчётных периодов `Доход`.
- В ходе реализации Этапа 2 рекомендуется обновить `docs/final-university.md` (пометка про актуальный формат/статус `sinavlist2.php`, `online.final.edu.tr/exam/` и `ogrenciders`).
- Порядок выполнения: сначала закрыть остаток Этапа 1 по `online.final.edu.tr/exam/` (и/или убедиться, нужен ли WebView-импорт или достаточно ручного/JSON-ввода до открытия сессии), затем последовательно реализовать Шаги 2.1 → 2.5 с зелёными тестами на каждом шаге.
