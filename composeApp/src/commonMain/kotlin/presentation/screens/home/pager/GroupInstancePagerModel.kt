package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import io.github.vrcmteam.vrcm.network.supports.displayMessage
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.BlueprintType
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.instances.data.InstanceData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.presentation.screens.home.data.HomeInstanceVo
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.loadUserGroupsWithMemberships
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** 一个群组房间：[instants] 是卡片要的实例信息，[groupName] 用来分组显示。 */
data class GroupInstanceVo(
    val location: String,
    val groupId: String,
    val groupName: String,
    val instants: HomeInstanceVo,
)

data class GroupInstancesState(
    val instances: List<GroupInstanceVo> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val error: String? = null,
)

/**
 * 自己加入的群组当前开着的房间和按月查询的活动。两项独立加载，共用群组名称。
 *
 * 实例接口只给 `ownerId`（群组 ID），群组名要另外查一次自己的群组列表来对照。
 */
class GroupInstancePagerModel(
    private val groupsApi: GroupsApi,
    private val usersApi: UsersApi,
    private val authService: AuthService,
) : ViewModel() {
    private val _state = MutableStateFlow(GroupInstancesState())
    val state: StateFlow<GroupInstancesState> = _state.asStateFlow()
    private val _calendar = MutableStateFlow(GroupCalendarState())
    internal val calendar = _calendar.asStateFlow()
    private var calendarJob: Job? = null
    private var groupNames: Deferred<Map<String, String>>? = null
    private var refreshJob: Job? = null
    private var activeSessionToken: AccountSessionToken? = SharedFlowCentre.currentSession.value?.token
    private var requested = false

    init {
        viewModelScope.launch {
            SharedFlowCentre.currentSession.collect { session ->
                val nextToken = session?.token
                if (activeSessionToken == nextToken) return@collect

                val userChanged = activeSessionToken?.userId != nextToken?.userId
                activeSessionToken = nextToken
                refreshJob?.cancel()
                calendarJob?.cancel()
                groupNames?.cancel()
                groupNames = null
                _calendar.value = if (userChanged) {
                    GroupCalendarState()
                } else {
                    _calendar.value.copy(isLoading = false, failed = false)
                }
                _state.value = if (userChanged) {
                    GroupInstancesState()
                } else {
                    _state.value.copy(isLoading = false, error = null)
                }
                if (nextToken != null && requested) refresh()
            }
        }
    }

    fun loadIfNeeded() {
        requested = true
        if (!_state.value.hasLoaded || _calendar.value.today != localToday()) refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true || calendarJob?.isActive == true) return
        val token = activeSessionToken ?: return
        groupNames?.cancel()
        groupNames = viewModelScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            fetchGroupNames(token.userId)
        }
        refreshRooms()
        refreshCalendar()
    }

    internal fun refreshRooms() {
        if (refreshJob?.isActive == true) return
        val token = activeSessionToken ?: return
        val names = groupNames ?: return
        _state.value = _state.value.copy(isLoading = true, error = null)
        refreshJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                authService.reTryAuthCatching {
                    val instances = groupsApi.getUserGroupInstances(token.userId).instances
                    if (instances.isEmpty()) emptyList() else instances.toGroupInstanceVoList(names.await())
                }
            }
            if (!SharedFlowCentre.isCurrentSession(token)) return@launch
            result.onSuccess { instances ->
                _state.value = _state.value.copy(
                    instances = instances,
                    isLoading = false,
                    hasLoaded = true,
                    error = null,
                )
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(
                    isLoading = false,
                    hasLoaded = true,
                    error = error.displayMessage.orEmpty(),
                )
            }
        }
    }

    internal fun showMonth(month: LocalDate, selection: LocalDate? = null) {
        if (month == _calendar.value.month) {
            _calendar.value = _calendar.value.copy(selection = selection)
            return
        }
        calendarJob?.cancel()
        _calendar.value = GroupCalendarState(month = month, selection = selection)
        refreshCalendar()
    }

    internal fun refreshCalendar() {
        if (calendarJob?.isActive == true) return
        val token = activeSessionToken ?: return
        val names = groupNames ?: return
        val previous = _calendar.value
        val today = localToday()
        val month = if (previous.selection == null && previous.month == previous.today.monthStart) {
            today.monthStart
        } else previous.month
        _calendar.value = if (month != previous.month) {
            GroupCalendarState(today = today, isLoading = true)
        } else previous.copy(today = today, isLoading = true, failed = false)
        calendarJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val zone = TimeZone.currentSystemDefault()
                authService.reTryAuthCatching {
                    val events = month.calendarQueryMonths(zone).flatMap { groupsApi.getUserCalendarEvents(it) }
                    val needNames = events.any { it.ownerName.isNullOrBlank() && !it.ownerId.isNullOrBlank() }
                    events.eventsByDay(month, zone, if (needNames) names.await() else emptyMap())
                }
            }
            // 切月会取消旧任务；withContext 回到主线程后再按会话校验，保留加载期间选中的日期。
            if (!SharedFlowCentre.isCurrentSession(token)) return@launch
            result.onSuccess {
                _calendar.value = _calendar.value.copy(events = it, isLoading = false)
            }.onFailure {
                if (it is CancellationException) throw it
                _calendar.value = _calendar.value.copy(isLoading = false, failed = true)
            }
        }
    }

    /** 群组名查不到时仍然显示房间和活动，用群组 ID 代替名称。 */
    private suspend fun fetchGroupNames(userId: String): Map<String, String> {
        return try {
            usersApi.loadUserGroupsWithMemberships(userId)
                .filter { it.groupId.isNotBlank() && it.name.isNotBlank() }
                .associate { it.groupId to it.name }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

private fun List<InstanceData>.toGroupInstanceVoList(
    groupNames: Map<String, String>,
): List<GroupInstanceVo> {
    val groupId: (InstanceData) -> String = { it.ownerId.orEmpty() }
    val groupName: (InstanceData) -> String = { groupNames[groupId(it)] ?: groupId(it) }
    return asSequence()
        .filter { it.location.isNotBlank() && groupId(it).isNotBlank() }
        .distinctBy { it.location }
        .sortedWith(
            compareBy<InstanceData> { groupName(it).lowercase() }
                .thenByDescending { it.nUsers }
                .thenBy { it.name },
        )
        .map { instance ->
            GroupInstanceVo(
                location = instance.location,
                groupId = groupId(instance),
                groupName = groupName(instance),
                instants = HomeInstanceVo(instance).apply {
                    owner = HomeInstanceVo.Owner(
                        id = groupId(instance),
                        displayName = groupName(instance),
                        type = BlueprintType.Group,
                    )
                },
            )
        }
        .toList()
}
