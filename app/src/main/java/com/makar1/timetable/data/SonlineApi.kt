package com.makar1.timetable.data

import com.makar1.timetable.util.TimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class ApiException(
    val code: String,
    override val message: String,
    val httpCode: Int = 0
) : IOException(message)

data class ApiResponse(val httpCode: Int, val json: JSONObject)

interface SonlineClient {
    suspend fun login(login: String, password: String): SonlineUser
    suspend fun places(token: String): List<SonlinePlace>
    suspend fun timelineRange(
        token: String,
        placeId: Long,
        from: LocalDate,
        to: LocalDate,
        maps: SonlineMaps,
        staffId: Long = 0L,
        staffName: String? = null
    ): Map<LocalDate, List<ScheduleEvent>>
    suspend fun globalMaps(token: String, placeId: Long): SonlineMaps
}

/**
 * Thin client for the Sonline Pro mobile API (api.sonline.su/v3).
 *
 * Reconstructed from the 1.3.8 Flutter build:
 *  - headers: `token`, `app: sonlinepro`, `min-version: 1.0.96`
 *  - login:   POST login {login, password} -> data: User {id, login, name, token, staff_id, is_master}
 *  - places:  GET  places                     -> data: {places:[{id,title,address,photo}]}
 *  - orders:  GET  timeline_get_day_data?place_id=&date_from=&date_to=
 *  - meta:    GET  get_global_data?place_id=
 */
class SonlineApi : SonlineClient {

    companion object {
        const val BASE_URL = "https://api.sonline.su/v3/"
        const val APP_NAME = "sonlinepro"
        const val MIN_VERSION = "1.0.96"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /**
         * One client for the whole process.
         *
         * `ScheduleRepository` is constructed on every widget render, and Glance renders one
         * composition per widget size, so a per-instance client meant building an
         * [OkHttpClient] (own pool, dispatcher, caches) several times per tap. Sharing it keeps
         * connections warm and widget updates cheap.
         */
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    private val client: OkHttpClient get() = sharedClient

    private suspend fun execute(
        method: String,
        path: String,
        token: String?,
        query: Map<String, String> = emptyMap(),
        body: JSONObject? = null
    ): ApiResponse = withContext(Dispatchers.IO) {
        val base = BASE_URL.toHttpUrlOrNull() ?: throw IOException("Bad base URL")
        val url = base.newBuilder()
            .addPathSegments(path.trimStart('/'))
            .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("app", APP_NAME)
            .header("min-version", MIN_VERSION)

        if (!token.isNullOrBlank()) requestBuilder.header("token", token)

        when (method.uppercase()) {
            "GET" -> requestBuilder.get()
            "POST" -> requestBuilder.post((body ?: JSONObject()).toString().toRequestBody(JSON))
            else -> throw IOException("Unsupported method $method")
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw IOException("HTTP ${response.code}: ${text.take(300)}")
            }

            val result = json.text("result")
            if (!response.isSuccessful || result == "error") {
                val code = json.text("code")
                val message = json.text("message").ifBlank {
                    "HTTP ${response.code}" + if (code.isNotBlank()) " ($code)" else ""
                }
                throw ApiException(code, message, response.code)
            }
            ApiResponse(response.code, json)
        }
    }

    override suspend fun login(login: String, password: String): SonlineUser {
        val body = JSONObject()
            .put("login", login.trim())
            .put("password", password)
        val response = execute("POST", "login", token = null, body = body)
        val data = response.json.optJSONObject("data")
            ?: throw ApiException("empty-data", response.json.text("message").ifBlank { "Пустой ответ сервера" })

        val token = data.text("token")
        if (token.isBlank()) {
            throw ApiException(
                "no-token",
                data.text("message").ifBlank { "Сервер не вернул токен доступа" },
                response.httpCode
            )
        }

        return SonlineUser(
            id = data.optLong("id"),
            login = data.text("login").ifBlank { login },
            name = data.text("name").ifBlank { login },
            token = token,
            staffId = data.optLong("staff_id"),
            isMaster = data.optBoolean("is_master")
        )
    }

    override suspend fun places(token: String): List<SonlinePlace> {
        val response = execute("GET", "places", token)
        val data = response.json.opt("data")
        val array: JSONArray = when (data) {
            is JSONArray -> data
            is JSONObject -> data.optJSONArray("places") ?: JSONArray()
            else -> JSONArray()
        }
        val result = ArrayList<SonlinePlace>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optLong("id")
            if (id == 0L) continue
            result += SonlinePlace(
                id = id,
                title = item.text("title").ifBlank { item.text("name").ifBlank { "Салон" } },
                address = item.text("address")
            )
        }
        return result
    }

    /**
     * Fetches several days in one request. The API returns a list of day objects
     * (`TimeLineDayDataList`), even for a single day.
     */
    override suspend fun timelineRange(
        token: String,
        placeId: Long,
        from: LocalDate,
        to: LocalDate,
        maps: SonlineMaps,
        staffId: Long,
        staffName: String?
    ): Map<LocalDate, List<ScheduleEvent>> {
        val response = execute(
            "GET",
            "timeline_get_day_data",
            token,
            query = mapOf(
                "place_id" to placeId.toString(),
                "date_from" to from.toString(),
                "date_to" to to.toString()
            )
        )
        val data = response.json.opt("data") ?: return emptyMap()
        val all = parseTimelineEvents(data, from, maps, staffId, staffName).sortedBy { it.start }

        val result = LinkedHashMap<LocalDate, List<ScheduleEvent>>()
        var day = from
        while (!day.isAfter(to)) {
            val key = day
            result[key] = all.filter { it.start.startsWith(key.toString()) }
            day = day.plusDays(1)
        }
        return result
    }

    override suspend fun globalMaps(token: String, placeId: Long): SonlineMaps {
        val response = execute(
            "GET",
            "get_global_data",
            token,
            query = mapOf("place_id" to placeId.toString())
        )
        val data = response.json.optJSONObject("data") ?: return SonlineMaps()

        val employees = LinkedHashMap<Long, String>()
        data.optJSONArray("employees")?.let { array ->
            for (i in 0 until array.length()) {
                val e = array.optJSONObject(i) ?: continue
                employees[e.optLong("id")] = e.text("name")
            }
        }

        val services = LinkedHashMap<Long, String>()
        data.optJSONArray("services")?.let { array ->
            for (i in 0 until array.length()) {
                val s = array.optJSONObject(i) ?: continue
                services[s.optLong("id")] = s.text("name")
            }
        }

        val statuses = LinkedHashMap<Int, String>()
        val place = data.optJSONObject("place")
        place?.optJSONArray("orders_custom_statuses")?.let { array ->
            for (i in 0 until array.length()) {
                val s = array.optJSONObject(i) ?: continue
                statuses[s.optInt("id")] = s.text("name")
            }
        }

        val currencySymbol = extractCurrencySymbol(data.optJSONObject("lang")?.toString().orEmpty())
        return SonlineMaps(employees, services, statuses, System.currentTimeMillis(), currencySymbol)
    }

    internal fun extractCurrencySymbol(langJson: String): String {
        if (langJson.isBlank()) return IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
        val langObj = runCatching { Json.parseToJsonElement(langJson).jsonObject }.getOrNull()
            ?: return IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
        val placeObj = langObj["place"] as? JsonObject
        val fromPlace = placeObj?.primitiveString("currency_symbol")
        if (fromPlace != null) return fromPlace
        return when (val code = langObj.primitiveString("currency")?.uppercase().orEmpty()) {
            "EUR" -> IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
            "USD" -> "$"
            "RUB" -> "₽"
            "TRY" -> "₺"
            "GBP" -> "£"
            else -> code.ifBlank { IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }
        }
    }

    private fun JsonObject.primitiveString(key: String): String? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (!p.isString && p.content == "null") return null
        return sanitizeJsonText(p.content).trim().takeIf { it.isNotBlank() }
    }

    private fun parseTimelineEvents(
        data: Any,
        fallbackDate: LocalDate,
        maps: SonlineMaps,
        staffId: Long,
        staffName: String?
    ): List<ScheduleEvent> {
        val days: List<JSONObject> = when (data) {
            is JSONArray -> (0 until data.length()).mapNotNull { data.optJSONObject(it) }
            is JSONObject -> listOf(data)
            else -> emptyList()
        }
        val events = ArrayList<ScheduleEvent>()

        for ((index, day) in days.withIndex()) {
            val rawDayDate = day.text("date").trim().take(10)
            val dayDate = TimeUtils.parseDate(rawDayDate)?.toString()
                ?: fallbackDate.plusDays(index.toLong()).toString()
            val employees = day.optJSONArray("employees") ?: continue

            for (i in 0 until employees.length()) {
                val employee = employees.optJSONObject(i) ?: continue
                val employeeId = employee.optLong("id")
                if (staffId > 0 && employeeId != staffId) continue

                val employeeName = maps.employees[employeeId]
                    ?: if (staffId > 0 && employeeId == staffId) staffName else null
                val orders = employee.optJSONArray("orders") ?: continue

                for (j in 0 until orders.length()) {
                    val order = orders.optJSONObject(j) ?: continue
                    if (staffId > 0) {
                        val orderEmployee = order.optJSONArray("employees")
                            ?.optJSONObject(0)?.text("id")?.toLongOrNull()
                        if (orderEmployee != null && orderEmployee != staffId) continue
                    }
                    val event = parseOrder(order, dayDate, employeeName, staffName, maps) ?: continue
                    events += event
                }
            }
        }

        return events
    }

    private fun parseOrder(
        order: JSONObject,
        fallbackDate: String,
        employeeName: String?,
        staffName: String?,
        maps: SonlineMaps
    ): ScheduleEvent? {
        // The live API returns an empty `info` array and puts the real timing into
        // `services_order`. Older/debug responses may still fill `info`.
        val servicesOrder = order.optJSONObject("services_order")
            ?: order.optJSONArray("services_order")?.optJSONObject(0)
        val info = order.optJSONArray("info")?.optJSONObject(0)
            ?: order.optJSONObject("info")
        val source = servicesOrder ?: info ?: return null

        val status = source.text("status").toIntOrNull()
            ?: info?.text("status")?.toIntOrNull()

        val client = order.optJSONObject("client")
        val serviceNames = ArrayList<String>()
        order.optJSONArray("services")?.let { services ->
            for (i in 0 until services.length()) {
                val id = services.optJSONObject(i)?.optLong("id") ?: continue
                maps.services[id]?.takeIf { it.isNotBlank() }?.let {
                    serviceNames += cleanServiceName(it)
                }
            }
        }

        val orderId = source.text("id").ifBlank { order.optLong("id").toString() }
        val priceRaw = source.text("discount_price").ifBlank { order.text("sum") }

        return buildSonlineEvent(
            orderId = orderId,
            rawDate = source.text("date"),
            fallbackDate = fallbackDate,
            rawFrom = source.text("from_time"),
            rawTo = source.text("to_time"),
            status = status,
            statusText = status?.let { maps.statuses[it] },
            rawClientName = client?.text("name").orEmpty(),
            rawPhone = client?.text("phone").orEmpty(),
            serviceNames = serviceNames,
            rawComment = order.text("comment"),
            rawPrice = priceRaw,
            employeeName = employeeName,
            staffName = staffName
        )
    }

    /** "Стрижка мужская | Men's haircut" -> "Стрижка мужская". */
    private fun cleanServiceName(raw: String): String {
        val beforePipe = raw.substringBefore('|').trim()
        val short = beforePipe.substringBefore('(').trim()
        return short.ifBlank { beforePipe.ifBlank { raw.trim() } }
    }
}

/**
 * Android's `JSONObject.optString` returns the literal `"null"` for JSON `null` values;
 * treat both `JSONObject.NULL` and `"null"` as missing.
 */
private fun JSONObject.text(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else sanitizeJsonText(optString(key, fallback), fallback)

internal fun sanitizeJsonText(raw: String?, fallback: String = ""): String {
    val value = raw ?: return fallback
    return if (value == "null") fallback else value
}

internal fun cleanSonlinePrice(raw: String): String? {
    val trimmed = sanitizeJsonText(raw).trim()
    if (trimmed.isBlank() || trimmed == "0" || trimmed == "0.00" || trimmed == "0.0") return null
    return trimmed.removeSuffix(".00")
}

internal fun buildSonlineEvent(
    orderId: String,
    rawDate: String,
    fallbackDate: String,
    rawFrom: String,
    rawTo: String,
    status: Int?,
    statusText: String?,
    rawClientName: String,
    rawPhone: String,
    serviceNames: List<String>,
    rawComment: String,
    rawPrice: String,
    employeeName: String?,
    staffName: String?
): ScheduleEvent? {
    val from = TimeUtils.normalizeHhmm(sanitizeJsonText(rawFrom)) ?: return null
    val to = TimeUtils.normalizeHhmm(sanitizeJsonText(rawTo)) ?: from
    val cleanDate = sanitizeJsonText(rawDate).trim().take(10)
    val date = TimeUtils.parseDate(cleanDate)?.toString() ?: fallbackDate

    val clientName = sanitizeJsonText(rawClientName).trim()
    val phone = sanitizeJsonText(rawPhone).trim().replace(Regex("\\s+"), " ")
    val hasRealPhone = phone.any { it.isDigit() }
    val clientPhone = if (hasRealPhone) phone else null
    val rawCleanComment = sanitizeJsonText(rawComment).replace("\r\n", "\n").trim()
    val fullComment = rawCleanComment.ifBlank { null }
    val comment = rawCleanComment.replace("\n", " ")
    val price = cleanSonlinePrice(rawPrice)

    val subtitleParts = ArrayList<String>()
    if (serviceNames.isEmpty()) {
        if (comment.isNotBlank()) subtitleParts += comment.take(50)
        if (!employeeName.isNullOrBlank() && employeeName != staffName) {
            subtitleParts += employeeName
        }
    } else if (comment.isNotBlank()) {
        subtitleParts += comment.take(50)
    }

    val displayTitle = if (serviceNames.isNotEmpty()) {
        serviceNames.joinToString(", ")
    } else {
        clientName.ifBlank { if (hasRealPhone) phone else "Запись" }
    }

    val cleanOrderId = sanitizeJsonText(orderId).trim().takeIf { it.isNotBlank() && it != "0" }

    return ScheduleEvent(
        id = "work-$orderId-$date-$from",
        kind = ScheduleEvent.KIND_WORK,
        title = displayTitle,
        subtitle = subtitleParts.joinToString(" • ").ifBlank { null },
        client = clientName.ifBlank { null },
        start = "${date}T$from",
        end = "${date}T$to",
        location = employeeName?.takeIf { it != staffName },
        statusCode = status,
        statusText = statusText,
        price = price,
        sourceOrderId = cleanOrderId,
        fullComment = fullComment,
        clientPhone = clientPhone
    )
}
