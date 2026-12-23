# Final University: расписание

## Что выяснено

`Final Mobile` (`com.ufu.app`, 1.1.6) — **Ionic/Angular + Capacitor**, а не нативное приложение. Внутри есть исходники TypeScript (source map), поэтому API виден целиком.

Мобильное приложение не парсит ExtJS-сайт `sis.final.edu.tr`, а ходит в отдельный JSON API:

| Запрос | Авторизация | Назначение |
|---|---|---|
| `GET https://sis.final.edu.tr/api/ogrenci/` | HTTP Basic | данные студента, проверка входа |
| `GET https://sis.final.edu.tr/DersProgrami` | HTTP Basic | **расписание**, JSON |
| `GET https://sis.final.edu.tr/api/ogrenciders` | HTTP Basic | список курсов |
| `GET https://sis.final.edu.tr/api/ogrenciresim/<no>` | HTTP Basic | фото |

Basic Auth:

```http
Authorization: Basic base64(<studentNo>:<password>)
```

Приложение дополнительно берёт `ASP.NET_SessionId` с
`https://www.final.edu.tr/finalapp/hizmetler/cookie.php` и ставит cookie для `sis.final.edu.tr`. Для API, судя по ответам, достаточно Basic Auth; cookie — для веб-сессии.

Ответ `/DersProgrami` (по коду `ScheduleComponent`):

```json
{
  "success": true,
  "data": [
    {
      "start": "2026-02-16T09:00:00",
      "end": "2026-02-16T10:30:00",
      "title": "CENG101 Introduction to ...",
      "loc": "A-201",
      "notes": "Dr. ..."
    }
  ]
}
```

`CourseHour` поля: `start`, `end`, `title`, `loc`, `notes`. Приложение показывает первые 7 символов `title` как код курса, `loc` — аудитория, `notes` — преподаватель.

## Подход

Универсальная сессия живёт недолго (в приложении `isLoggedin()` — 1 час), поэтому:

1. Пользователь один раз вводит номер и пароль.
2. Приложение делает `GET /DersProgrami`, сливает слоты и сохраняет **недельный шаблон** в `study_schedule.json`.
3. Дальше виджет работает с кэшем без сети.
4. Кнопка «Загрузить расписание» — вручную; фоновая авторизация не нужна.

Если API отдаёт только текущую неделю, а не весь семестр, можно:
* сохранять снимок и обновлять вручную раз в неделю;
* или ввести шаблон «день недели + время + предмет» и применять его на семестр (как в текущем `study_schedule.json`).

## Пример проверки на аккаунте

Вход `<login>` проходит, `/DersProgrami` возвращает слоты за текущую неделю (например, 23 слота с шагом по 45 минут). После слияния соседних 45-минутных слотов получается компактный недельный шаблон (например, 10 занятий):

| День | Время | Курс | Аудитория |
|---|---|---|---|
| Пн | 08:30–10:55 | CS101 INTRO TO CS | A-201 |
| Пн | 11:00–12:35 | PHYS101 PHYSICS | B-104 |
| Вт | 08:30–10:05 | MATH101 CALCULUS | A-105 |
| Ср | 08:30–10:55 | CS202 ALGORITHMS | LAB-1 |

`/api/ogrenciders` отдаёт список курсов пользователя (с дублями по одинаковым курсам); оттуда берутся пары `DersKodu` → `DersAdi` для подстановки полных названий.

## Как это встроено в приложение

* `FinalApi` — Basic Auth, `/api/ogrenci/`, `/DersProgrami`, `/api/ogrenciders`.
* `FinalScheduleConverter`:
  * сливает слоты с зазором ≤ 5 минут в один блок;
  * берёт `title` до `Section` как код курса;
  * подставляет название из `ogrenciders`;
  * аудиторию — нормализует через `FinalScheduleConverter.formatRoom` (снимает префикс основного факультета, сохраняет короткую пометку внешнего корпуса вроде `Eğitim · Konf. Sal-1` и форматирует технические коды вроде `COMP_LAB_2` → `Comp Lab 2`);
  * преподавателя — `notes`;
  * строит `StudyLesson` по дню недели и времени, `parity = all`.
* Результат сохраняется в `study_schedule.json`; виджет работает с ним без сети.
* Кнопка «Загрузить расписание» в приложении. Пароль не сохраняется; обновление — вручную.
* Даты семестра задаются в приложении (по умолчанию: текущая дата −11 недель → +9 недель; для декабря 2026 это 14.09.2026–07.02.2027).

`/DersProgrami` отдаёт только текущую неделю, поэтому используется недельный шаблон на семестр. Если меняется сетка или начинаются экзамены — обновить вручную и при необходимости добавить исключения в JSON.

## Пробник

```powershell
python tools\final_probe.py --student <номер_или_логин>
```

Пароль спросится скрыто. Результат — `final_probe_out/<timestamp>/`:
* `student.json`
* `std18.html` (сырой HTML ответа `GET /std18/Default.aspx` сразу после `/api/ogrenci/` с теми же Basic Auth, cookie jar и мобильным `User-Agent`; в консоль печатается вердикт `ACCESS_OK`, `AUTH_REQUIRED` или `UNKNOWN`)
* `dersprogrami.json`
* `ogrenciders.json`

## Пропуски (`std18/Default.aspx`): спайк транспорта и контракт

Сводка **Пропусков** (`My Courses`) хранится на веб-странице `GET https://sis.final.edu.tr/std18/Default.aspx` (вне мобильного JSON API). По `ADR-0003` обход Google reCAPTCHA не допускается: сначала проверяется доступность страницы по существующему HTTP Basic Auth, а при отказе используется интерактивный WebView-фоллбэк.

### Что подтверждено без учётных данных

1. `GET https://sis.final.edu.tr/std18/Default.aspx` без активной веб-сессии возвращает **HTTP 200** (а не `401` и не `302`) с `Content-Type: text/html; charset=utf-8`, новой cookie `ASP.NET_SessionId` и минимальной заглушкой:
   ```html
   <html><head><title></title><script>window.top.location.reload();</script></head><body>Access Denied...</body></html>
   ```
2. Корневая страница входа `GET https://sis.final.edu.tr/` (HTTP 200) — это ExtJS-оболочка с явной загрузкой Google reCAPTCHA (`https://www.google.com/recaptcha/api.js?render=explicit`, элементы `#myCaptcha`, `#captchaId-inputEl`, `#btn_eDevletLogin`).

### Признаки `AUTH_REQUIRED` для парсера (тикет 04)

Поскольку неавторизованный `std18/Default.aspx` отдаёт **HTTP 200**, `FinalAttendanceParser` обязан явно классифицировать ответ как `AUTH_REQUIRED` (вместо тихого возврата пустого списка курсов), если сработало любое из условий:

* HTTP-статус `401` или `403`;
* финальный URL после редиректов не содержит `/std18` (например, редирект на `/` или страницу входа);
* в HTML (без учёта регистра) присутствует хотя бы один маркер отказа/логина:
  * `Access Denied`
  * `window.top.location.reload()`
  * `google.com/recaptcha` / `g-recaptcha`
  * `myCaptcha` / `captchaId-inputEl` / `btn_eDevletLogin`

### Живой вердикт спайка (подтверждено 2026-12-23)

* **Вердикт: `ACCESS_OK` по HTTP Basic Auth** — сразу после `GET /api/ogrenci/` (с cookie priming `ASP.NET_SessionId` и мобильным `User-Agent`) запрос `GET https://sis.final.edu.tr/std18/Default.aspx` возвращает **HTTP 200** с полной таблицей курсов **без веб-логина и без Google reCAPTCHA**.
* Таким образом, по `ADR-0003` для тикета 04 основным транспортом выбирается **автоматический синк по HTTP Basic Auth** (интерактивный WebView не требуется; при этом сохраняются независимый кэш и детектор `AUTH_REQUIRED` на случай изменения политики портала).

### Контракт верхней таблицы `My Courses` (`ACCESS_OK`)

* Положительный ответ (`ACCESS_OK`): HTTP `200`, отсутствие маркеров `AUTH_REQUIRED` и наличие минимум двух табличных маркеров `My Courses` / `Course Code` / `Absenteeism Percentage` (включая реальную опечатку портала `Absentiseeim Percentage`) / `Attendance Status` / `Records of Course Attendance` (или турецких `Ders Kodu` / `Devamsızlık`).
* Реальная разметка страницы `std18/Default.aspx` — DevExpress `ASPxGridView` с таблицей `id="PnlDersler_grdDersler_DXMainTable"` и строками `tr[id^="PnlDersler_grdDersler_DXDataRow"]` (10 ячеек `<td class="dxgv">`):
  * `col0`: `Öğretim Yılı` (`2026`);
  * `col1`: `Öğretim Dönemi` (`Güz` / `Fall`);
  * `col2`: `Fakülte`;
  * `col3`: `Bölüm`;
  * `col4`: `Ders Kodu` (`PHYS122`, `MATH225`, `CMPE321`, `AINE301`, `ELEE426`, `SOWO351`);
  * `col5`: `Ders Adı`;
  * `col6`: `Sınıf`;
  * `col7`: `Şube` (или `&nbsp;`);
  * `col8`: `Devamsızlık Oranı` / `Absenteeism Percentage` (целое число, доля пропусков в процентах — при пороге 30% пропусков / 70% посещения);
  * `col9`: `Devam Durumu` / `Attendance Status` (по Basic Auth сервер отвечает на турецком: `Devamlı` → `Present`, `Devamsız` → `Absent`; в англоязычной веб-сессии — `Present` / `Absent`; парсер поддерживает оба языка и HTML-сущности).
* Обезличенная HTML-фикстура таблицы сохранена в `app/src/test/resources/std18_sample.html`.
* Нижняя таблица поурочных дат (`Records of Course Attendance`) намеренно не загружается и не парсится (`ADR-0003`).

### Как выполнить живую проверку и сохранить фикстуру для тикета 04

1. Запустить пробник с реальным логином студента (пароль вводится интерактивно, в git ничего не попадает — `final_probe_out/` в `.gitignore`):
   ```powershell
   python tools\final_probe.py --student <номер_или_логин>
   ```
2. Посмотреть строку `std18 verdict:` в выводе:
   * `ACCESS_OK` — `std18/Default.aspx` отдаёт таблицу по Basic Auth → в тикете 04 можно включать авто-синк по Basic Auth.
   * `AUTH_REQUIRED` — сервер требует веб-сессию после Google reCAPTCHA → в тикете 04 основным транспортом используется интерактивный WebView-фоллбэк (`ADR-0003`).
3. Получить обезличенную HTML-фикстуру таблицы `My Courses` для JVM-тестов тикета 04:
   * если пробник вернул `ACCESS_OK` — взять `final_probe_out/<timestamp>/std18.html`;
   * если `AUTH_REQUIRED` — войти в `https://sis.final.edu.tr` вручную в браузере, открыть `My Courses → Attendance` (`std18/Default.aspx`) и сохранить HTML фрейма `std18` (DevTools → Elements → `Copy outerHTML` на контейнере/таблице `My Courses`).
   * **Обязательно обезличить перед коммитом:** удалить ФИО, номер студента, `__VIEWSTATE` / `__EVENTVALIDATION` и любые cookie/токены, оставив только структуру таблицы `My Courses` с колонками `Course Code`, `Absenteeism Percentage` / `Absentiseeim Percentage`, `Attendance Status` (включая примеры `Present` и `Absent`). Рекомендуемое расположение фикстуры в тикете 04: `app/src/test/resources/fixtures/std18_my_courses.html` (или строковая фикстура в `FinalAttendanceParserTest.kt`).

## Ограничения

* `GET https://sis.final.edu.tr/api/ogrenci/` — возвращает данные студента, в том числе `OgrenciGano` / `OgrenciGanoAkts` (используется для вкладки «Оценки»).
* `GET https://sis.final.edu.tr/api/ogrenciders` — список курсов пользователя (возможны дубли по `Id`, требуется дедупликация). Для оценок используются поля `Vize1Adi..Vize10Adi`, `FinalAdi`, `ButunlemeAdi`, `EkSinavAdi` (формат `"<Название> <br/> <Балл>"`) и `HarfNotKarsilik`; при долге за обучение СИС возвращает сообщение `"Öğretim ücretinizi ödeyiniz."`.
* `cookie.php` может отдавать 403 для Python-клиента (Cloudflare), но Basic Auth на API работает без него.
* `/DersProgrami` отдаёт только текущую неделю — это особенность API, а не ошибка.
* Экзамены: устаревший эндпоинт `https://www.final.edu.tr/sinavlist2.php?no=<номер>` вне сессии отдаёт HTTP 404, а ссылка `sinavlist.php` перенаправляет на `online.final.edu.tr/exam/` (за Google OAuth). До подключения живого источника (тикет 06) экзамены вводятся вручную или импортируются списком JSON в изолированный `exams.json`.
