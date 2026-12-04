# Расписание — Android-виджет «учёба + Sonline Pro»

Кастомный домашний виджет, который объединяет:

* **учебное расписание** — локальный JSON на семестр (чётность недель, исключения, праздники); можно один раз загрузить снимок из **Final University** и дальше жить на нём;
* **рабочие записи** — клиентские визиты из CRM **Sonline Pro** (`com.sonline.pro`), получаемые через внутренний мобильный API `api.sonline.su/v3`.

Виджет показывает сегодняшние события, ближайшее из них подсвечивает, умеет обновляться по кнопке и в фоне через WorkManager.

> Это личный исследовательский проект. Публичного API у Sonline нет; используются эндпоинты, восстановленные из Android-приложения. Не публикуйте APK и не распространяйте его — это может нарушать условия использования сервиса.

![Превью виджета](design/preview.png)

## Статус

**v2.0 — рабочая.** Обновлённый дизайн «Clean Frosted Glass»: чистый интерфейс приложения (вкладки «Расписание» и «Настройки», светлая/тёмная тема Material 3 DayNight), синхронное отображение светлой и тёмной темы виджета через `ColorProvider(day, night)`, одноуровневые слоты, прогресс текущего события и полоски занятости в режиме «Неделя». Sonline-логин и записи проверены; Final-расписание загружается (подтверждено пользователем). Сборка и unit-тесты проходят.

Для продолжения в новой сессии: **[docs/HANDOFF.md](docs/HANDOFF.md)** — полное состояние, API, тулчейн, ограничения и следующие шаги.

Документация: [HANDOFF](docs/HANDOFF.md) · [Final University](docs/final-university.md) · [разбор Sonline](docs/reverse-engineering.md) · [дизайн](docs/design.md) · [индекс docs](docs/README.md).

---

## Что внутри

| Компонент | Назначение |
|---|---|
| `MainActivity` | вход в Sonline, выбор салона, загрузка Final, импорт/экспорт учебного JSON, предпросмотр дня |
| `ScheduleRepository` | слияние учёбы и рабочих записей, кэш снимка для виджета |
| `SonlineApi` | OkHttp-клиент внутреннего API: login, places, global data, timeline |
| `FinalApi` + `FinalScheduleConverter` | Basic Auth к СИС, снимок недели → недельный шаблон |
| `StudyScheduleRepository` | чтение/валидация/seed JSON из `assets` |
| `TimetableWidget` | Jetpack Glance-виджет: компактный 1×2 и большой 4×N, светлая/тёмная тема |
| `RefreshWorker` | WorkManager: периодическое обновление (15/30/60/120 мин) + ручное |
| `TimeChangeReceiver` | обновление при смене даты, времени, часового пояса и загрузке |

Требования: Android 8.0+ (minSdk 26), интернет.

---

## Сборка

```powershell
# JDK 21 и Android SDK (platform 35, build-tools 35.0.0)
$env:JAVA_HOME = '<path-to-jdk-21>'
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

APK: `app\build\outputs\apk\debug\app-debug.apk` (v2.0, `versionCode 6`).

В репозитории git есть теги `v1.2`, `v1.3`, `v1.4`, `v2.0` — можно откатиться, если потребуется.

Установка: перекинуть APK на телефон и нажать; ADB не обязателен.

`local.properties` указывает на локальный Android SDK. Gradle wrapper настроен на стандартный дистрибутив Gradle 8.9 (`gradle/wrapper/gradle-wrapper.properties`).

---

## Первый запуск

1. Откройте приложение, введите **логин и пароль Sonline Pro** (те же, что в мобильном приложении мастера).
2. Нажмите **«Войти»**. Приложение получит `token`, загрузит список салонов и выберет первый.
3. При необходимости выберите другой салон в списке — виджет пересоберётся.
4. Задайте интервал автообновления.
5. (Опционально) Загрузите расписание университета: **логин** вида `name.surname` (не номер), пароль, даты семестра → **«Загрузить расписание»**.
6. Добавьте виджет: долгое нажатие на рабочем столе → **Виджеты** → **«Расписание»**.

Кнопка **«Обновить сейчас»** в приложении запускает немедленное обновление; на самом виджете кнопки обновления нет — данные обновляет WorkManager по интервалу, а открытие приложения перерисовывает виджет.

### Университет Final

`Final Mobile` использует отдельный JSON API (`sis.final.edu.tr`), а не ExtJS-сайт:

* вход — HTTP Basic Auth (`логин` + пароль);
* `GET /DersProgrami` отдаёт **текущую неделю** (45-минутные слоты);
* приложение сливает слоты в пары (зазор ≤ 5 минут) и сохраняет **недельный шаблон** на семестр в `study_schedule.json`;
* сессия СИС требует cookie `ASP.NET_SessionId`; в `FinalApi` есть cookie jar + priming `cookie.php`;
* пароль **не сохраняется**; обновление — вручную кнопкой (сессия вуза всё равно короткая);
* даты семестра редактируются в карточке Final.

Подробности и пробник: [docs/final-university.md](docs/final-university.md), `tools/final_probe.py`.

### Виджет

* **1×2** — ближайшее событие: категория, обратный отсчёт, название, время и место.
* **4×N** (4×3…4×6) — заголовок с датой и статусом Sonline, карточка ближайшего события, список следующих, легенда «Учёба / Работа».
* Режимы: **«Сегодня»**, **«Сегодня и завтра»**, **«Неделя»**. Выбираются в приложении или в сегментированном переключателе `Сегодня | 2 дня | Неделя` в шапке виджета: активный сегмент залит. Тап открывает невидимую активити (`WidgetModeActivity`), а не broadcast: на ColorOS процесс с одним виджетом заморожен, и broadcast-клик приходит через минуты.
* Данные для отрисовки лежат в **Glance-state** (`widget/WidgetState.kt`), а не читаются из prefs/файлов в `provideGlance`: Glance держит одну композицию на сессию виджета, и `update()`/`updateAll()` её не перезапускают — читать данные нужно внутри `provideContent { }`, иначе изменения «доезжают» только после смерти сессии.
* Учёба и работа идут **одним общим списком**: синий акцент — учёба, янтарный — работа. Так видно реальную загрузку дня, а не два отдельных экрана.
* Тема (светлая/тёмная) берётся из системной.
* Настоящего blur/refraction в домашнем виджете Android нет: Glance/RemoteViews не умеют размывать обои. Стекло имитируется полупрозрачным градиентом, тонкой светлой кромкой и скруглениями; на ColorOS это выглядит близко, но не идентично системному liquid glass.
* Прокрутки в виджете тоже нет (ограничение RemoteViews). Показывается столько строк, сколько влезает, остальное — «ещё N →» с открытием приложения.

### Учебное расписание

При первом запуске в `filesDir/study_schedule.json` копируется пример из `assets`. Загрузка Final **перезаписывает** этот файл недельным шаблоном. Кнопки:

* **Импорт JSON** — выбрать свой файл (через SAF);
* **Экспорт** — сохранить текущий JSON;
* **Сброс** — вернуть пример.

Формат:

```json
{
  "timezone": "Europe/Bucharest",
  "semesterStart": "2026-09-01",
  "semesterEnd": "2026-12-27",
  "parityAnchor": "2026-09-01",
  "lessons": [
    {
      "weekday": 1,
      "start": "08:30",
      "end": "10:00",
      "title": "Математический анализ",
      "room": "312",
      "teacher": "доц. Иванова",
      "parity": "all"
    }
  ],
  "exceptions": [
    {
      "date": "2026-10-17",
      "start": "09:00",
      "end": "12:00",
      "title": "Интенсив",
      "room": "501",
      "teacher": "доц. Орлов",
      "canceled": false
    }
  ],
  "holidays": ["2026-11-04"]
}
```

* `weekday`: 1 = понедельник … 7 = воскресенье.
* `parity`: `all` | `odd` | `even`. Чётность считается от недели, в которую попадает `parityAnchor` (по умолчанию — `semesterStart`), неделя №1 — нечётная.
* `weeks`: необязательный список номеров недель; если задан, `parity` игнорируется.
* `exceptions` добавляются/отменяют занятие на конкретную дату.
* `holidays` — даты без занятий.

---

## Sonline API (восстановлено из APK 1.3.8)

База: `https://api.sonline.su/v3/`

Заголовки:

```
app: sonlinepro
min-version: 1.0.96
token: <access token>
Content-Type: application/json
```

| Метод | Путь | Параметры | Ответ |
|---|---|---|---|
| POST | `login` | `{login, password}` | `data: {id, login, name, email, token, rights, staff_id, is_master}` |
| GET | `places` | — | `data: {places: [{id, title, address, photo}]}` |
| GET | `get_global_data` | `place_id` | сотрудники, услуги, кастомные статусы, настройки |
| GET | `timeline_get_day_data` | `place_id`, `date_from`, `date_to` | `data: [ {date, time, work_status, employees: [{id, orders, times}]} ]` |
| POST | `ping` | — | проверка/продление сессии |

Запись (`order`) в `timeline_get_day_data`:

```json
{
  "id": 100000001,
  "services_order": {
    "date": "2026-12-04",
    "from_time": "17:00",
    "to_time": "18:00",
    "status": "10",
    "discount_price": "32.00"
  },
  "info": [],
  "client": {"id": 42, "name": "Клиент", "phone": "+x (xxx) xxx-xx-xx"},
  "services": [{"id": 20000001, "count": 1, "price": 32, "price_manual": 32}],
  "comment": "",
  "employees": [{"id": "100001"}]
}
```

Важно: в живом ответе `info` обычно **пустой**, а время и статус лежат в `services_order` (объект, не массив).
Коды статусов, которые встречались: `10` — будущая/активная запись, `15` — клиент пришёл/в работе, `20` — выполнена. Это наблюдение по данным, а не официальная документация; кастомные статусы салона приходят в `place.orders_custom_statuses`.

`timeline_get_day_data` отдаёт записи **всех** сотрудников салона. Виджет фильтрует их по `staff_id` из профиля (`user.staff_id`), чтобы показывать только твои.

Подробный разбор (включая причину, почему HTTP Toolkit не видит трафик) — в [docs/reverse-engineering.md](docs/reverse-engineering.md).

### Проверка API вручную

```powershell
python tools\sonline_probe.py --login you@example.com --only-mine
```

Скрипт спросит пароль, выполнит login → places → global data → timeline за сегодня и завтра, напечатает записи и сохранит сырые JSON в `probe_out/<timestamp>/`. `--only-mine` оставит записи только твоего сотрудника (`staff_id`), без флага будут все сотрудники салона. Это самый быстрый способ проверить, что аккаунт и салон отдают данные, до установки APK.

### Проверка Final API вручную

```powershell
python tools\final_probe.py --student <логин>
```

Пароль спросится скрыто. Скрипт сохранит `student.json`, `dersprogrami.json` и `ogrenciders.json` в `final_probe_out/<timestamp>/`. Подробнее — [docs/final-university.md](docs/final-university.md).

---

## Почему HTTP Toolkit рвал соединение

Приложение — **Flutter** (`libapp.so`, Dart 3.11), а не Kotlin. Dart-сокеты используют BoringSSL внутри `libflutter.so` и не читают пользовательский CA-стор Android. `apk-mitm` правит `network_security_config`, который влияет на нативный `HttpURLConnection`/OkHttp, но не на Flutter. Поэтому после установки user-CA приложение видит «чужой» сертификат и обрывает TLS.

Варианты перехвата:

1. установить CA в **системный** стор (нужен root/эмулятор с writable `/system`);
2. пропатчить `libflutter.so` через reFlutter (отключает проверку сертификата и заворачивает трафик в прокси);
3. Frida-хук на `ssl_verify_cert_chain` в `libflutter.so` (нужен frida-server/root).

Для задачи виджета перехват не обязателен: эндпоинты и формат восстановлены статически через [blutter](https://github.com/worawit/blutter) (декомпиляция Dart AOT).

---

## Безопасность и ограничения

* Логин и пароль **Sonline** хранятся в `EncryptedSharedPreferences` (ключ в Android Keystore). Это нужно для фонового перелогина, когда истекает `token`.
* Пароль **Final** не сохраняется; вводится при каждой загрузке расписания.
* Токен и пароли не покидают устройство; сетевые запросы идут только на `api.sonline.su` и `sis.final.edu.tr`.
* `probe_out/` содержит токен Sonline в `login.json` — не коммитьте и удаляйте перед передачей проекта.
* Приложение не является официальным клиентом Sonline; API может измениться без предупреждения.
* Если в аккаунте включено SMS-подтверждение входа, сервер может вернуть ошибку — текущая версия не реализует ввод кода (в исследованной сборке отдельного шага `loginConfirm` фактически нет).
* Виджет показывает столько событий, сколько влезает в выбранный размер; остальное — «ещё N →» (полный список — в приложении).

---

## Структура проекта

```
app/src/main/java/com/makar1/timetable/
  MainActivity.kt
  data/Models.kt, Prefs.kt, SonlineApi.kt, FinalApi.kt, ScheduleRepository.kt, StudyScheduleRepository.kt
  util/TimeUtils.kt
  widget/TimetableWidget.kt
  work/RefreshWorker.kt, RefreshScheduler.kt, TimeChangeReceiver.kt
app/src/main/assets/study_schedule.json
app/src/test/java/com/makar1/timetable/data/FinalScheduleConverterTest.kt
tools/sonline_probe.py, final_probe.py
docs/HANDOFF.md, reverse-engineering.md, final-university.md, design.md
```
