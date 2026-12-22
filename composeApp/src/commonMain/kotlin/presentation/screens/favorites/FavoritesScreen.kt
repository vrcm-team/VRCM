package io.github.vrcmteam.vrcm.presentation.screens.favorites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.presentation.compoments.ATooltipBox
import io.github.vrcmteam.vrcm.presentation.compoments.ListStateOverlay
import io.github.vrcmteam.vrcm.presentation.compoments.RefreshBox
import io.github.vrcmteam.vrcm.presentation.compoments.SearchTextField
import io.github.vrcmteam.vrcm.presentation.compoments.animateScrollToTab
import io.github.vrcmteam.vrcm.presentation.compoments.isHiddenWorld
import io.github.vrcmteam.vrcm.presentation.compoments.renderAvatarItems
import io.github.vrcmteam.vrcm.presentation.compoments.renderSelectableAvatarItems
import io.github.vrcmteam.vrcm.presentation.compoments.renderSelectableWorldItems
import io.github.vrcmteam.vrcm.presentation.compoments.renderWorldItems
import io.github.vrcmteam.vrcm.presentation.compoments.safeImageUrl
import io.github.vrcmteam.vrcm.presentation.compoments.withContentTopInset
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppNavBar
import io.github.vrcmteam.vrcm.presentation.designsystem.AppScaffold
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTab
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTabRow
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.extensions.animateScrollToFirst
import io.github.vrcmteam.vrcm.presentation.extensions.currentNavigator
import io.github.vrcmteam.vrcm.presentation.favorites.label
import io.github.vrcmteam.vrcm.presentation.navigation.AppListRoute
import io.github.vrcmteam.vrcm.presentation.navigation.HandleBackNavigation
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.avatar.currentSessionDeletedAvatarIds
import io.github.vrcmteam.vrcm.presentation.screens.avatar.data.AvatarProfileVo
import io.github.vrcmteam.vrcm.presentation.screens.home.compoments.CreatedContentOption
import io.github.vrcmteam.vrcm.presentation.screens.home.compoments.FavoriteGroupClearDialog
import io.github.vrcmteam.vrcm.presentation.screens.home.compoments.GroupOptionsUI
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.AvatarGroupOptions
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.FriendListPagerModel
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.FriendsDirectoryContent
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.WorldGroupOptions
import io.github.vrcmteam.vrcm.presentation.screens.search.GlobalSearchScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel

@Serializable
object FavoritesScreen : AppListRoute {
        @Composable
    override fun Content() {
        val navigator = currentNavigator
        val favoritesModel: FriendListPagerModel = koinViewModel()
        val groupsModel: FavoritesGroupsModel = koinViewModel()
        var selectedTabIndex by rememberSaveable { mutableIntStateOf(FavoritesTab.Player.ordinal) }
        val selectedTab = FavoritesTab.entries[selectedTabIndex]

        AppScaffold(
            topBar = {
                AppNavBar(
                    title = { AppText(strings.favoritesTitle) },
                    navigationIcon = {
                        AppIconButton(onClick = navigator::pop) {
                            AppIcon(AppIcons.ArrowBackIosNew, strings.back)
                        }
                    },
                    actions = {
                        FavoritesHubSelectionActions(
                            selectedTab = selectedTab,
                            favoritesModel = favoritesModel,
                            groupsModel = groupsModel,
                        )
                        ATooltipBox(tooltip = { AppText(strings.fiendListPagerSearch) }) {
                            AppIconButton(onClick = { navigator push GlobalSearchScreen }) {
                                AppIcon(AppIcons.Search, strings.fiendListPagerSearch)
                            }
                        }
                    },
                )
            },
        ) { padding ->
            FavoritesHubContent(
                selectedTab = selectedTab,
                onSelectedTab = { selectedTabIndex = it.ordinal },
                favoritesModel = favoritesModel,
                groupsModel = groupsModel,
                // 顶部留白做外边距（分段控件固定在导航栏下方）；底部安全区并入列表内边距，列表能滚到系统导航条下面
                contentBottomPadding = padding.calculateBottomPadding() + 24.dp,
                modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
            )
        }
    }
}

@Composable
internal fun FavoritesHubContent(
    selectedTab: FavoritesTab,
    onSelectedTab: (FavoritesTab) -> Unit,
    favoritesModel: FriendListPagerModel,
    groupsModel: FavoritesGroupsModel,
    contentBottomPadding: Dp,
    modifier: Modifier = Modifier,
    pagerState: PagerState = rememberPagerState(
        initialPage = selectedTab.ordinal,
        pageCount = { FavoritesTab.entries.size },
    ),
    // 主页把标签条放进自己的顶部容器里（见 [FavoritesHubTabRow]），这里就不再画
    showTabRow: Boolean = true,
) {
    val favoriteLocale = strings
    val worldListState = rememberLazyListState()
    val avatarListState = rememberLazyListState()
    val groupListState = rememberLazyListState()
    val clearState by favoritesModel.favoriteGroupClearState.collectAsState()
    val editState by favoritesModel.favoriteGroupEditState.collectAsState()

    SideEffect { favoritesModel.updateFavoriteLocale(favoriteLocale) }
    LaunchedEffect(favoritesModel) { favoritesModel.activateFavoritesPage() }
    LaunchedEffect(groupsModel) { groupsModel.loadIfNeeded() }
    LaunchedEffect(selectedTab, favoritesModel, pagerState) {
        selectedTab.favoriteModelTabIndex?.let(favoritesModel::syncSelectedTabIndex)
        if (pagerState.currentPage != selectedTab.ordinal) {
            pagerState.scrollToPage(selectedTab.ordinal)
        }
    }
    LaunchedEffect(pagerState, favoritesModel) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val tab = FavoritesTab.entries[page]
                tab.favoriteModelTabIndex?.let(favoritesModel::syncSelectedTabIndex)
                onSelectedTab(tab)
            }
    }
    LaunchedEffect(pagerState, favoritesModel) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { page ->
                FavoritesTab.entries[page].favoriteModelTabIndex
                    ?.takeIf { it != FavoritesTab.Player.favoriteModelTabIndex }
                    ?.let { favoritesModel.refreshCurrentTabCacheData(showRefreshing = false, tabIndex = it) }
            }
    }
    LaunchedEffect(pagerState, worldListState, avatarListState, groupListState) {
        SharedFlowCentre.toPagerTop.collect {
            when (FavoritesTab.entries[pagerState.settledPage]) {
                FavoritesTab.Player -> Unit
                FavoritesTab.World -> launch { worldListState.animateScrollToFirst() }
                FavoritesTab.Avatar -> launch { avatarListState.animateScrollToFirst() }
                FavoritesTab.Group -> launch { groupListState.animateScrollToFirst() }
            }
        }
    }

    Column(modifier.fillMaxSize()) {
        if (showTabRow) FavoritesHubTabRow(pagerState)
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            key = { FavoritesTab.entries[it].name },
        ) { page ->
            when (FavoritesTab.entries[page]) {
                FavoritesTab.Player -> FriendsDirectoryContent(
                    contentPadding = PaddingValues(top = 12.dp, bottom = contentBottomPadding).withContentTopInset(),
                    showFavoriteGroupDialogs = false,
                    model = favoritesModel,
                )
                FavoritesTab.World -> FavoriteWorldsContent(
                    model = favoritesModel,
                    listState = worldListState,
                    contentBottomPadding = contentBottomPadding,
                )
                FavoritesTab.Avatar -> FavoriteAvatarsContent(
                    model = favoritesModel,
                    listState = avatarListState,
                    contentBottomPadding = contentBottomPadding,
                )
                FavoritesTab.Group -> MyGroupsContent(
                    contentBottomPadding = contentBottomPadding,
                    listState = groupListState,
                    model = groupsModel,
                )
            }
        }
    }

    clearState.group?.let { group ->
        FavoriteGroupClearDialog(
            groupDisplayName = group.label(favoriteLocale),
            itemCount = clearState.itemCount,
            isClearing = clearState.isClearing,
            hasFailure = clearState.failure != null,
            onConfirm = favoritesModel::confirmFavoriteGroupClear,
            onDismiss = favoritesModel::dismissFavoriteGroupClearConfirmation,
        )
    }
    FavoriteGroupEditDialog(
        state = editState,
        onDismiss = favoritesModel::dismissFavoriteGroupEditor,
        onClearFailure = favoritesModel::clearFavoriteGroupEditFailure,
        onSave = favoritesModel::saveFavoriteGroup,
    )
}

/** 收藏页的标签条：玩家 / 世界 / 模型 / 群组。 */
@Composable
internal fun FavoritesHubTabRow(pagerState: PagerState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    AppTabRow(selectedTabIndex = pagerState.currentPage, modifier = modifier) {
        FavoritesTab.entries.forEachIndexed { index, tab ->
            AppTab(
                selected = index == pagerState.currentPage,
                onClick = { scope.launch { pagerState.animateScrollToTab(index) } },
                text = {
                    AppText(
                        text = tab.title(),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                },
            )
        }
    }
}

@Composable
private fun FavoritesTab.title(): String = when (this) {
    FavoritesTab.Player -> strings.players
    FavoritesTab.World -> strings.worlds
    FavoritesTab.Avatar -> strings.avatars
    FavoritesTab.Group -> strings.groups
}

@Composable
private fun FavoriteWorldsContent(
    model: FriendListPagerModel,
    listState: LazyListState,
    contentBottomPadding: Dp,
) {
    val navigator = currentNavigator
    val searchText by model.searchText.collectAsState()
    val worlds by model.worldList.collectAsState()
    val createdWorlds by model.createdWorldList.collectAsState()
    val groups by model.worldFavoriteGroupsFlow.collectAsState()
    val options by model.worldGroupOptions.collectAsState()
    val total by model.worldTotal.collectAsState()
    val refreshingTabs by model.refreshingTabs.collectAsState()
    val refreshErrors by model.refreshErrors.collectAsState()
    val clearState by model.favoriteGroupClearState.collectAsState()
    val removalStates by model.favoriteRemovalStates.collectAsState()
    val removalState = removalStates.getValue(FavoriteType.World)
    val favoriteRecordIdByWorldId = remember(groups) {
        groups.values.flatten().associate { it.favoriteId to it.id }
    }
    val displayedWorlds = remember(options.showCreated, worlds, createdWorlds, searchText, favoriteRecordIdByWorldId) {
        if (options.showCreated) {
            createdWorlds
                .filter { it.name.contains(searchText, ignoreCase = true) || it.id.contains(searchText, ignoreCase = true) }
                .map { world ->
                    favoriteRecordIdByWorldId[world.id]?.let { world.copy(favoriteId = it) } ?: world
                }
        } else {
            worlds
        }
    }
    val selectableWorldIds = remember(groups) {
        groups.values.flatten().mapTo(mutableSetOf()) { it.id }
    }
    val visibleSelectionIds = remember(displayedWorlds, selectableWorldIds) {
        displayedWorlds.mapNotNullTo(mutableSetOf()) { world ->
            (world.favoriteId ?: world.id).takeIf { it in selectableWorldIds }
        }
    }
    val tabIndex = FavoritesTab.World.favoriteModelTabIndex!!
    val loading = tabIndex in refreshingTabs
    val error = refreshErrors[tabIndex]

    HandleBackNavigation(
        enabled = removalState.selectionMode && !removalState.isSubmitting,
        onBack = { model.exitFavoriteSelectionMode(FavoriteType.World) },
    )

    RefreshBox(
        modifier = Modifier.fillMaxSize(),
        refreshContainerOffsetY = 12.dp,
        isRefreshing = loading,
        // 批量选择期间列表不能在手底下变
        enabled = !removalState.selectionMode,
        doRefresh = { model.refreshCurrentTabCacheData(tabIndex = tabIndex) },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(top = 12.dp, bottom = contentBottomPadding).withContentTopInset(),
        ) {
            item(key = "favorite-worlds-controls") {
                Column(
                    modifier = Modifier.padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchTextField(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        value = searchText,
                        onValueChange = model::setSearchText,
                    )
                    GroupOptionsUI(
                        currentOptions = options,
                        favoriteType = FavoriteType.World,
                        favoriteGroups = groups,
                        total = total,
                        defaultText = strings.friendListPagerAllWorlds,
                        onOptionsChanged = model::updateWorldGroupOptions,
                        getSelectedGroup = WorldGroupOptions::selectedGroup,
                        updateOptions = { _, group -> WorldGroupOptions(selectedGroup = group) },
                        canEditGroup = model::canEditFavoriteGroup,
                        onClearGroup = model::openFavoriteGroupClearConfirmation,
                        canClearGroup = model::canClearFavoriteGroup,
                        clearingGroup = clearState.group.takeIf { clearState.isClearing },
                        clearGroupInProgress = clearState.isClearing,
                        clearGroupContentDescription = strings.favoriteGroupClearAction,
                        onEditGroup = model::openFavoriteGroupEditor,
                        editGroupContentDescription = strings.favoriteGroupEditAction,
                        createdContent = CreatedContentOption(
                            label = strings.userCreatedWorlds,
                            count = createdWorlds.size,
                            selected = options.showCreated,
                            onSelect = { model.updateWorldGroupOptions(WorldGroupOptions(showCreated = true)) },
                        ),
                    )
                    if (removalState.selectionMode) {
                        SelectionRemovalStatusRow(
                            state = removalState,
                            visibleIds = visibleSelectionIds,
                            selectedCountText = strings.favoriteSelectionSelectedCount,
                            progressText = strings.favoriteSelectionRemovingProgress,
                            selectAllText = strings.favoriteSelectionSelectAll,
                            clearSelectionText = strings.favoriteSelectionClearSelection,
                            onToggleVisibleSelection = {
                                model.toggleVisibleFavoriteSelection(FavoriteType.World, it)
                            },
                        )
                    }
                }
            }
            if (removalState.selectionMode) {
                renderSelectableWorldItems(
                    worlds = displayedWorlds,
                    selectedWorldIds = removalState.selectedIds,
                    selectableWorldIds = selectableWorldIds,
                    enabled = !removalState.isSubmitting,
                    onSelectionToggle = { model.toggleFavoriteSelection(FavoriteType.World, it) },
                )
            } else {
                renderWorldItems(
                    worlds = displayedWorlds,
                    onWorldLongClick = { world ->
                        model.beginFavoriteSelection(FavoriteType.World, world.favoriteId ?: world.id)
                    },
                ) { world, suffix ->
                    if (!world.isHiddenWorld()) {
                        navigator push WorldProfileScreen(
                            worldProfileVO = WorldProfileVo(world),
                            sharedSuffixKey = suffix,
                            sharedKeyPrefix = if (options.showCreated) "Created_" else "",
                            sharedImageCacheKey = world.safeImageUrl(),
                        )
                    }
                }
            }
        }
        ListStateOverlay(
            isEmpty = displayedWorlds.isEmpty(),
            isLoading = loading,
            emptyMessage = strings.favoritesEmpty,
            errorMessage = strings.favoritesLoadFailed.takeIf { error != null },
            onRetry = { model.refreshCurrentTabCacheData(tabIndex = tabIndex) },
            bottomPadding = contentBottomPadding,
        )
    }

    SelectionRemovalConfirmationDialog(
        state = removalState,
        title = strings.favoriteSelectionRemoveConfirmTitle,
        message = strings.favoriteSelectionRemoveConfirmMessage,
        confirmLabel = strings.favoriteSelectionRemoveSelected,
        cancelLabel = strings.cancel,
        onConfirm = { model.confirmFavoriteRemoval(FavoriteType.World) },
        onDismiss = { model.dismissFavoriteRemovalConfirmation(FavoriteType.World) },
    )
}

@Composable
private fun FavoriteAvatarsContent(
    model: FriendListPagerModel,
    listState: LazyListState,
    contentBottomPadding: Dp,
) {
    val navigator = currentNavigator
    val searchText by model.searchText.collectAsState()
    val avatars by model.avatarList.collectAsState()
    val createdAvatars by model.createdAvatarList.collectAsState()
    val groups by model.avatarFavoriteGroupsFlow.collectAsState()
    val options by model.avatarGroupOptions.collectAsState()
    val total by model.avatarTotal.collectAsState()
    val refreshingTabs by model.refreshingTabs.collectAsState()
    val refreshErrors by model.refreshErrors.collectAsState()
    val clearState by model.favoriteGroupClearState.collectAsState()
    val removalStates by model.favoriteRemovalStates.collectAsState()
    val removalState = removalStates.getValue(FavoriteType.Avatar)
    val deletedAvatarIds = currentSessionDeletedAvatarIds()
    val visibleCreatedAvatars = remember(createdAvatars, deletedAvatarIds) {
        createdAvatars.filterNot { it.id in deletedAvatarIds }
    }
    val displayedAvatars = remember(options.showCreated, avatars, visibleCreatedAvatars, deletedAvatarIds, searchText) {
        if (options.showCreated) {
            visibleCreatedAvatars.filter {
                it.name.contains(searchText, ignoreCase = true) || it.id.contains(searchText, ignoreCase = true)
            }
        } else {
            avatars.filterNot { it.id in deletedAvatarIds }
        }
    }
    val selectableAvatarIds = remember(groups) {
        groups.values.flatten().mapTo(mutableSetOf()) { it.favoriteId }
    }
    val visibleSelectionIds = remember(displayedAvatars, selectableAvatarIds) {
        displayedAvatars.mapNotNullTo(mutableSetOf()) { avatar ->
            avatar.id.takeIf { it in selectableAvatarIds }
        }
    }
    val tabIndex = FavoritesTab.Avatar.favoriteModelTabIndex!!
    val loading = tabIndex in refreshingTabs
    val error = refreshErrors[tabIndex]

    HandleBackNavigation(
        enabled = removalState.selectionMode && !removalState.isSubmitting,
        onBack = { model.exitFavoriteSelectionMode(FavoriteType.Avatar) },
    )

    RefreshBox(
        modifier = Modifier.fillMaxSize(),
        refreshContainerOffsetY = 12.dp,
        isRefreshing = loading,
        // 批量选择期间列表不能在手底下变
        enabled = !removalState.selectionMode,
        doRefresh = { model.refreshCurrentTabCacheData(tabIndex = tabIndex) },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(top = 12.dp, bottom = contentBottomPadding).withContentTopInset(),
        ) {
            item(key = "favorite-avatars-controls") {
                Column(
                    modifier = Modifier.padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchTextField(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        value = searchText,
                        onValueChange = model::setSearchText,
                    )
                    GroupOptionsUI(
                        currentOptions = options,
                        favoriteType = FavoriteType.Avatar,
                        favoriteGroups = groups,
                        total = total,
                        defaultText = strings.friendListPagerAllAvatars,
                        onOptionsChanged = model::updateAvatarGroupOptions,
                        getSelectedGroup = AvatarGroupOptions::selectedGroup,
                        updateOptions = { _, group -> AvatarGroupOptions(selectedGroup = group) },
                        onClearGroup = model::openFavoriteGroupClearConfirmation,
                        canClearGroup = model::canClearFavoriteGroup,
                        clearingGroup = clearState.group.takeIf { clearState.isClearing },
                        clearGroupInProgress = clearState.isClearing,
                        clearGroupContentDescription = strings.favoriteGroupClearAction,
                        onEditGroup = model::openFavoriteGroupEditor,
                        editGroupContentDescription = strings.favoriteGroupEditAction,
                        createdContent = CreatedContentOption(
                            label = strings.userCreatedAvatars,
                            count = visibleCreatedAvatars.size,
                            selected = options.showCreated,
                            onSelect = { model.updateAvatarGroupOptions(AvatarGroupOptions(showCreated = true)) },
                        ),
                    )
                    if (removalState.selectionMode) {
                        SelectionRemovalStatusRow(
                            state = removalState,
                            visibleIds = visibleSelectionIds,
                            selectedCountText = strings.favoriteSelectionSelectedCount,
                            progressText = strings.favoriteSelectionRemovingProgress,
                            selectAllText = strings.favoriteSelectionSelectAll,
                            clearSelectionText = strings.favoriteSelectionClearSelection,
                            onToggleVisibleSelection = {
                                model.toggleVisibleFavoriteSelection(FavoriteType.Avatar, it)
                            },
                        )
                    }
                }
            }
            if (removalState.selectionMode) {
                renderSelectableAvatarItems(
                    avatars = displayedAvatars,
                    selectedAvatarIds = removalState.selectedIds,
                    selectableAvatarIds = selectableAvatarIds,
                    enabled = !removalState.isSubmitting,
                    onSelectionToggle = { model.toggleFavoriteSelection(FavoriteType.Avatar, it) },
                )
            } else {
                renderAvatarItems(
                    avatars = displayedAvatars,
                    onAvatarLongClick = { avatar ->
                        model.beginFavoriteSelection(FavoriteType.Avatar, avatar.id)
                    },
                ) { avatar, suffix ->
                    if (options.showCreated || avatar.releaseStatus != "hidden") {
                        navigator push AvatarProfileScreen(AvatarProfileVo(avatar), suffix)
                    }
                }
            }
        }
        ListStateOverlay(
            isEmpty = displayedAvatars.isEmpty(),
            isLoading = loading,
            emptyMessage = strings.favoritesEmpty,
            errorMessage = strings.favoritesLoadFailed.takeIf { error != null },
            onRetry = { model.refreshCurrentTabCacheData(tabIndex = tabIndex) },
            bottomPadding = contentBottomPadding,
        )
    }

    SelectionRemovalConfirmationDialog(
        state = removalState,
        title = strings.favoriteSelectionRemoveConfirmTitle,
        message = strings.favoriteSelectionRemoveConfirmMessage,
        confirmLabel = strings.favoriteSelectionRemoveSelected,
        cancelLabel = strings.cancel,
        onConfirm = { model.confirmFavoriteRemoval(FavoriteType.Avatar) },
        onDismiss = { model.dismissFavoriteRemovalConfirmation(FavoriteType.Avatar) },
    )
}

/**
 * 收藏页的顶栏动作。平时一个按钮都没有：刷新靠下拉、批量选择靠长按条目进入；
 * 只有批量选择期间才出现「取消」和「移除所选」。
 */
@Composable
internal fun RowScope.FavoritesHubSelectionActions(
    selectedTab: FavoritesTab,
    favoritesModel: FriendListPagerModel,
    groupsModel: FavoritesGroupsModel,
) {
    when (selectedTab) {
        FavoritesTab.Player -> FriendDirectorySelectionActions(favoritesModel)
        FavoritesTab.World, FavoritesTab.Avatar -> {
            val removalStates by favoritesModel.favoriteRemovalStates.collectAsState()
            val favoriteType = when (selectedTab) {
                FavoritesTab.World -> FavoriteType.World
                FavoritesTab.Avatar -> FavoriteType.Avatar
                else -> error("Unsupported favorite removal tab")
            }
            SelectionRemovalActions(
                state = removalStates.getValue(favoriteType),
                removeSelectedDescription = strings.favoriteSelectionRemoveSelected,
                cancelDescription = strings.cancel,
                onExitSelection = { favoritesModel.exitFavoriteSelectionMode(favoriteType) },
                onRequestRemoval = {
                    favoritesModel.requestFavoriteRemovalConfirmation(favoriteType)
                },
            )
        }
        FavoritesTab.Group -> MyGroupsSelectionActions(groupsModel)
    }
}

@Composable
private fun FriendDirectorySelectionActions(model: FriendListPagerModel) {
    val removalState by model.friendRemovalState.collectAsState()
    if (!removalState.selectionMode) return

    ATooltipBox(tooltip = { AppText(strings.cancel) }) {
        AppIconButton(enabled = !removalState.isSubmitting, onClick = model::exitFriendSelectionMode) {
            AppIcon(AppIcons.Close, strings.cancel)
        }
    }
    ATooltipBox(tooltip = { AppText(strings.friendDirectoryRemoveSelected) }) {
        AppIconButton(
            enabled = removalState.selectedUserIds.isNotEmpty() && !removalState.isSubmitting,
            onClick = model::requestFriendRemovalConfirmation,
        ) {
            if (removalState.isSubmitting) {
                AppActivityIndicator(Modifier.size(20.dp))
            } else {
                AppIcon(AppIcons.Delete, strings.friendDirectoryRemoveSelected)
            }
        }
    }
}
