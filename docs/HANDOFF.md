# HANDOFF: состояние проекта «Расписание»

Документ для новой сессии ИИ-агента. Здесь всё, что уже сделано, где лежит, что проверено и что осталось. Секретов (паролей/токенов) здесь нет.

Дата среза: 2026-12-03, вечер. Версия APK: **1.4** (`versionCode 5`). Репозиторий git инициализирован, теги `v1.2`, `v1.3`, `v1.4`.

---

## 1. Коротко

Работает Android-приложение с домашним виджетом, который объединяет:

* **учёбу Final University** — загружается один раз с `sis.final.edu.tr` (Basic Auth) и превращается в недельный шаблон на семестр;
* **записи Sonline Pro** — тянутся из внутреннего API `api.sonline.su/v3` (токен, фоновое обновление).

Виджет: Jetpack Glance, размеры 1×2 и 4×N, режимы «Сегодня / 2 дня / Неделя», светлая/тёмная тема, имитация liquid glass.

Пользователь подтвердил: **v1.1 работает** — расписание Final загружается. До этого он по ошибке ставил предыдущую сборку.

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

* Режимы переключаются: `Сегодня ›` → `2 дня ›` → `Неделя ›` → `Сегодня ›`.
* «Неделя» больше не пропадает: `snapshotForToday()` всегда пересобирает 7 дней из локального JSON.
* Раньше баг был из-за старого кэша без поля `week` и одного переиспользуемого action; исправлено.

### Сборка/тесты

* `assembleDebug` — успешно.
* `testDebugUnitTest` — успешно (тест `FinalScheduleConverterTest`: слияние слотов, 5-минутные зазоры, разные курсы).
* APK: `app/build/outputs/apk/debug/app-debug.apk`, debug-подпись, ~11 МБ.

---

## 3. Архитектура

```
MainActivity
  ├─ Sonline: логин, салон, интервал, «Обновить сейчас»
  ├─ Final: логин/пароль, даты семестра, «Загрузить расписание»
  ├─ Учебный JSON: импорт/экспорт/сброс
  └─ Превью дня + выбор режима виджета

ScheduleRepository
  ├─ StudyScheduleRepository (локальный study_schedule.json)
  ├─ SonlineApi (login/places/global/timeline)
  ├─ слияние учёбы и работы, кэш WidgetSnapshot
  └─ snapshotForToday(): всегда пересобирает неделю учёбы + работа из кэша

TimetableWidget (Glance)
  ├─ CompactContent: 1×2 / 4×2
  └─ FullContent: 4×3…4×6, режимы Today / TwoDays / Week

RefreshWorker / RefreshScheduler (WorkManager)
TimeChangeReceiver (дата/время/пояс/загрузка)
```

### Ключевые файлы

| Файл | Что делает |
|---|---|
| `app/src/main/java/com/makar1/timetable/MainActivity.kt` | весь UI настроек, Sonline-логин, Final-загрузка, превью |
| `data/SonlineApi.kt` | клиент Sonline, парсинг `timeline_get_day_data` |
| `data/FinalApi.kt` | Basic Auth, cookie jar, `/api/ogrenci/`, `/DersProgrami`, `/api/ogrenciders` |
| `data/FinalApi.kt` (`FinalScheduleConverter`) | слияние слотов → `StudySchedule` |
| `data/ScheduleRepository.kt` | слияние, кэш, `snapshotForToday()` |
| `data/StudyScheduleRepository.kt` | чтение/запись `study_schedule.json` |
| `data/Models.kt` | `ScheduleEvent`, `WidgetSnapshot`, `DayEvents`, `StudySchedule` |
| `data/Prefs.kt` | `AppPrefs` + `SecurePrefs` |
| `widget/TimetableWidget.kt` | Glance-виджет, палитра, режимы, actions |
| `work/*` | WorkManager и реакция на смену времени |
| `app/src/main/assets/study_schedule.json` | пример учебного расписания |
| `tools/sonline_probe.py` | пробник Sonline |
| `tools/final_probe.py` | пробник Final |
| `docs/reverse-engineering.md` | разбор Sonline APK, blutter, TLS |
| `docs/final-university.md` | разбор Final Mobile и API |
| `docs/design.md` | дизайн-решения виджета |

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

* 1×2 / 4×2 — компактная карточка; при высоте < 92dp — одна строка.
* 4×3…4×6 — header + hero + строки; число строк зависит от высоты.
* Режимы:
  * `TODAY` — hero + остаток дня;
  * `TWO_DAYS` — две секции;
  * `WEEK` — 7 строк-сводок.
* Переключение — **сегментированный переключатель из трёх кнопок** (`Сегодня | 2 дня | Неделя`) в шапке; активный сегмент залит, каждый сегмент — свой PendingIntent. Раньше была одна кнопка-цикл «`текущий режим` ›»: было непонятно, какой режим включён и что сделает тап, а быстрые повторные тапы попадали в устаревший action. Цикл убран в v1.2.
* Тап по сегменту открывает **прозрачную `WidgetModeActivity`**, а не `ActionCallback`-broadcast: на ColorOS процесс, у которого есть только виджет, замораживается, и broadcast-клик доставляется через минуты. Старт активити — пользовательское foreground-действие, его система не откладывает. Активити без окна и анимаций: пишет режим в prefs, публикует данные и сразу `finish()`. Введено в v1.3.
* **Главное про Glance (v1.4).** `provideGlance` вызывается один раз на *сессию* виджета, а `update()`/`updateAll()` не перезапускают его: они только перечитывают Glance-state (`AppWidgetSession.UpdateGlanceState`) и перекомпоновывают **закэшированную** content-лямбду. Поэтому всё, что прочитано до `provideContent { }` (режим, снимок, тема), замирает на всю сессию — именно поэтому переключение режима и фоновые обновления «доезжали» через минуты, когда сессия умирала. Разбор в `AppWidgetSession.processEvent` / `GlanceAppWidget.update` (декомпилировано jadx из `glance-appwidget-1.1.1`).
* Решение: данные складываются в Glance-state (`updateAppWidgetState`: ключи `snapshot_json`, `mode`, `revision`) и читаются **внутри** `provideContent`; `WidgetUpdater.publish()` пишет state и дёргает `update()` для каждого id виджета. `revision` гарантирует, что state изменился, — иначе Glance не перекомпонует. См. `widget/WidgetState.kt`.
* Id виджетов берутся напрямую из `AppWidgetManager.getAppWidgetIds`, а не из `updateAll` (тот ходит через DataStore-маппинг Glance receiver→provider, лишняя точка отказа).
* `MainActivity.onResume` тоже публикует — открытие приложения синхронизирует виджет.
* Светлая/тёмная тема — от `uiMode`; фон — `widget_glass.xml` + `drawable-night`.
* Настоящего blur/refraction нет: Glance/RemoteViews не умеют размывать обои. Стекло — градиент, кромка, скругления.
* Прокрутки нет: лишние строки → «ещё N →» (открывает приложение).
* Имена клиентов на виджет не выводятся; работа показывается услугой, клиент — в приложении.
* Статусы Sonline текстом не показываются; отменённые — серые.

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

Установка: перекинуть APK на телефон и нажать; ADB не обязателен. `versionCode 4` обновляет поставленные ранее 1.0–1.2.

Git: репозиторий инициализирован 2026-12-03, одна ветка `main`. Тег `v1.2` — сегментированный переключатель, `v1.3` — тап через прозрачную активити, `v1.4` — данные виджета в Glance-state. Каталоги `analysis/`, `tools/gradle-*`, `tools/jadx*`, `probe_out/`, `final_probe_out/`, `*.log` — в `.gitignore`, в истории их нет.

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

### Дизайн

* Пользователь принял текущий вариант «с этим можно работать», но полировка отложена.
* Хочется ближе к ColorOS 17 liquid glass; сейчас это имитация без реального blur.
* Возможные улучшения: плотность стекла, настройка прозрачности, более точные отступы на 4×3, анимации (ограничены Glance).

### Final

* Экзамены (`sinavlist2.php`) не парсятся.
* Праздники/переносы/экзаменационные недели не учитываются.
* Если поменялась сетка — нужна ручная перезагрузка.
* Сессия: Basic Auth на каждый запрос; cookie jar/priming уже есть.
* Можно добавить кнопку «Проверить вход» и сохранение только логина.

### Sonline

* Статусы 10/15/20 не расшифрованы официально; в виджете не показываются.
* Показываются только свои записи (`staff_id`); переключателя «все сотрудники» нет.
* Цена не выводится в виджете.
* SMS-подтверждение входа не реализовано (в исследованной сборке его не было).
* `min-version` может устареть.

### Виджет

* В компактном режиме нет переключателя режимов (только в приложении) — осознанно.
* Нет настоящего скролла.
* Нет настройки «скрыть имена/цены» (имён и так нет).
* Не протестировано на всех лаунчерах/размерах; проверено на ColorOS 4×6.

### Приложение

* UI приложения — светлая тема, карточки-стекло; можно доделать под ColorOS.
* Нет экрана выбора «только учёба / только работа».
* Нет уведомлений о ближайшем событии.

---

## 11. Как продолжить в новой сессии

Первое сообщение новой сессии можно начать так:

> Прочитай `docs/HANDOFF.md`, `README.md` и `docs/final-university.md`. Не повторяй реверс Sonline/Final — API уже восстановлены. Проект — Android-виджет расписания, v1.1 работает. Сейчас нужно: <задача>.

1. Прочитать этот файл, `README.md`, `docs/final-university.md`, `docs/reverse-engineering.md`.
2. Не повторять реверс Sonline/Final — API уже восстановлены.
3. Проверить состояние: `git status`, `.\gradlew.bat assembleDebug`, APK v1.1.
4. Уточнить у пользователя, что полировать: дизайн виджета, Final-экзамены, Sonline-статусы, UI приложения.
5. Если меняется API — обновить константы/парсеры и прогнать `tools/*_probe.py`.

### Открытые вопросы к пользователю

* Что важнее следующим: полировка дизайна, экзамены Final, статусы/цена Sonline или UI приложения?
* Нужен ли режим «все сотрудники» в Sonline или только свои записи?
* Нужно ли хранить логин Final (без пароля), чтобы не вводить каждый раз?
* Нужны ли исключения/праздники для семестра вручную или ждать API?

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
* Прокрутка — «ещё N →», потому что Glance не поддерживает scrollable list.
* Режимы виджета — три отдельных action-класса, чтобы не залипало.
* Режимы виджета — три отдельных сегмента, а не кнопка-цикл (v1.2).
* Тап обрабатывает активити, а не broadcast (v1.3): ColorOS замораживает процесс с одним виджетом.
* Данные виджета живут в Glance-state и читаются внутри композиции (v1.4): композиция кэшируется на сессию, `update()` её не перезапускает.
* `snapshotForToday()` всегда пересобирает неделю учёбы, чтобы старый кэш не ломал «Неделю».
