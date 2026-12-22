package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import com.russhwolf.settings.MapSettings
import io.github.vrcmteam.vrcm.core.shared.AccountWebSocketEvent
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.di.supports.PersistentCookiesStorage
import io.github.vrcmteam.vrcm.network.api.attributes.LocationType
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.network.api.friends.FriendsApi
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.instances.InstancesApi
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.websocket.data.WebSocketEvent
import io.github.vrcmteam.vrcm.network.websocket.data.content.FriendActiveContent
import io.github.vrcmteam.vrcm.network.websocket.data.content.FriendLocationContent
import io.github.vrcmteam.vrcm.network.websocket.data.content.FriendOnlineContent
import io.github.vrcmteam.vrcm.network.websocket.data.content.UserContent
import io.github.vrcmteam.vrcm.network.websocket.data.type.FriendEvents
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.FriendService
import io.github.vrcmteam.vrcm.service.data.AccountDto
import io.github.vrcmteam.vrcm.storage.AccountCacheManager
import io.github.vrcmteam.vrcm.storage.AccountDao
import io.github.vrcmteam.vrcm.storage.InMemorySecureStorage
import io.github.vrcmteam.vrcm.storage.InMemoryFriendListCacheStore
import io.github.vrcmteam.vrcm.storage.InMemoryUserProfileCacheStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardConfigDao
import io.github.vrcmteam.vrcm.testing.MainDispatcherTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.logger.EmptyLogger
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals

@OptIn(ExperimentalCoroutinesApi::class)
class LateSessionConsumerIntegrationTest : MainDispatcherTest() {
    @Test
    fun currentSessionPresenceEventsReachGlobalStateAndLateLocationConsumer() = runBlocking {
        SharedFlowCentre.emitLogout()
        val account = AccountDto(
            userId = "usr_late_consumer",
            username = "late-consumer",
        )
        SharedFlowCentre.emitAuthenticated(account)
        val session = assertNotNull(SharedFlowCentre.currentSession.value)

        val json = Json { ignoreUnknownKeys = true }
        val releaseRefresh = CompletableDeferred<Unit>()
        val ownerLookupStarted = CompletableDeferred<Unit>()
        val client = testClient(json, account, releaseRefresh, ownerLookupStarted)
        val accountDao = AccountDao(MapSettings(), InMemorySecureStorage()).also { it.saveAccountInfo(account) }
        val friendListCacheStore = InMemoryFriendListCacheStore()
        val cacheManager = AccountCacheManager(
            friendListCacheStore = friendListCacheStore,
            userProfileCacheStore = InMemoryUserProfileCacheStore(),
            friendActivityStore = io.github.vrcmteam.vrcm.storage.NoOpFriendActivityCacheStore,
            meetupCardConfigDao = MeetupCardConfigDao(MapSettings()),
            meetupCardAssetStore = MeetupCardAssetStore(
                FakeFileSystem(),
                "/meetup-assets".toPath(),
            ),
        )
        val authService = AuthService(
            authApi = AuthApi(client),
            accountDao = accountDao,
            cookiesStorage = PersistentCookiesStorage(EmptyLogger()),
            accountCacheManager = cacheManager,
        )
        val friendService = FriendService(
            friendsApi = FriendsApi(client),
            authService = authService,
            json = json,
            friendListCacheStore = friendListCacheStore,
            accountCacheManager = cacheManager,
            logger = EmptyLogger(),
        )
        val locationModel = FriendLocationPagerModel(
            friendService = friendService,
            usersApi = UsersApi(client),
            groupsApi = GroupsApi(client),
            instancesApi = InstancesApi(client),
            authService = authService,
        )

        try {
            val friendId = "usr_realtime_friend"
            val event = activeFriendEvent(json, friendId)
            withTimeout(3_000) {
                while (
                    friendId !in friendService.friendState.value ||
                    friendId !in locationModel.friendLocationsByUser.value
                ) {
                    SharedFlowCentre.emitWebSocket(AccountWebSocketEvent(session.token, event))
                    yield()
                }
            }

            assertEquals(friendId, friendService.friendState.value.getValue(friendId).id)
            assertEquals(
                LocationType.Web.value,
                locationModel.friendLocationsByUser.value.getValue(friendId).location,
            )

            val onlineEvent = onlineFriendEvent(json, friendId)
            withTimeout(3_000) {
                while (
                    friendService.friendState.value[friendId]?.location != LocationType.Private.value ||
                    locationModel.friendLocationsByUser.value[friendId]?.location != LocationType.Private.value
                ) {
                    SharedFlowCentre.emitWebSocket(AccountWebSocketEvent(session.token, onlineEvent))
                    yield()
                }
            }

            val instanceLocation = "wrld_realtime:instance"
            val locationEvent = locationFriendEvent(json, friendId, instanceLocation)
            withTimeout(3_000) {
                while (
                    friendService.friendState.value[friendId]?.location != instanceLocation ||
                    locationModel.friendLocationsByUser.value[friendId]?.location != instanceLocation
                ) {
                    SharedFlowCentre.emitWebSocket(AccountWebSocketEvent(session.token, locationEvent))
                    yield()
                }
            }
            // Interrupt the owner lookup after the instance is visible, with no change in the friend list.
            withTimeout(3_000) { ownerLookupStarted.await() }
            assertEquals(
                "World",
                locationModel.findFriendLocation(friendId, instanceLocation)?.instants?.value?.worldName,
            )
            locationModel.onBackground()
            locationModel.onForeground()
            // A successful retry may belong to a renewed session for the same user.
            withTimeout(3_000) {
                while (locationModel.findFriendLocation(friendId, instanceLocation)?.instants?.value?.owner == null) {
                    yield()
                }
            }
            assertNotEquals(session.token, SharedFlowCentre.currentSession.value?.token)
            assertEquals(
                "Renewed owner",
                locationModel.findFriendLocation(friendId, instanceLocation)?.instants?.value?.owner?.displayName,
            )
        } finally {
            releaseRefresh.complete(Unit)
            locationModel.close()
            friendService.dispose()
            authService.closeAndJoin()
            SharedFlowCentre.emitLogout()
            client.close()
        }
    }

    private fun testClient(
        json: Json,
        account: AccountDto,
        releaseRefresh: CompletableDeferred<Unit>,
        ownerLookupStarted: CompletableDeferred<Unit>,
    ) = HttpClient(MockEngine) {
        engine {
            addHandler { request ->
                val path = request.url.encodedPath
                val groupId = "grp_00000000-0000-0000-0000-000000000001"
                val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
                when {
                    path == "/auth/user/friends" -> {
                        // Keep the empty preload from removing the live socket friend during the owner lookup.
                        releaseRefresh.await()
                        respond("[]", headers = jsonHeaders)
                    }
                    path == "/auth/user" -> respond(
                        content = "unavailable",
                        status = HttpStatusCode.InternalServerError,
                    )
                    path.startsWith("/instances/") -> respond(
                        """{
                            "clientNumber":"1","full":false,"id":"wrld_realtime:instance","instanceId":"instance",
                            "location":"wrld_realtime:instance","n_users":1,"name":"room","ownerId":"$groupId",
                            "permanent":false,"photonRegion":"us","platforms":{},"queueEnabled":false,"queueSize":0,
                            "recommendedCapacity":16,"region":"us","secureName":"room","strict":false,
                            "tags":[],"type":"group","userCount":1,"worldId":"wrld_realtime",
                            "world":{"authorId":"usr_author","authorName":"Author","capacity":16,"created_at":null,
                            "description":null,"favorites":0,"featured":false,"heat":0,"id":"wrld_realtime",
                            "imageUrl":"","labsPublicationDate":"","name":"World","namespace":null,
                            "organization":"","popularity":0,"publicationDate":"","recommendedCapacity":16,
                            "releaseStatus":"public","tags":[],"thumbnailImageUrl":null,"udonProducts":[],
                            "unityPackages":[],"updated_at":null,"version":1,"visits":0}
                        }""",
                        headers = jsonHeaders,
                    )
                    path == "/groups/$groupId" -> {
                        if (ownerLookupStarted.complete(Unit)) awaitCancellation()
                        SharedFlowCentre.emitAuthenticated(account)
                        respond("""{"id":"$groupId","name":"Renewed owner"}""", headers = jsonHeaders)
                    }
                    else -> error("Unexpected request: ${request.url}")
                }
            }
        }
        install(ContentNegotiation) { json(json) }
    }

    private fun activeFriendEvent(json: Json, friendId: String) = WebSocketEvent(
        type = FriendEvents.FriendActive.typeName,
        content = json.encodeToString(
            FriendActiveContent(
                userId = friendId,
                user = UserContent(
                    allowAvatarCopying = true,
                    bio = null,
                    bioLinks = emptyList(),
                    currentAvatarImageUrl = "",
                    currentAvatarTags = emptyList(),
                    currentAvatarThumbnailImageUrl = "",
                    dateJoined = "",
                    developerType = "none",
                    displayName = "Realtime Friend",
                    friendKey = "",
                    id = friendId,
                    isFriend = true,
                    lastActivity = "",
                    lastLogin = "",
                    lastPlatform = "web",
                    profilePicOverride = "",
                    state = "active",
                    status = UserStatus.Active,
                    statusDescription = "",
                    tags = emptyList(),
                    userIcon = "",
                    pronouns = null,
                ),
            )
        ),
    )

    private fun onlineFriendEvent(json: Json, friendId: String) = WebSocketEvent(
        type = FriendEvents.FriendOnline.typeName,
        content = json.encodeToString(
            FriendOnlineContent(
                location = LocationType.Private.value,
                platform = "web",
                travelingToLocation = "",
                userId = friendId,
                worldId = "",
            )
        ),
    )

    private fun locationFriendEvent(json: Json, friendId: String, location: String) = WebSocketEvent(
        type = FriendEvents.FriendLocation.typeName,
        content = json.encodeToString(
            FriendLocationContent(
                canRequestInvite = true,
                location = location,
                travelingToLocation = "",
                userId = friendId,
                worldId = location.substringBefore(':'),
            )
        ),
    )
}
