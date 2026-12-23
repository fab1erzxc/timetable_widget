# Спека: Полировка Аудиторий, чистка и англификация «Оценок», Пропуски из СИС Final

Статус: ready-for-agent

## Problem Statement

После выхода `v2.2.0` в ежедневной работе с учебным разделом приложения остаются три заметных источника шума и неполной информации:

1. **Неаккуратное отображение Аудиторий в ленте расписания:** СИС Final отдаёт место проведения в сыром виде (`MÜHENDİSLİK FAKÜLTESİ COMP_LAB_2`, `EĞİTİM BİLİMLERİ FAKÜLTESİ KONF.SAL-1`), из-за чего в приложении обрезается корпус при выезде на другой факультет, сырые технические коды с подчёркиваниями и сокращениями выглядят нечитабельно, длинный бейдж может сжимать заголовок Занятия, а пустое значение `null` способно записаться буквальной строкой `"null"`.
2. **Смешение языков и мусорные слоты на экране «Оценки»:** на одной вкладке перемешаны русский интерфейс, турецкие метки СИС и вёрстки (`GANO`, `AKTS`, `Güz`, `Vize`, `Proje`, `Bütünleme`) и английские названия части преподавателей (`Midterm`, `Quiz`, `Project`, `Resit`). Кроме того, СИС отдаёт до 10 фиксированных слотов оценок на курс без признака активности — в результате карточки курсов и калькулятор захламлены пустыми шаблонными строками (`Vize2..Vize7`, `Midterm2..Midterm7`, пустыми `Bütünleme` и даже девятью битыми безымянными строками `"0"`), что мешает быстро считывать реальные Оценки и ломает автопресет Развесовки `40/60`.
3. **Отсутствие ориентира по Пропускам:** допуск к экзаменам в Final University требует не менее 70% посещения (лимит 30% пропусков), и сводка по каждому курсу хранится в веб-портале `sis.final.edu.tr` (`My Courses → Attendance`, экран `std18`). Сейчас для проверки доли пропусков приходится каждый раз открывать браузер и вручную проходить вход с reCAPTCHA; при этом в мобильном JSON API вуза этих данных нет.

## Solution

Выполнить работу в три последовательных логических блока в рамках принятых архитектурных границ (`ADR-0001`: XML Views + ViewBinding + `ViewModel`; `ADR-0002`: JSON и `SharedPreferences` без Room; `ADR-0003`: спайк Basic Auth + интерактивный WebView-фоллбэк и независимый кэш для Пропусков):

### Блок 1 — Точечная полировка Аудиторий
1. Защитить парсер слотов Final от строкового `"null"` при отсутствии поля `loc` и переработать извлечение **Аудитории**:
   - приводить сырые коды комнат и лабораторий к читаемому виду (`COMP_LAB_2` → `Comp Lab 2`, `PHYSIC_LAB2` → `Physics Lab 2`, `KONF.SAL-1` → `Konf. Sal-1`), не ломая многословные названия;
   - убирать название основного факультета студента, но сохранять краткий префикс корпуса для занятий на других факультетах (например, `Eğitim · Konf. Sal-1`).
2. Ограничить бейдж **Аудитории** в карточке вкладки «Расписание» одной строкой с аккуратным сокращением по ширине, чтобы он не сжимал название предмета. Виджеты и ручное редактирование аудиторий не затрагиваются.

### Блок 2 — Стандартизация и очистка экрана «Оценки»
1. Привести всю академическую терминологию на вкладке «Оценки», в калькуляторе целевых баллов и в уведомлениях об Оценках к единому английскому стандарту (оставляя UI приложения на русском):
   - сводка: `GANO` → `GPA`, `AKTS` → `ECTS`;
   - семестры: `Güz` → `Fall`, `Bahar` → `Spring`, `Yaz` / `Yaz Okulu` → `Summer`;
   - компоненты: `Vize` → `Midterm`, `Proje` → `Project`, `Bütünleme` → `Resit`, `Ek Sınav` → `Extra Exam`, `Kısa Sınav` → `Quiz`, `Ödev` → `Assignment`, `Devam` / `Katılım` → `Attendance`, `Uygulama` / `Laboratuvar` → `Lab`.
2. Обеспечить бесшовную обратную совместимость: ранее сохранённые **Развесовки** с турецкими именами компонентов должны автоматически привязываться к стандартизированным английским именам, а переход словаря не должен вызывать ложных уведомлений об «изменившихся» Оценках по уже известным баллам.
3. Внедрить единую умную фильтрацию пустых шаблонных слотов СИС (одинаково в карточке курса и в калькуляторе, без лишнего переключателя «показать скрытые»):
   - навсегда отбрасывать битые безымянные слоты вроде `"0"` (без разделителя `<br/>`);
   - скрывать шаблонные номерные `Midterm 2..10` (включая турецкие `Vize2..Vize10`) и пустые `Resit` / `Extra Exam`, пока в них нет реального балла `> 0`; как только преподаватель выставит туда оценку `> 0`, строка автоматически появляется и вызывает обычное уведомление об Оценке;
   - всегда сохранять видимыми первый `Midterm`, `Final` и любые осмысленно названные компоненты (`Quiz 1/2/3`, `Project`, `Activity`, `Attendance` и т.д.), даже если их текущий балл `0` или прочерк.

### Блок 3 — Сводка Пропусков из СИС Final (`std18`)
1. **Спайк транспорта:** проверить, отдаёт ли страница `std18/Default.aspx` (и/или её внутренний endpoint) таблицу `My Courses` по существующему HTTP Basic Auth без веб-логина (по аналогии с `inf01/index`).
2. **Получение данных:**
   - если Basic Auth работает — синхронизировать сводку **Пропусков** автоматически вместе с обновлением вкладки «Оценки» и в фоне;
   - если сервер жёстко требует веб-сессию после Google reCAPTCHA — добавить интерактивное обновление по отдельной кнопке через встроенный WebView: пользователь сам проходит reCAPTCHA на `sis.final.edu.tr`, после чего приложение извлекает таблицу `My Courses` из активной сессии и закрывает WebView.
3. **Независимый локальный кэш и отображение:**
   - парсить только сводку по каждому курсу из верхней таблицы (`Course Code`, `Absenteeism Percentage`, `Attendance Status`: `Present` / `Absent`) без загрузки нижней таблицы поурочных дат;
   - хранить кэш **Пропусков** отдельно от кэша **Оценок** со своей меткой свежести, чтобы обычный синк **Оценок** никогда не затирал ранее загруженные **Пропуски**;
   - отображать компактную строку **Пропусков** прямо в карточке каждого курса на вкладке «Оценки» рядом с баллами 1-в-1 с цифрами СИС (`Absence: 21% · Present`, `Absence: 37% · Absent`) и спокойной цветовой подсветкой риска (приближение к порогу 30% — предупреждение, `≥ 30%` или `Absent` — красный), без 5-й вкладки и без пуш-уведомлений.

## User Stories

### Аудитории
1. As a student, I want missing or `null` room fields from Final SIS to be treated as absent rather than displayed as `"null"`, so that schedule cards stay clean when a room is not assigned.
2. As a student, I want raw SIS room codes such as `COMP_LAB_2`, `PHYSIC_LAB2`, and `KONF.SAL-1` formatted into readable names like `Comp Lab 2`, `Physics Lab 2`, and `Konf. Sal-1`, so that classrooms are easy to scan at a glance.
3. As a student, I want multi-word room names preserved intact instead of truncated to the last token, so that lab and hall numbers never lose their name.
4. As a student, I want classes held outside my main faculty to include a concise building/faculty prefix (such as `Eğitim · Konf. Sal-1`) while classes in my main Engineering faculty show only the room code, so that I immediately notice when I need to walk to another building without adding clutter to every card.
5. As a student, I want the room badge on Schedule cards capped to a single line with ellipsis and bounded width, so that long room labels never squeeze or break the course title.

### Экран «Оценки» — стандартизация и очистка
6. As a student, I want summary metrics on the Grades tab labeled `GPA` and `ECTS` instead of `GANO` and `AKTS`, so that academic metrics match the English program terminology.
7. As a student, I want semester labels normalized from Turkish (`Güz`, `Bahar`, `Yaz`) to English (`Fall`, `Spring`, `Summer`), so that the header reads consistently in English.
8. As a student, I want Turkish grade component names (`Vize`, `Proje`, `Bütünleme`, `Ek Sınav`, `Kısa Sınav`, `Ödev`, `Devam`, `Uygulama`) standardized to consistent English labels (`Midterm`, `Project`, `Resit`, `Extra Exam`, `Quiz`, `Assignment`, `Attendance`, `Lab`) across course cards, the target grade calculator, and grade-change notifications, so that all courses share one clean vocabulary.
9. As a student, I want my previously saved course **Развесовка** (configured when SIS returned Turkish names like `Vize` or `Proje`) to remain matched after English standardization, so that I do not have to re-enter syllabus weights after updating the app.
10. As a student, I want upgrading to standardized English component names not to trigger false-positive grade notifications for already-known scores, so that notifications only fire for genuine grade updates.
11. As a student, I want malformed unnamed SIS slot placeholders (such as the nine literal `"0"` entries without `<br/>` in `SOWO351`) discarded permanently during parsing, so that broken `"0 —"` rows never appear in cards or the calculator.
12. As a student, I want unused numbered template slots (`Midterm 2..10` / `Vize 2..10`) with empty or zero scores automatically hidden from both course cards and the calculator, so that courses with 6–8 placeholder midterm rows look compact and accurate.
13. As a student, I want empty `Resit` (`Bütünleme`) and `Extra Exam` (`Ek Sınav`) rows hidden while they have no non-zero score, so that mid-semester course cards only show active regular assessments.
14. As a student, I want real named components (`Midterm`, `Quiz 1/2/3`, `Project`, `Activity`, `Attendance`, `Final`) to remain visible even when their score is `0` or blank, so that ungraded syllabus components are never lost before grades are posted.
15. As a student, I want any hidden template slot (`Midterm 2..10`, `Resit`, `Extra Exam`) to reappear automatically and trigger a normal grade notification as soon as a professor posts a score greater than `0`, so that I never miss an unexpected second midterm or resit grade.
16. As a student, I want the target grade calculator to automatically apply the `40/60` preset on standard two-component courses (such as `SOWO351`) once broken `"0"` slots and empty `Resit` rows are filtered out, so that quick calculations work out of the box.

### Пропуски (`std18`)
17. As a developer, I want a focused spike verifying whether `std18/Default.aspx` accepts existing HTTP Basic Auth without a web login session, so that we choose automatic sync when supported and fall back cleanly to interactive WebView only when reCAPTCHA is enforced.
18. As a student, I want to refresh my **Пропуски** directly from the Grades tab using an interactive in-app WebView login (if Basic Auth is rejected by reCAPTCHA), where I complete reCAPTCHA myself and the app captures the `My Courses` attendance table automatically once loaded, so that I do not have to manually copy numbers from a browser.
19. As a student, I want each course card on the Grades tab to show my **Пропуски** summary right next to its grades using exact SIS numbers (`Absence: 21% · Present`, `Absence: 37% · Absent`), so that there is zero ambiguity between absence percentage and attendance percentage.
20. As a student, I want **Пропуски** highlighted calmly by risk level (neutral/positive when safely under the 30% limit, warning when approaching 30%, and alert/error when `≥ 30%` or marked `Absent`), so that I can immediately spot courses at risk of failing due to absenteeism.
21. As a student, I want my cached **Пропуски** stored and timestamped independently from cached **Оценки**, so that refreshing grades (manually or in the background) never wipes previously fetched attendance data.
22. As a student, I want the Grades tab header to display when **Пропуски** were last updated separately from grades (along with a dedicated refresh trigger when WebView mode is active), so that I always know how fresh the attendance snapshot is.
23. As a student, I want courses with no matching attendance row (e.g., before the first attendance sync or if a course is absent from `std18`) to render gracefully without broken placeholders or errors, so that the Grades screen remains clean even offline or before syncing attendance.
24. As a student, I want **Пропуски** to stay purely as a visual reference without generating push notifications or adding a 5th bottom navigation tab, so that the app stays focused and quiet even when instructors lag behind on recording absences.

## Implementation Decisions

- **Архитектурные границы (`ADR-0001`, `ADR-0002`, `ADR-0003`):** все UI-доработки (бейдж аудитории, обновлённые карточки курсов, WebView-диалог/экран входа для Пропусков) строятся на XML Views + ViewBinding + `ViewModel`; кэш Пропусков хранится в локальном JSON / `SharedPreferences` без Room; обход reCAPTCHA не допускается.

- **Нормализация Аудиторий (модуль конвертации расписания Final):**
  - При разборе слотов `/DersProgrami` явно отфильтровывать JSON `null` до приведения к строке, чтобы исключить буквальный текст `"null"`.
  - Ввести чистый форматер **Аудитории**, принимающий сырой `loc` и (опционально) основной факультет студента (`FinalStudent.department` / `FakulteAdi`, с фоллбэком на `MÜHENDİSLİK FAKÜLTESİ`):
    - отделять префикс факультета (по известному суффиксу `FAKÜLTESİ` и т.п.) от собственно названия комнаты, сохраняя многословные названия комнат целиком;
    - приводить код комнаты к читаемому виду: короткие буквенно-цифровые коды аудиторий (`CR125`, `A-201`) оставлять в верхнем регистре, а составные токены с `_` или сокращениями (`COMP_LAB_2`, `PHYSIC_LAB2`, `KONF.SAL-1`) нормализовать в аккуратный регистр с пробелами (`Comp Lab 2`, `Physics Lab 2`, `Konf. Sal-1`);
    - если факультет отличается от основного факультета студента, добавлять краткий префикс корпуса (`Eğitim · Konf. Sal-1`); если совпадает — выводить только комнату.
  - В карточке события вкладки «Расписание» ограничить первичный правый бейдж одной строкой (`maxLines = 1`, `ellipsize = end`) и разумной максимальной шириной, чтобы длинная аудитория не вытесняла заголовок **Занятия**.

- **Стандартизация словаря и фильтрация Оценок (модуль парсинга, диффа и калькулятора Оценок):**
  - Ввести единый детерминированный нормализатор академических терминов:
    - нормализация семестра (`Güz` → `Fall`, `Bahar` → `Spring`, `Yaz` / `Yaz Okulu` → `Summer`);
    - нормализация названий компонентов с сохранением нумерации (`Vize` → `Midterm`, `Vize 2` / `Vize2` → `Midterm 2`, `Midterm2` → `Midterm 2`, `Proje` → `Project`, `Bütünleme` → `Resit`, `Ek Sınav` → `Extra Exam`, `Kısa Sınav` → `Quiz`, `Ödev` → `Assignment`, `Devam` / `Katılım` → `Attendance`, `Uygulama` / `Laboratuvar` → `Lab`);
    - вёрстку и строковые ресурсы вкладки «Оценки» перевести с `GANO`/`AKTS` на `GPA`/`ECTS`.
  - Ввести правила фильтрации слотов на этапе парсинга снимка Оценок (благодаря чему и карточки курсов, и калькулятор, и уведомления видят один и тот же чистый список):
    - отбрасывать любой сырой слот без `<br/>`, если его содержимое — чисто числовая заглушка вроде `"0"` (или пустота);
    - считать слот шаблонным/скрытым, если его нормализованное имя соответствует `Midterm 2..10` или `Resit` / `Extra Exam`, **и** при этом у него нет реального числового балла `> 0` (пустой, `null` или `0`); как только приходит числовой балл `> 0` (или непустой ненулевой статус/оценка), слот перестаёт скрываться и проходит дальше обычным образом;
    - первый `Midterm`, `Final` и все остальные именные компоненты (`Quiz*`, `Project`, `Activity`, `Attendance`, `Assignment`, `Lab` и др.) никогда не скрываются правилом нулевых слотов.
  - **Обратная совместимость без миграционных поломок:**
    - в `CourseGradeCalculator` при сопоставлении сохранённых весов из `CourseWeightsStore` пропускать ключи сохранённых компонентов через тот же нормализатор имён, чтобы старые записи `Vize` / `Proje` автоматически сматчились с `Midterm` / `Project`;
    - в `GradeDiffDetector` при построении ключа элемента нормализовать имя компонента одинаково для предыдущего (базового) и текущего снимка, чтобы однократный переход с турецких имён на английские не породил ложных уведомлений по уже известным оценкам; при этом появление реального балла `> 0` в ранее скрытом слоте (`Midterm 2`, `Resit`) корректно детектируется как новая Оценка.

- **Пропуски из СИС Final (`std18`) — транспорт, парсер, кэш и UI:**
  - **Модель данных:** ввести лёгкую сериализуемую модель сводки `CourseAttendance` (`courseCode`, `courseTitle`, `absenteeismPercent`, `status: PRESENT | ABSENT | UNKNOWN`, `year`, `semester`) и контейнер `FinalAttendanceSnapshot` (`items`, `updatedAt`, `source: BASIC_AUTH | WEBVIEW`).
  - **Контракт транспорта и спайк:**
    - интерфейс клиента `FinalAttendanceClient` отделён от реализации;
    - первый этап — проверить доступность `std18/Default.aspx` (и его таблицы/данных) через существующий HTTP Basic Auth (с cookie-jar и User-Agent как в `FinalApi`), расширив локальный пробник Final;
    - если Basic Auth возвращает редирект на логин / страницу с reCAPTCHA, активным транспортом становится встроенный WebView-экран/диалог, загружающий `sis.final.edu.tr`: пользователь вручную проходит вход и reCAPTCHA, а WebView переходит на `std18/Default.aspx` (или отслеживает его загрузку) и считывает DOM таблицы `My Courses` в структурированный payload для `FinalAttendanceParser`.
  - **Парсер (`FinalAttendanceParser`):** чистый JVM-модуль, разбирающий таблицу `My Courses` (`Course Code`, `Absenteeism Percentage`, `Attendance Status`) и умеющий отличать валидную таблицу от страницы логина / reCAPTCHA / пустой таблицы (возвращая типизированный результат или ошибку `AUTH_REQUIRED`).
  - **Независимое хранилище (`AttendanceCacheStore` + `AttendanceRepository`):** хранит `FinalAttendanceSnapshot` в отдельном ключе `SharedPreferences` (по `ADR-0002`), полностью изолированно от `GradesCacheStore`. Успешный или неуспешный синк **Оценок** не модифицирует кэш **Пропусков**; очистка кредов Final в Настройках сбрасывает оба кэша.
  - **Интеграция в `GradesViewModel` и `GradesScreen`:**
    - `GradesViewModel` объединяет `FinalGradesSnapshot` и `FinalAttendanceSnapshot` по нормализованному коду курса (сопоставляя верхний регистр без пробелов);
    - классификация риска: `ABSENT` или `absenteeismPercent >= 30` → красный статус (`Absent`), `20..29%` при `Present` → предупреждающий янтарный/жёлтый, `< 20%` → спокойный нейтральный/зелёный;
    - в карточке каждого курса рядом со списком оценок рендерится компактная строка **Пропусков** (`Absence: 21% · Present` / `Absence: 37% · Absent`), скрываемая, если данных по курсу ещё нет;
    - в шапке вкладки «Оценки» отображается отдельная дата последнего обновления **Пропусков** и (в WebView-режиме) компактная кнопка обновления **Пропусков**.

## Testing Decisions

- **Что делает тест хорошим:** тестируем исключительно внешне наблюдаемое поведение модулей на чистой JVM без Android-контекста и без хрупких моков WebView/OkHttp (сырые слоты, JSON-снимки Оценок, HTML/табличные фикстуры `std18`, состояния кэша → отформатированные Аудитории, очищенные английские Оценки, диффы уведомлений, расчёты калькулятора и `GradesUiState`).
- **Швы тестирования (предпочтение существующим и минимум новых):**
  1. **Существующий шов конвертации расписания Final (`FinalScheduleConverterTest`):**
     - защита от `"loc": null` (не порождает `"null"`);
     - форматирование реальных кодов (`COMP_LAB_2`, `PHYSIC_LAB2`, `KONF.SAL-1`, `CR125`, многословные комнаты);
     - удаление основного инженерного факультета и сохранение краткого префикса для другого факультета (`Eğitim · Konf. Sal-1`).
  2. **Существующие швы Оценок (`FinalGradesParserTest`, `GradeDiffDetectorTest`, `CourseGradeCalculatorTest`):**
     - `FinalGradesParserTest`: перевод всех турецких меток и семестров на английский; отбрасывание 9 битых `"0"` (кейс `SOWO351`); скрытие нулевых/пустых `Vize2..7` / `Midterm2..7` и пустых `Bütünleme` / `Resit` / `Ek Sınav`; сохранение именных нулевых компонентов (`Quiz 1: 0`, `Project: 0`, `Activity: 0`, `Attendance: 0`); автоматическое появление `Midterm 2` или `Resit`, когда приходит балл `> 0`.
     - `GradeDiffDetectorTest`: отсутствие ложных срабатываний при сравнении старого турецкого базового снимка (`Vize: 100`, `Proje: 0`) с новым английским (`Midterm: 100`, `Project: 0`); корректное срабатывание при появлении оценки `> 0` в ранее скрытом слоте.
     - `CourseGradeCalculatorTest`: подхват ранее сохранённой **Развесовки** с турецкими именами (`Vize`, `Proje`) для новых английских компонентов (`Midterm`, `Project`) и корректный автопресет `40/60` после очистки битых слотов.
  3. **Один новый высокий шов Пропусков (`FinalAttendanceParser` + `AttendanceRepository` → проекция через существующий `GradesViewModelTest`):**
     - по образцу `FinalGradesParserTest`, `GradesRepositoryTest` и `GradesViewModelTest`;
     - парсинг фикстуры реальной таблицы `std18` (`My Courses` для всех 6 курсов), обработка редиректа на логин/reCAPTCHA (`AUTH_REQUIRED`) и пустого ответа;
     - склейка с курсами в `GradesViewModel`, расчёт уровней риска (`< 20%`, `20–29%`, `≥ 30%` / `Absent`), независимость кэша (обновление Оценок не затирает кэш Пропусков, отдельная дата обновления) и корректный переход состояния при запросе WebView-фоллбэка.
- **Обязательная проверка:** полный прогон JVM-тестов (`testDebugUnitTest`) и сборка debug APK (`assembleDebug`).

## Out of Scope

Сознательно **не делаем** в рамках этой спеки:
- Изменение геометрии и состава строк домашних виджетов (`CompactCard`, `Wide4x2`, `FullContent`, `WeekBody`) ради аудиторий — аудитории уже отображаются там, где позволяет место, а компактные плитки остаются минималистичными.
- Ручной редактор аудиторий в UI приложения.
- Правило «засчитывать лучшие K из N квизов» (drop lowest) в калькуляторе оценок — калькулятор остаётся на простых процентах по каждому компоненту.
- Переключатель «Показать скрытые пустые слоты» на вкладке «Оценки».
- Загрузку и экран детализации поурочных дат из нижней таблицы `std18` (`Records of Course Attendance` с `Justify`/`Reported`).
- Пуш-уведомления о новых пропусках и добавление 5-й вкладки в нижнюю навигацию.
- Автоматический обход Google reCAPTCHA и локальный ручной трекер пропусков (ручной трекер остаётся запасным вариантом только если веб-портал полностью заблокирует доступ).

## Further Notes

- Глоссарий домена в [CONTEXT.md](../../CONTEXT.md) обновлён: добавлены термины **Аудитория** и **Пропуски**, уточнена **Оценка**.
- Архитектурное решение по транспорту **Пропусков** зафиксировано в [ADR-0003](../adr/0003-sis-attendance-sync-and-webview-fallback.md).
- По реальным данным `sis.final.edu.tr` (`std18`) число в колонке `Absentiseeim Percentage` — именно доля пропусков (например, `21%` → `Present`, `37%` → `Absent` при пороге 70% посещения / 30% пропусков); интерфейс явно подписывает метрику как `Absence` во избежание разночтений.
- Рекомендуемый порядок реализации: **Блок 1 (Аудитории) → Блок 2 (Оценки: словарь + фильтрация + совместимость) → Блок 3 (Спайк `std18` → Пропуски + независимый кэш + UI)**.
