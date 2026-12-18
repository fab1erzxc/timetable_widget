package com.makar1.timetable.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidWorkDepartureNotifierTest {

    @Test
    fun `formatNotification renders lead time, start time, service, and client`() {
        val (title, body) = AndroidWorkDepartureNotifier.formatNotification(
            title = "Стрижка",
            client = "Саша",
            start = "2026-12-18T14:00",
            leadMinutes = 20
        )

        assertEquals("Пора выходить на работу", title)
        assertEquals("Через 20 мин (14:00) · Стрижка (Саша)", body)
    }

    @Test
    fun `formatNotification omits duplicate or blank client`() {
        val (_, withoutClient) = AndroidWorkDepartureNotifier.formatNotification(
            title = "Окрашивание",
            client = null,
            start = "2026-12-18T09:30",
            leadMinutes = 15
        )
        assertEquals("Через 15 мин (09:30) · Окрашивание", withoutClient)

        val (_, duplicateClient) = AndroidWorkDepartureNotifier.formatNotification(
            title = "Саша",
            client = "саша",
            start = "2026-12-18T09:30",
            leadMinutes = 15
        )
        assertEquals("Через 15 мин (09:30) · Саша", duplicateClient)
    }
}
