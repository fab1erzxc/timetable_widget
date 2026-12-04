# HANDOFF: состояние проекта «Расписание»

Документ для новой сессии ИИ-агента. Здесь всё, что уже сделано, где лежит, что проверено и что осталось. Секретов (паролей/токенов) здесь нет.

Дата среза: 2026-12-04, вечер. Версия APK: **2.0** (`versionCode 6`). Репозиторий git: основная ветка `main` (теги `v1.2`, `v1.3`, `v1.4`, `v2.0`) + ветка редизайна `redesign/glass`.

---

## 1. Коротко

Работает Android-приложение с домашним виджетом, который объединяет:

* **учёбу Final University** — загружается один раз с `sis.final.edu.tr` (Basic Auth) и превращается в недельный шаблон на семестр;
* **записи Sonline Pro** — тянутся из внутреннего API `api.sonline.su/v3` (токен, фоновое обновление).

Виджет и приложение обновлены в **v2.0 («Clean Frosted Glass»)**:

* **Виджет (Jetpack Glance):** размеры `1×2`, `4×2` (асимметричный сплит) и `4×3…4×6`, режимы «День / 2 дня / Неделя», нативный `ColorProvider(day, night)`, семантический `Hero` с прогресс-баром текущего события, одноуровневые слоты (плюс 1 последнее прошедшее при наличии места), 30-слотовые полоски занятости недели (`08:00–23:00`).
* **Приложение (`MainActivity`):** две вкладки («Расписание» + «Настройки»), фильтры «Все / Учёба / Работа», отображение клиентов и цен, выбор дат Final через `MaterialDatePicker`, полная светлая/тёмная тема Material 3 `DayNight`.

Пользователь подтвердил: **v2.0 (Clean Frosted Glass)** одобрен и влит в `main`.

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

---

## 2. Что проверено вживую

### Sonline Pro

* Вход по логину/паролю мастера работает.
* Аккаунт: мастер, `staff_id` из профиля (`user.staff_id`), выбор салона по `place_id`.
* `/v3/timeline_get_day_data` отдаёт записи **всех** сотрудников; для пользователя фильтруем по `staff_id`.
* Проверена загрузка живых записей (время, клиент, услуга, статус `10`).
* Публичного API у Sonline нет; всё восстановлено из Flutter-сборки через blutter.

### Final University

* Вход `name.surname` + пароль работает через `GET https://sis.final.edu.tr/api/ogrenci/` (HTTP Basic).
* `/DersProgrami` отдаёт **23 слота за текущую неделю** (30.11–04.12.2026).
* После слияния 45-минутных слотов — **10 занятий**.
* `/api/ogrenciders` отдаёт названия курсов (16 записей, есть дубли).
* В v1.1 добавлены cookie jar и priming `cookie.php`: до этого `/DersProgrami` мог отвечать `Hata oluştu`, потому что OkHttp не сохранял `ASP.NET_SessionId` между запросами.
* Приложение v1.1 успешно загрузило расписание (подтверждено пользователем).

### Виджет

* Режимы переключаются сегментами `День | 2 дня | Нед` через `WidgetModeActivity`; данные и флаг `show_clients` лежат в `WidgetState`.
* «Неделя» всегда пересобирается из локального JSON в `snapshotForToday()` и показывает 30-слотовые полоски занятости (`08:00–23:00`).
* Светлая и тёмная темы резолвятся лаунчером синхронно через `androidx.glance.color.ColorProvider(day, night)` и `drawable-night`.

### Сборка/тесты

* `assembleDebug` — успешно.
* `testDebugUnitTest` — успешно: **7 unit-тестов** (`FinalScheduleConverterTest`: 2 теста на слияние слотов; `EventFormatTest`: 5 тестов на форматирование курсов Final, отсчёт/прогресс, диапазон дня, фильтр с 1 прошедшим, 30-слотовую шкалу недели).
* APK: `app/build/outputs/apk/debug/app-debug.apk`, debug-подпись, ~11 МБ (`v2.0`, `versionCode 6`).

---

## 3. Архитектура

```
MainActivity (DayNight Material 3)
  ├─ Вкладка «Расписание»: День / 2 дня / Неделя, фильтр Все / Учёба / Работа, карточки с клиентами и ценами
  └─ Вкладка «Настройки»:
       ├─ Виджет и обновление: режим, интервал (15/30/60/120 м), тумблер имён клиентов
       ├─ Sonline: логин/выход, скрытие формы после входа, выбор салона
       ├─ Final: логин/пароль, MaterialDatePicker для дат семестра, «Загрузить расписание»
       └─ Учебный JSON: импорт / экспорт / сброс

ScheduleRepository
  ├─ StudyScheduleRepository (локальный study_schedule.json)
  ├─ SonlineApi (login/places/global/timeline)
  ├─ слияние учёбы и работы, кэш WidgetSnapshot
  └─ snapshotForToday(): всегда пересобирает неделю учёбы + работа из кэша

TimetableWidget (Glance)
  ├─ Compact1x2: 1×2 (плитка ближайшего события)
  ├─ Wide4x2: 4×2 (асимметричный сплит: Hero слева + «Далее» справа)
  └─ FullContent: 4×3…4×6, режимы Today / TwoDays / Week (полоски занятости)

RefreshWorker / RefreshScheduler (WorkManager)
TimeChangeReceiver (дата/время/пояс/загрузка)
```

### Ключевые файлы

| Файл | Что делает |
|---|---|
| `app/src/main/java/com/makar1/timetable/MainActivity.kt` | UI вкладок «Расписание / Настройки», Sonline-логин, Final-загрузка, MaterialDatePicker |
| `data/SonlineApi.kt` | клиент Sonline, парсинг `timeline_get_day_data` |
| `data/FinalApi.kt` | Basic Auth, cookie jar, `/api/ogrenci/`, `/DersProgrami`, `/api/ogrenciders` |
| `data/FinalApi.kt` (`FinalScheduleConverter`) | слияние слотов → `StudySchedule` |
| `data/ScheduleRepository.kt` | слияние, кэш, `snapshotForToday()` |
| `data/StudyScheduleRepository.kt` | чтение/запись `study_schedule.json` |
| `data/Models.kt` | `ScheduleEvent`, `WidgetSnapshot`, `DayEvents`, `StudySchedule` |
| `data/Prefs.kt` | `AppPrefs` + `SecurePrefs` |
| `util/EventFormat.kt` | форматирование названий курсов, отсчёт/прогресс, фильтр с 1 прошедшим, шкала недели |
| `util/TimeUtils.kt` | парсинг дат и расчёт номера недели |
| `widget/TimetableWidget.kt` | Glance-виджет, `WidgetPalette`, `1×2` / `4×2` / `4×N`, полоски недели |
| `widget/WidgetState.kt` | хранение снимка, режима, `show_clients` и `revision` в Glance-state |
| `widget/WidgetModeActivity.kt` | прозрачная активити для мгновенного переключения режимов |
| `work/*` | WorkManager и реакция на смену времени |
| `app/src/main/assets/study_schedule.json` | пример учебного расписания |
| `app/src/test/java/com/makar1/timetable/data/FinalScheduleConverterTest.kt` | тесты слияния слотов Final |
| `app/src/test/java/com/makar1/timetable/util/EventFormatTest.kt` | тесты форматирования и шкалы недели |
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
* Пароль Final **не сохраняется**; загрузка вручную.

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

* `1×2` — компактная плитка ближайшего события; при высоте `< 92dp` — одна строка.
* `4×2` — асимметричный сплит: слева семантическая карточка `Hero` (с прогрессом), справа до 3 следующих событий в «Далее».
* `4×3…4×6` — шапка + тело режима; нижний `Footer` убран, тап по шапке или любому событию открывает `MainActivity`.
* Режимы:
  * `TODAY` (`День`) — `Hero` (с `LinearProgressIndicator`, если идёт сейчас) + одноуровневые слоты; приоритет у предстоящих, при наличии места добавляется 1 последнее прошедшее (`прошло`);
  * `TWO_DAYS` (`2 дня`) — динамическое распределение бюджета строк между «Сегодня» (включая до 1 прошедшего при наличии места) и «Завтра»;
  * `WEEK` (`Нед`) — 7 дней с выделением «Сегодня», ведущим событием, диапазоном дня (`08:30 – 18:00`), счётчиком и **30-слотовой полоской занятости** (`08:00–23:00`, `3 × 10` слотов в рамках 10-child лимита Glance-контейнеров).
* Переключение — **сегментированный переключатель из трёх кнопок** (`День | 2 дня | Нед`) в шапке; каждый сегмент — свой PendingIntent на `WidgetModeActivity`.
* Тап по сегменту открывает **прозрачную `WidgetModeActivity`**, а не `ActionCallback`-broadcast: на ColorOS процесс с одним виджетом замораживается, и broadcast-клик доставляется через минуты. Введено в v1.3.
* **Главное про Glance (v1.4).** `provideGlance` вызывается один раз на *сессию* виджета, а `update()`/`updateAll()` не перезапускают его: они перечитывают Glance-state и перекомпоновывают закэшированную content-лямбду. Поэтому все динамические данные (`snapshot_json`, `mode`, `show_clients`, `revision`) складываются в `WidgetState` и читаются **внутри** `provideContent { }`.
* Id виджетов берутся напрямую из `AppWidgetManager.getAppWidgetIds`, а не из `updateAll`.
* `MainActivity.onResume` тоже публикует state — открытие приложения синхронизирует виджет.
* **Синхронный Day/Night (v2.0).** Вместо `isNight(context)` используется `androidx.glance.color.ColorProvider(day, night)` для всех цветов и `drawable` / `drawable-night` (`widget_glass`, `widget_hero*`, `widget_mode_track`), поэтому лаунчер всегда резолвит тему текста и фона синхронно.
* Настоящего blur/refraction нет: Glance/RemoteViews не умеют размывать обои. Стекло — градиент (~86–92% днём, ~65–72% дымчатое ночью), кромка `1dp`, скругления `28dp` / `18dp`.
* Прокрутки нет: лишние строки → «Ещё N →» (открывает приложение).
* Имена клиентов на виджете управляются тумблером «Показывать имена клиентов в виджете» в настройках (по умолчанию включено).
* Отменённые записи (`25`/`30`) приглушаются и помечаются «отмена»; остальные статусы Sonline текстом в виджете не выводятся (доступны в приложении).

---

## 8. Сборка и окружение

Windows, рабочая папка:

```
<repo-root>
```

* JDK: `<path-to-jdk-21>`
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

Установка: перекинуть APK на телефон и нажать; ADB не обязателен. `versionCode 6` (`2.0`) обновляет поставленные ранее `1.0`–`1.4` без потери данных.

Git: основная ветка `main` (теги `v1.2`, `v1.3`, `v1.4`, `v2.0`) + ветка редизайна `redesign/glass`. Каталоги `analysis/`, `tools/gradle-*`, `tools/jadx*`, `probe_out/`, `final_probe_out/`, `*.log` — в `.gitignore`, в истории их нет.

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
* Пароль Sonline хранится в `EncryptedSharedPreferences` (Android Keystore). Если Keystore недоступен, `SecurePrefs` падает в обычный private prefs — это осознанный fallback, чтобы приложение не падало.
* Пароль Final **не сохраняется**.
* APK debug-подписан, только для личной установки.
* Проект неофициальный; не распространяйте сторонние APK и личные данные.

---

## 10. Известные проблемы и следующие шаги

### Дизайн (обновлено в v2.0)

* Базовый редизайн «Clean Frosted Glass» реализован и влит в `main` (`v2.0`).
* Системного blur/refraction в RemoteViews по-прежнему нет; при желании можно добавить пользовательскую настройку прозрачности стекла или точечную подгонку под нестандартные лаунчеры.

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

* В `1×2` и `4×2` нет переключателя режимов (только в `4×3+` и в приложении) — осознанно.
* Нет настоящего скролла.
* Не протестировано на сторонних лаунчерах кроме ColorOS.

### Приложение (обновлено в v2.0)

* В `v2.0` добавлены вкладки «Расписание / Настройки», фильтры «Все / Учёба / Работа», тема `DayNight` и настройка показа клиентов на виджете.
* Из будущего: уведомления/напоминания о ближайшем событии, редактор исключений/праздников прямо в UI.

---

## 11. Как продолжить в новой сессии

Первое сообщение новой сессии можно начать так:

> Прочитай `docs/HANDOFF.md`, `README.md` и `docs/final-university.md`. Не повторяй реверс Sonline/Final — API уже восстановлены. Проект — Android-виджет расписания, v2.0 работает. Сейчас нужно: <задача>.

1. Прочитать этот файл, `README.md`, `docs/design.md`, `docs/final-university.md`, `docs/reverse-engineering.md`.
2. Не повторять реверс Sonline/Final — API уже восстановлены.
3. Проверить состояние: `git status`, `.\gradlew.bat testDebugUnitTest assembleDebug`.
4. Уточнить у пользователя следующую цель: Final-экзамены, уведомления, редактор исключений в UI или точечная доводка.
5. Если меняется API — обновить константы/парсеры и прогнать `tools/*_probe.py`.

### Открытые вопросы к пользователю

* Что важнее следующим: экзамены Final, уведомления о событиях или редактор исключений/праздников в приложении?
* Нужен ли режим «все сотрудники» в Sonline или достаточно только своих записей?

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
