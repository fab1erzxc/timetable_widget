package com.makar1.timetable.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SonlineWorkSourceTest {

    private class InMemoryWorkSession : WorkSessionStore {
        override var token: String = ""
        override var login: String = ""
        override var password: String = ""
        override var userName: String = ""
        override var userLogin: String = ""
        override var userId: Long = 0L
        override var staffId: Long = 0L
        override var placeId: Long = 0L
        override var placeTitle: String = ""
        override var placesJson: String = ""
        override var mapsJson: String = ""

        override fun clearSession() {
            token = ""
            login = ""
            password = ""
            userName = ""
            userLogin = ""
            userId = 0L
            staffId = 0L
            placeId = 0L
            placeTitle = ""
            placesJson = ""
            mapsJson = ""
        }
    }

    private class FakeSonlineClient : SonlineClient {
        var loginCalls = 0
        var placesCalls = 0
        var globalMapsCalls = 0
        var timelineCalls = 0
        var nextLoginUser = SonlineUser(1L, "master", "Master", "tok-1", 42L, true)
        var nextPlaces = listOf(SonlinePlace(10L, "Main Salon", "Center"))
        var nextMaps = SonlineMaps(services = mapOf(1L to "Стрижка"), fetchedAt = System.currentTimeMillis())
        var onLogin: (suspend () -> SonlineUser)? = null
        var onPlaces: (suspend (String) -> List<SonlinePlace>)? = null
        var onTimeline: (String) -> Map<LocalDate, List<ScheduleEvent>> = { emptyMap() }

        override suspend fun login(login: String, password: String): SonlineUser {
            loginCalls++
            return onLogin?.invoke() ?: nextLoginUser
        }

        override suspend fun places(token: String): List<SonlinePlace> {
            placesCalls++
            return onPlaces?.invoke(token) ?: nextPlaces
        }

        override suspend fun timelineRange(
            token: String,
            placeId: Long,
            from: LocalDate,
            to: LocalDate,
            maps: SonlineMaps,
            staffId: Long,
            staffName: String?
        ): Map<LocalDate, List<ScheduleEvent>> {
            timelineCalls++
            return onTimeline(token)
        }

        override suspend fun globalMaps(token: String, placeId: Long): SonlineMaps {
            globalMapsCalls++
            return nextMaps
        }
    }

    @Test
    fun `fetchRange fails immediately without token and does not call API`() = runBlocking {
        val client = FakeSonlineClient()
        val session = InMemoryWorkSession()
        val source = SonlineWorkSource(client, session)

        val today = LocalDate.of(2026, 12, 9)
        val result = source.fetchRange(today, today.plusDays(6))

        assertTrue(result is WorkFetchResult.Failure)
        assertEquals("Sonline: войдите в аккаунт", (result as WorkFetchResult.Failure).message)
        assertEquals(0, client.timelineCalls)
    }

    @Test
    fun `fetchRange re-logins on bad-token and retries with fresh token`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val expectedEvent = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "${today}T14:00",
            end = "${today}T15:00"
        )
        val client = FakeSonlineClient().apply {
            nextLoginUser = SonlineUser(1L, "master", "Master", "fresh-token", 42L, true)
            onTimeline = { token ->
                if (token == "expired-token") throw ApiException("bad-token", "expired", 401)
                mapOf(today to listOf(expectedEvent))
            }
        }
        val session = InMemoryWorkSession().apply {
            token = "expired-token"
            login = "master"
            password = "secret"
            staffId = 42L
            placeId = 10L
        }
        val source = SonlineWorkSource(client, session)

        val result = source.fetchRange(today, today.plusDays(6))

        assertTrue(result is WorkFetchResult.Success)
        assertEquals(listOf("w1"), (result as WorkFetchResult.Success).byDay[today]?.map { it.id })
        assertEquals("fresh-token", session.token)
        assertEquals(1, client.loginCalls)
        assertEquals(2, client.timelineCalls)
    }

    @Test
    fun `login detects account change and loads places`() = runBlocking {
        val client = FakeSonlineClient()
        val session = InMemoryWorkSession().apply {
            staffId = 99L
        }
        val source = SonlineWorkSource(client, session)

        val loginResult = source.login("master", "secret")

        assertTrue(loginResult.accountChanged)
        assertEquals(42L, session.staffId)
        assertEquals("tok-1", session.token)
        assertEquals(10L, source.currentPlaceId())
        assertEquals(1, source.places().size)

        client.nextLoginUser = SonlineUser(1L, "master", "Master", "tok-2", 42L, true)
        val secondLogin = source.login("master", "secret")
        assertFalse(secondLogin.accountChanged)
    }

    @Test
    fun `ensureMaps reuses fresh cache and selectPlace clears mapsJson`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val client = FakeSonlineClient()
        val session = InMemoryWorkSession().apply {
            token = "tok-1"
            placeId = 10L
            staffId = 42L
        }
        val source = SonlineWorkSource(client, session)

        source.fetchRange(today, today.plusDays(6))
        source.fetchRange(today, today.plusDays(6))
        assertEquals(1, client.globalMapsCalls)

        source.selectPlace(20L, "Second Salon")
        assertEquals("", session.mapsJson)
        assertEquals(20L, source.currentPlaceId())

        source.fetchRange(today, today.plusDays(6))
        assertEquals(2, client.globalMapsCalls)
    }

    @Test
    fun `currencySymbol resolves from cached SonlineMaps and defaults to euro`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val client = FakeSonlineClient().apply {
            nextMaps = SonlineMaps(
                services = mapOf(1L to "Стрижка"),
                fetchedAt = System.currentTimeMillis(),
                currencySymbol = "$"
            )
        }
        val session = InMemoryWorkSession().apply {
            token = "tok-1"
            placeId = 10L
            staffId = 42L
        }
        val source = SonlineWorkSource(client, session)
        assertEquals("€", source.currencySymbol())

        source.fetchRange(today, today.plusDays(6))
        assertEquals("$", source.currencySymbol())
    }

    @Test
    fun `concurrent withAuth calls serialize re-login via authMutex and reuse refreshed token`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val loginStarted = CompletableDeferred<Unit>()
        val releaseLogin = CompletableDeferred<Unit>()
        val client = FakeSonlineClient().apply {
            onLogin = {
                loginStarted.complete(Unit)
                releaseLogin.await()
                SonlineUser(1L, "master", "Master", "fresh-token", 42L, true)
            }
            onPlaces = { token ->
                if (token == "expired-token") throw ApiException("bad-token", "expired", 401)
                listOf(SonlinePlace(10L, "Main Salon"))
            }
            onTimeline = { token ->
                if (token == "expired-token") throw ApiException("bad-token", "expired", 401)
                emptyMap()
            }
        }
        val session = InMemoryWorkSession().apply {
            token = "expired-token"
            login = "master"
            password = "secret"
            staffId = 42L
            placeId = 10L
        }
        val source = SonlineWorkSource(client, session)

        val placesDeferred = async(Dispatchers.Default) { source.loadPlaces() }
        val timelineDeferred = async(Dispatchers.Default) { source.fetchRange(today, today.plusDays(6)) }

        loginStarted.await()
        delay(30)
        releaseLogin.complete(Unit)

        val places = placesDeferred.await()
        val timeline = timelineDeferred.await()

        assertEquals(1, places.size)
        assertTrue(timeline is WorkFetchResult.Success)
        assertEquals("fresh-token", session.token)
        assertEquals(1, client.loginCalls)
    }
}
