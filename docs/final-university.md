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
  * аудиторию — последнее слово `loc` (`A-201`, `LAB-1`);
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
* `dersprogrami.json`
* `ogrenciders.json`

## Ограничения

* `GET https://sis.final.edu.tr/api/ogrenci/` — возвращает данные студента, в том числе `OgrenciGano` / `OgrenciGanoAkts` (используется для вкладки «Оценки»).
* `GET https://sis.final.edu.tr/api/ogrenciders` — список курсов пользователя (возможны дубли по `Id`, требуется дедупликация). Для оценок используются поля `Vize1Adi..Vize10Adi`, `FinalAdi`, `ButunlemeAdi`, `EkSinavAdi` (формат `"<Название> <br/> <Балл>"`) и `HarfNotKarsilik`; при долге за обучение СИС возвращает сообщение `"Öğretim ücretinizi ödeyiniz."`.
* `cookie.php` может отдавать 403 для Python-клиента (Cloudflare), но Basic Auth на API работает без него.
* `/DersProgrami` отдаёт только текущую неделю — это особенность API, а не ошибка.
* Экзамены: устаревший эндпоинт `https://www.final.edu.tr/sinavlist2.php?no=<номер>` вне сессии отдаёт HTTP 404, а ссылка `sinavlist.php` перенаправляет на `online.final.edu.tr/exam/` (за Google OAuth). До подключения живого источника (тикет 06) экзамены вводятся вручную или импортируются списком JSON в изолированный `exams.json`.
