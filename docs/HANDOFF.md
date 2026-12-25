# HANDOFF: состояние проекта «Расписание»

Документ для новой сессии ИИ-агента. Здесь всё, что уже сделано, где лежит, что проверено и что осталось. Секретов (паролей/токенов) здесь нет.

Дата среза: 2026-12-25. Версия APK: **2.5.0** (`versionCode 17`). Репозиторий git: основная ветка `main` (теги `v1.2`, `v1.3`, `v1.4`, `v2.0`, `v2.0.7`, `v2.1.0`, `v2.2.0`, `v2.3.0`, `v2.4.0`, `v2.5.0`) + ветка редизайна `redesign/glass`. Настроен GitHub Actions CI (`.github/workflows/android-ci.yml`).

---

## 1. Коротко

Работает Android-приложение с домашним виджетом, который объединяет:

* **учёбу Final University** — загружается один раз с `sis.final.edu.tr` (Basic Auth) и превращается в недельный шаблон на семестр;
* **записи Sonline Pro** — тянутся из внутреннего API `api.sonline.su/v3` (токен, фоновое обновление).

Виджет и приложение обновлены в **v2.0 («Clean Frosted Glass»)**, а в **v2.0.1–2.0.5** доведена геометрия виджета:

* **Виджет (Jetpack Glance):** `SizeMode.Exact` (реальный размер карточки), малые размеры (`1×2`, `1×3`, `1×4`, короткие широкие плитки) — одна компактная карточка `CompactCard`; `4×2` — асимметричный сплит; `4×3…4×6` — режимы «День / Неделя», нативный `ColorProvider(day, night)`, семантический `Hero` с прогресс-баром, одноуровневые слоты (плюс 1 последнее прошедшее при наличии места и добор «Завтра»), 30-слотовые полоски занятости недели (`08:00–23:00`), бюджет строк в `WidgetBudget`.
* **Приложение (`MainActivity`):** 4 вкладки в нижней навигации (`BottomNavigationView`: «Расписание», «Оценки», «Доход», «Настройки»), режимы «День» (Сегодня + Завтра) и «Неделя», фильтры «Все / Учёба / Работа», отображение Экзаменов, клиентов и цен, выбор дат Final через `MaterialDatePicker`, полная светлая/тёмная тема Material 3 `DayNight`.

Пользователь подтвердил: **v2.0** одобрен и влит в `main`; **v2.0.5** проверена на телефоне (1×2 «шикарно») и на планшете (4×2 и 4×N одобрены).

---

## 1.1. Что сделано по шагам

1. Распакован Sonline APK, обнаружен Flutter/Dart 3.11, поднят blutter в WSL, восстановлен `api.dart`.
2. Найдены эндпоинты Sonline, заголовки, формат login/timeline; собран `sonline_probe.py`.
3. Проверен реальный аккаунт: салон, `staff_id`, запись 4 декабря, статусы 10/15/20.
4. Собрано Android-приложение: Glance-виджет, WorkManager, локальный JSON учёбы.
5. Сделан первый дизайн по Stitch/ColorOS: 1×2 + 4×N, режимы, светлая/тёмная тема, стеклянная подложка.
6. Исправлены режимы виджета: отдельные actions + пересборка недели из локального JSON.
7. Разобран Final Mobile (Ionic/Capacitor, source maps), найден Basic Auth API и `/DersProgrami`.
8. Реализован импорт Final: слияние 45-минутных слотов, недельный шаблон, cookie jar/priming.
9. Добавлен unit-тест на слияние слотов; собрана v1.1; пользователь подтвердил загрузку расписания.
10. `v1.2`–`v1.4`: сегментированный переключатель режимов, обработка тапа через `WidgetModeActivity`, хранение снимка/режима в Glance-state (`WidgetState`).
11. `v2.0`: полный редизайн приложения (`MainActivity` с вкладками «Расписание / Настройки» и темой `DayNight`), редизайн виджета «Clean Frosted Glass» (нативный `ColorProvider(day, night)`, `Hero` с прогрессом, одноуровневые слоты с 1 прошедшим, полоски занятости в «Неделе», сплит `4×2`), `EventFormat` + тесты.
12. `v2.0.1–2.0.2`: бюджет строк виджета вынесен в `WidgetBudget` + тесты; «Ещё N →» печатается только когда строка влезает поверх событий, остаток высоты распределяется между строками.
13. `v2.0.3`: малая карточка для `1×2` (заголовок больше не сжимается до «Ст…»).
14. `v2.0.4`: `SizeMode.Responsive` с 17 размерами ломал обновление на устройстве («Невозможно показать контент») — перешли на `SizeMode.Exact`, добавили `errorUiLayout`.
15. `v2.0.5`: все малые размеры (`1×2`, `1×3`, `1×4`, короткие широкие) рисуются одной `CompactCard` без времени конца и имени клиента; заголовок растёт и центрируется с высотой.
16. `v2.0.7`: подготовительный рефакторинг (`0001-architecture-cleanup`) — выделены `*Screen`/`*ViewModel`, нарезка виджета, удалён режим `TWO_DAYS`.
17. `v2.1.0`: реализованы тикеты `01–05` по спеке `0002-exams-grades-income` — нижняя 4-вкладочная навигация (`BottomNavigationView`), вкладка «Оценки» с шифрованными кредами Final в `SecurePrefs` и уведомлениями об изменениях оценок, раздел «Доход» (`2 нед` / `Месяц`, Факт vs Прогноз), а также экзамены (`exams.json`, ручной ввод/JSON-импорт, метка `Экзамен` и скрытие регулярных занятий в день экзамена). Тикет `06` (живой источник экзаменов Final) запаркован до сессии.
18. `v2.2.0`: реализованы все тикеты `01–07` по спеке `0003-stability-notifications-sleep-grade-calc` (+ пост-ревью фиксы) — GitHub Actions CI, пакет фиксов стабильности (`lastSuccessfulSync`, `authMutex`, `CancellationException`, `ScheduleEvent.isCanceled`, `' '` и `'T'` в Final), единый `BackgroundSyncCoordinator`, 3 новых типа уведомлений (дифф Записей Sonline на 7 дней, напоминание «пора выходить на работу» за 20 мин с порогом перерыва 1 ч и защитой от запоздалых/дублирующих алармов, плавающий вечерний превью + расписание сна с потолком `22:00`) и калькулятор целевых баллов по курсу по официальной шкале FIU с пресетами локальной Развесовки.
19. `v2.3.0`: реализованы все тикеты `01–04` по спеке `0004-rooms-grades-cleanup-attendance` + `ADR-0003` + фиксы двухстороннего `code-review` — полировка Аудиторий (null-safe парсинг, читаемый формат кодов, префикс корпуса вне основного факультета, ограничение бейджа), англификация словаря «Оценок» (`GPA`/`ECTS`/`Fall`…/`Midterm`/`Resit`) и очистка пустых шаблонных слотов с обратной совместимостью Развесовок и базового снимка, а также автоматический синк Пропусков из `std18/Default.aspx` по Basic Auth с независимым кэшем и цветовой подсветкой риска в карточках курсов (подтверждено на телефоне).

---

## 2. Что проверено вживую

### Sonline Pro

* Вход по логину/паролю мастера работает.
* Аккаунт: мастер, `staff_id` из профиля (`user.staff_id`), выбор салона по `place_id`.
* `/v3/timeline_get_day_data` отдаёт записи **всех** сотрудников; для пользователя фильтруем по `staff_id`.
* Проверена загрузка живых записей (время, клиент, услуга, статус `10`).
* Публичного API у Sonline нет; всё восстановлено из Flutter-сборки через blutter.

### Final University

* Вход по логину (`name.surname`) + паролю работает через `GET https://sis.final.edu.tr/api/ogrenci/` (HTTP Basic).
* `/DersProgrami` отдаёт **23 слота за текущую неделю** (30.11–04.12.2026).
* После слияния 45-минутных слотов — **10 занятий**.
* `/api/ogrenciders` отдаёт названия курсов (16 записей, есть дубли).
* В v1.1 добавлены cookie jar и priming `cookie.php`: до этого `/DersProgrami` мог отвечать `Hata oluştu`, потому что OkHttp не сохранял `ASP.NET_SessionId` между запросами.
* Приложение v1.1 успешно загрузило расписание (подтверждено пользователем).

### Виджет

* Режимы переключаются сегментами `День | Нед` через `WidgetModeActivity`; данные и флаг `show_clients` лежат в `WidgetState`. Устаревший сохранённый режим `TWO_DAYS` безопасно откатывается в `TODAY`.
* «Неделя» всегда пересобирается из локального JSON в `snapshotForToday()` и показывает 30-слотовые полоски занятости (`08:00–23:00`).
* Светлая и тёмная темы резолвятся лаунчером синхронно через `androidx.glance.color.ColorProvider(day, night)` и `drawable-night`.
* `v2.0.5` проверена на телефоне: `1×2` одобрен («шикарно»), `1×3` / `1×4` переведены на ту же `CompactCard`. На планшете одобрены сплит `4×2` и режимы `4×N` — геометрия зависит от ширины ячейки, поэтому 4 колонки на планшете выглядят просторнее, чем на телефоне.
* Регрессия `v2.0.3`: `SizeMode.Responsive` с 17 размерами ломал обновление («Невозможно показать контент» во всех размерах) — исправлено переходом на `SizeMode.Exact` в `v2.0.4`.

### Сборка/тесты

* `assembleDebug` — успешно.
* `testDebugUnitTest` — успешно: **183 JVM unit-теста** (33 набора, 0 ошибок) + **9 Python-тестов** (`tools/test_final_probe.py`).
* APK: `app/build/outputs/apk/debug/app-debug.apk`, debug-подпись (`v2.3.0`, `versionCode 15`). Проверено вживую на телефоне: Пропуски из `std18` отображаются.

---

## 3. Архитектура

```
MainActivity (оболочка: insets, шапка статуса, 4 вкладки BottomNavigationView, SAF)
  ├─ Вкладка «Расписание» (`ui/schedule/ScheduleScreen.kt` + `ScheduleViewModel.kt`, ViewBinding): День (Сегодня + Завтра) / Неделя, фильтр Все / Учёба / Работа, Экзамены, баннер настройки, одноразовые ошибки обновления
  ├─ Вкладка «Оценки» (`ui/grades/GradesScreen.kt` + `GradesViewModel.kt` + `CourseCalculatorDialog.kt`): сводка GANO/семестра, карточки курсов, калькулятор целевых баллов FIU (`FiuGradeScale`, `CourseGradeCalculator`, `CourseWeightsStore`), уведомления об изменениях (`GradeDiffDetector` + `AndroidGradeNotifier`)
  ├─ Вкладка «Доход» (`ui/income/IncomeScreen.kt` + `IncomeViewModel.kt`): периоды `2 нед` / `Месяц`, Фактический доход и Прогноз дохода по доле мастера (`IncomeRepository` / `IncomeCalculator`)
  └─ Вкладка «Настройки» (`ui/settings/SettingsScreen.kt` + `SettingsViewModel.kt`, ViewBinding):
       ├─ Виджет и обновление: режим, интервал (15/30/60/120 м), тумблер имён клиентов
       ├─ Уведомления и сон: изменения Записей, выход на работу (минуты + точный будильник), плавающий вечерний превью и расписание сна
       ├─ Sonline: логин/выход, скрытие формы после входа, выбор салона, доля мастера %
       ├─ Final: логин/пароль (в `SecurePrefs`), MaterialDatePicker для дат семестра, «Загрузить расписание» (через StudySource.syncFromFinal)
       └─ Учебный JSON и Экзамены: импорт / экспорт / сброс, ручной ввод и импорт `exams.json`

ScheduleRepository (агрегация StudySource + ExamSource + WorkSource + SnapshotStore)
  ├─ StudyScheduleRepository (StudySource: локальный study_schedule.json + FinalApi / FinalScheduleConverter)
  ├─ ExamRepository (ExamSource: изолированный exams.json; в день Экзамена скрывает регулярные Занятия)
  ├─ SonlineWorkSource (WorkSource: SonlineClient/SonlineApi, сессия, выбор салона, 24ч-кэш справочников)
  ├─ слияние учёбы, экзаменов и работы (mergeWeek), кэш WidgetSnapshot
  └─ snapshotForToday(): всегда пересобирает неделю учёбы/экзаменов + работа из кэша

TimetableWidget (Glance, SizeMode.Exact)
  ├─ WidgetCompactCard (`CompactCard`): всё, что меньше 210 dp по ширине или 92 dp по высоте
  │    (1×2, 1×3, 1×4, короткие широкие) — время + отсчёт + название
  ├─ WidgetWideSplit (`Wide4x2`): 4×2 (асимметричный сплит: Hero слева + «Далее» справа)
  ├─ WidgetFullContent (`FullContent`): 4×3…4×6, режимы Today (с добором Завтра) / Week (полоски занятости)
  ├─ WidgetPalette + WidgetComponents: палитра Day/Night, SlotList, EventSlotRow, planSlots
  └─ WidgetBudget: высоты блоков, ёмкость строк, заполнение остатка

BackgroundSyncCoordinator (единый координатор фонового цикла: refresh → WorkBookingChangeTracker → publishWidget → rescheduleAlarms → syncGradesSilently)
RefreshWorker / RefreshScheduler (WorkManager + AlarmManager.setAndAllowWhileIdle на 00:00)
TimeChangeReceiver (полночь/дата/время/пояс/загрузка → сначала локальный publish(), затем сеть)
WorkBookingDiffDetector / WorkBookingChangeTracker / AndroidWorkBookingNotifier (дифф предстоящих Записей на 7 дней, база в AppPrefs, канал `work_booking_updates`)
ScheduleNotificationPlanner / WorkDepartureReceiver / AndroidWorkDepartureNotifier (напоминания «пора выходить на работу», точные будильники с фоллбэком, канал `work_reminders`)
ScheduleNotificationPlanner / EveningPreviewReceiver / AndroidEveningPreviewNotifier (плавающее вечернее превью завтра и совет по отбою с потолком `22:00`, тишина в выходной, канал `evening_preview`)
```

### Ключевые файлы

| Файл | Что делает |
|---|---|
| `app/src/main/java/com/makar1/timetable/MainActivity.kt` | тонкая оболочка: insets, шапка статуса синхронизации, переключение вкладок и SAF-лаунчеры |
| `ui/schedule/ScheduleScreen.kt` | экран «Расписание» на XML Views + ViewBinding (`res/layout/screen_schedule.xml`) |
| `ui/schedule/ScheduleViewModel.kt` | состояние вкладки «Расписание» (`ScheduleUiState`, `ScheduleUiEvent`), проекция, фильтрация и `refresh()` |
| `ui/settings/SettingsScreen.kt` | экран «Настройки» на XML Views + ViewBinding (`res/layout/screen_settings.xml`) + `MaterialDatePicker` |
| `ui/settings/SettingsViewModel.kt` | состояние и сценарии вкладки «Настройки» (`SettingsUiState`, `SettingsUiEvent`: виджет, Sonline, Final, JSON) |
| `ScheduleProjection.kt` | чистая проекция `WidgetSnapshot` в секции «Сегодня + Завтра» / «Неделя» и фильтр категорий |
| `data/SonlineApi.kt` | интерфейс `SonlineClient`, клиент Sonline, парсинг `timeline_get_day_data` |
| `data/SonlineWorkSource.kt` | источник Работы `WorkSource` (`SonlineWorkSource`, автоперелогин `withAuth`, 24ч-кэш `SonlineMaps`, салоны) |
| `data/FinalApi.kt` | Basic Auth, cookie jar, `/api/ogrenci/`, `/DersProgrami`, `/api/ogrenciders` |
| `data/FinalApi.kt` (`FinalScheduleConverter`) | слияние слотов → `StudySchedule` |
| `data/ScheduleRepository.kt` | агрегация `StudySource` + `WorkSource` (`mergeWeek`, `studyEvents`), `SnapshotStore`, `snapshotForToday()` |
| `data/StudyScheduleRepository.kt` | `StudySource`: чтение/запись `study_schedule.json` и `syncFromFinal()` |
| `data/Models.kt` | `ScheduleEvent`, `WidgetSnapshot`, `DayEvents`, `StudySchedule`, `SonlinePlace` |
| `data/Prefs.kt` | `AppPrefs` + `SecurePrefs` |
| `util/EventFormat.kt` | форматирование названий курсов, отсчёт/прогресс, фильтр с 1 прошедшим, шкала недели |
| `util/TimeUtils.kt` | парсинг дат и расчёт номера недели |
| `widget/TimetableWidget.kt` | точка входа Glance (`SizeMode.Exact`), `WidgetMode` (`TODAY` / `WEEK`), роутинг `TimetableContent` |
| `widget/WidgetPalette.kt` | палитра `ColorProvider(day, night)` и цветовые хелперы |
| `widget/WidgetCompactCard.kt` | компактная карточка `CompactCard` (`1×2`…`1×4`, короткие широкие) |
| `widget/WidgetWideSplit.kt` | широкий сплит `Wide4x2` (`4×2`) |
| `widget/WidgetFullContent.kt` | `FullContent`, `Header`, `ModeSwitcher`, `TodayBody`, `Hero`, `WeekBody` |
| `widget/WidgetComponents.kt` | `SlotList`, `EventSlotRow`, `SectionTitle`, `MoreRow`, `EmptyState`, `SlotPlan`, `planSlots` |
| `widget/WidgetBudget.kt` | бюджет высоты: тело после шапки, высота `Hero`, ёмкость строк, заполнение остатка |
| `app/src/main/res/layout/widget_error.xml` | карточка-ошибка вместо системного «Невозможно показать контент» |
| `widget/WidgetState.kt` | хранение снимка, режима, `show_clients` и `revision` в Glance-state |
| `widget/WidgetModeActivity.kt` | прозрачная активити для мгновенного переключения режимов |
| `work/*` | WorkManager и реакция на смену времени |
| `app/src/main/assets/study_schedule.json` | пример учебного расписания |
| `app/src/test/java/com/makar1/timetable/ScheduleProjectionTest.kt` | тесты проекции «Сегодня + Завтра» / «Неделя» и фильтров |
| `app/src/test/java/com/makar1/timetable/ui/schedule/ScheduleViewModelTest.kt` | JVM-тесты `ScheduleViewModel` с фейковыми источниками и настройками |
| `app/src/test/java/com/makar1/timetable/ui/settings/SettingsViewModelTest.kt` | JVM-тесты `SettingsViewModel` (настройки виджета, Sonline, Final, учебный JSON) |
| `app/src/test/java/com/makar1/timetable/data/FinalScheduleConverterTest.kt` | тесты слияния слотов Final |
| `app/src/test/java/com/makar1/timetable/data/ScheduleRepositoryMergeTest.kt` | тесты `mergeWeek` (ошибка сети, полночь, смена формата) |
| `app/src/test/java/com/makar1/timetable/data/ScheduleRepositoryTest.kt` | тесты агрегации `StudySource` + `WorkSource` и кэша |
| `app/src/test/java/com/makar1/timetable/data/StudyScheduleRepositoryTest.kt` | тесты `syncFromFinal` (конвертация и защита старого расписания) |
| `app/src/test/java/com/makar1/timetable/data/StudyEventsTest.kt` | тесты `studyEvents` и `canceled`-исключений |
| `app/src/test/java/com/makar1/timetable/data/SonlineApiTest.kt` | тесты нормализации времени и `null`-полей Sonline |
| `app/src/test/java/com/makar1/timetable/data/SonlineWorkSourceTest.kt` | тесты `WorkSource` (без токена, автоперелогин, кэш справочников) |
| `app/src/test/java/com/makar1/timetable/util/EventFormatTest.kt` | тесты форматирования, шкалы недели и `nearestEvent`/`recentPast` |
| `app/src/test/java/com/makar1/timetable/widget/WidgetBudgetTest.kt` | тесты бюджета высоты для `TODAY` и `WEEK` |
| `app/src/test/java/com/makar1/timetable/widget/WidgetStateTest.kt` | тесты `freshestSnapshot` и фоллбэка `WidgetMode.from("TWO_DAYS")` |
| `app/src/test/java/com/makar1/timetable/work/RefreshSchedulerTest.kt` | тесты расчёта следующего будильника на полночь |
| `tools/sonline_probe.py` | пробник Sonline |
| `tools/final_probe.py` | пробник Final |
| `docs/reverse-engineering.md` | разбор Sonline APK, blutter, TLS |
| `docs/final-university.md` | разбор Final Mobile и API |
| `docs/design.md` | дизайн-решения виджета и приложения (`v2.0`) |

---

## 4. Sonline API: краткая шпаргалка

База: `https://api.sonline.su/v3/`

Заголовки:

```
app: sonlinepro
min-version: 1.0.96
token: <user.token>
Content-Type: application/json
```

| Метод | Путь | Параметры |
|---|---|---|
| POST | `login` | `{login, password}` |
| GET | `places` | — |
| GET | `get_global_data` | `place_id` |
| GET | `timeline_get_day_data` | `place_id`, `date_from`, `date_to` |
| POST | `ping` | — |

Особенности:

* `data` в timeline — **список дней**, даже для одного дня.
* `info` у записи обычно пустой; время/статус/цена — в `services_order` (объект).
* Статусы — строки: `10` будущая, `15`/`20` прошедшие (наблюдение, не документация).
* Записи всех сотрудников; фильтр по `staff_id` из `user`.
* Названия услуг — из `get_global_data.services`; кэш 24 часа.
* Токен/пароль Sonline хранятся в `EncryptedSharedPreferences`; при `bad-token` — авто-перелогин.

Точки расширения:

* `SonlineApi.MIN_VERSION` — обновлять при смене API.
* `SonlineApi.cleanServiceName()` — сокращает услуги до «Стрижка мужская».
* `ScheduleRepository.AUTH_ERRORS` — коды для перелогина.

---

## 5. Final API: краткая шпаргалка

* `Final Mobile` (`com.ufu.app`) — Ionic/Angular + Capacitor; исходники в `main.js.map`.
* Авторизация: HTTP Basic `base64(login:password)`, логин вида `name.surname` (не номер).
* `GET /api/ogrenci/` — студент; `GET /DersProgrami` — текущая неделя; `GET /api/ogrenciders` — курсы.
* Cookie `ASP.NET_SessionId` нужен для `/DersProgrami`; в `FinalApi` есть `MemoryCookieJar` + priming `cookie.php`.
* `/DersProgrami` отдаёт только текущую неделю → `FinalScheduleConverter` делает недельный шаблон.
* Слоты по 45 минут, зазор 5 минут → слияние в блоки.
* `title` до `Section` = код курса; имя — из `ogrenciders`; аудитория — последнее слово `loc`; преподаватель — `notes`.
* Пароль Final сохраняется в `SecurePrefs` (для фоновой проверки Оценок; с кнопкой очистки/выхода в Настройках); загрузка расписания — вручную.

Ограничения/что дальше:

* экзамены отдельно: `https://www.final.edu.tr/sinavlist2.php?no=<номер>` (HTML), не интегрировано;
* даты семестра редактируются в приложении, по умолчанию `today−11 недель → today+9 недель`;
* праздники/переносы/экзаменационные недели пока не учитываются — можно добавить `exceptions`/`holidays` в JSON;
* если API начнёт отдавать весь семестр — конвертер можно упростить.

---

## 6. Учебный JSON

`filesDir/study_schedule.json`, формат:

```json
{
  "timezone": "Europe/Bucharest",
  "semesterStart": "2026-09-14",
  "semesterEnd": "2027-02-07",
  "parityAnchor": "2026-09-14",
  "lessons": [
    {"weekday": 1, "start": "08:30", "end": "10:55", "title": "CS101 INTRO TO CS", "room": "A-201", "teacher": "...", "parity": "all"}
  ],
  "exceptions": [],
  "holidays": []
}
```

Final-импорт перезаписывает файл. Импорт/экспорт/сброс в приложении остаются.

---

## 7. Виджет: состояние и ограничения

* **Размеры (v2.0.4).** `sizeMode = SizeMode.Exact`: композиция получает реальную площадь карточки в `LocalSize`. `SizeMode.Responsive` с лестницей из 17 размеров Glance разворачивал в layout на каждый размер и валил обновление — лаунчер показывал «Невозможно показать контент». Точный размер + один layout решают и геометрию, и стабильность.
* **Компактная карточка (v2.0.5).** Всё, что уже 210 dp по ширине или ниже 92 dp, рисует `CompactCard`: `точка · время начала · отсчёт` и название в 1–3 строки (13 → 17 sp), без времени конца и без имени клиента; на высоте ≥ 100 dp заголовок центрируется. Один макет на `1×2`, `1×3`, `1×4` и короткие широкие плитки.
* `4×2` — асимметричный сплит: слева семантическая карточка `Hero` (с прогрессом), справа до 3 следующих событий в «Далее».
* `4×3…4×6` — шапка + тело режима; нижний `Footer` убран, тап по шапке или любому событию открывает `MainActivity`.
* **Бюджет строк (v2.0.1–2.0.2).** Все высоты блоков — в `widget/WidgetBudget.kt` (`bodyHeight`, `heroHeight`, `rowCapacity`, `weekRows`, `rowPaddingBonus`). «Ещё N →» печатается только если строка влезает поверх событий; остаток высоты распределяется между строками, а не остаётся дырой внизу.
* Режимы:
  * `TODAY` (`День`) — `Hero` (с `LinearProgressIndicator`, если идёт сейчас) + одноуровневые слоты; приоритет у предстоящих, при наличии места добавляется 1 последнее прошедшее (`прошло`) и добираются события «Завтра»;
  * `WEEK` (`Нед`) — 7 дней с выделением «Сегодня», ведущим событием, диапазоном дня (`08:30 – 18:00`), счётчиком и **30-слотовой полоской занятости** (`08:00–23:00`, `3 × 10` слотов в рамках 10-child лимита Glance-контейнеров).
* Переключение — **сегментированный переключатель из двух кнопок** (`День | Нед`) в шапке; каждый сегмент — свой PendingIntent на `WidgetModeActivity`.
* Тап по сегменту открывает **прозрачную `WidgetModeActivity`**, а не `ActionCallback`-broadcast: на ColorOS процесс с одним виджетом замораживается, и broadcast-клик доставляется через минуты. Введено в v1.3.
* **Главное про Glance (v1.4).** `provideGlance` вызывается один раз на *сессию* виджета, а `update()`/`updateAll()` не перезапускают его: они перечитывают Glance-state и перекомпоновывают закэшированную content-лямбду. Поэтому все динамические данные (`snapshot_json`, `mode`, `show_clients`, `revision`) складываются в `WidgetState` и читаются **внутри** `provideContent { }`.
* Id виджетов берутся напрямую из `AppWidgetManager.getAppWidgetIds`, а не из `updateAll`.
* `MainActivity.onResume` тоже публикует state — открытие приложения синхронизирует виджет.
* **Синхронный Day/Night (v2.0).** Вместо `isNight(context)` используется `androidx.glance.color.ColorProvider(day, night)` для всех цветов и `drawable` / `drawable-night` (`widget_glass`, `widget_hero*`, `widget_mode_track`), поэтому лаунчер всегда резолвит тему текста и фона синхронно.
* Настоящего blur/refraction нет: Glance/RemoteViews не умеют размывать обои. Стекло — градиент (~86–92% днём, ~65–72% дымчатое ночью), кромка `1dp`, скругления `28dp` / `18dp`.
* Прокрутки нет: лишние строки → «Ещё N →» (открывает приложение).
* Имена клиентов на виджете управляются тумблером «Показывать имена клиентов в виджете» в настройках (по умолчанию включено).
* Отменённые записи (`25`/`30`) приглушаются и помечаются «отмена»; остальные статусы Sonline текстом в виджете не выводятся (доступны в приложении).
* **Ошибка композиции (v2.0.4).** `GlanceAppWidget(R.layout.widget_error)` — если Glance не смог собрать виджет, показывается своя карточка «Расписание: не удалось обновить виджет» вместо системного «Невозможно показать контент». Это и UX, и диагностика: своя карточка = упала композиция, системная = проблема RemoteViews/лаунчера.

---

## 8. Сборка и окружение

Windows, рабочая папка:

```
<repo-root>
```

* JDK: JDK 21 (например, Eclipse Adoptium `jdk-21`)
* Android SDK: `%LOCALAPPDATA%\Android\Sdk`
  * platform 35, build-tools 35.0.0 (34.0.0 подтянулся автоматически)
* Gradle: 8.9 (`gradle/wrapper/gradle-wrapper.properties` → `https://services.gradle.org/distributions/gradle-8.9-bin.zip`)
* `local.properties` указывает на локальный SDK (в `.gitignore`).

Команды:

```powershell
$env:JAVA_HOME = '<path-to-jdk-21>'
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

APK: `app\build\outputs\apk\debug\app-debug.apk`.

Установка: перекинуть APK на телефон и нажать; ADB не обязателен. `versionCode 14` (`2.2.0`) обновляет поставленные ранее `1.0`–`2.1.0` без потери данных.

Git: основная ветка `main` (теги `v1.2`, `v1.3`, `v1.4`, `v2.0`, `v2.0.7`, `v2.1.0`, `v2.2.0`) + ветка редизайна `redesign/glass`. Каталоги `analysis/`, `tools/gradle-*`, `tools/jadx*`, `probe_out/`, `final_probe_out/`, `FIU app SRC/`, `*.log` — в `.gitignore`, в истории их нет.

### Инструменты анализа (в `tools/`, `analysis/`)

* `tools/jadx-cli` — JADX 1.5.7.
* `tools/gradle-8.9`.
* WSL Ubuntu + blutter + собранный Dart VM 3.11 — `analysis/blutter_out`.
* `analysis/jadx_out` — декомпиляция Sonline APK.
* `analysis/arm64` — `libapp.so`/`libflutter.so`.
* `analysis/final_base` — распакованный Final Mobile (web assets, source maps).

Всё это в `.gitignore` (кроме кода), можно удалить для экономии места.

---

## 9. Секреты и безопасность

* `probe_out/<timestamp>/login.json` содержит **токен Sonline**. Папка в `.gitignore`; перед передачей проекта/скриншотами удалить `probe_out`.
* Пароли и токены Sonline и Final хранятся в `EncryptedSharedPreferences` (Android Keystore). Если Keystore недоступен, `SecurePrefs` падает в обычный private prefs — это осознанный fallback, чтобы приложение не падало.
* APK debug-подписан, только для личной установки.
* Проект неофициальный; не распространяйте сторонние APK и личные данные.

---

## 10. Известные проблемы и следующие шаги

### Технический долг: текущее состояние

Триаж всех найденных багов и точек роста — [future-work.md](future-work.md). Важное для планирования:

* **Раздел 1 (🔴)** — закрыт (плюс шов `mergeWeek` из 3.1 и фильтр `recentPast` из 2.9): рабочие записи сохраняются из кэша при сбое сети и после полуночи; работает будильник полночи `AlarmManager.setAndAllowWhileIdle` и локальный `publish()` в `TimeChangeReceiver` до сети; `canceled`-исключения отменяют регулярные пары по `date` + `start` (или весь день при пустом `start`); отменённые записи не занимают `Hero`; `JSONObject.text` и `TimeUtils.normalizeHhmm` защищают от `"null"` и `"9:00"`. На телефоне стоит прогнать чек-лист из раздела 5 [future-work.md](future-work.md).
* **Раздел 2 (🟡)** — полностью закрыт: выполнены все тикеты `01–07` спеки [0003-stability-notifications-sleep-grade-calc.md](specs/0003-stability-notifications-sleep-grade-calc.md) (CI, фиксы стабильности, `BackgroundSyncCoordinator`, уведомления об изменениях рабочих Записей, выход на работу, плавающее вечернее превью/сон и калькулятор баллов по курсу FIU). Осталось прогнать ручную проверку на телефоне и при желании выпустить релизный тег/версию.
* **Раздел 3 (⚪)** — рефакторинги, которые сознательно **не** делаем («объединить модуль синка» и т.п.). Если следующая сессия захочет начать с архитектуры — там ответ с обоснованием.

### Отложено: `bus-tracker`

Исследование API автобусов Final (`servis.e-final.com`): Python-пробник, детектор сближения, дизайн-заметки. Запарковано 2026-12-04 — нет ни одного замера с реального рейса (тик GPS, `Durum`, закрепление `Plaka` за линией), а фича real-time и требует другого качества данных, чем расписание. В `app/` ничего не встроено. Условия возврата — [bus-tracker/README.md](../bus-tracker/README.md).

### Дизайн (обновлено в v2.0.5)

* Базовый редизайн «Clean Frosted Glass» реализован и влит в `main` (`v2.0`); геометрия виджета доведена в `v2.0.1–2.0.5`.
* Системного blur/refraction в RemoteViews по-прежнему нет; стекло — градиент, кромка и скругления.
* **Открытые замечания из дизайн-ревью (не исправлены):**
  * ночное стекло ~70% прозрачности: на светлых обоях контраст мелкого текста падает до 2.5–4.4:1 (норма AA — 4.5). Лечится подъёмом альфы до ~0.86–0.88;
  * активный сегмент `День | Нед` в светлой теме различим на ~1.25:1 — держится только на жирности;
  * янтарный акцент работы в светлой теме: текст 4.6:1, капсула 4.2:1, полоска `#D97706` 2.9:1; в приложении — 3.2:1. Кандидат — `#92400E` / `#B45309`;
  * тап-таргеты в приложении 36–38 dp при рекомендации 44–48 dp;
  * на 4×4+ с малым числом событий остаётся воздух снизу (строки растягиваются, но не бесконечно) — кандидаты: адаптивная типографика или добор «Послезавтра».

### Final

* Экзамены (`sinavlist2.php`) не парсятся.
* Праздники/переносы/экзаменационные недели автоматически не подтягиваются (можно задавать вручную в JSON).
* Если поменялась сетка — нужна ручная перезагрузка.
* Можно добавить кнопку «Проверить вход» и сохранение только логина (логин уже сохраняется после успешного импорта).

### Sonline

* Статусы 10/15/20 не расшифрованы официально (`25`/`30` считаются отменёнными).
* Показываются только свои записи (`staff_id`); переключателя «все сотрудники» нет.
* Цена выводится в приложении, но намеренно не выводится в виджете.
* SMS-подтверждение входа не реализовано (в исследованной сборке его не было).
* `min-version` может устареть.

### Виджет

* В компактной карточке (`1×2`…`1×4`) и в `4×2` нет переключателя режимов (только в `4×3+` и в приложении) — осознанно.
* Нет настоящего скролла.
* Не протестировано на сторонних лаунчерах кроме ColorOS.
* `SizeMode.Exact` требует API 31+ для настоящей точности; на Android 8–11 Glance отдаёт размеры из options (портрет/ландшафт), поведение близкое, но там не проверялось.

### Приложение (обновлено в v2.0)

* В `v2.0` добавлены вкладки «Расписание / Настройки», фильтры «Все / Учёба / Работа», тема `DayNight` и настройка показа клиентов на виджете.
* Из будущего: уведомления/напоминания о ближайшем событии, редактор исключений/праздников прямо в UI.
* Подробный список найденных скрытых багов и идей по улучшению кода на будущее — в [docs/future-work.md](future-work.md).

---

## 11. Как продолжить в новой сессии

### Что читать (и что не читать)

Минимум, чтобы начать любую задачу — четыре документа, ~15 минут:

1. **[../CONTEXT.md](../CONTEXT.md)** и **[docs/adr/](adr/0001-xml-views-with-viewmodel-no-compose.md)** — единый словарь домена и принятые архитектурные ограничения (без Room, без переписывания приложения на Compose).
2. **[future-work.md](future-work.md)** — очередь работ (раздел 2 — мелкие улучшения, раздел 3 — отказные решения и согласованный план нарезки/фич, раздел 5 — чек-лист проверки на устройстве).
3. **Этот файл** — §3 (архитектура и ключевые файлы), §7 (ограничения Glance), §8 (сборка), §10 (долг).
4. **`README.md`** — контракт с пользователем: формат `study_schedule.json`, семантика `exceptions`/`holidays`, поведение виджета.

Дальше — только под конкретную задачу:

| Задача | Читать дополнительно |
|---|---|
| Пункты из раздела 2 `future-work.md` | `data/ScheduleRepository.kt`, `MainActivity.kt`, `widget/WidgetBudget.kt`, `util/TimeUtils.kt` |
| Разметка/темы виджета | `docs/design.md`, `widget/WidgetBudget.kt` + `WidgetBudgetTest.kt` |
| Final SIS, экзамены | `docs/final-university.md`, `data/FinalApi.kt` |
| Sonline API | `docs/reverse-engineering.md`, `data/SonlineApi.kt` |
| iOS-скрипт | `ios-scriptable/README.md` + раздел 4 `future-work.md` |
| Автобусы | `bus-tracker/README.md` (статус «запарковано» и условия возврата) |

**Не читать всё сразу.** `docs/reverse-engineering.md` — разбор APK через blutter и TLS, к обычным доработкам отношения не имеет. Реверс Sonline/Final повторять не нужно, API восстановлены.

### Первое сообщение новой сессии

> Прочитай `CONTEXT.md`, `docs/adr/`, `docs/future-work.md` и `docs/HANDOFF.md`. Текущий релиз — `v2.5.0` (`versionCode 17`, 264 JVM unit-теста + 9 Python-тестов, GitHub Actions CI зелёный; спеки `0005` и `0006` полностью выполнены). В `future-work.md` §2 лежат отложенные идеи (`D9`, `Q4`, `D8`, `G10`); до открытия экзаменационной сессии Final запаркованы объединение `FinalApi`, живой источник экзаменов (тикет `06` спеки `0002`) и упрощённый радар экзаменов. Не повторяй реверс Sonline/Final — API восстановлены.

### Порядок работы

1. `git status`, затем `.\gradlew.bat testDebugUnitTest assembleDebug` (JAVA_HOME и SDK — §8): убедиться, что база зелёная.
2. По каждой правке: сначала тест (где логика чистая), потом код, потом `testDebugUnitTest`.
3. Перед правкой виджета — §7: `provideGlance` вызывается один раз на сессию, данные читаются в `provideContent`, обновляет `WidgetUpdater.publish()`, а не `update()`.
4. `future-work.md` после правки: пункт удалить, а не пометить «сделано»; если поменялось поведение — поправить `README.md`.
5. Если меняется API — прогнать `tools/*_probe.py`.

### Коммиты и версионирование

* **Формат коммитов (английский Conventional Commits):** `<type>(<scope>): <summary>` (при работе по тикетам — суффикс `[NN]`).
  * Типы: `feat`, `fix`, `refactor`, `test`, `docs`, `chore`.
  * Области: `schedule`, `settings`, `widget`, `data`, `work`, `mode`, `release`.
  * Номер версии в обычных рабочих коммитах **не пишется**.
* **Версионирование (SemVer + `versionCode` + git-теги):**
  * `PATCH` (`2.0.x`) — багфиксы и рефакторинг без новых фич; `MINOR` (`2.x.0`) — новая продуктовая фича; `MAJOR` (`x.0.0`) — ломающие изменения архитектуры/хранилища.
  * Версия поднимается отдельным релизным коммитом `chore(release): vX.Y.Z`: обновляются `versionCode` (+1) и `versionName` в `app/build.gradle.kts`, синхронизируются `README.md` и `docs/HANDOFF.md`, ставится аннотированный git-тег `vX.Y.Z`, затем `git push --follow-tags`.

### Открытые вопросы к пользователю (решено 2026-12-09)

* Приоритеты фич после подготовительного рефакторинга: экзамены Final (в общей ленте как `Экзамен`), отдельная вкладка «Оценки» (+ уведомления), расчёт «Доход» за месяц (по умолчанию 40% от оплаченных неотменённых записей со скидкой, раздельно Факт/Прогноз).
* Нужен ли режим «все сотрудники» в Sonline или достаточно только своих записей? (Пока только свои.)

### Полезные проверки

```powershell
# Sonline
python tools\sonline_probe.py --login <login> --only-mine

# Final
python tools\final_probe.py --student <login>
```

---

## 12. Журнал решений

* Учёба и работа — **одним списком** с цветовыми акцентами; отдельные расписания отклонены.
* Final — **снимок недели → шаблон на семестр**, без фоновой авторизации.
* Sonline — фоновое обновление 15/30/60/120 минут, только свои записи.
* Стекло — имитация, потому что RemoteViews не умеют backdrop blur.
* Прокрутка — «Ещё N →», потому что Glance не поддерживает scrollable list.
* Режимы виджета — три отдельных сегмента (`День | 2 дня | Нед`) с разными Intent data, а не кнопка-цикл (v1.2).
* Тап обрабатывает прозрачная `WidgetModeActivity`, а не broadcast (v1.3): ColorOS замораживает процесс с одним виджетом.
* Данные виджета живут в Glance-state и читаются внутри композиции (v1.4): композиция кэшируется на сессию, `update()` её не перезапускает.
* `snapshotForToday()` всегда пересобирает неделю учёбы, чтобы старый кэш не ломал «Неделю».
* **Нативный Day/Night виджета (v2.0):** `ColorProvider(day, night)` вместо `isNight(context)`, чтобы лаунчер синхронно обновлял текст и фоны при смене темы системы.
* **Панели виджета (v2.0):** убран `Footer`, одноуровневые слоты вместо двухэтажного времени (плюс 1 последнее прошедшее при наличии места), `LinearProgressIndicator` в `Hero`, 30-слотовые полоски занятости в «Неделе» (`3 × 10` в лимите 10 детей Glance).
* **Приложение (v2.0):** экран расписания с фильтрами вынесен на первую вкладку, настройки убраны во вторую; имена клиентов на виджете сделаны опциональными (`show_clients_in_widget`).
* **Бюджет строк виджета (v2.0.1–2.0.2):** `LocalSize` под `SizeMode.Responsive` — это *округлённый* кандидат, а не реальная высота; на лестнице `60/110/180/250/320/390` виджет 4×3 (≈224 dp) считался как 180 dp, терял строку и печатал «Ещё 1 →» при пустой половине карточки. Все высоты блоков вынесены в `widget/WidgetBudget.kt` (`bodyHeight`, `heroHeight`, `twoDayLayout`, `weekRows`, `rowPaddingBonus`), остаток высоты уходит в отступы строк, а «Ещё N →» печатается только если строка влезает поверх событий.
* **SizeMode.Exact (v2.0.4):** вместо `SizeMode.Responsive` с лестницей из 17 размеров — один layout и точный `LocalSize`. У Responsive Glance собирает отдельный layout под каждый размер из набора, и раздутый набор ломал обновление на устройстве. Плюс `errorUiLayout` (`res/layout/widget_error.xml`), чтобы при сбое композиции показывать свою карточку, а не «Невозможно показать контент» от лаунчера.
* **Компактная карточка (v2.0.5):** все малые размеры (`1×2`, `1×3`, `1×4` и короткие широкие плитки) рисуются одной `CompactCard`: `точка · время начала · отсчёт` и название в 1–3 строки (13→17sp), без времени конца и без имени клиента; на высоте ≥ 100dp заголовок центрируется. Раньше `1×2` укладывал всё в одну строку и резал название до «Ст…», а `1×3`/`1×4` дорисовывали день/место и список «Далее» — пользователь это забраковал.
* **Архитектурные решения и рефакторинг (2026-12-09):** остаёмся на XML Views + `ViewModel` без Compose в приложении ([ADR-0001](adr/0001-xml-views-with-viewmodel-no-compose.md)) и без Room ([ADR-0002](adr/0002-json-and-prefs-without-room.md)). Подготовительный рефакторинг по спеке [0001-architecture-cleanup.md](specs/0001-architecture-cleanup.md) завершён (тикеты 01–05): удалён режим `TWO_DAYS` (`День` показывает «Сегодня» + «Завтра»), `TimetableWidget` разбит на тематические файлы, `FinalApi` убран из UI, `StudySource`/`SonlineWorkSource` изолированы от `ScheduleRepository`, обе вкладки вынесены в `ScheduleScreen`/`ScheduleViewModel` и `SettingsScreen`/`SettingsViewModel` с JVM-тестами, а `MainActivity` сведена к тонкой оболочке.
* **Релиз v2.1.0 (2026-12-10):** выполнены тикеты `01–05` спеки [0002-exams-grades-income.md](specs/0002-exams-grades-income.md) — нижняя 4-вкладочная навигация, вкладка «Оценки» с уведомлениями и хранением доступа Final в `SecurePrefs`, вкладка «Доход» с периодами `2 нед`/`Месяц` (Факт/Прогноз по `discount_price`, кэш `income_history.json`) и раздел «Экзамены» (`exams.json`, скрытие регулярных занятий в день экзамена, ручной ввод и JSON-импорт, метка `Экзамен` в приложении и виджете). Тикет `06` (живой источник экзаменов Final) запаркован до сессии.
* **Релиз v2.2.0 (2026-12-19):** выполнены все тикеты `01–07` спеки [0003-stability-notifications-sleep-grade-calc.md](specs/0003-stability-notifications-sleep-grade-calc.md) + пост-ревью фиксы — GitHub Actions CI, закрытие всего пакета багов `future-work` 2.1–2.7, `BackgroundSyncCoordinator`, 3 новых вида уведомлений (дифф Записей Sonline на 7 дней, напоминание о выходе на работу за 20 мин с перерывом ≥ 1 ч и защитой от запоздалых/дублирующих алармов, плавающий вечерний превью/сон с потолком `22:00`) и калькулятор целевых баллов по курсу на официальной шкале FIU с локальной Развесовкой (включая `Locale.ROOT` и авто-снятие пометки `treatAsUngraded` при появлении реального балла из СИС).
* **Релиз v2.3.0 (2026-12-23):** выполнены все тикеты `01–04` спеки [0004-rooms-grades-cleanup-attendance.md](specs/0004-rooms-grades-cleanup-attendance.md) + [ADR-0003](adr/0003-sis-attendance-sync-and-webview-fallback.md) + пост-ревью фиксы — полировка Аудиторий (`FinalScheduleConverter.formatRoom`, защита от `null`, префикс корпуса вне основного факультета, ограничение бейджа), англификация словаря «Оценок» (`GPA`/`ECTS`/`Fall`…/`Midterm`/`Resit`) и автофильтрация пустых шаблонных слотов с сохранением совместимости Развесовок и базового снимка, а также автоматический синк Пропусков из `std18/Default.aspx` по HTTP Basic Auth с независимым кэшем (`AttendanceRepository` / `FinalAttendanceParser`) и цветовой подсветкой риска в карточках курсов.
* **Релиз v2.4.0 (2026-12-24):** выполнены все тикеты `01–07` спеки [0005-notifications-grades-income-bedtime-widget.md](specs/0005-notifications-grades-income-bedtime-widget.md) + пост-ревью фиксы — мастер-тумблер уведомлений (режим планшета) и тумблер Оценок, пуш «Пропуски в зоне риска» (`AttendanceRiskDiffDetector` + `AndroidAttendanceNotifier`), редактирование ручных Экзаменов и напоминания об Экзаменах (`AndroidExamReminderNotifier` + `ExamReminderReceiver` с поддержкой одновременных экзаменов), сводка/сортировка риска и строка цели по Развесовке на «Оценках», группировка по дням + часы/ставка/средний чек + `Δ` к прошлому периоду (`fetchedRanges`) в «Доходе», дневной Доход и словарь `занятия · записи` в шапке «Расписания», время отбоя `Отбой ~HH:mm` в вечернем виджете `4×3+` и разведённые ID всех 6 каналов уведомлений (`NotificationIdsTest`).
* **Релиз v2.5.0 (2026-12-25):** выполнены все тикеты `01–06` спеки [0006-interactive-schedule-and-privacy.md](specs/0006-interactive-schedule-and-privacy.md) + пост-ревью фиксы — `fullComment`/`clientPhone` в `SonlineApi`, единый `CourseMatcher` и бейджи риска Пропусков на карточках Занятий, `EventDetailsBottomSheet` для Записи/Занятия/Экзамена, быстрые Исключения расписания (`exceptions`/`holidays`, сохранение правок в `StudyScheduleRepository.syncFromFinal` и корректное разведение одноимённых Занятий в один день, термин в `CONTEXT.md`), режим приватности (`••• €`), `SwipeRefreshLayout` + независимый cooldown авто-синк для Sonline и Final-only, живой прогресс-бар с минутным тиком/видимостно-защищённым авто-скроллом и баннер конца семестра.
