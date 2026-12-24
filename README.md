# Расписание — Android-виджет «учёба + Sonline Pro»

Кастомный домашний виджет, который объединяет:

* **учебное расписание** — локальный JSON на семестр (чётность недель, исключения, праздники); можно один раз загрузить снимок из **Final University** и дальше жить на нём;
* **рабочие записи** — клиентские визиты из CRM **Sonline Pro** (`com.sonline.pro`), получаемые через внутренний мобильный API `api.sonline.su/v3`.

Виджет показывает сегодняшние события, ближайшее из них подсвечивает, умеет обновляться по кнопке и в фоне через WorkManager.

> Это личный исследовательский проект. Публичного API у Sonline нет; используются эндпоинты, восстановленные из Android-приложения. Не публикуйте APK и не распространяйте его — это может нарушать условия использования сервиса.

![Концепт-превью виджета (v1.x, историческое)](design/preview.png)

## Статус

**v2.4.0 — 4-вкладочное приложение («Расписание», «Оценки», «Доход», «Настройки»), единый центр уведомлений с режимом планшета, риски Пропусков и цели по Развесовке, аналитика «Дохода» с `Δ` к прошлому периоду + виджет «Clean Frosted Glass» с вечерним отбоем.**

В **v2.4.0** добавлены:

* **Центр уведомлений и режим планшета** — верхний мастер-тумблер «Все уведомления» полностью гасит все 6 каналов, отменяет локальные будильники уведомлений и подавляет запрос `POST_NOTIFICATIONS` (сохраняя частные настройки и тихое обновление baseline-ов), отдельный тумблер для **Оценок**, пуш «**Пропуски** в зоне риска» (`attendance_risk`, только ухудшение зоны риска или `Absent`), высокоприоритетные напоминания об **Экзаменах** (`exam_reminders`, `15–180` мин, ключ `examId|date|start`) и редактирование ручных **Экзаменов** на месте;
* **Риски и цели на вкладке «Оценки»** — компактная сводка `N ALERT · M WARNING`, запоминаемый переключатель сортировки «Сначала риск» и однострочный ориентир цели прямо в карточке курса для явно сохранённой **Развесовки**;
* **Аналитика «Дохода» и шапка дня «Расписания»** — группировка **Записей** по дням с подитогом смены, часы/ставка в час/средний чек (в доле мастера), процентная динамика `Δ` к прошлому периоду с автодогрузкой и `fetchedRanges` в кэше, дневной **Доход** (`· +48 €`) в шапке дня «Расписания» и выравнивание счётчика под словарь (`занятия · записи`);
* **Время отбоя в вечернем виджете `4×3+`** — строка `Отбой ~HH:mm` в подзаголовке шапки при завершённом «Сегодня» и наличии «Завтра», независимая от тумблеров пушей;
* **Покрытие тестами** — **225 JVM unit-тестов** (35 классов) + **9 Python-тестов** пробника Final.

Ранее в **v2.3.0** добавлены:

* **Пропуски из СИС Final (`std18/Default.aspx`)** — автоматический синк по HTTP Basic Auth (подтверждён спайком без reCAPTCHA), независимый локальный кэш (не затирается при синке Оценок и сбрасывается при выходе), компактная плашка `Absence: XX% · Present/Absent` с цветовой подсветкой риска (`< 20%`, `20–29%`, `≥ 30%` / `Absent`) в карточках курсов и отдельная дата/время обновления (`dd.MM HH:mm`) в шапке вкладки «Оценки»;
* **Стандартизация и чистка «Оценок»** — единый английский академический словарь (`GPA`, `ECTS`, `Fall/Spring/Summer`, `Midterm`, `Project`, `Resit`, `Extra Exam`, `Quiz`, `Assignment`, `Attendance`, `Lab`), отбрасывание битых `"0"` (кейс `SOWO351`), автоскрытие пустых/нулевых `Midterm 2..10` и пустых `Resit`/`Extra Exam` с автопоявлением при балле `> 0`, совместимость старых Развесовок и миграция без ложных пушей;
* **Полировка Аудиторий** — null-safe парсинг `loc`, читаемый формат сырых кодов СИС (`Comp Lab 2`, `Physics Lab 2`, `Konf. Sal-1`), сохранение многословных комнат и краткого префикса корпуса вне основного факультета (`Eğitim · Konf. Sal-1`), однострочный ограниченный бейдж в карточках «Расписания»;
* **Покрытие тестами** — **183 JVM unit-теста** (33 класса) + **9 Python-тестов** пробника Final.

Ранее в **v2.2.0** добавлены:

* **Уведомления о Записях Sonline (7 дней)** — фоновый дифф по `orderId`: уведомляет о новых, перенесённых и отменённых предстоящих Записях с тихим первым снимком и группировкой в один пуш;
* **Напоминание «пора выходить на работу»** — будильник за настраиваемое время (по умолчанию `20 мин`) перед первой Записью дня и после перерыва `≥ 1 ч` или Занятия/Экзамена, с опциональным `SCHEDULE_EXACT_ALARM` и мягким фоллбэком;
* **Плавающее вечернее превью + расписание сна** — расчёт времени отбоя от первого События завтра (`8 ч` сна + `1 ч` сборы + пуш за `2 ч` до отбоя), тишина в выходной день и обрезка по вечернему потолку (`22:00`) без совета про сон при позднем старте;
* **Калькулятор целевых баллов по курсу (шкала FIU)** — по тапу на карточку курса на вкладке «Оценки» открывается расчёт нужного балла на `Final` до `A / A- / B+ / B / C / D` (+ своя цель) с быстрыми пресетами локальной Развесовки (`40/60`, `30/20/50`, `30/30/40`, `50/50`) и пометкой нулей-заглушек СИС;
* **Стабильность и CI** — GitHub Actions CI (`testDebugUnitTest` + `assembleDebug`), единый `BackgroundSyncCoordinator`, честный `lastSuccessfulSync`, сериализация перелогина (`authMutex`), поддержка `' '` и `'T'` в Final API и **151 JVM unit-тест**.

Ранее в **v2.1.0** добавлены:

* **Нижняя навигация на 4 вкладки** (`BottomNavigationView`) и компактная шапка статуса/обновления;
* **Оценки (Final SIS)** — хранение доступа к СИС в `SecurePrefs`, загрузка `GANO` и оценок по курсам, тихий базовый снимок при первом синке и системные уведомления о новых/изменённых баллах;
* **Доход (Sonline Pro)** — расчёт личной доли мастера (по умолчанию 40%) за `2 нед` (`1–15` / `16–конец месяца`) или `Месяц` с раздельным итогом на **Фактический доход** и **Прогноз дохода**, скрытием нулевых слотов и локальным JSON-кэшем;
* **Экзамены** — изолированное от `study_schedule.json` хранилище `exams.json` (ручной ввод и JSON-импорт), метка `Экзамен` в ленте и виджете и автоматическое скрытие регулярных занятий в день экзамена.

В `v2.0.1–2.0.5` доведена геометрия виджета:

* **`SizeMode.Exact`** — композиция получает реальный размер карточки (`LocalSize`), а не округлённый бакет; на обновление приходится один layout вместо варианта на каждый размер;
* бюджет строк считается от фактической высоты (`widget/WidgetBudget.kt`, 16 тестов): «Ещё N →» печатается только когда место действительно кончилось, остаток уходит в отступы строк, «Неделя» показывает столько дней, сколько влезает;
* **одна компактная карточка** на все малые размеры (`1×2`, `1×3`, `1×4`, короткие широкие плитки): `точка · время начала · отсчёт` и название в 1–3 строки, без времени конца и без имени клиента;
* `errorUiLayout` — при сбое композиции видна своя карточка «не удалось обновить виджет», а не системное «Невозможно показать контент».

Для продолжения в новой сессии: **[docs/HANDOFF.md](docs/HANDOFF.md)** — полное состояние, API, тулчейн, ограничения и следующие шаги.

**Что дальше.** Очередь улучшений, архитектурные границы и согласованный план нарезки — в **[docs/future-work.md](docs/future-work.md)**. Словарь домена — **[CONTEXT.md](CONTEXT.md)**, решения — **[docs/adr/](docs/adr/0001-xml-views-with-viewmodel-no-compose.md)**. Отдельно запарковано исследование автобусов Final — [bus-tracker/](bus-tracker/README.md), реальных замеров там пока нет.

Документация: [словарь](CONTEXT.md) · [HANDOFF](docs/HANDOFF.md) · [на будущее](docs/future-work.md) · [Final University](docs/final-university.md) · [разбор Sonline](docs/reverse-engineering.md) · [дизайн](docs/design.md) · [индекс docs](docs/README.md) · [bus-tracker](bus-tracker/README.md).

---

## Что внутри

| Компонент | Назначение |
|---|---|
| `MainActivity` | тонкая оболочка: insets, шапка статуса синхронизации, `BottomNavigationView` (4 вкладки) и SAF-лаунчеры, Day/Night тема |
| `ScheduleScreen` + `ScheduleViewModel` + `ScheduleProjection` | вкладка «Расписание» (XML Views + ViewBinding): День — Сегодня + Завтра / Неделя, фильтры, клиенты, цены, метки `Экзамен` |
| `GradesScreen` + `GradesViewModel` + `GradesRepository` + `AttendanceRepository` + `FinalAttendance` + `GradeDiffDetector` + `CourseGradeCalculator` + `CourseCalculatorDialog` | вкладка «Оценки» (`GPA`/`ECTS`, английский словарь, фильтрация пустых слотов, уведомления об оценках), сводка **Пропусков** из `std18/Default.aspx` с независимым кэшем и подсветкой риска, калькулятор целевых баллов по официальной шкале FIU с локальной Развесовкой (`CourseWeightsStore`) |
| `IncomeScreen` + `IncomeViewModel` + `IncomeRepository` + `IncomeCalculator` | вкладка «Доход»: периоды `2 нед` / `Месяц`, Факт vs Прогноз по `discount_price`, настраиваемая доля %, кэш `income_history.json` |
| `SettingsScreen` + `SettingsViewModel` | вкладка «Настройки» (XML Views + ViewBinding): параметры виджета, уведомлений и сна, Sonline Pro, доля мастера, Final University, экзамены (`exams.json`) и учебный JSON |
| `ScheduleRepository` + `ExamRepository` | агрегация `StudySource`, `ExamSource` (`exams.json`, скрытие регулярных занятий в день экзамена) и `WorkSource` в 7-дневный `WidgetSnapshot` (с честным `lastSuccessfulSync`) |
| `SonlineWorkSource` + `SonlineApi` | источник Работы (`WorkSource`): авторизация (`authMutex`), выбор салона, 24ч-кэш справочников и клиент Sonline API |
| `StudyScheduleRepository` + `FinalApi` + `FinalScheduleConverter` | источник Учёбы (`StudySource`): локальный JSON, Basic Auth к СИС Final и конвертация слотов в шаблон семестра |
| `WorkBookingDiffDetector` + `WorkBookingChangeTracker` + `ScheduleNotificationPlanner` + `Android*Notifier` | дифф изменений предстоящих Записей Sonline (7 дней), планировщик напоминаний выхода на работу и плавающего вечернего превью/сна, отдельные каналы уведомлений Android |
| `EventFormat` | форматирование названий курсов Final, отсчёт/прогресс, 30-слотовая шкала недели |
| `TimetableWidget` (`WidgetPalette`, `WidgetCompactCard`, `WidgetWideSplit`, `WidgetFullContent`, `WidgetComponents`) + `WidgetState` + `WidgetBudget` + `WidgetModeActivity` | Jetpack Glance-виджет: `SizeMode.Exact`, компактная карточка, сплит 4×2 и 4×N, нативный `ColorProvider(day, night)`, мгновенное переключение режимов |
| `BackgroundSyncCoordinator` + `RefreshWorker` + `RefreshScheduler` + `TimeChangeReceiver` / `WorkDepartureReceiver` / `EveningPreviewReceiver` | единый цикл фонового синка (WorkManager 15–120 мин), публикация виджета, тихий синк Оценок и перепланирование будильников полночи, выхода на работу и вечернего превью |

Требования: Android 8.0+ (minSdk 26), интернет.

---

## Сборка

```powershell
# JDK 21 и Android SDK (platform 35, build-tools 35.0.0)
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.10.7-hotspot'
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

APK: `app\build\outputs\apk\debug\app-debug.apk` (v2.3.0, `versionCode 15`).

В репозитории git есть теги `v1.2`, `v1.3`, `v1.4`, `v2.0`, `v2.0.7`, `v2.1.0`, `v2.2.0`, `v2.3.0` — можно откатиться, если потребуется. На каждый `push` и `pull_request` в `main` GitHub Actions (`.github/workflows/android-ci.yml`) автоматически прогоняет `testDebugUnitTest` (183 теста) и `assembleDebug`.

Установка: перекинуть APK на телефон и нажать; ADB не обязателен.

`local.properties` указывает на локальный Android SDK. Gradle wrapper настроен на стандартный дистрибутив Gradle 8.9 (`gradle/wrapper/gradle-wrapper.properties`).

---

## Первый запуск

1. Откройте приложение — по умолчанию открывается вкладка **«Расписание»**; перейдите во вкладку **«Настройки»**.
2. В карточке **Sonline Pro** введите логин и пароль мастера (те же, что в мобильном приложении) и нажмите **«Войти»**. Приложение получит `token`, загрузит список салонов и выберет первый.
3. При необходимости выберите другой салон в выпадающем списке — виджет пересоберётся.
4. Задайте режим виджета, интервал автообновления и при желании тумблер **«Показывать имена клиентов в виджете»**.
5. (Опционально) Загрузите расписание университета: **логин** вида `name.surname` (не номер), пароль, выберите даты семестра через календарь → **«Загрузить расписание»**.
6. Добавьте виджет: долгое нажатие на рабочем столе → **Виджеты** → **«Расписание»**.

Кнопка **«Обновить»** в верхней шапке приложения запускает немедленное обновление; на самом виджете кнопки обновления нет — данные обновляет WorkManager по интервалу, а открытие приложения перерисовывает виджет.

### Университет Final

`Final Mobile` использует отдельный JSON API (`sis.final.edu.tr`), а не ExtJS-сайт:

* вход — HTTP Basic Auth (`логин` + пароль);
* `GET /DersProgrami` отдаёт **текущую неделю** (45-минутные слоты);
* приложение сливает слоты в пары (зазор ≤ 5 минут) и сохраняет **недельный шаблон** на семестр в `study_schedule.json`;
* сессия СИС требует cookie `ASP.NET_SessionId`; в `FinalApi` есть cookie jar + priming `cookie.php`;
* логин и пароль сохраняются в `SecurePrefs` (с кнопкой очистки в Настройках) для фоновой проверки Оценок; обновление учебного расписания — вручную кнопкой;
* даты семестра редактируются в карточке Final.

Подробности и пробник: [docs/final-university.md](docs/final-university.md), `tools/final_probe.py`.

### Виджет

* **Компактная карточка** (`1×2`, `1×3`, `1×4`, короткие широкие плитки) — `точка · время начала · отсчёт` в первой строке и название (услуга/пара) в 1–3 строки; без времени конца и без имени клиента. С высотой растёт только заголовок (13 → 15 → 17 sp) и центрируется, состав не меняется.
* **4×2** — асимметричный сплит: слева подсвеченная карточка текущего/ближайшего события (с прогресс-баром, если оно уже идёт), справа список «Далее» до 3 ближайших событий.
* **4×N** (4×3…4×6) — шапка с датой и точкой статуса (текст обновления или ошибки показывается только при проблеме/устаревании > 2 ч), семантическая карточка ближайшего события `Hero` и одноуровневый список слотов (при наличии места отображается 1 последнее прошедшее событие).
* Режимы: **«День»** и **«Неделя»**. Выбираются в приложении (в режиме **«День»** показываются блоки «Сегодня» и «Завтра») или в сегментированном переключателе `День | Нед` в шапке виджета. В режиме **«Неделя»** под каждым днём выводится 30-слотовая полоска занятости (`08:00–23:00`: синие пары, янтарные смены, пустые окна), диапазон дня и счётчик. Тап по сегменту открывает невидимую активити (`WidgetModeActivity`), а не broadcast: на ColorOS процесс с одним виджетом заморожен, и broadcast-клик приходит через минуты. Тап по шапке или любому событию открывает приложение.
* **Размеры и бюджет строк.** Виджет собран в `SizeMode.Exact`, поэтому `LocalSize` — реальная площадь карточки. Все высоты блоков (тело после шапки, `Hero`, строка слота, добор «Завтра», недельные строки, отступы-заполнители) живут в `widget/WidgetBudget.kt` и покрыты `WidgetBudgetTest`. Раньше `SizeMode.Responsive` с лестницей размеров отдавал округлённый бакет: 4×3 считался как 180 dp, терял строку и печатал «Ещё 1 →» при пустой половине карточки.
* Данные для отрисовки лежат в **Glance-state** (`widget/WidgetState.kt`), а не читаются из prefs/файлов в `provideGlance`: Glance держит одну композицию на сессию виджета, и `update()`/`updateAll()` её не перезапускают — читать данные нужно внутри `provideContent { }`, иначе изменения «доезжают» только после смерти сессии.
* Учёба и работа идут **одним общим списком**: синий акцент — учёба, янтарный — работа. Так видно реальную загрузку дня, а не два отдельных экрана.
* Тема (светлая/тёмная) берётся из системной и резолвится лаунчером синхронно через `androidx.glance.color.ColorProvider(day, night)` и `drawable-night`, чтобы текст и стекло никогда не расходились при смене темы.
* Настоящего blur/refraction в домашнем виджете Android нет: Glance/RemoteViews не умеют размывать обои. Стекло имитируется полупрозрачным градиентом (~86–92% днём, ~65–72% дымчатое ночью), тонкой кромкой и скруглениями.
* Прокрутки в виджете тоже нет (ограничение RemoteViews). Показывается столько строк, сколько влезает, остальное — «Ещё N →» с открытием приложения.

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
* `exceptions`: с `canceled: false` добавляет занятие на конкретную дату; с `canceled: true` удаляет регулярные пары этой даты по совпадению `start` (`HH:mm`), а при пустом или опущенном `start` отменяет все регулярные пары на дату (`end` и `title` для отмены не обязательны). Неотменённые исключения на ту же дату остаются — это позволяет заменить отдельную пару или весь день.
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

* Логин и пароль **Sonline** и **Final** хранятся в `EncryptedSharedPreferences` (`SecurePrefs`, ключ в Android Keystore). Доступ к Final используется для опроса оценок и ручного/фонового обновления и очищается кнопкой «Забыть пароль».
* Токены и пароли не покидают устройство; сетевые запросы идут только на `api.sonline.su` и `sis.final.edu.tr`.
* `probe_out/` содержит токен Sonline в `login.json` — не коммитьте и удаляйте перед передачей проекта.
* Приложение не является официальным клиентом Sonline; API может измениться без предупреждения.
* Если в аккаунте включено SMS-подтверждение входа, сервер может вернуть ошибку — текущая версия не реализует ввод кода (в исследованной сборке отдельного шага `loginConfirm` фактически нет).
* Виджет показывает столько событий, сколько влезает в выбранный размер; остальное — «ещё N →» (полный список — в приложении).

---

## Структура проекта

```
.github/workflows/android-ci.yml
app/src/main/java/com/makar1/timetable/
  MainActivity.kt, TimetableApp.kt, ScheduleProjection.kt
  data/Models.kt, Prefs.kt, SonlineApi.kt, SonlineWorkSource.kt, FinalApi.kt, FinalGrades.kt, FinalAttendance.kt,
       ScheduleRepository.kt, StudyScheduleRepository.kt, ExamRepository.kt,
       GradesRepository.kt, AttendanceRepository.kt, GradeDiffDetector.kt, FiuGradeScale.kt, CourseGradeCalculator.kt, CourseWeightsStore.kt,
       IncomeRepository.kt, IncomeCalculator.kt,
       WorkBookingDiffDetector.kt, WorkBookingChangeTracker.kt, ScheduleNotificationPlanner.kt
  notifications/AndroidGradeNotifier.kt, AndroidWorkBookingNotifier.kt,
                AndroidWorkDepartureNotifier.kt, AndroidEveningPreviewNotifier.kt
  ui/schedule/, ui/grades/, ui/income/, ui/settings/
  util/TimeUtils.kt, EventFormat.kt
  widget/TimetableWidget.kt, WidgetPalette.kt, WidgetCompactCard.kt, WidgetWideSplit.kt,
         WidgetFullContent.kt, WidgetComponents.kt, WidgetState.kt, WidgetModeActivity.kt, WidgetBudget.kt
  work/BackgroundSyncCoordinator.kt, RefreshWorker.kt, RefreshScheduler.kt,
       TimeChangeReceiver.kt, WorkDepartureReceiver.kt, EveningPreviewReceiver.kt
app/src/main/res/layout/     # XML Views экранов, карточек, диалога калькулятора и виджета
app/src/main/assets/study_schedule.json
app/src/test/java/com/makar1/timetable/  # 183 JVM unit-теста (33 тестовых класса)
tools/sonline_probe.py, final_probe.py, test_final_probe.py
docs/HANDOFF.md, future-work.md, adr/, specs/, reverse-engineering.md, final-university.md, design.md
bus-tracker/                 # исследование автобусов Final (запарковано)
ios-scriptable/              # порт виджета под iOS (Scriptable, заморожено)
```
