package com.makar1.timetable.data

import com.makar1.timetable.work.BackgroundSyncCoordinator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class WorkBookingChangeTrackerTest {

    private val today = LocalDate.of(2026, 12, 18)
    private val now = LocalDateTime.of(2026, 12, 18, 12, 0)

    private fun workEvent(
        orderId: String,
        date: LocalDate = today,
        startHm: String = "14:00",
        endHm: String = "15:00",
        title: String = "Стрижка",
        client: String? = "Саша",
        statusCode: Int? = 10
    ): ScheduleEvent = ScheduleEvent(
        id = "work-$orderId-$date-$startHm",
        kind = ScheduleEvent.KIND_WORK,
        title = title,
        client = client,
        start = "${date}T$startHm",
        end = "${date}T$endHm",
        statusCode = statusCode,
        sourceOrderId = orderId
    )

    private fun snapshotOf(
        eventsByOffset: Map<Long, List<ScheduleEvent>> = emptyMap(),
        sonlineOk: Boolean = true
    ): WidgetSnapshot {
        val week = (0L..6L).map { offset ->
            val date = today.plusDays(offset)
            DayEvents(date = date.toString(), events = eventsByOffset[offset].orEmpty())
        }
        return WidgetSnapshot(
            date = today.toString(),
            events = week[0].events,
            tomorrow = week[1].events,
            week = week,
            sonlineOk = sonlineOk,
            timezone = "Europe/Bucharest"
        )
    }

    @Test
    fun `first sync captures baseline silently and second sync notifies grouped changes`() = runBlocking {
        val store = InMemoryWorkBaselineStore()
        val notifications = mutableListOf<List<WorkBookingChange>>()
        val tracker = WorkBookingChangeTracker(
            baselineStore = store,
            scopeProvider = { WorkAccountScope(placeId = 10L, staffId = 42L, userId = 1L) },
            notificationsEnabled = { true },
            notifier = { notifications += it },
            nowProvider = { now }
        )

        val initial = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(orderId = "1", startHm = "14:00", endHm = "15:00"),
                    workEvent(orderId = "2", startHm = "16:00", endHm = "17:00")
                )
            )
        )
        val firstChanges = tracker.processSnapshot(initial)
        assertTrue(firstChanges.isEmpty())
        assertTrue(notifications.isEmpty())
        assertNotNull(store.load())
        assertEquals(2, store.load()!!.bookings.size)

        // Second sync: order 1 rescheduled, order 2 canceled, order 3 added.
        val updated = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(orderId = "1", startHm = "15:00", endHm = "16:00"),
                    workEvent(
                        orderId = "2",
                        startHm = "16:00",
                        endHm = "17:00",
                        statusCode = ScheduleEvent.STATUS_CANCELED_SALON
                    ),
                    workEvent(orderId = "3", startHm = "18:00", endHm = "19:00", title = "Борода")
                )
            )
        )
        val secondChanges = tracker.processSnapshot(updated)
        assertEquals(3, secondChanges.size)
        assertEquals(1, notifications.size)
        assertEquals(3, notifications.single().size)
        assertTrue(notifications.single().any { it is WorkBookingChange.Rescheduled && it.current.orderId == "1" })
        assertTrue(notifications.single().any { it is WorkBookingChange.Canceled && it.booking.orderId == "2" })
        assertTrue(notifications.single().any { it is WorkBookingChange.Added && it.booking.orderId == "3" })
    }

    @Test
    fun `switching salon or staff captures new baseline silently without notifications`() = runBlocking {
        val store = InMemoryWorkBaselineStore()
        var currentScope = WorkAccountScope(placeId = 10L, staffId = 42L, userId = 1L)
        val notifications = mutableListOf<List<WorkBookingChange>>()
        val tracker = WorkBookingChangeTracker(
            baselineStore = store,
            scopeProvider = { currentScope },
            notificationsEnabled = { true },
            notifier = { notifications += it },
            nowProvider = { now }
        )

        tracker.processSnapshot(
            snapshotOf(mapOf(0L to listOf(workEvent(orderId = "10", startHm = "14:00"))))
        )

        // Switch salon -> silent baseline reset
        currentScope = WorkAccountScope(placeId = 20L, staffId = 42L, userId = 1L)
        val afterSalonSwitch = tracker.processSnapshot(
            snapshotOf(mapOf(0L to listOf(workEvent(orderId = "99", startHm = "15:00"))))
        )
        assertTrue(afterSalonSwitch.isEmpty())
        assertTrue(notifications.isEmpty())
        assertEquals(20L, store.load()?.scope?.placeId)
        assertEquals(listOf("99"), store.load()?.bookings?.map { it.orderId })

        // Switch staff/account -> silent baseline reset
        currentScope = WorkAccountScope(placeId = 20L, staffId = 77L, userId = 2L)
        val afterAccountSwitch = tracker.processSnapshot(
            snapshotOf(mapOf(0L to listOf(workEvent(orderId = "100", startHm = "16:00"))))
        )
        assertTrue(afterAccountSwitch.isEmpty())
        assertTrue(notifications.isEmpty())
        assertEquals(77L, store.load()?.scope?.staffId)
    }

    @Test
    fun `offline snapshot does not alter baseline and disabled notifications still advance baseline silently`() = runBlocking {
        val store = InMemoryWorkBaselineStore()
        var enabled = false
        val notifications = mutableListOf<List<WorkBookingChange>>()
        val tracker = WorkBookingChangeTracker(
            baselineStore = store,
            scopeProvider = { WorkAccountScope(placeId = 10L, staffId = 42L, userId = 1L) },
            notificationsEnabled = { enabled },
            notifier = { notifications += it },
            nowProvider = { now }
        )

        tracker.processSnapshot(
            snapshotOf(mapOf(0L to listOf(workEvent(orderId = "1", startHm = "14:00"))))
        )

        // Offline snapshot with empty work should not touch baseline.
        tracker.processSnapshot(snapshotOf(emptyMap(), sonlineOk = false))
        assertEquals(listOf("1"), store.load()?.bookings?.map { it.orderId })
        assertTrue(notifications.isEmpty())

        // While disabled, a new booking updates baseline silently.
        tracker.processSnapshot(
            snapshotOf(
                mapOf(
                    0L to listOf(
                        workEvent(orderId = "1", startHm = "14:00"),
                        workEvent(orderId = "2", startHm = "16:00")
                    )
                )
            )
        )
        assertTrue(notifications.isEmpty())
        assertEquals(listOf("1", "2"), store.load()?.bookings?.map { it.orderId })

        // Re-enable notifications: identical snapshot emits nothing.
        enabled = true
        tracker.processSnapshot(
            snapshotOf(
                mapOf(
                    0L to listOf(
                        workEvent(orderId = "1", startHm = "14:00"),
                        workEvent(orderId = "2", startHm = "16:00")
                    )
                )
            )
        )
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun `integrates with BackgroundSyncCoordinator onSnapshotRefreshed hook`() = runBlocking {
        val store = InMemoryWorkBaselineStore()
        val notifications = mutableListOf<List<WorkBookingChange>>()
        val tracker = WorkBookingChangeTracker(
            baselineStore = store,
            scopeProvider = { WorkAccountScope(placeId = 10L, staffId = 42L, userId = 1L) },
            notificationsEnabled = { true },
            notifier = { notifications += it },
            nowProvider = { now }
        )

        var currentSnapshot = snapshotOf(
            mapOf(0L to listOf(workEvent(orderId = "50", startHm = "14:00", endHm = "15:00")))
        )
        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = { currentSnapshot },
            publishWidget = {},
            onSnapshotRefreshed = { snapshot -> tracker.processSnapshot(snapshot) }
        )

        coordinator.runBackgroundRefresh()
        assertTrue(notifications.isEmpty())

        currentSnapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    workEvent(orderId = "50", startHm = "14:00", endHm = "15:00"),
                    workEvent(orderId = "51", startHm = "17:00", endHm = "18:00", title = "Укладка")
                )
            )
        )
        coordinator.runBackgroundRefresh()

        assertEquals(1, notifications.size)
        val added = notifications.single().single() as WorkBookingChange.Added
        assertEquals("51", added.booking.orderId)
        assertEquals("Укладка", added.booking.title)
    }
}
