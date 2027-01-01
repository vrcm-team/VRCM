package io.github.vrcmteam.vrcm.presentation.screens.group

import androidx.lifecycle.ViewModelStore
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.presentation.screens.group.data.GroupProfileVo
import io.github.vrcmteam.vrcm.service.data.AccountDto
import io.github.vrcmteam.vrcm.storage.GroupProfileCacheStore
import io.github.vrcmteam.vrcm.storage.data.GroupProfileCache
import io.github.vrcmteam.vrcm.testing.MainDispatcherTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.koin.core.logger.EmptyLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GroupProfileRepresentationUpdateTest : MainDispatcherTest() {
    @Test
    fun membershipIsVisibleWhileRepresentationIsStillLoading() = runBlocking {
        SharedFlowCentre.emitAuthenticated(AccountDto(REPRESENTATION_USER_ID, username = "slow-representation"))
        val lookupStarted = CompletableDeferred<Unit>()
        val releaseLookup = CompletableDeferred<Unit>()
        val fixture = createFixture(SimpleGroupProfileCacheStore()) { request ->
            when (request.url.encodedPath) {
                "/groups/$REPRESENTATION_GROUP_ID" -> respondJson(representationGroupJson(false))
                "/users/$REPRESENTATION_USER_ID/groups/represented" -> {
                    lookupStarted.complete(Unit)
                    releaseLookup.await()
                    respondJson("""{"groupId":"$REPRESENTATION_GROUP_ID"}""")
                }
                else -> respondJson("[]")
            }
        }
        try {
            fixture.model.loadGroupData(GroupProfileVo(groupId = REPRESENTATION_GROUP_ID))
            withTimeout(3_000) { lookupStarted.await() }
            assertEquals("member", fixture.model.groupProfileState.value?.membershipStatus)
            releaseLookup.complete(Unit)
            awaitUntil { fixture.model.groupProfileState.value?.myMember?.isRepresenting == true }
        } finally {
            releaseLookup.complete(Unit)
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun sessionMembershipWinsOverFreshDiskCacheUntilGroupResponds() = runBlocking {
        SharedFlowCentre.emitAuthenticated(AccountDto(REPRESENTATION_USER_ID, username = "warm"))
        val session = checkNotNull(SharedFlowCentre.currentSession.value)
        session.groupMemberships.record(REPRESENTATION_GROUP_ID, "member")
        val cache = SimpleGroupProfileCacheStore(
            GroupProfileCache(
                group = GroupData(id = REPRESENTATION_GROUP_ID, membershipStatus = "inactive", name = "cached"),
                cachedAtEpochMilliseconds = Long.MAX_VALUE,
                viewerId = session.token.userId,
            )
        )
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val fixture = createFixture(cache) { request ->
            if (request.url.encodedPath == "/groups/$REPRESENTATION_GROUP_ID") {
                started.complete(Unit)
                release.await()
                respondJson("""{"id":"$REPRESENTATION_GROUP_ID","membershipStatus":"requested"}""")
            } else respondJson("[]")
        }
        try {
            val route = GroupProfileVo(groupId = REPRESENTATION_GROUP_ID)
            assertEquals("member", fixture.model.initialProfile(route).membershipStatus)
            fixture.model.loadGroupData(route)
            withTimeout(3_000) { started.await() }
            val warm = checkNotNull(fixture.model.groupProfileState.value)
            assertEquals("cached", warm.name)
            assertEquals("member", warm.membershipStatus)
            assertNull(warm.myMember)
            release.complete(Unit)
            awaitUntil { fixture.model.groupProfileState.value?.membershipStatus == "requested" }
            assertEquals("requested", fixture.model.initialProfile(route).membershipStatus)
        } finally {
            release.complete(Unit)
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun joinRequestIsSharedWithoutWaitingForTheFollowingRefresh() = runBlocking {
        SharedFlowCentre.emitAuthenticated(AccountDto(REPRESENTATION_USER_ID, username = "request"))
        val joined = CompletableDeferred<Unit>()
        val refreshing = CompletableDeferred<Unit>()
        val fixture = createFixture(SimpleGroupProfileCacheStore()) { request ->
            when (request.url.encodedPath) {
                "/groups/$REPRESENTATION_GROUP_ID/join" -> {
                    joined.complete(Unit)
                    respondJson(
                        """{"groupId":"$REPRESENTATION_GROUP_ID","userId":"$REPRESENTATION_USER_ID","membershipStatus":"requested"}"""
                    )
                }
                "/groups/$REPRESENTATION_GROUP_ID" -> {
                    if (joined.isCompleted) {
                        refreshing.complete(Unit)
                        awaitCancellation()
                    }
                    respondJson("""{"id":"$REPRESENTATION_GROUP_ID","joinState":"request","membershipStatus":"inactive"}""")
                }
                else -> respondJson("[]")
            }
        }
        try {
            val route = GroupProfileVo(groupId = REPRESENTATION_GROUP_ID)
            fixture.model.loadGroupData(route)
            awaitUntil { fixture.model.groupProfileState.value?.joinState == "request" && !fixture.model.isLoading.value }
            fixture.model.joinGroup()
            withTimeout(3_000) { refreshing.await() }
            awaitUntil { fixture.model.groupProfileState.value?.membershipStatus == "requested" }
            assertEquals("requested", fixture.model.initialProfile(route).membershipStatus)
            assertNull(fixture.model.groupProfileState.value?.myMember)
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun changingAccountDoesNotReusePreviousMembershipOrMemberSettings() = runBlocking {
        SharedFlowCentre.emitAuthenticated(AccountDto(REPRESENTATION_USER_ID, username = "old"))
        checkNotNull(SharedFlowCentre.currentSession.value).groupMemberships.record(REPRESENTATION_GROUP_ID, "member")
        val cache = SimpleGroupProfileCacheStore(
            GroupProfileCache(Json.decodeFromString<GroupData>(representationGroupJson(true)), Long.MAX_VALUE)
        )
        SharedFlowCentre.emitAuthenticated(AccountDto("usr_other", username = "new"))
        val started = CompletableDeferred<Unit>()
        val fixture = createFixture(cache) {
            started.complete(Unit)
            awaitCancellation()
        }
        try {
            fixture.model.loadGroupData(GroupProfileVo(groupId = REPRESENTATION_GROUP_ID))
            withTimeout(3_000) { started.await() }
            val profile = checkNotNull(fixture.model.groupProfileState.value)
            assertEquals("", profile.membershipStatus)
            assertNull(profile.myMember)
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun groupProfileUsesTheRepresentedGroupEndpointForRepresentationState() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "representation-source")
        SharedFlowCentre.emitAuthenticated(account)
        val fixture = createFixture(SimpleGroupProfileCacheStore()) { request ->
            when {
                request.url.encodedPath == "/groups/$REPRESENTATION_GROUP_ID" ->
                    respondJson(representationGroupJson(isRepresenting = false))

                request.url.encodedPath == "/users/$REPRESENTATION_USER_ID/groups/represented" ->
                    respondJson(
                        """{"groupId":"$REPRESENTATION_GROUP_ID","isRepresenting":true}"""
                    )

                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = false))
            awaitUntil {
                fixture.model.groupProfileState.value?.myMember?.isRepresenting == true
            }
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun expiredLoginWhileLoadingInstancesDoesNotCancelOtherGroupContent() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "expired-instances")
        SharedFlowCentre.emitAuthenticated(account)
        val currentUserRejected = CompletableDeferred<Unit>()
        val fixture = createFixture(SimpleGroupProfileCacheStore()) { request ->
            when (request.url.encodedPath) {
                "/auth/user" -> {
                    currentUserRejected.complete(Unit)
                    respond("", HttpStatusCode.Unauthorized)
                }

                "/groups/$REPRESENTATION_GROUP_ID" ->
                    respondJson(representationGroupJson(isRepresenting = false))

                "/groups/$REPRESENTATION_GROUP_ID/posts" -> {
                    // 等登录失效先发生，再返回动态，确认它没有被一起取消
                    currentUserRejected.await()
                    delay(200)
                    respondJson(
                        """{"posts":[{"id":"not_1","groupId":"$REPRESENTATION_GROUP_ID","authorId":"",
                            "visibility":"group","title":"t","text":"t"}],"total":1}"""
                    )
                }

                else -> respondJson("[]")
            }
        }
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = false))
            awaitUntil { fixture.model.posts.value.isNotEmpty() }
            assertTrue(fixture.model.groupInstances.value.isEmpty())
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun existingGroupProfileFollowsRepresentationChangesFromAnotherGroup() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "representation-broadcast")
        SharedFlowCentre.emitAuthenticated(account)
        val cache = BlockingGroupProfileCacheStore()
        val fixture = createFixture(cache) { request ->
            error("Unexpected request: ${request.method} ${request.url}")
        }
        val sessionToken = checkNotNull(SharedFlowCentre.currentSession.value).token
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = true))
            cache.loadStarted.await()
            awaitUntil { fixture.model.groupProfileState.value?.myMember?.isRepresenting == true }

            SharedFlowCentre.emitGroupRepresentationChanged(
                sessionToken = sessionToken,
                representedGroupId = "another-group",
            )
            awaitUntil { fixture.model.groupProfileState.value?.myMember?.isRepresenting == false }

            SharedFlowCentre.emitGroupRepresentationChanged(
                sessionToken = sessionToken,
                representedGroupId = REPRESENTATION_GROUP_ID,
            )
            awaitUntil { fixture.model.groupProfileState.value?.myMember?.isRepresenting == true }
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun notificationPreferenceUpdatePublishesAndCachesTheAuthoritativeState() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "notification-state")
        SharedFlowCentre.emitAuthenticated(account)
        val cache = BlockingGroupProfileCacheStore()
        val fixture = createFixture(cache) { request ->
            when (request.method) {
                HttpMethod.Put -> respondJson(notificationMemberJson(enabled = true))
                HttpMethod.Get -> respondJson(
                    representationGroupJson(
                        isRepresenting = false,
                        isSubscribedToAnnouncements = true,
                    )
                )

                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = false))
            cache.loadStarted.await()

            fixture.model.updateNotificationPreference(
                enabled = true,
                failureMessage = "update failed",
                sessionChangedMessage = "session changed",
            )
            cache.saveAttempted.await()
            awaitUntil { !fixture.model.isNotificationPreferenceUpdating.value }

            assertTrue(
                fixture.model.groupProfileState.value!!.myMember!!.isSubscribedToAnnouncements
            )
            assertEquals(1, cache.saveCount)
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun cacheFailureDoesNotReverseAnAcceptedUpdate() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "cache-failure")
        SharedFlowCentre.emitAuthenticated(account)
        val cache = BlockingGroupProfileCacheStore(
            saveFailure = IllegalStateException("cache unavailable")
        )
        val fixture = createFixture(cache) { request ->
            when (request.method) {
                HttpMethod.Put -> respondJson(
                    """{"success":{"message":"updated","status_code":200}}"""
                )

                HttpMethod.Get -> respondJson(representationGroupJson(isRepresenting = true))
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = false))
            cache.loadStarted.await()

            fixture.model.updateRepresentation(
                isRepresenting = true,
                failureMessage = "update failed",
                sessionChangedMessage = "session changed",
            )
            cache.saveAttempted.await()
            awaitUntil { !fixture.model.isRepresentationUpdating.value }

            assertTrue(fixture.model.groupProfileState.value!!.myMember!!.isRepresenting)
            assertEquals(1, cache.saveCount)
            assertEquals(listOf(REPRESENTATION_GROUP_ID), cache.deletedGroupIds)
        } finally {
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun sameUserNewSessionRejectsTheOldResponseBeforeUiAndCachePublication() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "same-user-session")
        SharedFlowCentre.emitAuthenticated(account)
        val cache = BlockingGroupProfileCacheStore()
        val putStarted = CompletableDeferred<Unit>()
        val releasePut = CompletableDeferred<Unit>()
        val fixture = createFixture(cache) { request ->
            when (request.method) {
                HttpMethod.Put -> {
                    putStarted.complete(Unit)
                    releasePut.await()
                    respondJson("""{"success":{"message":"updated","status_code":200}}""")
                }

                HttpMethod.Get -> respondJson(representationGroupJson(isRepresenting = true))
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = false))
            cache.loadStarted.await()
            fixture.model.updateRepresentation(
                isRepresenting = true,
                failureMessage = "update failed",
                sessionChangedMessage = "session changed",
            )
            putStarted.await()

            SharedFlowCentre.emitAuthenticated(account)
            releasePut.complete(Unit)
            awaitUntil { !fixture.model.isRepresentationUpdating.value }

            assertFalse(fixture.model.groupProfileState.value!!.myMember!!.isRepresenting)
            assertEquals(0, cache.saveCount)
        } finally {
            releasePut.complete(Unit)
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    @Test
    fun refreshIsIgnoredWhileRepresentationUpdateIsInFlight() = runBlocking {
        val account = AccountDto(REPRESENTATION_USER_ID, username = "refresh-race")
        SharedFlowCentre.emitAuthenticated(account)
        val cache = BlockingGroupProfileCacheStore()
        val putStarted = CompletableDeferred<Unit>()
        val releasePut = CompletableDeferred<Unit>()
        val fixture = createFixture(cache) { request ->
            when (request.method) {
                HttpMethod.Put -> {
                    putStarted.complete(Unit)
                    releasePut.await()
                    respondJson("""{"success":{"message":"updated","status_code":200}}""")
                }

                HttpMethod.Get -> respondJson(representationGroupJson(isRepresenting = true))
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        try {
            fixture.model.loadGroupData(representationProfile(isRepresenting = false))
            cache.loadStarted.await()
            fixture.model.updateRepresentation(
                isRepresenting = true,
                failureMessage = "update failed",
                sessionChangedMessage = "session changed",
            )
            putStarted.await()

            fixture.model.refreshGroupData()

            assertFalse(fixture.model.isLoading.value)
            assertFalse(fixture.model.groupProfileState.value!!.myMember!!.isRepresenting)

            releasePut.complete(Unit)
            awaitUntil { !fixture.model.isRepresentationUpdating.value }
            assertTrue(fixture.model.groupProfileState.value!!.myMember!!.isRepresenting)
        } finally {
            releasePut.complete(Unit)
            fixture.close()
            SharedFlowCentre.emitLogout()
        }
    }

    private fun createFixture(
        cache: GroupProfileCacheStore,
        handler: MockRequestHandler,
    ): RepresentationModelFixture {
        val client = HttpClient(MockEngine) {
            engine { addHandler(handler) }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
        val authService = createRepresentationAuthService(
            client = client,
            account = checkNotNull(SharedFlowCentre.currentSession.value).account,
        )
        return RepresentationModelFixture(
            model = GroupProfileScreenModel(
                groupsApi = GroupsApi(client),
                usersApi = UsersApi(client),
                authService = authService,
                logger = EmptyLogger(),
                groupProfileCacheStore = cache,
                friends = MutableStateFlow(emptyMap()),
            ),
            client = client,
        )
    }

    private fun representationProfile(isRepresenting: Boolean): GroupProfileVo =
        GroupProfileVo(
            Json.decodeFromString<GroupData>(
                representationGroupJson(isRepresenting = isRepresenting)
            )
        )
}

private class BlockingGroupProfileCacheStore(
    private val saveFailure: Throwable? = null,
) : GroupProfileCacheStore {
    val loadStarted = CompletableDeferred<Unit>()
    val saveAttempted = CompletableDeferred<Unit>()
    var saveCount = 0
        private set
    val deletedGroupIds = mutableListOf<String>()

    override suspend fun load(groupId: String): GroupProfileCache? {
        loadStarted.complete(Unit)
        awaitCancellation()
    }

    override suspend fun save(cache: GroupProfileCache) {
        saveCount++
        saveAttempted.complete(Unit)
        saveFailure?.let { throw it }
    }

    override suspend fun delete(groupId: String) {
        deletedGroupIds += groupId
    }

    override suspend fun clearAll() = Unit
}

private class SimpleGroupProfileCacheStore(
    private val cached: GroupProfileCache? = null,
) : GroupProfileCacheStore {
    override suspend fun load(groupId: String): GroupProfileCache? = cached
    override suspend fun save(cache: GroupProfileCache) = Unit
    override suspend fun delete(groupId: String) = Unit
    override suspend fun clearAll() = Unit
}

private class RepresentationModelFixture(
    val model: GroupProfileScreenModel,
    private val client: HttpClient,
) {
    fun close() {
        ViewModelStore().apply {
            put("representation", model)
            clear()
        }
        client.close()
    }
}

private suspend fun awaitUntil(predicate: () -> Boolean) {
    withTimeout(3_000) {
        while (!predicate()) yield()
    }
}
