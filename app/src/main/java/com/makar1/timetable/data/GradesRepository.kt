package com.makar1.timetable.data

import android.content.Context
import com.makar1.timetable.notifications.AndroidGradeNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GradesBaseline(
    val studentLogin: String = "",
    val snapshot: FinalGradesSnapshot
)

interface GradesBaselineStore {
    fun load(): GradesBaseline?
    fun save(baseline: GradesBaseline)
    fun clear()
}

class InMemoryGradesBaselineStore(
    private var baseline: GradesBaseline? = null
) : GradesBaselineStore {
    override fun load(): GradesBaseline? = baseline
    override fun save(baseline: GradesBaseline) { this.baseline = baseline }
    override fun clear() { baseline = null }
}

class PrefsGradesBaselineStore(private val prefs: AppPrefs) : GradesBaselineStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): GradesBaseline? {
        val raw = prefs.gradesBaselineJson
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<GradesBaseline>(raw) }.getOrNull()
    }

    override fun save(baseline: GradesBaseline) {
        prefs.gradesBaselineJson = json.encodeToString(GradesBaseline.serializer(), baseline)
    }

    override fun clear() {
        prefs.gradesBaselineJson = ""
    }
}

fun interface GradeNotifier {
    fun notify(changes: List<GradeChange>)
}

/**
 * Coordinates Final SIS grade synchronization, silent baseline capture on the first sync,
 * diffing against the stored baseline, and dispatching notifications on grade updates.
 */
class GradesRepository(
    private val gradesClient: FinalGradesClient,
    private val credentialsStore: FinalCredentialsStore,
    private val cacheStore: GradesCacheStore,
    private val baselineStore: GradesBaselineStore,
    private val notifier: GradeNotifier,
    private val notificationsEnabled: () -> Boolean = { true },
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {

    constructor(context: Context) : this(
        appContext = context.applicationContext,
        prefs = AppPrefs(context.applicationContext)
    )

    private constructor(appContext: Context, prefs: AppPrefs) : this(
        gradesClient = FinalApi(),
        credentialsStore = PrefsFinalCredentialsStore(prefs, SecurePrefs(appContext)),
        cacheStore = PrefsGradesCacheStore(prefs),
        baselineStore = PrefsGradesBaselineStore(prefs),
        notifier = AndroidGradeNotifier(appContext),
        notificationsEnabled = { prefs.effectiveNotifyGrades }
    )

    /**
     * Fetches grades for the saved Final student, updates cache and baseline, and emits
     * notifications if a baseline for the same student already existed.
     */
    suspend fun sync(): FinalGradesSnapshot? {
        if (!credentialsStore.hasCredentials()) return null
        return sharedSyncMutex.withLock {
            if (!credentialsStore.hasCredentials()) return@withLock null
            val student = credentialsStore.finalStudent
            val password = credentialsStore.finalPassword
            val loaded = gradesClient.fetchGrades(student, password)
            val stamped = if (loaded.updatedAt > 0L) loaded else loaded.copy(updatedAt = clockMillis())
            cacheStore.save(stamped)

            val previous = baselineStore.load()
            val sameStudent = previous != null &&
                (previous.studentLogin.isBlank() || previous.studentLogin == student)
            val changes = if (sameStudent) {
                GradeDiffDetector.diff(previous!!.snapshot, stamped)
            } else {
                emptyList()
            }
            baselineStore.save(GradesBaseline(studentLogin = student, snapshot = stamped))
            if (changes.isNotEmpty() && notificationsEnabled()) {
                notifier.notify(changes)
            }
            stamped
        }
    }

    /**
     * Runs [sync] and swallows network, auth, or payment errors so background workers and
     * schedule refreshes never fail because of Final SIS downtime.
     */
    suspend fun syncSilently(): FinalGradesSnapshot? =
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
