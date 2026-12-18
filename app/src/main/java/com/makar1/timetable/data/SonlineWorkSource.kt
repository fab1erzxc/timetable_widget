package com.makar1.timetable.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.LocalDate

sealed interface WorkFetchResult {
    data class Success(val byDay: Map<LocalDate, List<ScheduleEvent>>) : WorkFetchResult
    data class Failure(val message: String) : WorkFetchResult
}

data class SonlineLoginResult(
    val user: SonlineUser,
    val accountChanged: Boolean
)

interface WorkSource {
    suspend fun login(login: String, password: String): SonlineLoginResult
    fun logout()
    fun isLoggedIn(): Boolean
    fun currentLogin(): String
    fun places(): List<SonlinePlace>
    suspend fun loadPlaces(): List<SonlinePlace>
    fun selectPlace(id: Long, title: String)
    fun currentPlaceId(): Long
    fun currencySymbol(): String = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
    suspend fun fetchRange(from: LocalDate, to: LocalDate): WorkFetchResult
}

interface WorkSessionStore {
    var token: String
    var login: String
    var password: String
    var userName: String
    var userLogin: String
    var userId: Long
    var staffId: Long
    var placeId: Long
    var placeTitle: String
    var placesJson: String
    var mapsJson: String
    fun clearSession()
}

private class PrefsWorkSessionStore(
    private val prefs: AppPrefs,
    private val secure: SecurePrefs
) : WorkSessionStore {
    override var token: String
        get() = secure.token
        set(value) { secure.token = value }

    override var login: String
        get() = secure.login
        set(value) { secure.login = value }

    override var password: String
        get() = secure.password
        set(value) { secure.password = value }

    override var userName: String
        get() = prefs.userName
        set(value) { prefs.userName = value }

    override var userLogin: String
        get() = prefs.userLogin
        set(value) { prefs.userLogin = value }

    override var userId: Long
        get() = prefs.userId
        set(value) { prefs.userId = value }

    override var staffId: Long
        get() = prefs.staffId
        set(value) { prefs.staffId = value }

    override var placeId: Long
        get() = prefs.placeId
        set(value) { prefs.placeId = value }

    override var placeTitle: String
        get() = prefs.placeTitle
        set(value) { prefs.placeTitle = value }

    override var placesJson: String
        get() = prefs.placesJson
        set(value) { prefs.placesJson = value }

    override var mapsJson: String
        get() = prefs.mapsJson
        set(value) { prefs.mapsJson = value }

    override fun clearSession() {
        secure.clearSonline()
        prefs.clearSession()
    }
}

/**
 * Isolated Sonline Pro work appointments source: handles authentication, token refresh,
 * salon selection, and 24-hour metadata caching behind [WorkSource].
 */
class SonlineWorkSource(
    private val client: SonlineClient,
    private val session: WorkSessionStore
) : WorkSource {

    constructor(context: Context) : this(
        client = SonlineApi(),
        session = PrefsWorkSessionStore(
            AppPrefs(context.applicationContext),
            SecurePrefs(context.applicationContext)
        )
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun login(login: String, password: String): SonlineLoginResult {
        val previousStaffId = session.staffId
        val user = client.login(login, password)
        val accountChanged = previousStaffId != 0L && user.staffId != previousStaffId

        saveUserSession(user)
        session.login = login.trim()
        session.password = password
        session.placeId = 0L
        session.placeTitle = ""
        session.mapsJson = ""
        session.placesJson = ""

        // Best effort: load the list of salons and pick the first one.
        runCatching { loadPlaces() }
        return SonlineLoginResult(user = user, accountChanged = accountChanged)
    }

    override fun logout() {
        session.clearSession()
    }

    override fun isLoggedIn(): Boolean = session.token.isNotBlank()

    override fun currentLogin(): String = session.userLogin.ifBlank { session.login }

    override fun places(): List<SonlinePlace> {
        val raw = session.placesJson
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(SonlinePlace.serializer()), raw)
        }.getOrElse { emptyList() }
    }

    override suspend fun loadPlaces(): List<SonlinePlace> {
        val places = withAuth { token -> client.places(token) }
        savePlaces(places)
        if (session.placeId == 0L && places.isNotEmpty()) {
            selectPlace(places.first().id, places.first().title)
        }
        return places
    }

    override fun selectPlace(id: Long, title: String) {
        session.placeId = id
        session.placeTitle = title
        session.mapsJson = ""
    }

    override fun currentPlaceId(): Long = session.placeId

    override fun currencySymbol(): String {
        val raw = session.mapsJson
        if (raw.isBlank()) return IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
        return runCatching { json.decodeFromString<SonlineMaps>(raw).currencySymbol }
            .getOrDefault(IncomeCalculator.DEFAULT_CURRENCY_SYMBOL)
            .ifBlank { IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }
    }

    override suspend fun fetchRange(from: LocalDate, to: LocalDate): WorkFetchResult {
        if (session.token.isBlank()) {
            return WorkFetchResult.Failure("Sonline: войдите в аккаунт")
        }
        return try {
            val placeId = ensurePlace()
            if (placeId == 0L) {
                WorkFetchResult.Failure("Sonline: не найден салон")
            } else {
                val maps = runCatching { ensureMaps(placeId) }.getOrDefault(SonlineMaps())
                val workByDay = withAuth { token ->
                    client.timelineRange(
                        token = token,
                        placeId = placeId,
                        from = from,
                        to = to,
                        maps = maps,
                        staffId = session.staffId,
                        staffName = session.userName
                    )
                }
                WorkFetchResult.Success(workByDay)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            WorkFetchResult.Failure("Sonline: ${e.message}")
        } catch (e: Exception) {
            WorkFetchResult.Failure("Sonline: ${e.message ?: "ошибка сети"}")
        }
    }

    private suspend fun ensurePlace(): Long {
        if (session.placeId != 0L) return session.placeId
        val places = withAuth { token -> client.places(token) }
        if (places.isEmpty()) return 0L
        savePlaces(places)
        selectPlace(places.first().id, places.first().title)
        return session.placeId
    }

    private suspend fun ensureMaps(placeId: Long): SonlineMaps {
        val raw = session.mapsJson
        if (raw.isNotBlank()) {
            val cached = runCatching { json.decodeFromString<SonlineMaps>(raw) }.getOrNull()
            if (cached != null && System.currentTimeMillis() - cached.fetchedAt < MAPS_TTL_MS) {
                return cached
            }
        }
        val fresh = withAuth { token -> client.globalMaps(token, placeId) }
        session.mapsJson = json.encodeToString(SonlineMaps.serializer(), fresh)
        return fresh
    }

    private fun savePlaces(places: List<SonlinePlace>) {
        session.placesJson = json.encodeToString(ListSerializer(SonlinePlace.serializer()), places)
    }

    /** Calls [block]; if the API says the token is bad, logs in again and retries once. */
    private suspend fun <T> withAuth(block: suspend (String) -> T): T {
        val token = session.token
        try {
            return block(token)
        } catch (e: ApiException) {
            if (e.code !in AUTH_ERRORS || session.login.isBlank()) throw e
            val refreshedToken = authMutex.withLock {
                val current = session.token
                if (current.isNotBlank() && current != token) {
                    current
                } else {
                    val user = client.login(session.login, session.password)
                    saveUserSession(user)
                    user.token
                }
            }
            return block(refreshedToken)
        }
    }

    private fun saveUserSession(user: SonlineUser) {
        session.token = user.token
        session.userName = user.name
        session.userLogin = user.login
        session.userId = user.id
        session.staffId = user.staffId
    }

    companion object {
        private val authMutex = Mutex()
        private const val MAPS_TTL_MS = 24L * 60 * 60 * 1000
        private val AUTH_ERRORS = setOf("bad-token", "access-denied", "user-not-found", "auth-required")
    }
}
