package com.makar1.timetable.data

import android.content.Context
import com.makar1.timetable.notifications.AndroidAttendanceNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AttendanceBaseline(
    val studentLogin: String = "",
    val snapshot: FinalAttendanceSnapshot
)

interface AttendanceBaselineStore {
    fun load(): AttendanceBaseline?
    fun save(baseline: AttendanceBaseline)
    fun clear()
}

class InMemoryAttendanceBaselineStore(
    private var baseline: AttendanceBaseline? = null
) : AttendanceBaselineStore {
    override fun load(): AttendanceBaseline? = baseline
    override fun save(baseline: AttendanceBaseline) { this.baseline = baseline }
    override fun clear() { baseline = null }
}

class PrefsAttendanceBaselineStore(private val prefs: AppPrefs) : AttendanceBaselineStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): AttendanceBaseline? {
        val raw = prefs.attendanceBaselineJson
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<AttendanceBaseline>(raw) }.getOrNull()
    }

    override fun save(baseline: AttendanceBaseline) {
        prefs.attendanceBaselineJson = json.encodeToString(AttendanceBaseline.serializer(), baseline)
    }

    override fun clear() {
        prefs.attendanceBaselineJson = ""
    }
}

fun interface AttendanceRiskNotifier {
    fun notify(changes: List<AttendanceRiskChange>)
}

/**
 * Coordinates Final SIS attendance (`std18`) synchronization, independent local caching,
 * silent baseline capture on the first sync or student change, and risk-deterioration notifications.
 * Never wipes cached attendance on network/auth errors.
 */
class AttendanceRepository(
    private val attendanceClient: FinalAttendanceClient,
    private val credentialsStore: FinalCredentialsStore,
    private val cacheStore: AttendanceCacheStore,
    private val baselineStore: AttendanceBaselineStore = InMemoryAttendanceBaselineStore(),
    private val notifier: AttendanceRiskNotifier = AttendanceRiskNotifier {},
    private val notificationsEnabled: () -> Boolean = { true },
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {

    constructor(context: Context) : this(
        appContext = context.applicationContext,
        prefs = AppPrefs(context.applicationContext)
    )

    private constructor(appContext: Context, prefs: AppPrefs) : this(
        attendanceClient = FinalApi(),
        credentialsStore = PrefsFinalCredentialsStore(prefs, SecurePrefs(appContext)),
        cacheStore = PrefsAttendanceCacheStore(prefs),
        baselineStore = PrefsAttendanceBaselineStore(prefs),
        notifier = AndroidAttendanceNotifier(appContext),
        notificationsEnabled = { prefs.effectiveNotifyAttendanceRisk }
    )

    fun loadCached(): FinalAttendanceSnapshot? = cacheStore.load()

    suspend fun sync(): FinalAttendanceSnapshot? {
        if (!credentialsStore.hasCredentials()) return null
        return sharedSyncMutex.withLock {
            if (!credentialsStore.hasCredentials()) return@withLock null
            val student = credentialsStore.finalStudent
            val password = credentialsStore.finalPassword
            val loaded = attendanceClient.fetchAttendance(student, password)
            if (!credentialsStore.hasCredentials() || credentialsStore.finalStudent != student) {
                return@withLock null
            }
            val stamped = if (loaded.updatedAt > 0L) loaded else loaded.copy(updatedAt = clockMillis())
            val existing = cacheStore.load()
            if (stamped.items.isEmpty() && existing?.items?.isNotEmpty() == true) {
                return@withLock existing
            }
            cacheStore.save(stamped)

            val previous = baselineStore.load()
            val sameStudent = previous != null &&
                (previous.studentLogin.isBlank() || previous.studentLogin == student)
            val changes = if (sameStudent) {
                AttendanceRiskDiffDetector.diff(previous!!.snapshot, stamped)
            } else {
                emptyList()
            }
            baselineStore.save(AttendanceBaseline(studentLogin = student, snapshot = stamped))
            if (changes.isNotEmpty() && notificationsEnabled()) {
                notifier.notify(changes)
            }
            stamped
        }
    }

    suspend fun syncSilently(): FinalAttendanceSnapshot? =
        try {
            sync()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    fun clearLocalData() {
        cacheStore.clear()
        baselineStore.clear()
    }

    companion object {
        private val sharedSyncMutex = Mutex()
    }
}
