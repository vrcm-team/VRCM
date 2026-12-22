package io.github.vrcmteam.vrcm.service

import com.russhwolf.settings.MapSettings
import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.di.supports.PersistentCookiesStorage
import io.github.vrcmteam.vrcm.network.api.attributes.AUTH_COOKIE
import io.github.vrcmteam.vrcm.network.api.attributes.TWO_FACTOR_AUTH_COOKIE
import io.github.vrcmteam.vrcm.network.api.attributes.AuthState
import io.github.vrcmteam.vrcm.network.api.attributes.TWO_FACTOR_AUTH_COOKIE
import io.github.vrcmteam.vrcm.network.api.avatars.AvatarsApi
import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.profile.data.ProfileAppearanceData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.data.UserData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.github.vrcmteam.vrcm.network.websocket.data.content.FriendUpdateContent
import io.github.vrcmteam.vrcm.network.websocket.data.content.SocketUserUpdate
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthCardPage
import io.github.vrcmteam.vrcm.presentation.screens.avatar.NetworkAvatarSelector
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
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceCodeStatus
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.http.Url
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import io.ktor.utils.io.core.readText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.koin.core.logger.EmptyLogger
import org.koin.core.logger.Level
import org.koin.core.logger.Logger
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthServiceTest : MainDispatcherTest() {
    @AfterTest
    fun clearSession() = runTest { SharedFlowCentre.emitLogout() }

    @Test
    fun profileEditsReplaceLanguageTagsAndKeepClearedLinksAfterRefresh() = runTest {
        val account = cachedAccount()
        val body = currentUserJson(account).replace("\"tags\":[]", "\"tags\":[\"system_supporter\",\"language_eng\"]")
        val fixture = fixture { jsonResponse(body) }
        try {
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            val token = SharedFlowCentre.currentSession.value!!.token
            val saved = fixture.service.applyProfileUpdate(
                token,
                ProfileAppearanceData(id = account.userId, bio = "New bio", bioLinks = listOf("https://example.com"), languages = listOf("jpn")),
                user = null,
            )!!
            assertEquals("New bio", saved.bio)
            assertEquals(listOf("jpn"), saved.speakLanguages)
            assertTrue("system_supporter" in saved.tags)

            val publicProfile = ProfileAppearanceData(id = account.userId, bio = "", bioLinks = emptyList(), languages = emptyList())
            val user = Json { ignoreUnknownKeys = true }.decodeFromString<UserData>(body)
            val refreshed = fixture.service.applyOwnProfileRefresh(user, publicProfile)!!
            assertEquals("", refreshed.bio)
            assertEquals(emptyList(), refreshed.bioLinks)
            assertEquals(emptyList(), refreshed.speakLanguages)
            assertTrue("system_supporter" in refreshed.tags)
            assertEquals(refreshed, fixture.service.currentUserState.value)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun profileEditCannotApplyAfterLogoutOrForAnotherUser() = runTest {
        val fixture = fixture { jsonResponse(currentUserJson(cachedAccount())) }
        try {
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            val token = SharedFlowCentre.currentSession.value!!.token
            val original = fixture.service.currentUserState.value
            assertNull(fixture.service.applyProfileUpdate(token, ProfileAppearanceData(id = "usr_other", bio = "Wrong account"), null))
            assertEquals(original, fixture.service.currentUserState.value)
            fixture.service.logout()
            assertNull(fixture.service.applyProfileUpdate(token, ProfileAppearanceData(id = token.userId, bio = "Late response"), null))
            assertNull(fixture.service.currentUserState.value)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun loginAcceptsAuthResponseWithoutOptionalProfileFields() = runTest {
        val account = cachedAccount()
        val response = Json.parseToJsonElement(currentUserJson(account)).jsonObject
            .filterKeys { it !in setOf("bioLinks", "profilePicOverride", "userIcon") }
            .let(::JsonObject)
        val fixture = fixture { jsonResponse(Json.encodeToString(response)) }

        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        assertEquals(emptyList(), fixture.service.currentUserState.value?.bioLinks)
        assertEquals("", fixture.service.currentUserState.value?.profilePicOverride)
        assertEquals("", fixture.service.currentUserState.value?.userIcon)
        fixture.client.close()
    }

    @Test
    fun publicProfileRestoresFieldsMovedOutOfUserResponse() {
        val account = cachedAccount()
        val user = Json { ignoreUnknownKeys = true }
            .decodeFromString<CurrentUserData>(currentUserJson(account))

        val enriched = user.mergePublicProfile(
            ProfileAppearanceData(
                id = account.userId,
                bio = "Public profile bio",
                bioLinks = listOf("https://example.invalid"),
                displayName = "Public display name",
                iconUrl = "https://api.vrchat.cloud/file/file_profile/1/file",
                pronouns = "they/them",
                bannerType = "color",
                bannerUrl = "https://api.vrchat.cloud/api/1/file/file_banner/1/file",
                bannerCustomUrl = "https://api.vrchat.cloud/api/1/file/file_custom/1/file",
                bannerColor = "#123456",
                iconFrame = "invt_frame_1",
                profileEffect = "invt_effect_1",
            ),
        )

        assertEquals("Public profile bio", enriched.bio)
        assertEquals(listOf("https://example.invalid"), enriched.bioLinks)
        assertEquals("Public display name", enriched.displayName)
        assertEquals(
            "https://api.vrchat.cloud/file/file_profile/1/file",
            enriched.userIcon,
        )
        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_profile/1/1024",
            enriched.profileImageUrl,
        )
        assertEquals("they/them", enriched.pronouns)
        assertEquals("color", enriched.bannerType)
        assertEquals("https://api.vrchat.cloud/api/1/file/file_banner/1/file", enriched.bannerUrl)
        assertEquals("https://api.vrchat.cloud/api/1/file/file_custom/1/file", enriched.bannerCustomUrl)
        assertEquals("#123456", enriched.bannerColor)
        assertEquals("invt_frame_1", enriched.iconFrame)
        assertEquals("invt_effect_1", enriched.profileEffect)
    }

    @Test
    fun currentUserProfileImageUrlPrefersIconOverCurrentAvatar() {
        val account = cachedAccount()
        val base = Json { ignoreUnknownKeys = true }
            .decodeFromString<CurrentUserData>(currentUserJson(account))
            .copy(
                currentAvatarImageUrl = "https://api.vrchat.cloud/api/1/file/file_avatar/1/file",
                profilePicOverride = "",
                profileIconUrl = "",
                userIcon = "",
            )

        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_avatar/1/1024",
            base.profileImageUrl,
        )

        val withIcon = base.copy(
            profileIconUrl = "https://api.vrchat.cloud/api/1/image/file_icon/2/256",
        )
        assertEquals(
            "https://api.vrchat.cloud/api/1/image/file_icon/2/1024",
            withIcon.profileImageUrl,
        )
    }

    @Test
    fun cachedCookieRestoresWithOneRequest() = runTest {
        val requests = mutableListOf<Pair<String?, String?>>()
        val fixture = fixture { request ->
            requests += request.headers[HttpHeaders.Cookie] to request.headers[HttpHeaders.Authorization]
            jsonResponse(currentUserJson(cachedAccount()))
        }

        val result = fixture.service.restoreAuth()

        assertIs<AuthState.Authed>(result)
        assertEquals(1, requests.size)
        assertTrue(requests.single().first.orEmpty().contains("auth=cached-auth"))
        assertTrue(requests.single().first.orEmpty().contains("twoFactorAuth=cached-2fa"))
        assertEquals("usr_cached", fixture.service.currentUserState.value?.id)
        fixture.client.close()
    }

    @Test
    fun homeWorldUpdateRetriesAuthenticationAndPublishesServerResponse() = runTest {
        var updateRequests = 0
        val fixture = fixture { request ->
            when (request.method) {
                HttpMethod.Put -> {
                    updateRequests++
                    if (updateRequests == 1) {
                        respond(
                            content = "expired",
                            status = HttpStatusCode.Unauthorized,
                        )
                    } else {
                        jsonResponse(
                            currentUserJson(
                                account = cachedAccount(),
                                homeLocation = "wrld_server_authoritative",
                            )
                        )
                    }
                }
                else -> jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())

        val result = HomeWorldService(
            usersApi = UsersApi(fixture.client),
            authService = fixture.service,
        ).setHomeWorld("wrld_requested")

        assertEquals("wrld_server_authoritative", result.getOrThrow())
        assertEquals("wrld_server_authoritative", fixture.service.currentUserState.value?.homeLocation)
        assertEquals(2, updateRequests)
        fixture.client.close()
    }

    @Test
    fun resetHomeWorldRetriesWithTheRefreshedSessionToken() = runTest {
        var updateRequests = 0
        val fixture = fixture { request ->
            when (request.method) {
                HttpMethod.Put -> {
                    updateRequests++
                    if (updateRequests == 1) {
                        respond(
                            content = "expired",
                            status = HttpStatusCode.Unauthorized,
                        )
                    } else {
                        jsonResponse(currentUserJson(cachedAccount(), homeLocation = ""))
                    }
                }

                else -> jsonResponse(
                    currentUserJson(cachedAccount(), homeLocation = "wrld_confirmed")
                )
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val sessionToken = requireNotNull(SharedFlowCentre.currentSession.value).token

        val result = HomeWorldService(UsersApi(fixture.client), fixture.service).resetHomeWorld(
            expectedWorldId = "wrld_confirmed",
            expectedSessionToken = sessionToken,
        )

        assertEquals("", result.getOrThrow())
        assertEquals(2, updateRequests)
        assertEquals("", fixture.service.currentUserState.value?.homeLocation)
        fixture.client.close()
    }

    @Test
    fun resetHomeWorldUsesCurrentTokenAfterSameAccountSessionRotation() = runTest {
        var putRequests = 0
        val fixture = fixture { request ->
            when (request.method) {
                HttpMethod.Put -> {
                    putRequests++
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = ""))
                }

                else -> jsonResponse(
                    currentUserJson(cachedAccount(), homeLocation = "wrld_confirmed")
                )
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val confirmedSession = requireNotNull(SharedFlowCentre.currentSession.value)

        assertIs<AuthState.Authed>(
            fixture.service.login(cachedAccount().username, cachedAccount().password.orEmpty())
        )
        val rotatedSession = requireNotNull(SharedFlowCentre.currentSession.value)
        assertEquals(confirmedSession.token.userId, rotatedSession.token.userId)
        assertFalse(confirmedSession.token == rotatedSession.token)

        val result = HomeWorldService(UsersApi(fixture.client), fixture.service).resetHomeWorld(
            expectedWorldId = "wrld_confirmed",
            expectedSessionToken = confirmedSession.token,
        )

        assertEquals("", result.getOrThrow())
        assertEquals(1, putRequests)
        fixture.client.close()
    }

    @Test
    fun accountSwitchRejectsLateHomeWorldResponse() = runTest {
        val updateStarted = CompletableDeferred<Unit>()
        val releaseUpdate = CompletableDeferred<Unit>()
        val fixture = fixture { request ->
            if (request.method == HttpMethod.Put) {
                updateStarted.complete(Unit)
                releaseUpdate.await()
                jsonResponse(
                    currentUserJson(
                        account = cachedAccount(),
                        homeLocation = "wrld_late",
                    )
                )
            } else {
                jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val update = async(start = CoroutineStart.UNDISPATCHED) {
            HomeWorldService(
                usersApi = UsersApi(fixture.client),
                authService = fixture.service,
            ).setHomeWorld("wrld_requested")
        }
        updateStarted.await()

        SharedFlowCentre.emitAuthenticated(AccountDto(userId = "usr_other", username = "other"))
        releaseUpdate.complete(Unit)

        assertIs<HomeWorldSessionChangedException>(update.await().exceptionOrNull())
        assertTrue(fixture.service.currentUserState.value?.homeLocation != "wrld_late")
        fixture.client.close()
    }

    @Test
    fun duplicateHomeWorldUpdateIsRejectedUntilTheFirstRequestFinishes() = runTest {
        val firstUpdateStarted = CompletableDeferred<Unit>()
        val releaseFirstUpdate = CompletableDeferred<Unit>()
        var updateRequests = 0
        val fixture = fixture { request ->
            if (request.method == HttpMethod.Put) {
                updateRequests++
                if (updateRequests == 1) {
                    firstUpdateStarted.complete(Unit)
                    releaseFirstUpdate.await()
                }
                jsonResponse(
                    currentUserJson(
                        account = cachedAccount(),
                        homeLocation = "wrld_server_$updateRequests",
                    )
                )
            } else {
                jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val homeWorldService = HomeWorldService(UsersApi(fixture.client), fixture.service)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            homeWorldService.setHomeWorld("wrld_first")
        }
        firstUpdateStarted.await()

        assertIs<HomeWorldUpdateInFlightException>(
            homeWorldService.setHomeWorld("wrld_duplicate").exceptionOrNull()
        )
        releaseFirstUpdate.complete(Unit)
        assertEquals("wrld_server_1", first.await().getOrThrow())
        assertEquals(
            "wrld_server_2",
            homeWorldService.setHomeWorld("wrld_after-completion").getOrThrow(),
        )
        assertEquals(2, updateRequests)
        fixture.client.close()
    }

    @Test
    fun resetHomeWorldDoesNotClearAHomeWorldChangedBeforeSubmission() = runTest {
        var updateRequests = 0
        val fixture = fixture { request ->
            if (request.method == HttpMethod.Put) {
                updateRequests++
                jsonResponse(currentUserJson(cachedAccount(), homeLocation = ""))
            } else {
                jsonResponse(currentUserJson(cachedAccount(), homeLocation = "wrld_confirmed"))
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val sessionToken = requireNotNull(SharedFlowCentre.currentSession.value).token
        fixture.service.applyCurrentUserHomeLocation(
            sessionToken = sessionToken,
            userId = sessionToken.userId,
            homeLocation = "wrld_later",
        )

        val result = HomeWorldService(UsersApi(fixture.client), fixture.service).resetHomeWorld(
            expectedWorldId = "wrld_confirmed",
            expectedSessionToken = sessionToken,
        )

        assertIs<HomeWorldStateChangedException>(result.exceptionOrNull())
        assertEquals(0, updateRequests)
        assertEquals("wrld_later", fixture.service.currentUserState.value?.homeLocation)
        fixture.client.close()
    }

    @Test
    fun resetHomeWorldWaitsForUserRefreshBeforeSubmitting() = runTest {
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        var userRequests = 0
        var updateRequests = 0
        val fixture = fixture { request ->
            when {
                request.method == HttpMethod.Put -> {
                    updateRequests++
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = ""))
                }

                request.method == HttpMethod.Get && userRequests++ == 0 ->
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = "wrld_confirmed"))

                request.method == HttpMethod.Get -> {
                    refreshStarted.complete(Unit)
                    releaseRefresh.await()
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = "wrld_later"))
                }

                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val sessionToken = requireNotNull(SharedFlowCentre.currentSession.value).token
        val refresh = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.currentUser(isRefresh = true)
        }
        refreshStarted.await()
        val reset = async(start = CoroutineStart.UNDISPATCHED) {
            HomeWorldService(UsersApi(fixture.client), fixture.service).resetHomeWorld(
                expectedWorldId = "wrld_confirmed",
                expectedSessionToken = sessionToken,
            )
        }

        assertEquals(0, updateRequests)
        releaseRefresh.complete(Unit)
        assertEquals("wrld_later", refresh.await().homeLocation)
        assertIs<HomeWorldStateChangedException>(reset.await().exceptionOrNull())
        assertEquals(0, updateRequests)
        fixture.client.close()
    }

    @Test
    fun newerUserRefreshWinsBeforeHomeWorldResponseCommit() = runTest {
        val updateStarted = CompletableDeferred<Unit>()
        val releaseUpdate = CompletableDeferred<Unit>()
        val refreshStarted = CompletableDeferred<Unit>()
        var userRequests = 0
        val fixture = fixture { request ->
            when {
                request.method == HttpMethod.Put -> {
                    updateStarted.complete(Unit)
                    releaseUpdate.await()
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = ""))
                }

                request.method == HttpMethod.Get && userRequests++ == 0 ->
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = "wrld_confirmed"))

                request.method == HttpMethod.Get -> {
                    refreshStarted.complete(Unit)
                    jsonResponse(currentUserJson(cachedAccount(), homeLocation = "wrld_newer"))
                }

                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        assertIs<AuthState.Authed>(fixture.service.restoreAuth())
        val sessionToken = requireNotNull(SharedFlowCentre.currentSession.value).token
        val reset = async(start = CoroutineStart.UNDISPATCHED) {
            HomeWorldService(UsersApi(fixture.client), fixture.service).resetHomeWorld(
                expectedWorldId = "wrld_confirmed",
                expectedSessionToken = sessionToken,
            )
        }
        updateStarted.await()
        val refresh = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.currentUser(isRefresh = true)
        }

        releaseUpdate.complete(Unit)
        refreshStarted.await()
        assertEquals("wrld_newer", refresh.await().homeLocation)
        assertIs<HomeWorldStateChangedException>(reset.await().exceptionOrNull())
        assertEquals("wrld_newer", fixture.service.currentUserState.value?.homeLocation)
        fixture.client.close()
    }

    @Test
    fun unauthorizedCachedCookieFallsBackToSavedPassword() = runTest {
        val requests = mutableListOf<Pair<String?, String?>>()
        val fixture = fixture { request ->
            val authorization = request.headers[HttpHeaders.Authorization]
            requests += request.headers[HttpHeaders.Cookie] to authorization
            when {
                requests.size == 1 -> respond("expired", HttpStatusCode.Unauthorized)
                else -> jsonResponse(currentUserJson(cachedAccount()))
            }
        }

        val result = fixture.service.restoreAuth()

        assertIs<AuthState.Authed>(result)
        assertEquals(3, requests.size)
        assertNull(requests.first().second)
        assertTrue(requests[1].second.orEmpty().startsWith("Basic "))
        fixture.client.close()
    }

    @Test
    fun explicitLogoutDoesNotRestoreFromSavedPassword() = runTest {
        SharedFlowCentre.emitLogout()
        var requestCount = 0
        val fixture = fixture {
            requestCount++
            error("No request is expected after explicit logout")
        }

        val logoutObserved = async(start = CoroutineStart.UNDISPATCHED) {
            SharedFlowCentre.logout.first()
        }
        fixture.service.logout()
        logoutObserved.await()
        val result = fixture.service.restoreAuth()

        assertNull(result)
        assertEquals(0, requestCount)
        assertNull(fixture.accountDao.currentAccountDtoOrNull()?.authCookie)
        assertNull(fixture.service.currentUserState.value)
        assertEquals(
            "cached-2fa",
            fixture.accountDao.currentAccountDtoOrNull()?.twoFactorAuthCookie,
        )
        fixture.client.close()
    }

    @Test
    fun accountLoginWaitsForSessionBoundRequest() = runTest {
        val secondAccount = AccountDto(
            userId = "usr_second",
            username = "second-user",
            password = "second-password",
            authCookie = "second-auth",
            twoFactorAuthCookie = "second-2fa",
        )
        var requestCount = 0
        val loginStarted = CompletableDeferred<Unit>()
        val fixture = fixture { request ->
            requestCount++
            if (request.headers[HttpHeaders.Authorization] != null) {
                loginStarted.complete(Unit)
                jsonResponse(currentUserJson(secondAccount))
            } else if (requestCount == 1) {
                jsonResponse(currentUserJson(cachedAccount()))
            } else {
                jsonResponse(currentUserJson(secondAccount))
            }
        }
        fixture.accountDao.saveAccountInfo(secondAccount)
        fixture.accountDao.saveAccountInfo(cachedAccount())
        fixture.service.restoreAuth()
        val firstSession = assertNotNull(SharedFlowCentre.currentSession.value)
        val requestStarted = CompletableDeferred<Unit>()
        val finishRequest = CompletableDeferred<Unit>()

        val request = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.runSessionBoundCatching(firstSession.token) {
                requestStarted.complete(Unit)
                finishRequest.await()
                "sent"
            }
        }
        requestStarted.await()
        val login = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.login(secondAccount.username, secondAccount.password.orEmpty())
        }

        assertFalse(loginStarted.isCompleted)
        finishRequest.complete(Unit)
        val response = assertNotNull(request.await())
        assertEquals("sent", response.result.getOrThrow())
        assertEquals(firstSession.token, response.sessionToken)
        assertIs<AuthState.Authed>(login.await())
        assertTrue(loginStarted.isCompleted)
        assertEquals("usr_second", SharedFlowCentre.currentSession.value?.account?.userId)
        fixture.client.close()
    }

    @Test
    fun accountLoginReplacesPreviousCookieContext() = runTest {
        val secondAccount = AccountDto(
            userId = "usr_second",
            username = "second-user",
            password = "second-password",
            authCookie = "second-auth",
            twoFactorAuthCookie = null,
        )
        var requestCount = 0
        var loginCookie: String? = null
        val fixture = fixture { request ->
            requestCount++
            if (request.headers[HttpHeaders.Authorization] != null) {
                loginCookie = request.headers[HttpHeaders.Cookie]
                jsonResponse(currentUserJson(secondAccount))
            } else if (requestCount == 1) {
                jsonResponse(currentUserJson(cachedAccount()))
            } else {
                jsonResponse(currentUserJson(secondAccount))
            }
        }
        fixture.accountDao.saveAccountInfo(secondAccount)
        fixture.accountDao.saveAccountInfo(cachedAccount())
        fixture.service.restoreAuth()

        assertIs<AuthState.Authed>(
            fixture.service.login(secondAccount.username, secondAccount.password.orEmpty())
        )

        assertTrue(loginCookie.orEmpty().contains("auth=second-auth"))
        assertFalse(loginCookie.orEmpty().contains("cached-auth"))
        assertFalse(loginCookie.orEmpty().contains("cached-2fa"))
        fixture.client.close()
    }

    @Test
    fun incompleteAccountLoginInvalidatesPreviousSession() = runTest {
        val secondAccount = AccountDto(
            userId = "usr_second",
            username = "second-user",
            password = "second-password",
            authCookie = "second-auth",
        )
        val fixture = fixture { request ->
            if (request.headers[HttpHeaders.Authorization] != null) {
                jsonResponse("""{"requiresTwoFactorAuth":["totp"]}""")
            } else {
                jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        fixture.accountDao.saveAccountInfo(secondAccount)
        fixture.accountDao.saveAccountInfo(cachedAccount())
        fixture.service.restoreAuth()
        val firstSession = assertNotNull(SharedFlowCentre.currentSession.value)

        assertIs<AuthState.NeedTTFA>(
            fixture.service.login(secondAccount.username, secondAccount.password.orEmpty())
        )

        assertNull(SharedFlowCentre.currentSession.value)
        var requestExecuted = false
        val response = fixture.service.runSessionBoundCatching(firstSession.token) {
            requestExecuted = true
        }
        assertNull(response)
        assertFalse(requestExecuted)
        fixture.client.close()
    }

    @Test
    fun sessionBoundRequestPreservesCancellation() = runTest {
        val fixture = fixture {
            jsonResponse(currentUserJson(cachedAccount()))
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)

        assertFailsWith<CancellationException> {
            fixture.service.runSessionBoundCatching(session.token) {
                throw CancellationException("cancel request")
            }
        }
        fixture.client.close()
    }

    @Test
    fun explicitPresenceRefreshReplacesOlderSocketLocation() = runTest {
        var requestCount = 0
        val fixture = fixture {
            requestCount++
            jsonResponse(
                if (requestCount == 1) {
                    currentUserJson(cachedAccount())
                } else {
                    currentUserJson(
                        account = cachedAccount(),
                        presenceInstance = "offline",
                    )
                }
            )
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)
        fixture.service.applySocketUserLocation("wrld_old:instance", "")

        val refreshed = assertNotNull(
            fixture.service.refreshCurrentUserPresence(session.token)
        )

        assertEquals("offline", refreshed.location)
        assertEquals("offline", fixture.service.currentUserState.value?.location)
        assertEquals("offline", fixture.service.currentUser(isRefresh = true).location)
        fixture.client.close()
    }

    @Test
    fun socketLocationReceivedDuringPresenceRefreshWins() = runTest {
        var requestCount = 0
        val refreshStarted = CompletableDeferred<Unit>()
        val finishRefresh = CompletableDeferred<Unit>()
        val fixture = fixture {
            requestCount++
            if (requestCount == 1) {
                jsonResponse(currentUserJson(cachedAccount()))
            } else {
                refreshStarted.complete(Unit)
                finishRefresh.await()
                jsonResponse(
                    currentUserJson(
                        account = cachedAccount(),
                        presenceInstance = "offline",
                    )
                )
            }
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)
        fixture.service.applySocketUserLocation("wrld_old:instance", "")
        val refresh = async {
            fixture.service.refreshCurrentUserPresence(session.token)
        }
        refreshStarted.await()

        fixture.service.applySocketUserLocation("wrld_new:instance", "")
        finishRefresh.complete(Unit)

        val refreshed = assertNotNull(refresh.await())
        assertEquals("wrld_new:instance", refreshed.location)
        assertEquals("wrld_new:instance", fixture.service.currentUserState.value?.location)
        fixture.client.close()
    }

    @Test
    fun sessionBoundRequestReturnsRetryAuthenticationFailure() = runTest {
        val retryError = IllegalStateException("reauth unavailable")
        val fixture = fixture { request ->
            if (request.headers[HttpHeaders.Authorization] != null) {
                throw retryError
            }
            jsonResponse(currentUserJson(cachedAccount()))
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)
        var attempts = 0

        val response = assertNotNull(
            fixture.service.runSessionBoundCatching(session.token) {
                attempts++
                if (attempts == 1) {
                    throw VRCApiException("Unauthorized", 401, "expired")
                }
                "sent"
            }
        )

        assertEquals("reauth unavailable", response.result.exceptionOrNull()?.message)
        assertEquals(session.token, response.sessionToken)
        assertTrue(SharedFlowCentre.isCurrentSession(session.token))
        fixture.client.close()
    }

    @Test
    fun sessionBoundRequestReturnsRefreshedSessionAfterSuccessfulRetry() = runTest {
        val fixture = fixture {
            jsonResponse(currentUserJson(cachedAccount()))
        }
        fixture.service.restoreAuth()
        val firstSession = assertNotNull(SharedFlowCentre.currentSession.value)
        var attempts = 0

        val response = assertNotNull(
            fixture.service.runSessionBoundCatching(firstSession.token) {
                attempts++
                if (attempts == 1) {
                    throw VRCApiException("Unauthorized", 401, "expired")
                }
                "sent"
            }
        )

        assertEquals(2, attempts)
        assertEquals("sent", response.result.getOrThrow())
        assertEquals(firstSession.account.userId, response.sessionToken.userId)
        assertFalse(response.sessionToken == firstSession.token)
        assertTrue(SharedFlowCentre.isCurrentSession(response.sessionToken))
        fixture.client.close()
    }

    @Test
    fun fallbackAvatarUpdateRequiresMatchingSessionUserAndTarget() = runTest {
        val fixture = fixture {
            jsonResponse(currentUserJson(cachedAccount(), currentAvatar = "avtr_initial"))
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)
        val response = fixture.service.currentUser().copy(
            currentAvatar = "avtr_stale_response",
            fallbackAvatar = "avtr_fallback",
        )

        assertEquals(
            FallbackAvatarUpdateResult.Stale,
            fixture.service.applyFallbackAvatarUpdate(
                sessionToken = AccountSessionToken(session.account.userId, session.token.generation + 1),
                avatarId = "avtr_fallback",
                response = response,
                commitIfCurrent = { error("stale session must not reach commit") },
            ),
        )
        assertEquals(
            FallbackAvatarUpdateResult.InvalidResponse,
            fixture.service.applyFallbackAvatarUpdate(
                sessionToken = session.token,
                avatarId = "avtr_fallback",
                response = response.copy(id = "usr_other"),
                commitIfCurrent = { error("invalid user must not reach commit") },
            ),
        )
        assertEquals(
            FallbackAvatarUpdateResult.InvalidResponse,
            fixture.service.applyFallbackAvatarUpdate(
                sessionToken = session.token,
                avatarId = "avtr_other",
                response = response,
                commitIfCurrent = { error("invalid target must not reach commit") },
            ),
        )

        fixture.service.applyCurrentAvatarUpdate(session.token, "avtr_newer", null, null)
        assertEquals(
            FallbackAvatarUpdateResult.Stale,
            fixture.service.applyFallbackAvatarUpdate(
                sessionToken = session.token,
                avatarId = "avtr_fallback",
                response = response,
                commitIfCurrent = { _ -> false },
            ),
        )
        assertEquals("", fixture.service.currentUserState.value?.fallbackAvatar)
        var publishedInsideTargetCommit = false
        assertEquals(
            FallbackAvatarUpdateResult.Applied,
            fixture.service.applyFallbackAvatarUpdate(
                sessionToken = session.token,
                avatarId = "avtr_fallback",
                response = response,
                commitIfCurrent = { update ->
                    update()
                    publishedInsideTargetCommit =
                        fixture.service.currentUserState.value?.fallbackAvatar == "avtr_fallback"
                    true
                },
            ),
        )
        assertTrue(publishedInsideTargetCommit)
        assertEquals("avtr_fallback", fixture.service.currentUserState.value?.fallbackAvatar)
        assertEquals("avtr_newer", fixture.service.currentUserState.value?.currentAvatar)
        fixture.client.close()
    }

    @Test
    fun sessionBoundRequestReturnsRefreshedSessionAfterRetryFailure() = runTest {
        val retryError = IllegalStateException("photo response failed after reauthentication")
        val fixture = fixture {
            jsonResponse(currentUserJson(cachedAccount()))
        }
        fixture.service.restoreAuth()
        val firstSession = assertNotNull(SharedFlowCentre.currentSession.value)
        var attempts = 0

        val response = assertNotNull(
            fixture.service.runSessionBoundCatching(firstSession.token) {
                attempts++
                if (attempts == 1) {
                    throw VRCApiException("Unauthorized", 401, "expired")
                }
                throw retryError
            }
        )

        assertEquals(2, attempts)
        assertEquals(retryError, response.result.exceptionOrNull())
        assertEquals(firstSession.account.userId, response.sessionToken.userId)
        assertFalse(response.sessionToken == firstSession.token)
        assertTrue(SharedFlowCentre.isCurrentSession(response.sessionToken))
        fixture.client.close()
    }

    @Test
    fun failedLoginDuringRequestRetryReturnsFailureWithoutDroppingTheSession() = runTest {
        val fixture = fixture { request ->
            when {
                request.headers[HttpHeaders.Authorization] != null ->
                    respond("temporarily unavailable", HttpStatusCode.InternalServerError)
                request.url.encodedPath.endsWith("/friends") ->
                    respond("expired", HttpStatusCode.Unauthorized)
                else -> jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        try {
            fixture.service.restoreAuth()
            val session = assertNotNull(SharedFlowCentre.currentSession.value)
            val result = fixture.service.reTryAuthCatching {
                fixture.client.get("auth/user/friends").checkSuccess<String>()
            }
            assertEquals(500, assertIs<VRCApiException>(result.exceptionOrNull()).code)
            assertTrue(SharedFlowCentre.isCurrentSession(session.token))
            assertEquals("cached-auth", fixture.cookies.cookieValue(AUTH_COOKIE))
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun unauthorizedRequestsReplaceRejectedCookieBeforeRetrying() = runTest {
        for (sessionBound in listOf(false, true)) {
            val requests = mutableListOf<Pair<String?, String?>>()
            val fixture = fixture { request ->
                val cookie = request.headers[HttpHeaders.Cookie].orEmpty()
                val authorization = request.headers[HttpHeaders.Authorization]
                requests += cookie to authorization
                when {
                    requests.size == 1 -> jsonResponse(currentUserJson(cachedAccount()))
                    authorization != null && !cookie.contains("auth=cached-auth") -> respond(
                        content = currentUserJson(cachedAccount()),
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("application/json"),
                            HttpHeaders.SetCookie to listOf("auth=new-auth; Path=/"),
                        ),
                    )
                    !cookie.contains("auth=new-auth") -> respond("expired", HttpStatusCode.Unauthorized)
                    request.url.encodedPath.endsWith("/friends") -> jsonResponse("refreshed-friends")
                    else -> jsonResponse(currentUserJson(cachedAccount()))
                }
            }
            try {
                fixture.service.restoreAuth()
                val previousSession = assertNotNull(SharedFlowCentre.currentSession.value)
                val request: suspend () -> String = {
                    fixture.client.get("auth/user/friends").checkSuccess<String>()
                }

                val result = if (sessionBound) {
                    assertNotNull(fixture.service.runSessionBoundCatching(previousSession.token, request)).result
                } else {
                    fixture.service.reTryAuthCatching(request)
                }

                assertEquals("refreshed-friends", result.getOrThrow())
                val recoveredSession = assertNotNull(SharedFlowCentre.currentSession.value)
                assertEquals(previousSession.token.userId, recoveredSession.token.userId)
                assertFalse(previousSession.token == recoveredSession.token)
                val loginRequest = requests.single { it.second != null }
                assertTrue(loginRequest.first.orEmpty().contains("twoFactorAuth=cached-2fa"))
                assertFalse(loginRequest.first.orEmpty().contains("auth=cached-auth"))
                assertEquals("new-auth", fixture.accountDao.currentAccountDtoOrNull()?.authCookie)
            } finally {
                fixture.service.closeAndJoin()
                fixture.client.close()
                SharedFlowCentre.emitLogout()
            }
        }
    }

    @Test
    fun expiredHttpSessionRequiringVerificationStopsAutomaticLogin() = runTest {
        var loginRequests = 0
        val fixture = fixture { request ->
            if (request.headers[HttpHeaders.Authorization] != null) {
                loginRequests++
                jsonResponse("""{"requiresTwoFactorAuth":["emailOtp"]}""")
            } else {
                jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        try {
            fixture.service.restoreAuth()

            assertFalse(fixture.service.doReTryAuth())

            assertNull(SharedFlowCentre.currentSession.value)
            assertNull(fixture.accountDao.currentAccountDtoOrNull()?.authCookie)
            assertNull(fixture.service.restoreAuth())
            assertFalse(fixture.service.doReTryAuth())
            assertEquals(1, loginRequests)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun expiredRealtimeSessionReauthenticatesSavedAccount() = runTest {
        val requests = mutableListOf<Pair<String?, String?>>()
        var requestCount = 0
        val fixture = fixture { request ->
            requestCount++
            requests += request.headers[HttpHeaders.Cookie] to request.headers[HttpHeaders.Authorization]
            when (requestCount) {
                2 -> respond(
                    content = currentUserJson(cachedAccount()),
                    status = HttpStatusCode.OK,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("auth=new-auth; Path=/"),
                    ),
                )
                else -> jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        fixture.service.restoreAuth()
        val expiredSession = assertNotNull(SharedFlowCentre.currentSession.value)

        fixture.service.recoverExpiredSession(expiredSession.token)

        val recoveredSession = assertNotNull(SharedFlowCentre.currentSession.value)
        assertEquals(expiredSession.account.userId, recoveredSession.account.userId)
        assertFalse(expiredSession.token == recoveredSession.token)
        assertFalse(requests[1].first.orEmpty().contains("auth=cached-auth"))
        assertTrue(requests[1].first.orEmpty().contains("twoFactorAuth=cached-2fa"))
        assertTrue(requests[1].second.orEmpty().startsWith("Basic "))
        assertTrue(requests[2].first.orEmpty().contains("auth=new-auth"))
        assertEquals("new-auth", fixture.accountDao.currentAccountDtoOrNull()?.authCookie)
        fixture.client.close()
    }

    @Test
    fun expiredRealtimeSessionWithoutSavedPasswordInvalidatesSession() = runTest {
        val accountWithoutPassword = cachedAccount().copy(password = null)
        var requestCount = 0
        val fixture = fixture(accountWithoutPassword) {
            requestCount++
            jsonResponse(currentUserJson(accountWithoutPassword))
        }
        fixture.service.restoreAuth()
        val expiredSession = assertNotNull(SharedFlowCentre.currentSession.value)

        fixture.service.recoverExpiredSession(expiredSession.token)

        assertNull(SharedFlowCentre.currentSession.value)
        assertNull(fixture.accountDao.currentAccountDtoOrNull()?.authCookie)
        assertNull(fixture.service.restoreAuth())
        assertEquals(1, requestCount)
        fixture.client.close()
    }

    @Test
    fun temporaryRealtimeReauthenticationFailureKeepsSessionAndStoredCookie() = runTest {
        var requestCount = 0
        val fixture = fixture { request ->
            requestCount++
            if (requestCount == 2) {
                respond(
                    content = "temporarily unavailable",
                    status = HttpStatusCode.ServiceUnavailable,
                )
            } else {
                jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)

        assertFailsWith<VRCApiException> {
            fixture.service.recoverExpiredSession(session.token)
        }

        assertTrue(SharedFlowCentre.isCurrentSession(session.token))
        assertEquals("cached-auth", fixture.accountDao.currentAccountDtoOrNull()?.authCookie)
        assertEquals("cached-auth", fixture.cookies.cookieValue(AUTH_COOKIE))
        fixture.client.close()
    }

    @Test
    fun successfulRealtimeReauthenticationCancellationKeepsNewCookie() = runTest {
        var requestCount = 0
        val fixture = fixture { request ->
            requestCount++
            when (requestCount) {
                2 -> respond(
                    content = currentUserJson(cachedAccount()),
                    status = HttpStatusCode.OK,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("auth=new-auth; Path=/"),
                    ),
                )
                else -> jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        fixture.service.restoreAuth()
        val previousSession = assertNotNull(SharedFlowCentre.currentSession.value)
        val authenticated = CompletableDeferred<Unit>()
        lateinit var recoveryJob: Job
        val cancellationCollector = launch(start = CoroutineStart.UNDISPATCHED) {
            SharedFlowCentre.authed.collect {
                if (!authenticated.isCompleted) {
                    authenticated.complete(Unit)
                    recoveryJob.cancel()
                }
            }
        }

        recoveryJob = launch(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.recoverExpiredSession(previousSession.token)
        }
        authenticated.await()
        recoveryJob.join()

        val currentSession = assertNotNull(SharedFlowCentre.currentSession.value)
        assertFalse(currentSession.token == previousSession.token)
        assertEquals("new-auth", fixture.cookies.cookieValue(AUTH_COOKIE))
        assertEquals("new-auth", fixture.accountDao.currentAccountDtoOrNull()?.authCookie)

        cancellationCollector.cancelAndJoin()
        fixture.client.close()
    }

    @Test
    fun failedAccountSwitchInvalidatesPreviousSession() = runTest {
        val secondAccount = AccountDto(
            userId = "usr_second",
            username = "second-user",
            password = "second-password",
            authCookie = "second-auth",
        )
        val fixture = fixture { request ->
            if (request.headers[HttpHeaders.Authorization] != null) {
                throw IllegalStateException("login unavailable")
            }
            jsonResponse(currentUserJson(cachedAccount()))
        }
        fixture.accountDao.saveAccountInfo(secondAccount)
        fixture.accountDao.saveAccountInfo(cachedAccount())
        fixture.service.restoreAuth()

        assertFailsWith<IllegalStateException> {
            fixture.service.login(secondAccount.username, secondAccount.password.orEmpty())
        }

        assertNull(SharedFlowCentre.currentSession.value)
        fixture.client.close()
    }

    @Test
    fun networkAvatarSelectionResponseUpdatesCurrentUserState() = runTest {
        var requestCount = 0
        val fixture = fixture {
            requestCount++
            if (requestCount == 1) {
                jsonResponse(currentUserJson(cachedAccount()))
            } else {
                jsonResponse("""{"currentAvatar":"avtr_selected"}""")
            }
        }
        fixture.service.restoreAuth()
        val result = NetworkAvatarSelector(
            avatarsApi = AvatarsApi(fixture.client),
            authService = fixture.service,
            logger = EmptyLogger(),
        ).select("avtr_selected")

        assertTrue(result.isSuccess)
        assertEquals(2, requestCount)
        assertEquals(
            "avtr_selected",
            fixture.service.currentUserState.value?.currentAvatar,
        )
        fixture.client.close()
    }

    @Test
    fun partialOwnAvatarUpdatesRecordEachSwapWithoutCountingTheSelectionEcho() = runTest {
        val fixture = fixture {
            jsonResponse(currentUserJson(cachedAccount(), currentAvatar = "avtr_current"))
        }
        try {
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            val token = assertNotNull(SharedFlowCentre.currentSession.value).token

            fixture.service.applySocketUserUpdate(
                token.copy(generation = token.generation + 1),
                SocketUserUpdate(id = token.userId, currentAvatar = "avtr_stale"),
            )
            assertEquals("avtr_current", fixture.service.currentUserState.value?.currentAvatar)

            val selectedImage = "https://api.vrchat.cloud/api/1/file/file_selected/1/file"
            fixture.service.applyCurrentAvatarUpdate(token, "avtr_selected", selectedImage, null)
            val echo = Json.decodeFromString<FriendUpdateContent>(
                """{"user":{"id":"${token.userId}","currentAvatar":"avtr_selected"}}""",
            )
            fixture.service.applySocketUserUpdate(token, echo.user)
            val gameSwap = Json.decodeFromString<FriendUpdateContent>(
                """{"user":{"id":"${token.userId}","currentAvatar":"avtr_ingame"}}""",
            )
            fixture.service.applySocketUserUpdate(token, gameSwap.user)

            val changes = fixture.service.ownAvatarActivity.take(2).toList()
            assertEquals(listOf(selectedImage, null), changes.map { it.event.currentValue })
            assertEquals(selectedImage, changes.last().event.previousValue)
            assertEquals("avtr_ingame", fixture.service.currentUserState.value?.currentAvatar)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun avatarCopyingUpdateOnlyAppliesToTheActiveSession() = runTest {
        val fixture = fixture {
            jsonResponse(currentUserJson(cachedAccount()))
        }
        fixture.service.restoreAuth()
        val session = assertNotNull(SharedFlowCentre.currentSession.value)

        assertTrue(
            fixture.service.applyAvatarCopyingUpdate(
                sessionToken = session.token,
                allowAvatarCopying = false,
            )
        )
        assertEquals(false, fixture.service.currentUserState.value?.allowAvatarCopying)

        fixture.service.logout()

        assertFalse(
            fixture.service.applyAvatarCopyingUpdate(
                sessionToken = session.token,
                allowAvatarCopying = true,
            )
        )
        assertNull(fixture.service.currentUserState.value)
        fixture.client.close()
    }

    @Test
    fun avatarCopyingUpdateWaitsForAuthenticationCommit() = runTest {
        val loginStarted = CompletableDeferred<Unit>()
        val finishLogin = CompletableDeferred<Unit>()
        val fixture = fixture { request ->
            if (request.headers[HttpHeaders.Authorization] != null) {
                loginStarted.complete(Unit)
                finishLogin.await()
                jsonResponse("""{"requiresTwoFactorAuth":null}""")
            } else {
                jsonResponse(currentUserJson(cachedAccount()))
            }
        }
        fixture.service.restoreAuth()
        val previousSession = assertNotNull(SharedFlowCentre.currentSession.value)

        val login = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.login(cachedAccount().username, cachedAccount().password.orEmpty())
        }
        loginStarted.await()

        val update = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.service.applyAvatarCopyingUpdate(
                sessionToken = previousSession.token,
                allowAvatarCopying = false,
            )
        }
        assertFalse(update.isCompleted)

        finishLogin.complete(Unit)
        assertIs<AuthState.Authed>(login.await())
        assertFalse(update.await())
        assertEquals(true, fixture.service.currentUserState.value?.allowAvatarCopying)
        fixture.client.close()
    }

    @Test
    fun networkAvatarSelectionFailureLogsResponseDetailsWithoutCredentials() = runTest {
        var requestCount = 0
        val responseBody = """{"error":{"message":"Avatar not available","status_code":403}}"""
        val fixture = fixture {
            requestCount++
            if (requestCount == 1) {
                jsonResponse(currentUserJson(cachedAccount()))
            } else {
                respond(
                    content = responseBody,
                    status = HttpStatusCode.Forbidden,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        fixture.service.restoreAuth()
        val logger = CapturingLogger()
        val application = koinApplication {
            modules(
                module {
                    single { AvatarsApi(fixture.client) }
                    single { fixture.service }
                    single<Logger> { logger }
                    singleOf(::NetworkAvatarSelector)
                }
            )
        }

        val result = application.koin.get<NetworkAvatarSelector>().select("avtr_blocked")

        assertTrue(result.isFailure)
        val (level, message) = logger.entries.single()
        assertEquals(Level.ERROR, level)
        assertTrue(message.contains("method=PUT"))
        assertTrue(message.contains("path=/avatars/avtr_blocked/select"))
        assertTrue(message.contains("status=403"))
        assertTrue(message.contains("description=Forbidden"))
        assertTrue(message.contains("body=$responseBody"))
        assertFalse(message.contains("cached-auth"))
        assertFalse(message.contains(HttpHeaders.Authorization))
        assertFalse(message.contains(HttpHeaders.Cookie))
        application.close()
        fixture.client.close()
    }

    @Test
    fun quickSwitchUsesSelectedCookieAndPreservesPreviousAccount() = runTest {
        val previous = cachedAccount()
        val selected = previous.copy(userId = "usr_other", username = "other-user", password = null, authCookie = "other-auth")
        val fixture = fixture { request ->
            assertNull(SharedFlowCentre.currentSession.value)
            assertEquals(null, request.headers[HttpHeaders.Authorization])
            assertTrue(request.headers[HttpHeaders.Cookie].orEmpty().contains("auth=other-auth"))
            assertFalse(request.headers[HttpHeaders.Cookie].orEmpty().contains("auth=cached-auth"))
            jsonResponse(currentUserJson(selected))
        }
        try {
            fixture.accountDao.saveAccountInfo(selected)
            fixture.accountDao.saveAccountInfo(previous)
            SharedFlowCentre.emitAuthenticated(previous)

            assertIs<AuthState.Authed>(fixture.service.beginAccountLogin(selected.userId))

            assertEquals(selected.userId, SharedFlowCentre.currentSession.value?.account?.userId)
            assertEquals(selected.userId, fixture.accountDao.currentAccountDtoOrNull()?.userId)
            assertEquals(previous.authCookie, fixture.accountDao.accountDtoByUserName(previous.username)?.authCookie)
            assertEquals(selected.userId, fixture.service.currentUserState.value?.id)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun leavingAddAccountDuringVerificationKeepsTheOriginalSessionAndCookies() = runTest {
        val previous = cachedAccount()
        val added = previous.copy(userId = "usr_other", username = "other-user")
        val verificationStarted = CompletableDeferred<Unit>()
        val continueVerification = CompletableDeferred<Unit>()
        val fixture = fixture { request ->
            val requestCookies = request.headers[HttpHeaders.Cookie].orEmpty()
            when {
                request.headers[HttpHeaders.Authorization] != null -> {
                    assertFalse(requestCookies.contains("auth=cached-auth"))
                    assertFalse(requestCookies.contains("twoFactorAuth=cached-2fa"))
                    jsonResponse("""{"requiresTwoFactorAuth":["totp"]}""", "auth=pending-auth; Path=/")
                }
                request.method == HttpMethod.Post -> {
                    assertTrue(requestCookies.contains("auth=pending-auth"))
                    verificationStarted.complete(Unit)
                    continueVerification.await()
                    jsonResponse("""{"verified":true}""", "auth=added-auth; Path=/", "twoFactorAuth=added-2fa; Path=/")
                }
                requestCookies.contains("auth=added-auth") -> jsonResponse(currentUserJson(added))
                else -> {
                    assertTrue(requestCookies.contains("auth=cached-auth"))
                    jsonResponse(currentUserJson(previous))
                }
            }
        }
        var routeIsCurrent = true
        val addition = fixture.service.startAccountAddition { routeIsCurrent }
        try {
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            val originalSession = SharedFlowCentre.currentSession.value
            assertIs<AuthState.NeedTTFA>(addition.login(added.username, "new-password"))
            assertEquals(originalSession, SharedFlowCentre.currentSession.value)
            assertEquals(previous.userId, fixture.service.currentUser(isRefresh = true).id)

            val verification = async {
                addition.verify("123456", AuthCardPage.TTFACode)
            }
            verificationStarted.await()
            routeIsCurrent = false
            continueVerification.complete(Unit)
            assertFailsWith<CancellationException> { verification.await() }

            assertEquals(originalSession, SharedFlowCentre.currentSession.value)
            assertEquals(previous.userId, fixture.service.currentUserState.value?.id)
            assertEquals(previous.userId, fixture.accountDao.currentAccountDtoOrNull()?.userId)
            assertNull(fixture.accountDao.accountDtoByUserName(added.username))
            addition.close()
            assertEquals(previous.userId, fixture.service.currentUser(isRefresh = true).id)
            assertEquals(previous.twoFactorAuthCookie, fixture.cookies.cookieValue(TWO_FACTOR_AUTH_COOKIE))
        } finally {
            continueVerification.complete(Unit)
            addition.close()
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun successfulAdditionPromotesOnlyTheNewAccountsCredentials() = runTest {
        val previous = cachedAccount()
        val added = previous.copy(userId = "usr_other", username = "other-user")
        val fixture = fixture { request ->
            val requestCookies = request.headers[HttpHeaders.Cookie].orEmpty()
            if (request.headers[HttpHeaders.Authorization] != null) {
                assertFalse(requestCookies.contains("auth=cached-auth"))
                jsonResponse(currentUserJson(added), "auth=added-auth; Path=/")
            } else if (requestCookies.contains("auth=added-auth")) {
                jsonResponse(currentUserJson(added))
            } else {
                jsonResponse(currentUserJson(previous))
            }
        }
        val addition = fixture.service.startAccountAddition { true }
        try {
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            assertIs<AuthState.Authed>(addition.login(added.username, "new-password"))

            assertEquals(added.userId, SharedFlowCentre.currentSession.value?.account?.userId)
            assertEquals(added.userId, fixture.accountDao.currentAccountDtoOrNull()?.userId)
            assertEquals("added-auth", fixture.cookies.cookieValue(AUTH_COOKIE))
            assertNull(fixture.cookies.cookieValue(TWO_FACTOR_AUTH_COOKIE))
            assertEquals(previous.authCookie, fixture.accountDao.accountDtoByUserName(previous.username)?.authCookie)
        } finally {
            addition.close()
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun qrLoginKeepsPollingWhilePendingOrSlowedDownThenCommitsTheApprovedSession() = runTest {
        val previous = cachedAccount()
        var statusPolls = 0
        val fixture = fixture { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/auth/device/code") -> jsonResponse(DEVICE_CODE_JSON)
                path.endsWith("/auth/device/status") -> when (++statusPolls) {
                    // VRChat 的等待响应，以及 OAuth 风格的"请放慢"错误，两种格式都要继续等
                    1 -> jsonResponse("""{"status":"pending"}""")
                    2 -> respond("""{"error":{"message":"slow_down","status_code":400}}""", HttpStatusCode.BadRequest,
                        headersOf(HttpHeaders.ContentType, "application/json"))
                    else -> jsonResponse(currentUserJson(previous).let { """{"user":$it}""" }, "auth=qr-auth; Path=/")
                }
                request.headers[HttpHeaders.Cookie].orEmpty().contains("auth=qr-auth") ->
                    jsonResponse(currentUserJson(previous))
                else -> respond("unexpected", HttpStatusCode.Unauthorized)
            }
        }
        val addition = fixture.service.startAccountAddition { true }
        try {
            val code = addition.requestDeviceCode()
            assertIs<AuthState.Authed>(addition.awaitDeviceApproval(code))

            assertEquals(3, statusPolls)
            assertEquals(previous.userId, SharedFlowCentre.currentSession.value?.account?.userId)
            assertEquals("qr-auth", fixture.cookies.cookieValue(AUTH_COOKIE))
            // 扫码登录没有密码，不能把之前保存的密码清掉，否则会话过期后无法自动重新登录。
            assertEquals(previous.password, fixture.accountDao.currentAccountDtoOrNull()?.password)
        } finally {
            addition.close()
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun qrLoginEndsWithoutASessionWhenTheCodeExpires() = runTest {
        val fixture = fixture { request ->
            if (request.url.encodedPath.endsWith("/auth/device/code")) jsonResponse(DEVICE_CODE_JSON)
            else respond("""{"error":{"message":"expired_token","status_code":400}}""", HttpStatusCode.BadRequest,
                headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val addition = fixture.service.startAccountAddition { true }
        try {
            val error = assertFailsWith<DeviceLoginException> {
                addition.awaitDeviceApproval(addition.requestDeviceCode())
            }
            assertEquals(DeviceCodeStatus.Expired, error.status)
            assertNull(SharedFlowCentre.currentSession.value)
        } finally {
            addition.close()
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun externalLoginIgnoresUnrelatedRequestsThenCommitsTheSessionAndRedirectsBackToTheApp() = runTest {
        val previous = cachedAccount()
        val fixture = fixture { request ->
            val path = request.url.encodedPath
            val requestCookies = request.headers[HttpHeaders.Cookie].orEmpty()
            when {
                path.endsWith("/auth/apple") -> jsonResponse(currentUserJson(previous), "auth=apple-auth; Path=/")
                requestCookies.contains("auth=apple-auth") -> jsonResponse(currentUserJson(previous))
                else -> respond("unexpected", HttpStatusCode.Unauthorized)
            }
        }
        val addition = fixture.service.startAccountAddition { true }
        try {
            val session = addition.startExternalLogin(
                ExternalLoginProvider.Apple,
                TEST_PAGES.copy(returnUrl = "io.github.vrcmteam.vrcm://auth"),
            )
            val redirect = Url(Url(session.browserUrl).parameters["returnUrl"]!!)
            val login = async(Dispatchers.Default) { addition.awaitExternalLogin(session) }

            // A favicon request and a request without the token must not end the pending login.
            assertEquals("", sendLoopbackRequest(redirect.port, "/favicon.ico"))
            assertEquals("", sendLoopbackRequest(redirect.port, redirect.encodedPath))
            val page = sendLoopbackRequest(redirect.port, redirect.encodedPath + "?identityToken=apple-identity-token")

            assertIs<AuthState.Authed>(login.await())
            // 浏览器被重定向回应用，应用内浏览器据此自动收起
            assertTrue(page.startsWith("HTTP/1.1 302"))
            assertTrue(page.contains("Location: io.github.vrcmteam.vrcm://auth"))
            assertEquals(previous.userId, SharedFlowCentre.currentSession.value?.account?.userId)
            assertEquals("apple-auth", fixture.cookies.cookieValue(AUTH_COOKIE))
            // 第三方登录没有密码，不能把之前保存的密码清掉，否则会话过期后无法自动重新登录。
            assertEquals(previous.password, fixture.accountDao.currentAccountDtoOrNull()?.password)
            session.close()
        } finally {
            addition.close()
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun externalLoginIgnoresAForeignStateAndEndsWhenTheUserCancels() = runTest {
        val fixture = fixture { respond("unexpected", HttpStatusCode.Unauthorized) }
        val addition = fixture.service.startAccountAddition { true }
        try {
            val session = addition.startExternalLogin(ExternalLoginProvider.Discord, TEST_PAGES)
            val authorize = Url(session.browserUrl)
            val redirect = Url(authorize.parameters["redirect_uri"]!!)
            val state = authorize.parameters["state"]!!
            val login = async(Dispatchers.Default) { runCatching { addition.awaitExternalLogin(session) } }

            assertEquals("", sendLoopbackRequest(redirect.port, "${redirect.encodedPath}?state=forged&error=access_denied"))
            val page = sendLoopbackRequest(redirect.port, "${redirect.encodedPath}?state=$state&error=access_denied")

            val error = assertIs<ExternalLoginException>(login.await().exceptionOrNull())
            assertEquals(ExternalLoginFailure.Cancelled, error.failure)
            assertTrue(page.contains(TEST_PAGES.cancelled))
            assertNull(SharedFlowCentre.currentSession.value)
            session.close()
        } finally {
            addition.close()
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    /** Sends a browser-like GET to the loopback server; returns "" when the server drops the request. */
    private suspend fun sendLoopbackRequest(port: Int, target: String): String {
        SelectorManager(Dispatchers.IO).use { selector ->
            aSocket(selector).tcp().connect("127.0.0.1", port).use { socket ->
                socket.openWriteChannel(autoFlush = true)
                    .writeStringUtf8("GET $target HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n")
                return socket.openReadChannel().readRemaining().readText()
            }
        }
    }

    @Test
    fun expiredSelectedCookieContinuesToTwoFactorWithoutSigningOutPreviousAccount() = runTest {
        val previous = cachedAccount()
        val selected = previous.copy(userId = "usr_other", username = "other-user", authCookie = "expired-other")
        var requestCount = 0
        val fixture = fixture { request ->
            requestCount++
            if (requestCount == 1) {
                respond("expired", HttpStatusCode.Unauthorized)
            } else {
                assertFalse(request.headers[HttpHeaders.Cookie].orEmpty().contains("auth=expired-other"))
                assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().startsWith("Basic "))
                jsonResponse("""{"requiresTwoFactorAuth":["totp"]}""")
            }
        }
        try {
            fixture.accountDao.saveAccountInfo(selected)
            fixture.accountDao.saveAccountInfo(previous)
            SharedFlowCentre.emitAuthenticated(previous)

            assertIs<AuthState.NeedTTFA>(fixture.service.beginAccountLogin(selected.userId))

            assertNull(SharedFlowCentre.currentSession.value)
            assertEquals(selected.userId, fixture.service.accountDto().userId)
            assertNull(fixture.accountDao.accountDtoByUserName(selected.username)?.authCookie)
            assertEquals(previous.authCookie, fixture.accountDao.accountDtoByUserName(previous.username)?.authCookie)
            fixture.service.logout()
            assertEquals(previous.authCookie, fixture.accountDao.accountDtoByUserName(previous.username)?.authCookie)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun failedQuickSwitchCannotLeavePreviousSessionUsingSelectedCookies() = runTest {
        val previous = cachedAccount()
        val selected = previous.copy(userId = "usr_other", username = "other-user", authCookie = "other-auth")
        val fixture = fixture { throw IllegalStateException("offline") }
        try {
            fixture.accountDao.saveAccountInfo(selected)
            fixture.accountDao.saveAccountInfo(previous)
            SharedFlowCentre.emitAuthenticated(previous)

            assertFailsWith<IllegalStateException> { fixture.service.beginAccountLogin(selected.userId) }

            assertNull(SharedFlowCentre.currentSession.value)
            assertNull(fixture.service.currentUserState.value)
            assertEquals(previous.authCookie, fixture.accountDao.accountDtoByUserName(previous.username)?.authCookie)
            assertEquals(selected.authCookie, fixture.accountDao.accountDtoByUserName(selected.username)?.authCookie)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun quickSwitchRejectsCookieResponseForAnotherAccount() = runTest {
        val previous = cachedAccount()
        val selected = previous.copy(userId = "usr_other", username = "other-user", authCookie = "other-auth")
        val fixture = fixture { jsonResponse(currentUserJson(previous)) }
        try {
            fixture.accountDao.saveAccountInfo(selected)
            fixture.accountDao.saveAccountInfo(previous)
            SharedFlowCentre.emitAuthenticated(previous)

            assertFailsWith<IllegalArgumentException> { fixture.service.beginAccountLogin(selected.userId) }

            assertNull(SharedFlowCentre.currentSession.value)
            assertNull(fixture.service.currentUserState.value)
            assertEquals(previous.userId, fixture.accountDao.currentAccountDtoOrNull()?.userId)
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun forgettingTheCurrentAccountDeletesCredentialsBeforeLogout() = runTest {
        val account = cachedAccount()
        val retained = account.copy(userId = "usr_retained", username = "retained-user", current = false)
        val fixture = fixture { jsonResponse(currentUserJson(account)) }
        try {
            fixture.accountDao.saveAccountInfo(retained)
            fixture.accountDao.saveAccountInfo(account)
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            val session = SharedFlowCentre.currentSession.value!!
            val accountsAtLogout = async(start = CoroutineStart.UNDISPATCHED) {
                SharedFlowCentre.logout.first()
                fixture.service.accountDtoList()
            }

            fixture.service.forgetSavedAccount(account.userId).getOrThrow()

            assertEquals(listOf(retained), accountsAtLogout.await())
            assertFalse(SharedFlowCentre.isCurrentSession(session.token))
            assertNull(fixture.service.currentUserState.value)
            assertNull(fixture.cookies.cookieValue(AUTH_COOKIE))
            assertNull(fixture.cookies.cookieValue(TWO_FACTOR_AUTH_COOKIE))
            assertNull(fixture.service.accountDto().password)
            assertNull(fixture.service.restoreAuth())
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    @Test
    fun forgettingAnotherAccountLeavesTheCurrentSessionUsable() = runTest {
        val account = cachedAccount()
        val removed = account.copy(userId = "usr_removed", username = "removed-user")
        val fixture = fixture { jsonResponse(currentUserJson(account)) }
        try {
            fixture.accountDao.saveAccountInfo(removed)
            fixture.accountDao.saveAccountInfo(account)
            assertIs<AuthState.Authed>(fixture.service.restoreAuth())
            val session = SharedFlowCentre.currentSession.value!!

            fixture.service.forgetSavedAccount(removed.userId).getOrThrow()

            assertEquals(listOf(account.userId), fixture.service.accountDtoList().map { it.userId })
            assertTrue(SharedFlowCentre.isCurrentSession(session.token))
            assertEquals(account.userId, fixture.service.currentUserState.value?.id)
            assertEquals(account.authCookie, fixture.cookies.cookieValue(AUTH_COOKIE))
            assertEquals(account.twoFactorAuthCookie, fixture.cookies.cookieValue(TWO_FACTOR_AUTH_COOKIE))
        } finally {
            fixture.service.closeAndJoin()
            fixture.client.close()
        }
    }

    private data class Fixture(
        val service: AuthService,
        val accountDao: AccountDao,
        val cookies: PersistentCookiesStorage,
        val client: HttpClient,
    )

    private fun fixture(
        account: AccountDto = cachedAccount(),
        handler: MockRequestHandler,
    ): Fixture {
        val cookies = PersistentCookiesStorage(EmptyLogger())
        val client = HttpClient(MockEngine) {
            engine { addHandler(handler) }
            defaultRequest { url("https://api.vrchat.cloud/api/1/") }
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            install(HttpCookies) { storage = cookies }
        }
        val accountDao = AccountDao(MapSettings(), InMemorySecureStorage()).also {
            it.saveAccountInfo(account)
        }
        val service = AuthService(
            authApi = AuthApi(client),
            accountDao = accountDao,
            cookiesStorage = cookies,
            accountCacheManager = AccountCacheManager(
                friendListCacheStore = InMemoryFriendListCacheStore(),
                userProfileCacheStore = InMemoryUserProfileCacheStore(),
                friendActivityStore = io.github.vrcmteam.vrcm.storage.NoOpFriendActivityCacheStore,
                meetupCardConfigDao = MeetupCardConfigDao(MapSettings()),
                meetupCardAssetStore = MeetupCardAssetStore(
                    FakeFileSystem(),
                    "/meetup-assets".toPath(),
                ),
            ),
        )
        return Fixture(service, accountDao, cookies, client)
    }

    private fun cachedAccount() = AccountDto(
        userId = "usr_cached",
        username = "cached-user",
        password = "cached-password",
        current = true,
        authCookie = "cached-auth",
        twoFactorAuthCookie = "cached-2fa",
    )

    private fun MockRequestHandleScope.jsonResponse(body: String, vararg cookies: String) = respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(
            HttpHeaders.ContentType to listOf("application/json"),
            HttpHeaders.SetCookie to cookies.toList(),
        ),
    )

    private fun currentUserJson(
        account: AccountDto,
        currentAvatar: String = "",
        presenceWorld: String = "",
        presenceInstance: String = "",
        homeLocation: String = "",
    ): String = """
        {
          "requiresTwoFactorAuth":null,
          "ageVerificationStatus":"verified","ageVerified":true,
          "acceptedPrivacyVersion":0,"acceptedTOSVersion":0,
          "accountDeletionDate":null,"accountDeletionLog":null,"activeFriends":[],
          "allowAvatarCopying":true,"bio":null,"bioLinks":[],
          "currentAvatar":"$currentAvatar","currentAvatarAssetUrl":null,"currentAvatarImageUrl":"",
          "currentAvatarTags":[],"currentAvatarThumbnailImageUrl":"","date_joined":"",
          "developerType":"none","displayName":"${account.username}","emailVerified":true,
          "fallbackAvatar":"","friendGroupNames":[],"friendKey":"","friends":[],
          "googleId":"","hasBirthday":true,"hasEmail":true,
          "hasLoggedInFromClient":true,"hasPendingEmail":false,
          "hideContentFilterSettings":false,"homeLocation":"$homeLocation","id":"${account.userId}",
          "isFriend":false,"last_activity":"","last_login":"",
          "last_platform":"standalonewindows","obfuscatedEmail":"",
          "obfuscatedPendingEmail":"","oculusId":"","offlineFriends":[],
          "onlineFriends":[],"pastDisplayNames":[],"picoId":"",
          "presence":{
            "avatarThumbnail":null,"displayName":"${account.username}","groups":[],
            "id":"${account.userId}","instance":"$presenceInstance","instanceType":"",
            "isRejoining":null,"platform":"standalonewindows","profilePicOverride":null,
            "status":"active","travelingToInstance":"","travelingToWorld":"","world":"$presenceWorld"
          },
          "profilePicOverride":"","state":"online","status":"active",
          "statusDescription":"","statusFirstTime":false,"statusHistory":[],
          "steamDetails":{},"steamId":"","tags":[],"twoFactorAuthEnabled":false,
          "twoFactorAuthEnabledDate":null,"unsubscribe":false,"updated_at":"",
          "userIcon":"","userLanguage":null,"userLanguageCode":null,
          "username":"${account.username}","viveId":"","pronouns":null
        }
    """.trimIndent()
}

private class CapturingLogger : Logger(Level.DEBUG) {
    val entries = mutableListOf<Pair<Level, String>>()

    override fun display(level: Level, msg: String) {
        entries += level to msg
    }
}

private val TEST_PAGES = ExternalLoginPages(completed = "login-completed", cancelled = "login-cancelled")

private const val DEVICE_CODE_JSON = """
{"deviceCode":"device-secret","expiresIn":300,"interval":5,"userCode":"8EYFF320",
"verificationUrl":"https://vrchat.com/home/device",
"verificationUrlComplete":"https://vrchat.com/home/device?code=8EYFF320&source=app"}
"""
