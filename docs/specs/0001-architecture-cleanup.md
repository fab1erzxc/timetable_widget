# Спека: Подготовительный рефакторинг архитектуры и удаление режима «2 дня»

Статус: ready-for-agent

## Problem Statement

Сейчас логика приложения, сетевые вызовы, состояние экрана и отображение двух вкладок («Расписание» и «Настройки») сосредоточены в одной монолитной Activity, а весь домашний виджет — в одном крупном файле. Из-за этого при каждой правке ИИ вынужден загружать в контекст сотни лишних строк, растёт риск случайных регрессий, а добавление новых разделов (вкладки «Оценка», отображения Экзаменов и расчёта Дохода) становится хрупким.

Дополнительно режим «2 дня» в виджете дублирует логику режима «День» (который уже добирает завтрашние События на оставшуюся высоту), тогда как в приложении вкладка «Сегодня» показывает только один день — из-за этого интерфейс перегружен лишней кнопкой, а поведение в приложении и виджете расходится.

## Solution

Провести изолированный подготовительный рефакторинг без добавления новых продуктовых фич и без смены UI-стека или системы хранения:

1. Вынести бизнес-логику, состояние и координацию сетевых загрузок из Activity в `ViewModel`, а вкладки приложения разделить на отдельные экранные классы при сохранении XML Views.
2. Разделить ответственность в слое данных: убрать прямые вызовы API университета из UI, отделить источник Учёбы и источник Работы от агрегирующего репозитория, собирающего общий 7-дневный Снимок.
3. Механически разбить крупный модуль виджета на компактные тематические модули без изменения визуальной геометрии и правил отступов.
4. Убрать режим «2 дня» из виджета и приложения, оставив переключатель из двух режимов («День» и «Неделя»), и синхронизировать вкладку «Сегодня» в приложении с виджетом так, чтобы она отображала События на сегодня и завтра.

## User Stories

1. As a developer and AI-assisted maintainer, I want each application screen (Schedule and Settings) separated into its own focused class, so that reading or modifying one screen does not pull unrelated UI code into context.
2. As a developer, I want a thin Activity shell that only hosts navigation and top-level bar actions, so that adding a future Grades or Income screen requires minimal boilerplate.
3. As a developer, I want UI state and async loading flows extracted into a `ViewModel`, so that network requests and state transitions survive configuration changes and are separated from Android view manipulation.
4. As a developer, I want Final University synchronization and conversion moved out of the UI layer into the study data layer, so that screens never instantiate network clients directly.
5. As a developer, I want work appointments from Sonline Pro isolated behind a dedicated work data source, so that the aggregating schedule repository only combines Study and Work into a Снимок without owning provider-specific HTTP details.
6. As a developer, I want the Glance widget code split into small single-purpose modules (palette, compact card, wide split, full widget modes, shared components), so that tweaking one widget layout never requires loading over a thousand lines of unrelated composables.
7. As a user, I want the redundant "2 days" mode removed everywhere, so that the mode switcher has two clear choices ("День" and "Неделя").
8. As a user upgrading from a previous version where "2 days" was saved as the active mode, I want the app and widget to fall back gracefully to "День" without crashing or losing settings.
9. As a user viewing the "Сегодня" screen in the app, I want to see today's События followed by tomorrow's События (respecting the active category filter), so that the app matches what the widget already shows in "День" mode.
10. As a user switching the category filter ("Все", "Учёба", "Работа") in the app's "Сегодня" view, I want both today's and tomorrow's sections filtered consistently, with clear empty states when a day or filter has no matching Занятия or Записи.
11. As a user changing widget settings (mode, sync interval, showing client names), I want changes to propagate to the widget immediately just as before.
12. As a user syncing Sonline Pro or Final University or importing/exporting JSON, I want all existing login, salon selection, date picking, sync status, and file import/export behaviors preserved without regression.
13. As a maintainer, I want all architectural decisions around keeping XML Views and JSON/SharedPreferences storage respected during cleanup, so that no unnecessary Compose migration or Room database dependency is introduced.

## Implementation Decisions

- **Сохранение UI-стека и хранилища:** экраны приложения остаются на XML Views + ViewBinding с добавлением `ViewModel`; локальное хранение остаётся на JSON-файле учебного расписания, `SharedPreferences` и `EncryptedSharedPreferences`, а состояние виджета — в Glance DataStore (согласно принятым ADR).
- **Разделение UI и состояния приложения:** главная Activity отвечает только за системные отступы, верхнюю панель статуса/обновления и переключение вкладок; вкладки «Расписание» и «Настройки» выделяются в отдельные экранные модули (фрагменты или view-контроллеры), а оркестрация обновлений, авторизации Sonline, загрузки Final, импорта/экспорта JSON и фильтрации выносится в `ViewModel` с наблюдаемым UI-состоянием и одноразовыми событиями (ошибки/уведомления).
- **Изоляция источников в слое данных:** загрузка и конвертация расписания из Final University инкапсулируется в учебном слое; клиент и логика работы с Sonline Pro выделяются в отдельный источник Работы; агрегирующий репозиторий объединяет События (Занятия и Записи) в общий 7-дневный Снимок и управляет кэшированием.
- **Унификация режимов («День | Неделя»):** значение режима «2 дня» удаляется из перечисления режимов, элементов управления в приложении и виджете, а также из расчётов бюджета; десериализация/чтение ранее сохранённого строкового значения режима безопасно преобразуется в режим «День» по умолчанию.
- **Проекция режима «День» в приложении:** вкладка «Расписание» в режиме «День» формирует два дневных блока — «Сегодня» и «Завтра» — с применением выбранного фильтра категорий («Все», «Учёба», «Работа»).
- **Механическая декомпозиция виджета:** палитра виджета, компактная карточка, широкий сплит, полноразмерное содержимое (режимы «День» и «Неделя») и переиспользуемые элементы разносятся по отдельным модулям в пакете виджета с сохранением всех размеров, отступов, цветов и поведения `SizeMode.Exact`.
- **Попутная гигиена:** в ходе нарезки не менять контракты внешнего API, формат JSON учебного расписания и существующее поведение виджета на размерах `1×N`, `4×2` и `4×N`.

## Testing Decisions

- **Философия тестов:** тесты проверяют только внешнее наблюдаемое поведение модулей (входные данные, состояние на выходе, форматирование, расчёт бюджета высоты), а не внутренние детали реализации или private-методы.
- **Существующие швы (должны оставаться зелёными):**
  - Формирование Снимка, слияние Занятий и Записей при сетевых сбоях и переходе через полночь, а также правила исключений/отмен — по образцу существующих тестов слияния и расчёта учебных Событий.
  - Склейка сырых Слотов Final в Занятия и парсинг ответов Sonline — по образцу существующих тестов конвертера и API-парсеров.
  - Форматирование названий, отсчётов и шкалы занятости — по образцу существующих тестов форматтера.
  - Бюджет высоты виджета и выбор самого свежего Снимка — по образцу существующих тестов бюджета (тесты, специфичные для удалённого режима «2 дня», удаляются или обновляются под оставшиеся режимы) и состояния виджета.
  - Расчёт будильника полуночи — по образцу существующих тестов планировщика.
- **Новый верхний шов — `ViewModel` / состояние экрана (чистая JVM без Android UI):**
  - Тестируется с фейковыми / in-memory зависимостями источников Учёбы и Работы и хранилища настроек (без запуска Activity и без раздувания View).
  - Проверяются: проекция «Сегодня» + «Завтра» в режиме «День», фильтрация по категориям «Все / Учёба / Работа», безопасный фоллбэк устаревшего сохранённого режима `"TWO_DAYS"` в режим «День», переходы состояний загрузки/ошибки при обновлении и синхронизации Final/Sonline.

## Out of Scope

- Переписывание экранов приложения на Jetpack Compose.
- Добавление Room / SQLite или KSP.
- Реализация новых продуктовых фич: парсинг экзаменов Final, отдельная вкладка «Оценка» и уведомления об оценках, подсчёт «Дохода» за месяц, правка замечаний дизайн-ревью по контрасту, доработки iOS-скрипта или `bus-tracker`.
- Рефакторинг внутренних методов форматтера и полный перенос логики раскладки в модуль бюджета.

## Further Notes

- Единый словарь домена зафиксирован в корневом документе контекста (`Событие`, `Занятие`, `Слот`, `Экзамен`, `Запись`, `Снимок`, `Оценка`, `Доход`).
- Финальная проверка этапа: прогон всего набора JVM unit-тестов и сборка debug APK должны проходить чисто.
