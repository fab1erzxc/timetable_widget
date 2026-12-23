package com.makar1.timetable.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates Final SIS attendance (`std18`) synchronization and independent local caching.
 * Never wipes cached attendance on network/auth errors and never emits push notifications.
 */
class AttendanceRepository(
    private val attendanceClient: FinalAttendanceClient,
    private val credentialsStore: FinalCredentialsStore,
    private val cacheStore: AttendanceCacheStore,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {

    constructor(context: Context) : this(
        appContext = context.applicationContext,
        prefs = AppPrefs(context.applicationContext)
    )

    private constructor(appContext: Context, prefs: AppPrefs) : this(
        attendanceClient = FinalApi(),
        credentialsStore = PrefsFinalCredentialsStore(prefs, SecurePrefs(appContext)),
        cacheStore = PrefsAttendanceCacheStore(prefs)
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
    }

    companion object {
        private val sharedSyncMutex = Mutex()
    }
}
