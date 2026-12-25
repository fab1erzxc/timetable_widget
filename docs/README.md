# Документация проекта

* [../CONTEXT.md](../CONTEXT.md) — **словарь домена**: единые термины (Событие, Занятие, Слот, Аудитория, Исключение расписания, Экзамен, Запись, Снимок, Оценка, Пропуски, Развесовка, Доход).
* [adr/0001-xml-views-with-viewmodel-no-compose.md](adr/0001-xml-views-with-viewmodel-no-compose.md) — почему экраны приложения остаются на XML Views + ViewModel без Jetpack Compose.
* [adr/0002-json-and-prefs-without-room.md](adr/0002-json-and-prefs-without-room.md) — почему локальное хранение остаётся на JSON + SharedPreferences без Room.
* [adr/0003-sis-attendance-sync-and-webview-fallback.md](adr/0003-sis-attendance-sync-and-webview-fallback.md) — почему Пропуски получаются с `std18/Default.aspx` через спайк Basic Auth с WebView-фоллбэком и независимым кэшем.
* [specs/0001-architecture-cleanup.md](specs/0001-architecture-cleanup.md) — спека подготовительного рефакторинга (разделение экранов/`ViewModel`/источников, нарезка виджета, удаление `TWO_DAYS`).
* [specs/0002-exams-grades-income.md](specs/0002-exams-grades-income.md) — спека новых фич: исследование и реализация «Экзаменов», вкладки «Оценки» с уведомлениями и раздела «Доход».
* [specs/0003-stability-notifications-sleep-grade-calc.md](specs/0003-stability-notifications-sleep-grade-calc.md) — спека этапа `v2.2.0`: CI и багфиксы, уведомления о Записях/выходе на работу/сне и калькулятор баллов по курсу (FIU).
* [specs/0004-rooms-grades-cleanup-attendance.md](specs/0004-rooms-grades-cleanup-attendance.md) — спека этапа `v2.3.0` (`done`): полировка Аудиторий, англификация и очистка «Оценок», сводка Пропусков из СИС Final (`std18`).
* [specs/0005-notifications-grades-income-bedtime-widget.md](specs/0005-notifications-grades-income-bedtime-widget.md) — спека этапа `v2.4.0` (`done`): мастер-тумблер уведомлений (режим планшета), пуш рисков Пропусков, напоминания и редактирование Экзаменов, сортировка/цель на «Оценках», группировка/метрики/`Δ` в «Доходе» и время отбоя в вечернем виджете `4×3+`.
* [specs/0006-interactive-schedule-and-privacy.md](specs/0006-interactive-schedule-and-privacy.md) — спека этапа `v2.5.0` (`done`): бейдж Пропусков на Занятии, шторка деталей События, быстрая отмена/перенос Занятия, Swipe-to-Refresh + авто-синк, живой прогресс-бар, баннер конца семестра и режим приватности.
* [HANDOFF.md](HANDOFF.md) — **главный документ для новой сессии**: состояние, архитектура, API, тулчейн, ограничения, следующие шаги.
* [final-university.md](final-university.md) — API Final University, снимок недели, реальные 10 занятий, ограничения.
* [reverse-engineering.md](reverse-engineering.md) — разбор Sonline Pro APK, blutter, эндпоинты, TLS-перехват.
* [design.md](design.md) — дизайн-система (`v2.0.5` Clean Frosted Glass): токены, размеры и раскладки виджета, стекло, открытые замечания по контрасту.
* [future-work.md](future-work.md) — **работа на будущее**: баги по трём уровням приоритета (🔴 чинить сейчас / 🟡 когда рядом / ⚪ не делать), мёртвый код, замороженный iOS-скрипт и запаркованный `bus-tracker`.
* [../bus-tracker/README.md](../bus-tracker/README.md) — исследование автобусов Final (`servis.e-final.com`): пробник API и детектор сближения. **Запарковано 2026-12-04**, реальных замеров нет — см. `future-work.md`.
* [../ios-scriptable/README.md](../ios-scriptable/README.md) — порт виджета под iOS через Scriptable (отдельный от `app/` каталог).
* [../README.md](../README.md) — обзор, сборка, установка, формат учебного JSON.
