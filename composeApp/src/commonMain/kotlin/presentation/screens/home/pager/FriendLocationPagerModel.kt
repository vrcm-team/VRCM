package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import androidx.compose.runtime.*
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.BlueprintType
import io.github.vrcmteam.vrcm.network.api.attributes.LocationType
import io.github.vrcmteam.vrcm.network.api.friends.date.FriendData
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.instances.InstancesApi
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.supports.displayMessage
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.extensions.onApiFailure
import io.github.vrcmteam.vrcm.presentation.screens.home.data.FriendLocation
import io.github.vrcmteam.vrcm.presentation.screens.home.data.HomeInstanceVo
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.FriendService
import io.github.vrcmteam.vrcm.service.FriendPresence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

internal class FriendLocationPublishedState {
    val locationMap: MutableMap<LocationType, MutableList<FriendLocation>> = mutableStateMapOf()

    private val _locationsByUser = MutableStateFlow<Map<String, FriendLocation>>(emptyMap())
    val locationsByUser: StateFlow<Map<String, FriendLocation>> = _locationsByUser.asStateFlow()

    fun clear() {
        locationMap.clear()
        _locationsByUser.value = emptyMap()
    }

    fun publishIndex() {
        val locationsByUser = mutableMapOf<String, FriendLocation>()
        locationMap.values.flatten().forEach { location ->
            location.friends.keys.forEach { userId -> locationsByUser[userId] = location }
        }
        _locationsByUser.value = locationsByUser
    }

    fun syncSimpleLocation(type: LocationType, friends: List<FriendData>) {
        if (friends.isEmpty()) {
            locationMap.remove(type)
            return
        }
        val location = locationMap.getOrPut(type) {
            mutableStateListOf(
                when (type) {
                    LocationType.Offline -> FriendLocation.Offline
                    LocationType.Web -> FriendLocation.Web
                    else -> FriendLocation.Private
                }
            )
        }.first()
        syncFriends(location, FriendLocationGroup(friends))
    }
}

class FriendLocationPagerModel(
    private val friendService: FriendService,
    private val usersApi: UsersApi,
    private val groupsApi: GroupsApi,
    private val instancesApi: InstancesApi,
    private val authService: AuthService,
) {
    // This model is a Koin singleton because its derived location index is shared by
    // the home pager and profile screens.
    private val modelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val initialSession = SharedFlowCentre.currentSession.value
    private val publishedState = FriendLocationPublishedState()
    val friendLocationMap = publishedState.locationMap
    val friendLocationsByUser = publishedState.locationsByUser
    val currentUserId: String
        get() = authService.accountDto().userId

    private val updateMutex = Mutex()
    private val instanceFetchSemaphore = Semaphore(4)
    private val instanceJobsLock = SynchronizedObject()
    private val instanceJobs = mutableMapOf<String, Job>()
    private val foregroundGeneration = atomic(0L)
    private val refreshGeneration = atomic(0L)
    private val isForeground = atomic(true)
    private var activeAccountUserId = initialSession?.account?.userId
    private var refreshJob: Job? = null
    private val _isRefreshing = MutableStateFlow(false)

    val isRefreshing: StateFlow<Boolean> = combine(
        _isRefreshing,
        friendService.isRefreshing,
    ) { locationRefreshing, friendsRefreshing ->
        locationRefreshing || friendsRefreshing
    }.stateIn(
        scope = modelScope,
        started = SharingStarted.Eagerly,
        initialValue = friendService.isRefreshing.value,
    )

    fun close() {
        modelScope.cancel()
    }

    init {
        modelScope.launch {
            combine(
                friendService.friendState,
                friendService.currentUserLocation,
                authService.currentUserState,
            ) { _, _, _ -> Unit }.collect {
                syncFriendLocations()
            }
        }
        modelScope.launch {
            SharedFlowCentre.currentSession.collect { session ->
                val nextUserId = session?.account?.userId
                if (activeAccountUserId != nextUserId) {
                    activeAccountUserId = nextUserId
                    cancelInstanceJobs()
                    refreshGeneration.incrementAndGet()
                    refreshJob?.cancel()
                    refreshJob = null
                    _isRefreshing.value = false
                    updateMutex.withLock {
                        clearFriendLocations()
                    }
                }
            }
        }
    }

    fun onBackground() {
        isForeground.value = false
        cancelInstanceJobs()
        refreshGeneration.incrementAndGet()
        refreshJob?.cancel()
        refreshJob = null
        _isRefreshing.value = false
    }

    private fun cancelInstanceJobs() {
        foregroundGeneration.incrementAndGet()
        synchronized(instanceJobsLock) {
            instanceJobs.values.forEach(Job::cancel)
            instanceJobs.clear()
        }
    }

    fun onForeground() {
        if (isForeground.getAndSet(true)) return
        foregroundGeneration.incrementAndGet()
        modelScope.launch { syncFriendLocations(retryMissingOwners = true) }
        startFriendLocationRefresh()
    }

    fun findFriendLocation(userId: String, location: String): FriendLocation? =
        friendLocationsByUser.value[userId]?.takeIf { it.location == location }


    fun refreshFriendLocation() {
        startFriendLocationRefresh()
    }

    private fun startFriendLocationRefresh() {
        if (refreshJob?.isActive == true) return
        val sessionToken = SharedFlowCentre.currentSession.value?.token ?: return
        val generation = refreshGeneration.incrementAndGet()
        _isRefreshing.value = true
        refreshJob = modelScope.launch(Dispatchers.IO) {
            try {
                try {
                    friendService.refreshCurrentUserLocation()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@launch
                    Result.failure<Unit>(error).onApiFailure("FriendLocation") {
                        SharedFlowCentre.toastText.emit(ToastText.Error(it))
                    }
                }
                if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@launch
                friendService.refreshFriendList()
            } finally {
                if (refreshGeneration.value == generation) {
                    if (SharedFlowCentre.isCurrentSession(sessionToken)) syncFriendLocations(retryMissingOwners = true)
                    _isRefreshing.value = false
                }
            }
        }
    }

    /**
     * 已发布给 Compose 的位置状态只能在主线程改写：分页刷新是在 IO 上下文里调用这里的，
     * 后台线程往 [FriendLocation.friends] 这类 SnapshotStateMap 插好友，会和主线程读
     * [FriendLocation.friendList] 的排序撞车——排序先读 size 再迭代，中途被插入就数组越界。
     */
    private suspend fun syncFriendLocations(retryMissingOwners: Boolean = false) =
        withContext(Dispatchers.Main) {
            updateMutex.withLock {
                runCatching {
                    val snapshot = friendService.friendState.value.values.toFriendLocationSnapshot()
                    publishedState.syncSimpleLocation(LocationType.Offline, snapshot.offline)
                    publishedState.syncSimpleLocation(LocationType.Web, snapshot.web)
                    val own = friendService.currentUserLocation.value?.let { presence ->
                        ownEffectiveLocation(presence)?.let { effectiveLocation ->
                            authService.currentUserState.value?.toFriendData(presence, effectiveLocation)
                        }
                    }
                    val privateFriends = if (own?.location == LocationType.Private.value) {
                        snapshot.private.filterNot { it.id == own.id } + own
                    } else {
                        snapshot.private
                    }
                    publishedState.syncSimpleLocation(LocationType.Private, privateFriends)
                    val instances = snapshot.instances.toMutableMap()
                    if (own != null) {
                        val group = instances[own.location]
                        val ownIsTraveling =
                            friendService.currentUserLocation.value
                                ?.location?.startsWith(LocationType.Traveling.value) == true
                        instances[own.location] = if (group == null) {
                            FriendLocationGroup(
                                friends = listOf(own),
                                travelingIds = if (ownIsTraveling) setOf(own.id) else emptySet(),
                            )
                        } else {
                            FriendLocationGroup(
                                friends = group.friends.filterNot { it.id == own.id } + own,
                                travelingIds = if (ownIsTraveling) {
                                    group.travelingIds + own.id
                                } else {
                                    group.travelingIds - own.id
                                },
                            )
                        }
                    }
                    syncInstanceLocations(instances, retryMissingOwners)
                    publishFriendLocationIndex()
                }.onApiFailure("FriendLocation") {
                    SharedFlowCentre.toastText.emit(ToastText.Error(it))
                }
            }
        }

    private fun clearFriendLocations() {
        publishedState.clear()
    }

    private fun publishFriendLocationIndex() {
        publishedState.publishIndex()
    }

    private fun syncInstanceLocations(
        groups: Map<String, FriendLocationGroup>,
        retryMissingOwners: Boolean,
    ) {
        if (groups.isEmpty()) {
            friendLocationMap.remove(LocationType.Instance)
            return
        }
        val locations = friendLocationMap.getOrPut(LocationType.Instance, ::mutableStateListOf)
        locations.removeAll { it.location !in groups }
        groups.forEach { (locationId, group) ->
            val location = locations.find { it.location == locationId } ?: FriendLocation(
                location = locationId,
                friends = mutableStateMapOf(),
            ).also(locations::add)
            val presenceChanged =
                location.friends.keys != group.friends.mapTo(mutableSetOf(), FriendData::id) ||
                    location.travelingIds.value != group.travelingIds
            syncFriends(location, group)
            fetchInstants(
                location = locationId,
                oldInstants = location.instants.value,
                forceRefresh = presenceChanged && group.friends.isNotEmpty(),
                retryMissingOwner = retryMissingOwners,
            ) {
                location.instants.value = it
            }
        }
    }

    private inline fun fetchInstants(
        location: String,
        oldInstants: HomeInstanceVo,
        forceRefresh: Boolean,
        retryMissingOwner: Boolean,
        crossinline updateInstants: (HomeInstanceVo) -> Unit
    ) {
        val fetchDetails = forceRefresh || oldInstants.worldId.isEmpty()
        // 进入后台可能只取消了房主查询。恢复或手动刷新时沿用已有实例，不随每条好友事件重试。
        if (!fetchDetails && (!retryMissingOwner || oldInstants.owner != null || oldInstants.ownerId == null)) return
        if (!isForeground.value) return
        val userId = SharedFlowCentre.currentSession.value?.token?.userId ?: return
        val generation = foregroundGeneration.value
        val job = synchronized(instanceJobsLock) {
            if (instanceJobs[location]?.isActive == true) return
            modelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                try {
                    instanceFetchSemaphore.withPermit {
                        val details = if (fetchDetails) {
                            val instance = authService.reTryAuthCatching {
                                if (!isCurrentRequest(userId, generation)) return@reTryAuthCatching null
                                instancesApi.instanceByLocation(location)
                            }.getOrNull() ?: return@withPermit
                            val updated = HomeInstanceVo(instance).apply {
                                owner = oldInstants.owner?.takeIf { it.id == instance.ownerId }
                            }
                            withContext(Dispatchers.Main) {
                                if (isCurrentRequest(userId, generation)) updateInstants(updated)
                            }
                            updated
                        } else oldInstants
                        if (details.owner == null && details.ownerId != null) {
                            val owner = fetchOwner(details.ownerId, userId, generation) ?: return@withPermit
                            withContext(Dispatchers.Main) {
                                if (isCurrentRequest(userId, generation)) updateInstants(details.copy(owner = owner))
                            }
                        }
                    }
                } finally {
                    synchronized(instanceJobsLock) {
                        if (instanceJobs[location] == coroutineContext[Job]) {
                            instanceJobs.remove(location)
                        }
                    }
                }
            }.also { instanceJobs[location] = it }
        }
        job.start()
    }

    // 同账号自动续期会更换 token，账号切换或进入后台才会使本批实例查询失效。
    private fun isCurrentRequest(userId: String, generation: Long): Boolean =
        isForeground.value && foregroundGeneration.value == generation &&
            SharedFlowCentre.currentSession.value?.token?.userId == userId

    private suspend fun fetchOwner(
        ownerId: String,
        userId: String,
        generation: Long,
    ): HomeInstanceVo.Owner? {
        val result = authService.reTryAuthCatching {
            if (!isCurrentRequest(userId, generation)) return@reTryAuthCatching null
            when (val type = BlueprintType.fromValue(ownerId)) {
                BlueprintType.User -> usersApi.fetchUser(ownerId).let {
                    HomeInstanceVo.Owner(it.id, it.displayName, type)
                }
                BlueprintType.Group -> groupsApi.fetchGroup(ownerId).let {
                    HomeInstanceVo.Owner(it.id, it.name, type)
                }
                else -> null
            }
        }
        if (!isCurrentRequest(userId, generation)) return null
        return result.onFailure {
            SharedFlowCentre.toastText.emit(ToastText.Error(it.displayMessage.orEmpty()))
        }.getOrNull()
    }

}

internal fun ownEffectiveLocation(presence: FriendPresence): String? = when {
    presence.location.startsWith("wrld_") -> presence.location
    presence.location.startsWith(LocationType.Traveling.value) &&
        presence.travelingToLocation.startsWith("wrld_") -> presence.travelingToLocation
    presence.location == LocationType.Private.value -> LocationType.Private.value
    else -> null
}

private fun syncFriends(location: FriendLocation, group: FriendLocationGroup) {
    val incoming = group.friends.associateBy(FriendData::id)
    location.friends.keys.filter { it !in incoming }.forEach(location.friends::remove)
    incoming.forEach { (friendId, friend) ->
        val state = location.friends[friendId]
        if (state == null) location.friends[friendId] = mutableStateOf(friend)
        else state.value = friend
    }
    location.travelingIds.value = group.travelingIds
}

private fun io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData.toFriendData(
    presence: FriendPresence,
    effectiveLocation: String,
) = FriendData(
    bio = bio,
    bioLinks = bioLinks,
    currentAvatarImageUrl = currentAvatarImageUrl,
    currentAvatarTags = currentAvatarTags,
    currentAvatarThumbnailImageUrl = currentAvatarThumbnailImageUrl,
    developerType = developerType,
    displayName = displayName,
    friendKey = friendKey,
    id = id,
    imageUrl = profilePicOverride,
    profileIconUrl = profileIconUrl,
    isFriend = false,
    lastLogin = lastLogin,
    lastActivity = lastActivity,
    lastPlatform = lastPlatform,
    location = effectiveLocation,
    travelingToLocation = presence.travelingToLocation,
    profilePicOverride = profilePicOverride,
    status = status,
    statusDescription = statusDescription,
    tags = tags,
    userIcon = userIcon,
    pronouns = pronouns,
)
