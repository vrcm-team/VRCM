package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import androidx.lifecycle.ViewModelStore
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupCalendarEvent
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.presentation.screens.group.createRepresentationAuthService
import io.github.vrcmteam.vrcm.presentation.screens.group.respondJson
import io.github.vrcmteam.vrcm.service.data.AccountDto
import io.github.vrcmteam.vrcm.testing.MainDispatcherTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupCalendarTest : MainDispatcherTest() {
    @Test
    fun daylightSavingFallbackPreservesRealOrderAndSkipsUnpublishedDays() {
        val month = LocalDate(2026, 11, 1)
        val zone = TimeZone.of("America/Los_Angeles")
        val before = GroupCalendarEvent("a", "First", "2026-11-01T08:45:00Z", "2026-11-01T09:00:00Z")
        val after = GroupCalendarEvent("b", "Second", "2026-11-01T09:15:00Z", "2026-11-01T10:00:00Z")
        val finalNight = GroupCalendarEvent("c", "Last", "2026-12-01T06:00:00Z", "2026-12-01T08:00:00Z")
        val unpublished = GroupCalendarEvent("d", "Draft", "2026-11-15T18:00:00Z", "2026-11-15T19:00:00Z", isDraft = true)
        val events = listOf(after, finalNight, unpublished, before).eventsByDay(month, zone, emptyMap())

        assertEquals(listOf("First", "Second"), events.getValue(month).map { it.event.title })
        val calendar = GroupCalendarState(today = LocalDate(2026, 11, 2), events = events)
        assertEquals(LocalDate(2026, 11, 30), calendar.selectedDay)
    }

    @Test
    fun localMonthIncludesNewYearAcrossPagesAndKeepsDistinctOccurrences() = runBlocking {
        val january = LocalDate(2027, 1, 1)
        val zone = TimeZone.of("Asia/Shanghai")
        val midnight = eventJson("2026-12-31T16:00:00Z", "2026-12-31T17:00:00Z")
        val second = eventJson("2027-01-01T12:00:00Z", "2027-01-01T13:00:00Z")
        val february = eventJson("2027-01-31T16:00:00Z", "2027-01-31T17:00:00Z")
        val client = calendarClient { request ->
            assertEquals("/calendar", request.url.encodedPath)
            val query = request.url.parameters
            when (query["date"] to query["offset"]) {
                "2026-12-01T00:00:00Z" to "0" -> respondJson("""{"results":[$midnight],"hasNext":false}""")
                "2027-01-01T00:00:00Z" to "0" -> respondJson("""{"results":[$february,$midnight],"hasNext":true}""")
                "2027-01-01T00:00:00Z" to "2" -> respondJson("""{"results":[$second],"hasNext":false}""")
                else -> error("Unexpected calendar request: ${request.url}")
            }
        }
        try {
            val api = GroupsApi(client)
            val events = january.calendarQueryMonths(zone).flatMap { api.getUserCalendarEvents(it) }
                .eventsByDay(january, zone, mapOf("grp_a" to "Group A"))
            assertEquals(listOf(january), events.keys.toList())
            assertEquals(listOf(0, 20), events.getValue(january).map { it.start.hour })
            assertEquals("Group A", events.getValue(january).first().groupName)
        } finally {
            client.close()
        }
    }

    @Test
    fun calendarSurvivesRoomFailureAndDropsOldAccountWhileNewEventsLoad() = runBlocking {
        val account = AccountDto(userId = "usr_a", username = "a")
        val month = localToday().monthStart
        val day = LocalDate(month.year, month.month, 15)
        val event = eventJson("${day}T10:00:00Z", "${day}T11:00:00Z")
        val releaseNewUser = CompletableDeferred<Unit>()
        val client = calendarClient { request ->
            when (request.url.encodedPath) {
                "/users/usr_a/instances/groups" -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                "/users/usr_a/groups" -> respondJson("""[{"groupId":"grp_a","name":"Group A"}]""")
                "/users/usr_b/instances/groups" -> respondJson("""{"instances":[]}""")
                "/calendar" -> {
                    if (SharedFlowCentre.currentSession.value?.token?.userId == "usr_a") {
                        respondJson("""{"results":[$event]}""")
                    } else {
                        releaseNewUser.await()
                        respondJson("""{"results":[]}""")
                    }
                }
                else -> error("Unexpected request: ${request.url}")
            }
        }
        val auth = createRepresentationAuthService(client, account)
        val store = ViewModelStore()
        try {
            SharedFlowCentre.emitAuthenticated(account)
            val model = GroupInstancePagerModel(GroupsApi(client), UsersApi(client), auth)
            store.put("groups", model)
            withTimeout(5_000) {
                model.loadIfNeeded()
                assertTrue(model.state.first { it.hasLoaded }.error != null)
                val calendar = model.calendar.first { !it.isLoading }
                assertEquals("Group A", calendar.events.values.single().single().groupName)
                SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_b", username = "b"))
                assertTrue(model.calendar.first { it.isLoading }.events.isEmpty())
                releaseNewUser.complete(Unit)
                val next = model.calendar.first { !it.isLoading }
                assertFalse(next.failed)
                assertTrue(next.events.isEmpty())
            }
        } finally {
            releaseNewUser.complete(Unit)
            store.clear()
            auth.closeAndJoin()
            client.close()
            SharedFlowCentre.emitLogout()
        }
    }

    private fun eventJson(start: String, end: String) = """
        {"id":"cal_1","ownerId":"grp_a","title":"Party","startsAt":"$start","endsAt":"$end","imageUrl":null}
    """.trimIndent()

    private fun calendarClient(handler: MockRequestHandler) = HttpClient(MockEngine) {
        engine { addHandler(handler) }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
}
