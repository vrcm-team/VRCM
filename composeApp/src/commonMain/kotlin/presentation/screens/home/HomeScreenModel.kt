package io.github.vrcmteam.vrcm.presentation.screens.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.data.UpdateUserInfoData
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.extensions.onApiFailure
import io.github.vrcmteam.vrcm.presentation.navigation.AppRoute
import io.github.vrcmteam.vrcm.presentation.screens.favorites.FavoritesTab
import io.github.vrcmteam.vrcm.presentation.screens.meetup.startRoute
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.meetup.DecorationResolver
import io.github.vrcmteam.vrcm.service.meetup.MeetupCardRepository
import io.github.vrcmteam.vrcm.service.meetup.ResolvedDecoration
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.logger.Logger

internal data class PersonalDrawerDecorations(
    val iconFrame: ResolvedDecoration? = null,
    val profileEffect: ResolvedDecoration? = null,
)

class HomeScreenModel(
    private val authService: AuthService,
    private val usersApi: UsersApi,
    private val logger: Logger,
    private val meetupCardRepository: MeetupCardRepository,
    private val decorationResolver: DecorationResolver? = null,
) : ViewModel() {
    private val shellState = HomeShellState()

    val selectedDestinationIndex: Int
        get() = shellState.selectedDestinationIndex

    val selectedHomeTabIndex: Int
        get() = shellState.selectedHomeTabIndex

    val selectedFavoritesTabIndex: Int
        get() = shellState.selectedFavoritesTabIndex

    val drawerVisible: Boolean
        get() = shellState.drawerVisible

    /** 长按头像的入口分流：已有配置直接展示，首次使用进入编辑器。 */
    fun meetupCardStartRoute(): AppRoute = meetupCardRepository.startRoute(userId)

    private val _currentUser = mutableStateOf<CurrentUserData?>(null)
    private val _drawerDecorations = MutableStateFlow(PersonalDrawerDecorations())
    internal val drawerDecorations: StateFlow<PersonalDrawerDecorations> = _drawerDecorations.asStateFlow()
    private val decorationSyncLock = SynchronizedObject()
    private var syncedDecorationIds: Pair<String, String>? = null
    private var decorationSyncJob: Job? = null

    val userId: String
        get() = authService.accountDto().userId

    val iconUrl: String
        get() = authService.accountDto().iconUrl.orEmpty()

    var currentUser by _currentUser

    internal fun selectDestination(destination: HomeDestination): Boolean {
        return shellState.selectDestination(destination)
    }

    internal fun selectHomeTab(tab: HomeTab) {
        shellState.selectHomeTab(tab)
    }

    internal fun selectFavoritesTab(tab: FavoritesTab) {
        shellState.selectFavoritesTab(tab)
    }

    fun showDrawer() {
        shellState.showDrawer()
    }

    fun hideDrawer() {
        shellState.hideDrawer()
    }

    fun clearOverlays() {
        shellState.clearOverlays()
    }

    init {
        refreshCurrentUser()
        viewModelScope.launch {
            authService.currentUserState.collect { user ->
                _currentUser.value = user
                syncDrawerDecorations(user)
            }
        }
        viewModelScope.launch {
            // 换了账号（含登出）才收起个人抽屉等覆盖层，同账号重新认证不算。
            // 在 ViewModel 里只订阅一次：页面每次重新进入组合都重新订阅的话，回放的当前会话会误把抽屉关掉
            SharedFlowCentre.currentSession
                .map { it?.account?.userId }
                .distinctUntilChanged()
                .drop(1)
                .collect { clearOverlays() }
        }
        decorationResolver?.let { resolver ->
            viewModelScope.launch {
                resolver.cacheInvalidationEpoch
                    .drop(1)
                    .collect {
                        syncDrawerDecorations(_currentUser.value, force = true)
                    }
            }
        }
    }

    private fun refreshCurrentUser() =
        viewModelScope.launch(Dispatchers.IO) {
            authService.reTryAuthCatching { authService.currentUser(isRefresh = true) }
                .onHomeFailure()
                .onSuccess {
                    _currentUser.value = it
                    syncDrawerDecorations(it)
                }
        }

    private fun syncDrawerDecorations(
        user: CurrentUserData?,
        force: Boolean = false,
    ) {
        val resolver = decorationResolver ?: return
        val iconFrameId = user?.iconFrame?.trim().orEmpty()
        val profileEffectId = user?.profileEffect?.trim().orEmpty()
        val key = iconFrameId to profileEffectId
        val previousJob = synchronized(decorationSyncLock) {
            if (!force && syncedDecorationIds == key) return
            syncedDecorationIds = key
            decorationSyncJob.also { decorationSyncJob = null }
        }
        previousJob?.cancel()

        val templateIds = listOf(iconFrameId, profileEffectId).filter(String::isNotEmpty)
        if (templateIds.isEmpty()) {
            _drawerDecorations.value = PersonalDrawerDecorations()
            return
        }

        val memoryCached = resolver.peekMemoryCached(templateIds)
        _drawerDecorations.value = PersonalDrawerDecorations(
            iconFrame = memoryCached[iconFrameId],
            profileEffect = memoryCached[profileEffectId],
        )

        val missingMemoryIds = templateIds.filterNot(memoryCached::containsKey)
        val refreshIds = resolver.needsSessionRefresh(templateIds)
        if (missingMemoryIds.isEmpty() && refreshIds.isEmpty()) {
            return
        }

        val job = viewModelScope.launch(Dispatchers.IO) {
            val merged = memoryCached.toMutableMap()
            if (missingMemoryIds.isNotEmpty()) {
                val diskCached = try {
                    resolver.restoreCached(missingMemoryIds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
                if (diskCached.isNotEmpty()) {
                    merged.putAll(diskCached)
                    val stillCurrent = synchronized(decorationSyncLock) { syncedDecorationIds == key }
                    if (stillCurrent) {
                        _drawerDecorations.value = PersonalDrawerDecorations(
                            iconFrame = merged[iconFrameId],
                            profileEffect = merged[profileEffectId],
                        )
                    }
                }
            }
            if (refreshIds.isEmpty()) return@launch
            val resolved = try {
                resolver.refresh(refreshIds)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            merged.putAll(resolved)
            val stillCurrent = synchronized(decorationSyncLock) { syncedDecorationIds == key }
            if (stillCurrent) {
                _drawerDecorations.value = PersonalDrawerDecorations(
                    iconFrame = merged[iconFrameId],
                    profileEffect = merged[profileEffectId],
                )
            }
        }
        synchronized(decorationSyncLock) {
            if (syncedDecorationIds == key) {
                decorationSyncJob = job
            } else {
                job.cancel()
            }
        }
    }


    private inline fun <T> Result<T>.onHomeFailure() =
        onApiFailure("Home") {
            logger.error(it)
            viewModelScope.launch {
                SharedFlowCentre.toastText.emit(ToastText.Error(it))
            }
        }
    fun updateUserStatus(userStatus: UserStatus, statusDescription: String) {
        viewModelScope.launch(Dispatchers.IO) {
            authService.reTryAuthCatching {
                usersApi.updateUserInfo(
                    userId = userId,
                    updateUserInfoData = UpdateUserInfoData(
                        status = userStatus,
                        statusDescription = statusDescription
                    )
                )
            }.onHomeFailure()
                .onSuccess {
                    refreshCurrentUser()
                }
        }
    }


}

internal enum class HomeDestination {
    Home,
    Favorites,
    Notifications,
}

internal enum class HomeTab {
    Location,
    Groups,
    Activity,
}

@Stable
internal class HomeShellState {
    var selectedDestinationIndex by mutableIntStateOf(HomeDestination.Home.ordinal)
        private set

    var selectedHomeTabIndex by mutableIntStateOf(HomeTab.Location.ordinal)
        private set

    var selectedFavoritesTabIndex by mutableIntStateOf(FavoritesTab.Player.ordinal)
        private set

    var drawerVisible by mutableStateOf(false)
        private set

    fun selectDestination(destination: HomeDestination): Boolean {
        val reselected = selectedDestinationIndex == destination.ordinal
        selectedDestinationIndex = destination.ordinal
        return reselected
    }

    fun selectHomeTab(tab: HomeTab) {
        selectedHomeTabIndex = tab.ordinal
    }

    fun selectFavoritesTab(tab: FavoritesTab) {
        selectedFavoritesTabIndex = tab.ordinal
    }

    fun showDrawer() {
        drawerVisible = true
    }

    fun hideDrawer() {
        drawerVisible = false
    }

    fun clearOverlays() {
        drawerVisible = false
    }
}
