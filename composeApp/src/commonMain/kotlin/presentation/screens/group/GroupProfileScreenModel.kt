package io.github.vrcmteam.vrcm.presentation.screens.group

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.GroupRepresentationState
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.IUser
import io.github.vrcmteam.vrcm.network.api.friends.date.FriendData
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupData
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupGalleryImage
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupMember
import io.github.vrcmteam.vrcm.network.api.groups.data.GroupPost
import io.github.vrcmteam.vrcm.network.api.instances.data.InstanceData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.data.UserData
import io.github.vrcmteam.vrcm.network.supports.displayMessage
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.screens.group.data.GroupProfileVo
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.storage.GroupProfileCacheStore
import io.github.vrcmteam.vrcm.storage.data.GroupProfileCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.logger.Logger
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

internal class GroupProfileInitialLoadGate {
    private var initializedGroupId: String? = null

    suspend fun runIfNeeded(groupId: String, load: suspend () -> Unit): Boolean {
        if (initializedGroupId == groupId) return false
        initializedGroupId = groupId
        load()
        return true
    }
}

/** 好友成员用好友数据（带信用等级与在线状态），其余用成员接口里的用户。 */
private fun groupMemberUsers(members: List<GroupMember>, friends: Map<String, FriendData>): List<IUser> =
    members.mapNotNull { member -> friends[member.userId] ?: member.user }

@OptIn(ExperimentalTime::class)
class GroupProfileScreenModel(
    private val groupsApi: GroupsApi,
    private val usersApi: UsersApi,
    private val authService: AuthService,
    private val logger: Logger,
    private val groupProfileCacheStore: GroupProfileCacheStore,
    /** 当前账号的好友（按用户 ID），用来补全成员列表里接口不给的信息。 */
    friends: StateFlow<Map<String, FriendData>>,
) : ViewModel() {

    private val _groupProfileState = MutableStateFlow<GroupProfileVo?>(null)
    val groupProfileState: StateFlow<GroupProfileVo?> = _groupProfileState.asStateFlow()

    private val _members = MutableStateFlow<List<GroupMember>>(emptyList())

    /**
     * 成员列表里显示的用户。群组成员接口不返回信用等级（tags）和在线状态，
     * 是好友的成员换成本地好友数据（随好友实时事件更新），其余成员沿用接口数据，缺的字段取默认值。
     */
    val memberUsers: StateFlow<List<IUser>> = combine(_members, friends, ::groupMemberUsers)
        .stateIn(viewModelScope, SharingStarted.Eagerly, groupMemberUsers(_members.value, friends.value))

    private val _owner = MutableStateFlow<UserData?>(null)
    val owner: StateFlow<UserData?> = _owner.asStateFlow()

    private val _galleryImages = MutableStateFlow<Map<String, List<GroupGalleryImage>>>(emptyMap())
    val galleryImages: StateFlow<Map<String, List<GroupGalleryImage>>> = _galleryImages.asStateFlow()

    private val _posts = MutableStateFlow<List<GroupPost>>(emptyList())
    val posts: StateFlow<List<GroupPost>> = _posts.asStateFlow()

    private val _postAuthors = MutableStateFlow<Map<String, String>>(emptyMap())
    val postAuthors: StateFlow<Map<String, String>> = _postAuthors.asStateFlow()

    private val _postsLoading = MutableStateFlow(false)
    val postsLoading: StateFlow<Boolean> = _postsLoading.asStateFlow()

    private val _postsLoadingMore = MutableStateFlow(false)
    val postsLoadingMore: StateFlow<Boolean> = _postsLoadingMore.asStateFlow()

    private val _postsEndReached = MutableStateFlow(false)
    val postsEndReached: StateFlow<Boolean> = _postsEndReached.asStateFlow()

    private var postsNextOffset = 0

    private val _membersLoading = MutableStateFlow(false)
    val membersLoading: StateFlow<Boolean> = _membersLoading.asStateFlow()

    private val _groupInstances = MutableStateFlow<List<InstanceData>>(emptyList())
    val groupInstances: StateFlow<List<InstanceData>> = _groupInstances.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isActionLoading = MutableStateFlow(false)
    val isActionLoading: StateFlow<Boolean> = _isActionLoading.asStateFlow()

    private val _isRepresentationUpdating = MutableStateFlow(false)
    val isRepresentationUpdating: StateFlow<Boolean> = _isRepresentationUpdating.asStateFlow()

    private val _isNotificationPreferenceUpdating = MutableStateFlow(false)
    val isNotificationPreferenceUpdating: StateFlow<Boolean> =
        _isNotificationPreferenceUpdating.asStateFlow()

    private val initialLoadGate = GroupProfileInitialLoadGate()
    private var refreshJob: Job? = null
    private val representationCoordinator = GroupRepresentationCoordinator(
        request = NetworkGroupRepresentationRequest(
            groupsApi = groupsApi,
            authService = authService,
        ),
    )
    private val notificationPreferenceCoordinator = GroupNotificationPreferenceCoordinator(
        request = NetworkGroupNotificationPreferenceRequest(
            groupsApi = groupsApi,
            authService = authService,
        ),
    )
    private var representationJob: Job? = null
    private var representationGeneration = 0L
    private var notificationPreferenceJob: Job? = null
    private var notificationPreferenceGeneration = 0L
    private var representationSessionUserId = SharedFlowCentre.currentSession.value?.token?.userId

    init {
        viewModelScope.launch {
            SharedFlowCentre.currentSession.collectLatest { session ->
                val nextUserId = session?.token?.userId
                if (representationSessionUserId != nextUserId) {
                    cancelRepresentationUpdate()
                    cancelNotificationPreferenceUpdate()
                    _groupProfileState.update { it?.copy(membershipStatus = "", myMember = null) }
                    // 房间等子请求触发登录失效时，已发出的帖子请求仍可完成。切到新账号才重新加载。
                    if (nextUserId != null) {
                        refreshJob?.cancel()
                        _isLoading.value = false
                        refreshGroupData()
                    }
                }
                representationSessionUserId = nextUserId
                session?.groupMemberships?.state?.collect { statuses ->
                    _groupProfileState.update { current ->
                        current?.withMembership(statuses[current.groupId])
                    }
                }
            }
        }
        viewModelScope.launch {
            SharedFlowCentre.groupRepresentationState.collect { state ->
                applyRepresentationState(state)
            }
        }
    }

    private fun GroupProfileVo.withMembership(status: String?): GroupProfileVo {
        if (status.isNullOrBlank() || membershipStatus == status) return this
        return copy(
            membershipStatus = status,
            myMember = myMember?.takeIf { it.membershipStatus.equals(status, ignoreCase = true) },
        )
    }

    /** 首帧同步复用当前登录会话的群组身份，不用等待本地数据库或网络。 */
    internal fun initialProfile(profile: GroupProfileVo): GroupProfileVo {
        val session = SharedFlowCentre.currentSession.value
        val known = session?.groupMemberships?.state?.value?.get(profile.groupId)
        val member = profile.myMember
        val safe = if (member != null && (member.userId != session?.token?.userId || member.groupId != profile.groupId)) {
            profile.copy(membershipStatus = "", myMember = null)
        } else profile
        return safe.withMembership(known).withRepresentationState(SharedFlowCentre.groupRepresentationState.value)
    }

    fun loadGroupData(groupProfileVo: GroupProfileVo) {
        val groupId = groupProfileVo.groupId
        val currentGroupId = _groupProfileState.value?.groupId
        if (currentGroupId != null && currentGroupId != groupId) {
            cancelRepresentationUpdate()
            cancelNotificationPreferenceUpdate()
            refreshJob?.cancel()
            _isLoading.value = false
        }
        if (groupId.isBlank()) {
            _groupProfileState.value = groupProfileVo
            return
        }
        viewModelScope.launch {
            initialLoadGate.runIfNeeded(groupId) {
                val token = SharedFlowCentre.currentSession.value?.token
                val initial = initialProfile(groupProfileVo)
                // 路由只有摘要时，读缓存期间也不能短暂放开加入或重试按钮。
                if (token != null && initial.myMember == null) _isLoading.value = true
                _groupProfileState.value = initial
                if (token == null) return@runIfNeeded
                val cached = try {
                    groupProfileCacheStore.load(groupId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    logger.error("GroupProfileCache: ${error.message}")
                    null
                }
                if (SharedFlowCentre.currentSession.value?.token?.userId != token.userId ||
                    _groupProfileState.value?.groupId != groupId
                ) return@runIfNeeded
                if (cached?.viewerId == token.userId && cached.group.id == groupId && initial.myMember == null) {
                    val profile = GroupProfileVo(cached.group).withMembership(initial.membershipStatus)
                    _groupProfileState.compareAndSet(initial, initialProfile(profile))
                }
                if (initial.myMember == null) _isLoading.value = false
                refreshGroupData()
            }
        }
    }

    fun loadMorePosts() {
        val groupId = _groupProfileState.value?.groupId ?: return
        if (_postsLoading.value || _postsLoadingMore.value || _postsEndReached.value) return
        _postsLoadingMore.value = true
        viewModelScope.launch(Dispatchers.IO) {
            loadPosts(groupId, reset = false)
        }
    }

    fun refreshGroupData() {
        val session = SharedFlowCentre.currentSession.value ?: return
        val groupId = _groupProfileState.value?.groupId.orEmpty()
        if (
            _isLoading.value ||
            _isActionLoading.value ||
            _isRepresentationUpdating.value ||
            _isNotificationPreferenceUpdating.value ||
            groupId.isBlank()
        ) {
            return
        }

        refreshJob?.cancel()
        _members.value = emptyList()
        _owner.value = null
        _galleryImages.value = emptyMap()
        _posts.value = emptyList()
        _postAuthors.value = emptyMap()
        _postsLoadingMore.value = false
        _postsEndReached.value = false
        postsNextOffset = 0
        _postsLoading.value = true
        _membersLoading.value = true
        _groupInstances.value = emptyList()
        _isLoading.value = true
        val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                val response = authService.runSessionBoundCatching(session.token) {
                    groupsApi.fetchGroup(groupId, includeRoles = true).also { group ->
                        check(group.id == groupId) { "Mismatched group" }
                        group.myMember?.let { member ->
                            check(member.groupId == groupId && member.userId == session.token.userId) {
                                "Mismatched group member"
                            }
                        }
                    }
                } ?: return@launch
                val token = response.sessionToken
                if (!SharedFlowCentre.isCurrentSession(token) || _groupProfileState.value?.groupId != groupId) {
                    return@launch
                }
                val fetched = response.result.onFailure { handleError("GroupProfile", it) }.getOrNull()?.let { group ->
                    val status = group.membershipStatus.ifBlank { group.myMember?.membershipStatus.orEmpty() }
                    group.copy(membershipStatus = status)
                }
                if (fetched != null) {
                    // 列表或磁盘快照只用于首帧。详情返回就发布，不等代表群组查询、写盘或子页面请求。
                    val profile = GroupProfileVo(fetched)
                        .withRepresentationState(SharedFlowCentre.groupRepresentationState.value)
                    val accepted = SharedFlowCentre.commitIfCurrentSession(token) { current ->
                        current.groupMemberships.record(groupId, profile.membershipStatus)
                        _groupProfileState.value = profile.withMembership(current.groupMemberships.state.value[groupId])
                        true
                    }
                    if (!accepted) return@launch
                }

                val group = _groupProfileState.value?.takeIf { it.groupId == groupId } ?: return@launch
                group.ownerId?.takeIf { it.isNotBlank() }?.let { launch { loadOwner(it) } }
                launch { loadMembers(groupId) }
                launch { loadPosts(groupId, reset = true) }
                launch { loadGroupInstances(groupId) }
                launch { loadGalleryImages(groupId, group.galleries) }
                if (fetched != null) resolveRepresentationAndCache(fetched, token)
            } finally {
                // 子请求由同一刷新任务管理，但不占用成员操作的加载状态。
                if (refreshJob == coroutineContext[Job]) _isLoading.value = false
            }
        }
        refreshJob = job
        job.start()
    }

    private suspend fun resolveRepresentationAndCache(group: GroupData, token: AccountSessionToken) {
        val resolved = group.withCurrentUserRepresentation()
            .withRepresentationState(SharedFlowCentre.groupRepresentationState.value)
        val accepted = SharedFlowCentre.commitIfCurrentSession(token) {
            val profile = _groupProfileState.value
            if (profile?.groupId != group.id || profile.membershipStatus != group.membershipStatus) {
                return@commitIfCurrentSession false
            }
            _groupProfileState.value = GroupProfileVo(resolved)
            true
        }
        if (!accepted) return
        try {
            groupProfileCacheStore.save(GroupProfileCache(resolved, nowMilliseconds(), token.userId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logger.error("GroupProfileCache: ${error.message}")
        }
    }

    private fun nowMilliseconds(): Long = Clock.System.now().toEpochMilliseconds()

    /**
     * 群组详情接口的 myMember.isRepresenting 可能仍是旧值；代表群组接口是个人资料使用的权威来源。
     */
    private suspend fun GroupData.withCurrentUserRepresentation(
        fallbackRepresentation: Boolean? = null,
    ): GroupData {
        if (myMember == null) return this
        val sessionToken = SharedFlowCentre.currentSession.value?.token ?: return this
        val representation = runCatching {
            usersApi.getRepresentedGroup(sessionToken.userId)?.groupId
        }.fold(
            onSuccess = { representedGroupId ->
                when {
                    representedGroupId == null -> false
                    representedGroupId.isBlank() -> fallbackRepresentation ?: return this
                    else -> representedGroupId == id
                }
            },
            onFailure = {
                if (it is CancellationException) throw it
                logger.error("GroupRepresentation: ${it.message}")
                fallbackRepresentation ?: return this
            },
        )
        return withRepresentation(representation)
    }

    private fun applyRepresentationState(state: GroupRepresentationState?) {
        val group = _groupProfileState.value ?: return
        val token = state?.sessionToken ?: return
        if (!SharedFlowCentre.isCurrentSession(token)) return
        val updated = group.withRepresentationState(state)
        if (updated != group) _groupProfileState.value = updated
    }

    private fun GroupProfileVo.withRepresentationState(
        state: GroupRepresentationState?,
    ): GroupProfileVo {
        val token = state?.sessionToken ?: return this
        if (!SharedFlowCentre.isCurrentSession(token)) return this
        return withRepresentation(state.representedGroupId == groupId)
    }

    private fun GroupData.withRepresentationState(
        state: GroupRepresentationState?,
    ): GroupData {
        val token = state?.sessionToken ?: return this
        if (!SharedFlowCentre.isCurrentSession(token)) return this
        return withRepresentation(state.representedGroupId == id)
    }

    private fun GroupProfileVo.withRepresentation(isRepresenting: Boolean): GroupProfileVo {
        val member = myMember ?: return this
        return if (member.isRepresenting == isRepresenting) {
            this
        } else {
            copy(myMember = member.copy(isRepresenting = isRepresenting))
        }
    }

    private fun GroupData.withRepresentation(isRepresenting: Boolean): GroupData =
        myMember?.let { copy(myMember = it.copy(isRepresenting = isRepresenting)) } ?: this

    fun joinGroup() = updateMembership(join = true)

    fun leaveGroup() = updateMembership(join = false)

    private fun updateMembership(join: Boolean) {
        val group = _groupProfileState.value ?: return
        val token = SharedFlowCentre.currentSession.value?.token ?: return
        if (_isActionLoading.value || _isLoading.value || _isRepresentationUpdating.value ||
            _isNotificationPreferenceUpdating.value || group.groupId.isBlank()
        ) return
        if (!join && !group.hasActiveMembership(token)) return

        val groupId = group.groupId
        _isActionLoading.value = true
        viewModelScope.launch {
            val response = try {
                withContext(Dispatchers.IO) {
                    authService.runSessionBoundCatching(token) {
                        if (join) {
                            groupsApi.joinGroup(groupId).membershipStatus
                        } else {
                            groupsApi.leaveGroup(groupId)
                            "inactive"
                        }
                    }
                }
            } finally {
                _isActionLoading.value = false
            } ?: return@launch
            val session = SharedFlowCentre.currentSession.value
                ?.takeIf { it.token == response.sessionToken } ?: return@launch
            response.result.onSuccess { status ->
                // 申请加入可能只返回 requested，不能一律当作 member。
                session.groupMemberships.record(groupId, status)
                if (_groupProfileState.value?.groupId == groupId) refreshGroupData()
            }.onFailure {
                handleError(if (join) "GroupJoin" else "GroupLeave", it)
            }
        }
    }

    fun updateRepresentation(
        isRepresenting: Boolean,
        failureMessage: String,
        sessionChangedMessage: String,
    ) {
        val group = _groupProfileState.value ?: return
        val sessionToken = SharedFlowCentre.currentSession.value?.token ?: return
        if (_isActionLoading.value ||
            _isLoading.value ||
            _isRepresentationUpdating.value ||
            _isNotificationPreferenceUpdating.value ||
            !group.hasActiveMembership(sessionToken)
        ) {
            return
        }

        val groupId = group.groupId
        val generation = ++representationGeneration
        _isRepresentationUpdating.value = true
        val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                when (
                    val result = representationCoordinator.update(
                        group = group,
                        isRepresenting = isRepresenting,
                        sessionToken = sessionToken,
                    )
                ) {
                    is GroupRepresentationUpdateResult.Updated -> {
                        if (acceptsRepresentationResult(groupId, generation, result.sessionToken)) {
                            val group = result.group
                                .withCurrentUserRepresentation(fallbackRepresentation = isRepresenting)
                                .withRepresentation(isRepresenting)
                            _groupProfileState.value = GroupProfileVo(group)
                            SharedFlowCentre.emitGroupRepresentationChanged(
                                sessionToken = result.sessionToken,
                                representedGroupId = groupId.takeIf { isRepresenting },
                            )
                            saveRepresentationCache(
                                groupId = groupId,
                                generation = generation,
                                sessionToken = result.sessionToken,
                                group = group,
                            )
                        }
                    }

                    is GroupRepresentationUpdateResult.Failed -> {
                        if (acceptsRepresentationResult(groupId, generation, result.sessionToken)) {
                            logger.error("GroupRepresentation: ${result.error.message.orEmpty()}")
                            SharedFlowCentre.toastText.emit(ToastText.Error(failureMessage))
                        }
                    }

                    GroupRepresentationUpdateResult.SessionChanged -> {
                        if (acceptsRepresentationRequest(groupId, generation, sessionToken.userId)) {
                            SharedFlowCentre.toastText.emit(ToastText.Error(sessionChangedMessage))
                        }
                    }

                    GroupRepresentationUpdateResult.InFlight,
                    GroupRepresentationUpdateResult.NotAllowed,
                    GroupRepresentationUpdateResult.Unchanged -> Unit
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } finally {
                if (representationGeneration == generation) {
                    _isRepresentationUpdating.value = false
                    representationJob = null
                }
            }
        }
        representationJob = job
        job.start()
    }

    fun updateNotificationPreference(
        enabled: Boolean,
        failureMessage: String,
        sessionChangedMessage: String,
    ) {
        val group = _groupProfileState.value ?: return
        val sessionToken = SharedFlowCentre.currentSession.value?.token ?: return
        if (
            _isActionLoading.value ||
            _isLoading.value ||
            _isRepresentationUpdating.value ||
            _isNotificationPreferenceUpdating.value ||
            !group.hasActiveMembership(sessionToken)
        ) {
            return
        }

        val groupId = group.groupId
        val generation = ++notificationPreferenceGeneration
        _isNotificationPreferenceUpdating.value = true
        val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                when (
                    val result = notificationPreferenceCoordinator.update(
                        group = group,
                        enabled = enabled,
                        sessionToken = sessionToken,
                    )
                ) {
                    is GroupNotificationPreferenceUpdateResult.Updated -> {
                        if (acceptsNotificationPreferenceResult(groupId, generation, result.sessionToken)) {
                            _groupProfileState.value = GroupProfileVo(result.group)
                            saveNotificationPreferenceCache(
                                groupId = groupId,
                                generation = generation,
                                sessionToken = result.sessionToken,
                                group = result.group,
                            )
                        }
                    }

                    is GroupNotificationPreferenceUpdateResult.Failed -> {
                        if (acceptsNotificationPreferenceResult(groupId, generation, result.sessionToken)) {
                            logger.error("GroupNotifications: ${result.error.message.orEmpty()}")
                            SharedFlowCentre.toastText.emit(ToastText.Error(failureMessage))
                        }
                    }

                    GroupNotificationPreferenceUpdateResult.SessionChanged -> {
                        if (acceptsNotificationPreferenceRequest(groupId, generation, sessionToken.userId)) {
                            SharedFlowCentre.toastText.emit(ToastText.Error(sessionChangedMessage))
                        }
                    }

                    GroupNotificationPreferenceUpdateResult.InFlight,
                    GroupNotificationPreferenceUpdateResult.NotAllowed,
                    GroupNotificationPreferenceUpdateResult.Unchanged -> Unit
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } finally {
                if (notificationPreferenceGeneration == generation) {
                    _isNotificationPreferenceUpdating.value = false
                    notificationPreferenceJob = null
                }
            }
        }
        notificationPreferenceJob = job
        job.start()
    }

    private fun acceptsRepresentationResult(
        groupId: String,
        generation: Long,
        sessionToken: AccountSessionToken,
    ): Boolean = representationGeneration == generation &&
        _groupProfileState.value?.groupId == groupId &&
        SharedFlowCentre.isCurrentSession(sessionToken)

    private fun acceptsRepresentationRequest(
        groupId: String,
        generation: Long,
        userId: String,
    ): Boolean = representationGeneration == generation &&
        _groupProfileState.value?.groupId == groupId &&
        SharedFlowCentre.currentSession.value?.token?.userId == userId

    private fun cancelRepresentationUpdate() {
        representationGeneration++
        representationJob?.cancel()
        representationJob = null
        _isRepresentationUpdating.value = false
    }

    private fun acceptsNotificationPreferenceResult(
        groupId: String,
        generation: Long,
        sessionToken: AccountSessionToken,
    ): Boolean = notificationPreferenceGeneration == generation &&
        _groupProfileState.value?.groupId == groupId &&
        SharedFlowCentre.isCurrentSession(sessionToken)

    private fun acceptsNotificationPreferenceRequest(
        groupId: String,
        generation: Long,
        userId: String,
    ): Boolean = notificationPreferenceGeneration == generation &&
        _groupProfileState.value?.groupId == groupId &&
        SharedFlowCentre.currentSession.value?.token?.userId == userId

    private fun cancelNotificationPreferenceUpdate() {
        notificationPreferenceGeneration++
        notificationPreferenceJob?.cancel()
        notificationPreferenceJob = null
        _isNotificationPreferenceUpdating.value = false
    }

    private suspend fun saveRepresentationCache(
        groupId: String,
        generation: Long,
        sessionToken: AccountSessionToken,
        group: GroupData,
    ) {
        if (!acceptsRepresentationResult(groupId, generation, sessionToken)) return
        try {
            groupProfileCacheStore.save(
                GroupProfileCache(
                    group = group,
                    cachedAtEpochMilliseconds = nowMilliseconds(),
                )
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            logger.error("GroupRepresentationCache: ${error.message.orEmpty()}")
            try {
                groupProfileCacheStore.delete(groupId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (deleteError: Throwable) {
                logger.error("GroupRepresentationCacheDelete: ${deleteError.message.orEmpty()}")
            }
        }
    }

    private suspend fun saveNotificationPreferenceCache(
        groupId: String,
        generation: Long,
        sessionToken: AccountSessionToken,
        group: GroupData,
    ) {
        if (!acceptsNotificationPreferenceResult(groupId, generation, sessionToken)) return
        try {
            groupProfileCacheStore.save(
                GroupProfileCache(
                    group = group,
                    cachedAtEpochMilliseconds = nowMilliseconds(),
                )
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            logger.error("GroupNotificationsCache: ${error.message.orEmpty()}")
            try {
                groupProfileCacheStore.delete(groupId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (deleteError: Throwable) {
                logger.error("GroupNotificationsCacheDelete: ${deleteError.message.orEmpty()}")
            }
        }
    }

    private suspend fun loadMembers(groupId: String) {
        _membersLoading.value = true
        authService.reTryAuthCatching {
            groupsApi.getGroupMembers(groupId = groupId, n = 24, offset = 0)
        }.onSuccess {
            _members.value = it
        }.onFailure {
            logger.error(it.message.orEmpty())
        }
        _membersLoading.value = false
    }

    private suspend fun loadOwner(ownerId: String) {
        authService.reTryAuthCatching {
            usersApi.fetchUser(ownerId)
        }.onSuccess {
            _owner.value = it
        }.onFailure {
            logger.error(it.message.orEmpty())
        }
    }

    private suspend fun loadPosts(groupId: String, reset: Boolean) {
        if (reset) {
            _postsLoading.value = true
            postsNextOffset = 0
            _postsEndReached.value = false
        } else {
            if (_postsLoading.value || _postsEndReached.value) {
                _postsLoadingMore.value = false
                return
            }
            _postsLoadingMore.value = true
        }
        val offset = postsNextOffset
        authService.reTryAuthCatching {
            groupsApi.getGroupPosts(groupId = groupId, n = POSTS_PAGE_SIZE, offset = offset)
        }.onSuccess { postData ->
            _posts.value = (_posts.value + postData.posts).distinctBy(GroupPost::id)
            postsNextOffset = offset + postData.posts.size
            _postsEndReached.value = postData.posts.isEmpty() ||
                postData.posts.size < POSTS_PAGE_SIZE ||
                (postData.total > 0 && postsNextOffset >= postData.total)
            val authorMap = _postAuthors.value.toMutableMap()
            val authorIds = postData.posts
                .mapNotNull { it.authorId.takeIf { id -> id.isNotBlank() } }
                .filterNot { authorMap.containsKey(it) }
                .distinct()
            // 用有限并发请求获取作者名（避免 429）
            coroutineScope {
                authorIds.chunked(5).forEach { chunk ->
                    chunk.map { userId ->
                        async {
                            authService.reTryAuthCatching {
                                usersApi.fetchUser(userId)
                            }.getOrNull()?.displayName?.let { name -> userId to name }
                        }
                    }.awaitAll().forEach { result ->
                        result?.let { (id, name) -> authorMap[id] = name }
                    }
                    // 增量更新 UI
                    _postAuthors.value = authorMap.toMap()
                }
            }
        }.onFailure {
            logger.error(it.message.orEmpty())
        }
        _postsLoading.value = false
        _postsLoadingMore.value = false
    }

    private suspend fun loadGroupInstances(groupId: String) {
        authService.reTryAuthCatching {
            // 没有缓存的当前用户时这里会发请求，登录失效时会抛 401，必须和房间请求一起处理
            val userId = authService.currentUser().id
            if (userId.isBlank()) return@reTryAuthCatching null
            groupsApi.getGroupInstances(userId = userId, groupId = groupId)
        }.onSuccess { response ->
            response?.let { _groupInstances.value = it.instances }
        }.onFailure {
            logger.error(it.message.orEmpty())
        }
    }

    private suspend fun loadGalleryImages(groupId: String, galleries: List<io.github.vrcmteam.vrcm.network.api.groups.data.Gallery>) {
        if (galleries.isEmpty()) return
        val imagesMap = mutableMapOf<String, List<GroupGalleryImage>>()
        galleries.forEach { gallery ->
            authService.reTryAuthCatching {
                groupsApi.getGroupGalleryImages(groupId = groupId, groupGalleryId = gallery.id, n = 30, offset = 0)
            }.onSuccess {
                imagesMap[gallery.id] = it
            }.onFailure {
                logger.error(it.message.orEmpty())
            }
        }
        _galleryImages.value = imagesMap
    }

    private suspend fun handleError(tag: String, error: Throwable) {
        logger.error("$tag: ${error.message}")
        SharedFlowCentre.toastText.emit(ToastText.Error(error.displayMessage ?: "Unknown error"))
    }

    private companion object {
        const val POSTS_PAGE_SIZE = 20
    }
}
