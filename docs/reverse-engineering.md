# Реверс-инжиниринг Sonline Pro 1.3.8

Краткий отчёт: что за приложение, как восстановлен API и почему не сработал перехват HTTPS.

## 1. Артефакты

* XAPK: `Sonline+Pro_1.3.8_APKPure.xapk` (base + split-APK по ABI/плотности/языкам).
* Базовый APK: `com.sonline.pro.apk` (~2.3 МБ) — код и ресурсы.
* `config.arm64_v8a.apk` (~20 МБ) — нативные библиотеки:
  * `lib/arm64-v8a/libapp.so` (8.7 МБ) — **Dart AOT-снапшот**;
  * `lib/arm64-v8a/libflutter.so` (11.3 МБ) — Flutter Engine.
* `minSdk 24`, `targetSdk 36`, пакет `com.sonline.pro`, версия `1.3.8 (138)`.

В `classes.dex` лежит только Flutter embedding и плагины (`firebase_messaging`, `awesome_notifications`, `permission_handler`, `sqflite`, `sembast` и т.п.). Бизнес-логики на Kotlin нет — искать сетевой слой в DEX бессмысленно.

## 2. Flutter, а не Kotlin

Признаки:

* `assets/flutter_assets/` (`AssetManifest.bin`, `FontManifest.json`, шрифты, `NOTICES.Z`);
* `libapp.so` с Dart-снапшотом;
* строки вида `package:sonlinepro/app/data/source/api.dart`, `package:dio/...`, `package:sembast/...`;
* внутри снапшота — `Dart version: 3.11.0`, snapshot `78da37fed6bf1489361a312568249f3f`, target `android arm64`.

Пакет приложения: `sonlinepro`, точка входа `package:sonlinepro/main.dart`.

## 3. Декомпиляция Dart AOT

Использован [blutter](https://github.com/worawit/blutter) (собирает Dart VM нужной версии и печатает псевдокод по функциям).

Подготовка в WSL Ubuntu:

```bash
apt-get install -y cmake ninja-build clang python3-pip git libicu-dev libcapstone-dev python3-pyelftools
git clone --recursive https://github.com/worawit/blutter.git
cd blutter
python3 blutter.py /path/to/arm64-v8a /path/to/out
```

Blutter ожидает **каталог**, в котором лежат `libapp.so` и `libflutter.so`, а не путь к файлу.

Результат: `asm/sonlinepro/...` — по файлу на каждый Dart-файл, плюс `objs.txt`, `pp.txt`, `blutter_frida.js`.

## 4. Сетевой слой

Файл `package:sonlinepro/app/data/source/api.dart`, класс `Api`.

### 4.1. Базовый URL

```dart
https://api.sonline.su/v3/     // production
http://10.0.2.2:8083/v3/       // dev (эмулятор)
```

`FlavorConfig.baseUrl` подставляется в `Dio.options.baseUrl`.

### 4.2. Заголовки

`Api.request` добавляет:

```
app: sonlinepro
min-version: 1.0.96
token: <user.token>
Content-Type: application/json
```

Токен берётся из `AppController.userToken` (в памяти) или из локальной Sembast-БД (`MyDb`, запись `userToken`). Заголовок `uid` из CORS-списка сервера приложением не используется.

### 4.3. Формат запроса

* `GET` без параметров → `dio.get(endpoint)`;
* `GET` с параметрами → `dio.get(endpoint, queryParameters: params)`;
* `POST` → `dio.post(endpoint, data: params)`.

Пути передаются без ведущего слэша, кроме `places`/`device_tokens` (там в коде `"/places"`, `"/device_tokens"`; nginx нормализует двойной слэш).

### 4.4. Конверт ответа

```json
{"result":"success","data":...}
{"result":"error","code":"bad-token","status":400,"message":"bad-token","t":0.004,"data":[]}
```

Ошибки: `user-not-found`, `bad-token`, `access-denied`, `login-required-error`, `password-required-error`, `not-found` и т.д.

## 5. Эндпоинты

| Метод | Путь | Параметры | Где в коде |
|---|---|---|---|
| POST | `login` | `login`, `password` | `login_controller.dart` |
| POST | `ping` | — | `app_controller.dart` (таймер) |
| POST | `user_info_by_token` | — | `app_controller.dart` |
| GET | `places` | — | `app_controller.dart` |
| GET | `device_tokens` | — | `app_controller.dart` |
| POST | `device_token_add` | `orgId`, `deviceName`, `token` | `app_controller.dart` |
| GET | `get_global_data` | `place_id` | `app_controller.dart` |
| GET | `licenses?place_id=…` | `numeric=1`, `options[...]` | `app_controller.dart` |
| GET | `schedule` | `place_id`, `date=yyyy-MM-01`, `count=62` | `schedule_controller.dart` |
| GET | `timeline_get_day_data` | `place_id`, `date_from`, `date_to` | `main_controller.dart`, `timelinem_controller.dart` |
| POST | `orders_list` | `place_id`, `client_id`, `employee_id`, `date` | `client_visits_controller.dart` |
| POST | `order` | данные записи | `order_controller.dart` |
| POST | `move_order` | `id`, `place`, `employee`, `date_from`, `date_to`, … | `order_move_controller.dart` |
| POST | `client_search` | `place_id`, `string`, `field` | `clients_controller.dart` |
| POST | `v1/forgot` | `email` | `forgot_controller.dart` |
| POST | `resetPassword` | `email`, `password`, `code` | `reset_password_controller.dart` |

`schedule` — это **график работы сотрудников** (смены), а не клиентские записи. Для виджета нужен `timeline_get_day_data`.

## 6. Авторизация

`POST /v3/login`

```json
{"login": "user@example.com", "password": "…"}
```

Успех:

```json
{
  "result": "success",
  "data": {
    "id": 12345,
    "login": "user@example.com",
    "name": "Имя",
    "email": "…",
    "token": "…",
    "rights": …,
    "staff_id": 678,
    "is_master": true
  }
}
```

`data` разбирается как `User.fromJson` (`user_model.dart`), затем `AppController.setLoggedUser(user)` сохраняет `userToken` в Sembast. Отдельного шага `loginConfirm` в исследованной сборке нет: контроллер пустой, вызовов эндпоинта нет. Если сервер включит SMS-подтверждение, приложение, вероятно, получит ошибку — в нашей реализации это просто показывается пользователю.

## 7. Рабочие записи (timeline)

`GET /v3/timeline_get_day_data?place_id=<id>&date_from=YYYY-MM-DD[&date_to=YYYY-MM-DD]`

Ответ `data` — **список** дневных объектов (`TimeLineDayDataList`), даже если запрошен один день:

```json
[
  {
    "date": "2026-12-04",
    "time": 1796245200,
    "work_status": {"day": "fri", "status": true, "from": "09:00:00", "to": "20:00:00", "week_day_num": "5"},
    "employees": [
      {
        "id": 100001,
        "orders": [
          {
            "id": 1,
            "services_order": {
              "id": "100000001",
              "date": "2026-12-04",
              "from_time": "17:00",
              "to_time": "18:00",
              "status": "10",
              "discount_price": "32.00"
            },
            "info": [],
            "client": {"id": 42, "name": "Клиент", "phone": "+x (xxx) xxx-xx-xx"},
            "services": [{"id": 20000001, "count": 1, "price": 32, "price_manual": 32}],
            "employees": [{"id": "100001"}],
            "comment": "",
            "sum": 0
          }
        ],
        "times": []
      }
    ]
  }
]
```

Важно: в живом ответе `info` обычно пустой, а время и статус лежат в `services_order`. `employees` на верхнем уровне — все сотрудники салона (не только текущий мастер), поэтому клиент фильтрует записи по `staff_id`.

Модели (`timeline_day_data_model.dart`):

* `TimeLineDayData`: `time`, `date`, `work_status`, `employees`.
* `TimeLineDayDatumEmployee`: `id`, `orders`, `times`.
* `Order`: `services_order` (основной источник времени/статуса), `info` (в живом ответе пустой), `employees`, `client`, `services`, `comment`, `sum`, `id`, `products`.
* `ServicesOrder`: `id`, `date`, `from_time`, `to_time`, `status` (строка), `duration`, `discount_price`, … .
* `TimelineDataClient`: `id`, `name`, `phone`, `email`, …

Названия услуг и сотрудников в самом timeline не приходят — приложение берёт их из `get_global_data` (`services`, `employees`, `place.orders_custom_statuses`). Наш клиент кэширует эти справочники на 24 часа.

## 8. Почему HTTP Toolkit рвал HTTPS

`apk-mitm` патчит `AndroidManifest.xml`/`network_security_config.xml`, чтобы приложение доверяло пользовательскому CA. Для Flutter это не работает:

* Dart `HttpClient`/`dio` используют BoringSSL, вкомпилированный в `libflutter.so`;
* на Android Flutter читает только **системный** CA-стор (`/system/etc/security/cacerts`), а не пользовательский (`/data/misc/user/0/cacerts-added`);
* поэтому после установки user-CA handshake обрывается ещё до HTTP — в HTTP Toolkit видно `Aborted connection`.

Что помогает:

1. **Системный CA**: root-устройство/эмулятор с writable `/system`, скопировать сертификат в `/system/etc/security/cacerts/<hash>.0` и перезагрузиться.
2. **reFlutter**: патчит `libflutter.so` под версию Flutter, отключает проверку сертификата и перенаправляет трафик в прокси.
3. **Frida**: хук на `ssl_verify_cert_chain` / `SSL_CTX_set_custom_verify` в `libflutter.so` (нужен frida-server и root).

Для нашей задачи динамический перехват не понадобился: blutter дал и пути, и параметры, и структуру ответов.

## 9. Ограничения исследования

* Восстановлены только те методы, которые реально используются экраном расписания/записями; часть CRUD-методов (`order`, `move_order`, `client_search`) восстановлена по вызовам, но не проверялась вживую.
* Точные коды статусов записи зависят от настроек салона. На реальных данных встречались `10` (будущая/активная), `15` (клиент пришёл/в работе) и `20` (выполнена); статусы `25`/`30` считаются отменёнными. Кастомные статусы приходят в `place.orders_custom_statuses`. Официальной расшифровки нет — в приложении выводится `statusText`, а в виджете отменённые записи приглушаются и помечаются «отмена».
* API не документирован и может измениться в любой момент.
* Приложение проверяет `min-version`; при обновлении Sonline старые клиенты могут получить ошибку — тогда нужно обновить константу `MIN_VERSION` в `SonlineApi.kt`.

## 10. Правовая заметка

Материал собран для личного ознакомления и интеграции собственного аккаунта. Не распространяйте модифицированный APK, не используйте API для массовых запросов и не обходите платные ограничения сервиса.
