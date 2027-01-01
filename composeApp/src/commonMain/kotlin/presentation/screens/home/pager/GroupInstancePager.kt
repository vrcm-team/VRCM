package io.github.vrcmteam.vrcm.presentation.screens.home.pager

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.getAppPlatform
import io.github.vrcmteam.vrcm.presentation.adaptive.AppWindowWidthClass
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalAppWindowWidthClass
import io.github.vrcmteam.vrcm.presentation.compoments.InviteSelf
import io.github.vrcmteam.vrcm.presentation.compoments.ListStateOverlay
import io.github.vrcmteam.vrcm.presentation.compoments.LocationCard
import io.github.vrcmteam.vrcm.presentation.compoments.RefreshBox
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.compoments.withContentTopInset
import io.github.vrcmteam.vrcm.presentation.extensions.animateScrollToFirst
import io.github.vrcmteam.vrcm.presentation.extensions.currentNavigator
import io.github.vrcmteam.vrcm.presentation.extensions.getInsetPadding
import io.github.vrcmteam.vrcm.presentation.extensions.openUrl
import io.github.vrcmteam.vrcm.presentation.screens.home.data.FriendLocation
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

/**
 * 首页群组标签，上方按群组显示房间，下方浏览已加入群组的活动。
 * 卡片沿用好友位置的 [LocationCard]：点图片进入世界，点信息区展开房间操作。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun GroupInstancePager(
    isActive: () -> Boolean,
    model: GroupInstancePagerModel = koinViewModel(),
) {
    val state by model.state.collectAsState()
    val calendar by model.calendar.collectAsState()
    var listView by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val linkFailed = strings.officialLinkOpenFailed
    val platform = getAppPlatform()
    val lazyListState = rememberLazyListState()
    val currentIsActive by rememberUpdatedState(isActive)
    val navigator = currentNavigator
    var selectedLocation by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(model) { model.loadIfNeeded() }
    LaunchedEffect(lazyListState) {
        SharedFlowCentre.toPagerTop.collect {
            // 子任务承接手势取消，避免终止长期 Flow 监听。
            if (currentIsActive()) launch { lazyListState.animateScrollToFirst() }
        }
    }

    val openWorld: (GroupInstanceVo, String) -> Unit = { room, sharedSuffixKey ->
        navigator push WorldProfileScreen(
            worldProfileVO = WorldProfileVo(
                worldId = room.instants.worldId,
                worldName = room.instants.worldName,
                worldImageUrl = room.instants.worldImageUrl,
                worldDescription = room.instants.worldDescription,
                authorID = room.instants.worldAuthorId,
                authorName = room.instants.worldAuthorName,
                tags = room.instants.worldAuthorTag,
            ),
            location = room.location,
            sharedSuffixKey = sharedSuffixKey,
            sharedImageCacheKey = room.instants.worldImageUrl,
        )
    }

    // 和好友位置页用同一套内边距：顶部留白、底部把系统导航条和悬浮标签栏让出来
    val bottomNavigationPadding = if (
        LocalAppWindowWidthClass.current == AppWindowWidthClass.Compact
    ) 80.dp else 0.dp
    val bottomPadding = getInsetPadding(12, WindowInsets::getBottom) + bottomNavigationPadding
    val roomsByGroup = remember(state.instances) { state.instances.groupBy { it.groupId } }

    RefreshBox(
        refreshContainerOffsetY = 12.dp,
        isRefreshing = state.isLoading || calendar.isLoading,
        doRefresh = { model.refresh() },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = lazyListState,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(
                top = 12.dp,
                bottom = bottomPadding,
            ).withContentTopInset(),
        ) {
            if (state.instances.isEmpty() || state.error != null) {
                // 空房间和请求失败只占列表中的一行，避免全屏状态层盖住日历。
                item(key = "group-room-status") {
                    Box(Modifier.fillMaxWidth()) {
                        ListStateOverlay(
                            isEmpty = state.instances.isEmpty(),
                            isLoading = state.isLoading,
                            emptyMessage = strings.groupInstancesEmpty.takeIf { state.hasLoaded },
                            errorMessage = strings.groupInstancesLoadFailed.takeIf { state.error != null },
                            onRetry = model::refreshRooms,
                            bottomPadding = 0.dp,
                        )
                    }
                }
            }
            roomsByGroup.forEach { (groupId, rooms) ->
                item(key = "group-instance-title-$groupId") {
                    LocationTitle("${rooms.first().groupName}(${rooms.size})")
                }
                items(rooms, key = { it.location }) { room ->
                    GroupInstanceCard(
                        room = room,
                        isSelected = selectedLocation == room.location,
                        onClickWorldImage = openWorld,
                        onClickRoom = {
                            selectedLocation = if (selectedLocation == room.location) null else room.location
                        },
                    )
                }
            }
            groupCalendarItems(
                state = calendar,
                listView = listView,
                onListViewChange = { listView = it },
                onMonthChange = model::showMonth,
                onRetry = model::refreshCalendar,
                onOpenEvent = { url ->
                    runCatching { platform.openUrl(url) }.onFailure {
                        scope.launch { SharedFlowCentre.toastText.emit(ToastText.Error(linkFailed)) }
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun GroupInstanceCard(
    room: GroupInstanceVo,
    isSelected: Boolean,
    onClickWorldImage: (GroupInstanceVo, String) -> Unit,
    onClickRoom: () -> Unit,
) {
    // LocationCard 认的是 FriendLocation：群组房间没有在场好友名单，只包一层实例信息
    val location = remember(room) {
        FriendLocation(
            location = room.location,
            instants = mutableStateOf(room.instants),
            friends = mutableStateMapOf(),
        )
    }
    LocationCard(
        modifier = Modifier.padding(horizontal = 16.dp),
        location = location,
        isSelected = isSelected,
        onClickWorldImage = { sharedSuffixKey -> onClickWorldImage(room, sharedSuffixKey) },
        onClickLocationCard = { onClickRoom() },
    ) {
        LazyRow {
            item(key = room.location) {
                InviteSelf(instanceId = room.location)
            }
        }
    }
}
