package com.makar1.timetable.data

import android.content.Context
import com.makar1.timetable.notifications.AndroidWorkBookingNotifier
import com.makar1.timetable.util.TimeUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.ZoneId

@Serializable
data class WorkAccountScope(
    val placeId: Long = 0L,
    val staffId: Long = 0L,
    val userId: Long = 0L
) {
    val isValid: Boolean get() = placeId != 0L
}

@Serializable
data class WorkBookingsBaseline(
    val scope: WorkAccountScope = WorkAccountScope(),
    val bookings: List<WorkBookingEntry> = emptyList()
) {
    fun matches(other: WorkAccountScope): Boolean = scope == other
}

interface WorkBaselineStore {
    fun load(): WorkBookingsBaseline?
    fun save(baseline: WorkBookingsBaseline)
    fun clear()
}

class InMemoryWorkBaselineStore(
    private var baseline: WorkBookingsBaseline? = null
) : WorkBaselineStore {
    override fun load(): WorkBookingsBaseline? = baseline
    override fun save(baseline: WorkBookingsBaseline) { this.baseline = baseline }
    override fun clear() { baseline = null }
}

class PrefsWorkBaselineStore(private val prefs: AppPrefs) : WorkBaselineStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): WorkBookingsBaseline? {
        val raw = prefs.workBookingsBaselineJson
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<WorkBookingsBaseline>(raw) }.getOrNull()
    }

    override fun save(baseline: WorkBookingsBaseline) {
        prefs.workBookingsBaselineJson = json.encodeToString(WorkBookingsBaseline.serializer(), baseline)
    }

    override fun clear() {
        prefs.workBookingsBaselineJson = ""
    }
}

fun interface WorkBookingNotifier {
    fun notify(changes: List<WorkBookingChange>)
}

/**
 * Persists the upcoming work-booking baseline per `(placeId, staffId, userId)` and dispatches
 * grouped notifications when [WorkBookingDiffDetector] detects schedule changes.
 *
 * First sync after install, login, or switching salon/account captures the baseline silently.
 */
class WorkBookingChangeTracker(
    private val baselineStore: WorkBaselineStore,
    private val scopeProvider: () -> WorkAccountScope,
    private val notificationsEnabled: () -> Boolean,
    private val notifier: WorkBookingNotifier,
    private val nowProvider: (ZoneId) -> LocalDateTime = { zone -> LocalDateTime.now(zone) }
) {

    suspend fun processSnapshot(snapshot: WidgetSnapshot): List<WorkBookingChange> = sharedMutex.withLock {
        if (!snapshot.sonlineOk) return@withLock emptyList()
        val scope = scopeProvider()
        if (!scope.isValid) return@withLock emptyList()

        val zone = TimeUtils.zone(snapshot.timezone)
        val now = nowProvider(zone)
        val nextEntries = WorkBookingDiffDetector.extractUpcomingEntries(snapshot, now)
        val previous = baselineStore.load()

        val changes = if (previous != null && previous.matches(scope)) {
            WorkBookingDiffDetector.diff(previous.bookings, snapshot, now)
        } else {
            emptyList()
        }

        baselineStore.save(
            WorkBookingsBaseline(
                scope = scope,
                bookings = nextEntries
            )
        )

        if (changes.isNotEmpty() && notificationsEnabled()) {
            notifier.notify(changes)
        }
        changes
    }

    companion object {
        private val sharedMutex = Mutex()

        fun from(context: Context): WorkBookingChangeTracker {
            val app = context.applicationContext
            val prefs = AppPrefs(app)
            return WorkBookingChangeTracker(
                baselineStore = PrefsWorkBaselineStore(prefs),
                scopeProvider = {
                    WorkAccountScope(
                        placeId = prefs.placeId,
                        staffId = prefs.staffId,
                        userId = prefs.userId
                    )
                },
                notificationsEnabled = { prefs.effectiveNotifyWorkBookingChanges },
                notifier = AndroidWorkBookingNotifier(app)
            )
        }
    }
}
