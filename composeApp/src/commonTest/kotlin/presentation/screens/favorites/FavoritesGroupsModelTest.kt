package io.github.vrcmteam.vrcm.presentation.screens.favorites

import androidx.lifecycle.ViewModelStore
import com.russhwolf.settings.MapSettings
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.di.supports.PersistentCookiesStorage
import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.data.AccountDto
import io.github.vrcmteam.vrcm.storage.AccountCacheManager
import io.github.vrcmteam.vrcm.storage.AccountDao
import io.github.vrcmteam.vrcm.storage.InMemoryFriendListCacheStore
import io.github.vrcmteam.vrcm.storage.InMemorySecureStorage
import io.github.vrcmteam.vrcm.storage.InMemoryUserProfileCacheStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardConfigDao
import io.github.vrcmteam.vrcm.testing.MainDispatcherTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.koin.core.logger.EmptyLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesGroupsModelTest : MainDispatcherTest() {
    @Test
    fun listThatStartedBeforeLeavingCannotRestoreMembership() = runBlocking {
        val account = AccountDto(userId = "usr_a", username = "a")
        SharedFlowCentre.emitAuthenticated(account)
        val memberships = checkNotNull(SharedFlowCentre.currentSession.value).groupMemberships
        memberships.record("grp_left", "member")
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val fixture = createFixture(account) {
            started.complete(Unit)
            release.await()
            jsonResponse(userGroupsJson("grp_left"))
        }
        try {
            fixture.model.loadIfNeeded()
            withTimeout(3_000) { started.await() }
            memberships.record("grp_left", "inactive")
            release.complete(Unit)
            awaitUntil { fixture.model.state.value.hasLoaded }
            assertEquals("inactive", memberships.state.value["grp_left"])
            assertTrue(fixture.model.state.value.groups.isEmpty())
        } finally {
            release.complete(Unit)
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun accountSwitchClearsLoadedGroupsBeforeNewAccountFinishes() = runBlocking {
        val accountA = AccountDto(userId = "usr_a", username = "a")
        val accountB = AccountDto(userId = "usr_b", username = "b")
        val releaseAccountB = CompletableDeferred<Unit>()
        SharedFlowCentre.emitAuthenticated(accountA)
        val fixture = createFixture(accountA) { request ->
            when (request.url.encodedPath) {
                "/users/usr_a/groups" -> jsonResponse(userGroupsJson("grp_a"))
                "/users/usr_b/groups" -> {
                    releaseAccountB.await()
                    jsonResponse(userGroupsJson("grp_b"))
                }
                else -> error("Unexpected request: ${request.url}")
            }
        }
        try {
            fixture.model.loadIfNeeded()
            awaitUntil { fixture.model.state.value.groups.singleOrNull()?.groupId == "grp_a" }
            fixture.model.beginGroupSelection("grp_a")

            SharedFlowCentre.emitAuthenticated(accountB)
            awaitUntil { fixture.model.state.value.groups.isEmpty() }

            assertTrue(fixture.model.state.value.groups.isEmpty())
            assertEquals("", fixture.model.state.value.searchText)
            assertEquals(SelectionRemovalState(), fixture.model.removalState.value)
            releaseAccountB.complete(Unit)
            awaitUntil { fixture.model.state.value.groups.singleOrNull()?.groupId == "grp_b" }
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun lateOldAccountResponseCannotOverwriteNewAccountGroups() = runBlocking {
        val accountA = AccountDto(userId = "usr_a", username = "a")
        val accountB = AccountDto(userId = "usr_b", username = "b")
        val accountAStarted = CompletableDeferred<Unit>()
        val releaseAccountA = CompletableDeferred<Unit>()
        SharedFlowCentre.emitAuthenticated(accountA)
        val fixture = createFixture(accountA) { request ->
            when (request.url.encodedPath) {
                "/users/usr_a/groups" -> {
                    accountAStarted.complete(Unit)
                    releaseAccountA.await()
                    jsonResponse(userGroupsJson("grp_a_late"))
                }
                "/users/usr_b/groups" -> jsonResponse(userGroupsJson("grp_b"))
                else -> error("Unexpected request: ${request.url}")
            }
        }
        try {
            fixture.model.loadIfNeeded()
            accountAStarted.await()

            SharedFlowCentre.emitAuthenticated(accountB)
            awaitUntil { fixture.model.state.value.groups.singleOrNull()?.groupId == "grp_b" }
            releaseAccountA.complete(Unit)
            yield()

            assertEquals(listOf("grp_b"), fixture.model.state.value.groups.map { it.groupId })
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun sameUserNewSessionCancelsOldRequestAndKeepsNewGenerationResult() = runBlocking {
        val account = AccountDto(userId = "usr_same", username = "same")
        val oldRequestStarted = CompletableDeferred<Unit>()
        val releaseOldRequest = CompletableDeferred<Unit>()
        var requestCount = 0
        SharedFlowCentre.emitAuthenticated(account)
        val fixture = createFixture(account) { request ->
            check(request.url.encodedPath == "/users/usr_same/groups")
            requestCount++
            if (requestCount == 1) {
                oldRequestStarted.complete(Unit)
                releaseOldRequest.await()
                jsonResponse(userGroupsJson("grp_old"))
            } else {
                jsonResponse(userGroupsJson("grp_current"))
            }
        }
        try {
            fixture.model.loadIfNeeded()
            oldRequestStarted.await()

            SharedFlowCentre.emitAuthenticated(account)
            awaitUntil { fixture.model.state.value.groups.singleOrNull()?.groupId == "grp_current" }
            releaseOldRequest.complete(Unit)
            yield()

            assertEquals(listOf("grp_current"), fixture.model.state.value.groups.map { it.groupId })
            assertTrue(requestCount >= 2)
        } finally {
            releaseOldRequest.complete(Unit)
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun groupLeaveRemovesSuccessesAndKeepsFailuresSelected() = runBlocking {
        val account = AccountDto(userId = "usr_owner", username = "owner")
        val leaveRequests = mutableListOf<String>()
        SharedFlowCentre.emitAuthenticated(account)
        val fixture = createFixture(account) { request ->
            when (request.url.encodedPath) {
                "/users/usr_owner/groups" -> jsonResponse(
                    """
                    [
                      {"id":"membership_ok","groupId":"grp_ok","name":"Okay","shortCode":"OK"},
                      {"id":"membership_failed","groupId":"grp_failed","name":"Failed","shortCode":"NO"}
                    ]
                    """.trimIndent()
                )

                "/groups/grp_ok/leave" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    leaveRequests += "grp_ok"
                    respond("", HttpStatusCode.OK)
                }

                "/groups/grp_failed/leave" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    leaveRequests += "grp_failed"
                    respond("unavailable", HttpStatusCode.InternalServerError)
                }

                else -> error("Unexpected request: ${request.url}")
            }
        }
        try {
            fixture.model.loadIfNeeded()
            awaitUntil { fixture.model.state.value.groups.size == 2 }
            val memberships = checkNotNull(SharedFlowCentre.currentSession.value).groupMemberships.state
            assertEquals("member", memberships.value["grp_ok"])

            fixture.model.beginGroupSelection("grp_ok")
            fixture.model.toggleGroupSelection("grp_failed")
            fixture.model.requestGroupLeaveConfirmation()
            fixture.model.confirmGroupLeave()
            awaitUntil {
                val removal = fixture.model.removalState.value
                !removal.isSubmitting && removal.completedCount == 2
            }

            assertEquals(listOf("grp_ok", "grp_failed"), leaveRequests)
            assertEquals(listOf("grp_failed"), fixture.model.state.value.groups.map { it.groupId })
            assertEquals("inactive", memberships.value["grp_ok"])
            assertEquals("member", memberships.value["grp_failed"])
            val removal = fixture.model.removalState.value
            assertTrue(removal.selectionMode)
            assertEquals(setOf("grp_failed"), removal.selectedIds)
            assertEquals(1, removal.successCount)
            assertEquals(1, removal.failureCount)
            assertFalse(removal.confirmationVisible)
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }
}

private class FavoritesGroupsFixture(
    val model: FavoritesGroupsModel,
    private val client: HttpClient,
) {
    fun close() {
        ViewModelStore().apply {
            put("test", model)
            clear()
        }
        client.close()
    }
}

private fun createFixture(
    account: AccountDto,
    handler: MockRequestHandler,
): FavoritesGroupsFixture {
    val logger = EmptyLogger()
    val client = HttpClient(MockEngine) {
        engine { addHandler(handler) }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
    val accountDao = AccountDao(MapSettings(), InMemorySecureStorage()).also {
        it.saveAccountInfo(account)
    }
    val authService = AuthService(
        authApi = AuthApi(client),
        accountDao = accountDao,
        cookiesStorage = PersistentCookiesStorage(logger),
        accountCacheManager = AccountCacheManager(
            friendListCacheStore = InMemoryFriendListCacheStore(),
            userProfileCacheStore = InMemoryUserProfileCacheStore(),
            friendActivityStore = io.github.vrcmteam.vrcm.storage.NoOpFriendActivityCacheStore,
            meetupCardConfigDao = MeetupCardConfigDao(MapSettings()),
            meetupCardAssetStore = MeetupCardAssetStore(FakeFileSystem(), "/assets".toPath()),
        ),
    )
    return FavoritesGroupsFixture(
        FavoritesGroupsModel(UsersApi(client), authService, GroupsApi(client)),
        client,
    )
}

private fun io.ktor.client.engine.mock.MockRequestHandleScope.jsonResponse(content: String) = respond(
    content = content,
    status = HttpStatusCode.OK,
    headers = headersOf(HttpHeaders.ContentType, "application/json"),
)

private fun userGroupsJson(groupId: String) = """
    [{"id":"membership_$groupId","groupId":"$groupId","name":"$groupId","shortCode":"TEST"}]
""".trimIndent()

private suspend fun awaitUntil(predicate: () -> Boolean) {
    withTimeout(3_000) {
        while (!predicate()) yield()
    }
}
