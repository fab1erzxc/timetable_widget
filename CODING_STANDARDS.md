# Coding Standards (Review Guide)

Read during code review alongside [CONTEXT.md](CONTEXT.md) and [docs/adr/](docs/adr/). Mechanical checks live in CI (`testDebugUnitTest`, `lintDebug`, `NotificationIdsTest`, Python probe tests); rules below cover judgement calls that static tools cannot check.

## Hard Repo Boundaries

1. **Glossary alignment ([CONTEXT.md](CONTEXT.md)):** User-facing Russian strings must use canonical domain terms (`Событие`, `Занятие`, `Аудитория`, `Исключение расписания`, `Экзамен`, `Запись`, `Снимок`, `Оценка`, `Пропуски`, `Развесовка`, `Доход`) and avoid every `_Avoid_` term.
2. **ADRs:** XML Views + ViewBinding + `ViewModel` in `app/` (`ADR-0001`, Compose DSL only in `widget/`); JSON + `SharedPreferences` without Room (`ADR-0002`); independent attendance cache (`ADR-0003`).
3. **YAGNI ([docs/future-work.md](docs/future-work.md) §3):** Do not refactor `MainActivity`/`AppPrefs`/`GradesRepository` outside the active spec or touch frozen `ios-scriptable/` / `bus-tracker/`.

## Cross-File Judgement Calls

1. **Downstream propagation on mutations:** Whenever a `SettingsViewModel`, `GradesViewModel`, or `StudyScheduleRepository` change affects another tab or the Glance widget (sleep settings, master share, attendance sync, local study exceptions), verify the downstream refresh is wired (`widgetPublisher.publish()`, `scheduleViewModel.reload()`, alarm rescheduling).
2. **Shared `MainActivity` & `ScrollView` safety:** All 4 tabs share `MainActivity` and `binding.mainScroll`. One-shot UI side effects (such as auto-scroll) must guard on `binding.root.visibility == View.VISIBLE`, and `onResume()` auto-sync for Final-only users must not be gated on Sonline login.
3. **Disjoint notification IDs & request codes:** Any new notification channel or `PendingIntent` must use a disjoint ID range and request code covered by `NotificationIdsTest`.
4. **Keep pure logic out of ViewModels:** Prefer extracting pure projections, matchers, and formatters into standalone JVM-testable helpers and reusing `EventFormat` / `IncomeCalculator` rather than duplicating date/pluralization tables.
5. **Backwards-compatible JSON caches:** New fields on persisted `@Serializable` models (`ScheduleEvent`, `WidgetSnapshot`, `IncomeHistoryCache`, `StudySchedule`) must have default values so cached files from older versions deserialize cleanly.
