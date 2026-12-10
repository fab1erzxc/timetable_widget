# 03 — Изоляция источников Учёбы и Работы за границами репозиториев

**What to build:** Прямые сетевые вызовы Final University и конвертация сырых Слотов в Занятия убраны из UI-слоя в слой данных Учёбы, а клиент Sonline Pro и кэширование его справочников выделены в изолированный источник Работы. Агрегирующий репозиторий расписания отвечает только за объединение Занятий и Записей в общий 7-дневный Снимок и его кэширование, не зная о деталях HTTP-протокола каждого источника.

**Blocked by:** None — can start immediately

**Status:** done

- [x] UI-слой больше не создаёт сетевой клиент Final University и не запускает конвертацию Слотов напрямую — для загрузки учебного расписания вызывается метод слоя данных Учёбы
- [x] Работа с Sonline Pro (авторизация, выбор салона, справочники и загрузка Записей) выделена в отдельный источник Работы с чёткой границей
- [x] Агрегирующий репозиторий объединяет События из источников Учёбы и Работы в 7-дневный Снимок при сохранении всех текущих правил кэширования, оффлайн-фоллбэка и автоперелогина
- [x] Все существующие unit-тесты конвертера Final, парсеров Sonline, расчёта учебных Событий и слияния недели проходят без ослабления проверок
- [x] Сборка debug APK проходит без ошибок

**Notes:** Реализовано в коммите `9d288e1` (`main`). Выделены `StudySource`/`FinalSyncResult`/`StudyFileStorage` + `StudyScheduleRepository.syncFromFinal` (в `MainActivity` убраны прямые вызовы `FinalApi` и `FinalScheduleConverter`), `SonlineClient` + `WorkSource`/`WorkFetchResult`/`SonlineWorkSource` (авторизация, салоны, 24ч-кэш `SonlineMaps`, автоперелогин `withAuth`), и `ScheduleRepository` переведён на `StudySource` + `WorkSource` + `SnapshotStore` (проходные делегаты аккаунта Sonline сохранены для совместимости с `MainActivity` до тикета 05). Добавлены JVM-тесты `StudyScheduleRepositoryTest` (2), `SonlineWorkSourceTest` (4) и `ScheduleRepositoryTest` (3); `.\gradlew.bat testDebugUnitTest assembleDebug --rerun-tasks` — 48/48 тестов, debug APK собран. Документация (`README.md`, `docs/HANDOFF.md`, `docs/design.md`, `docs/future-work.md`) актуализирована под тикеты 01–03.
