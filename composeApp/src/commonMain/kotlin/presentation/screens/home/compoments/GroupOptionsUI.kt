package io.github.vrcmteam.vrcm.presentation.screens.home.compoments

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteData
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteGroupData
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonRole
import io.github.vrcmteam.vrcm.presentation.designsystem.AppDivider
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppMenu
import io.github.vrcmteam.vrcm.presentation.designsystem.AppMenuItem
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSpacing
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.ProvideContentColor
import io.github.vrcmteam.vrcm.presentation.designsystem.enabledAlpha
import io.github.vrcmteam.vrcm.presentation.favorites.label
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.FavoriteService
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

/** 筛选当前账号创建的内容，显示在收藏分组之后。 */
internal data class CreatedContentOption(
    val label: String,
    val count: Int,
    val selected: Boolean,
    val onSelect: () -> Unit,
)

/**
 * 通用收藏分组横向胶囊选择栏。
 *
 * 点击胶囊切换筛选分组；对可管理的云端收藏组，支持长按、桌面端鼠标右键、
 * 以及再次点击已选中胶囊来打开分组操作菜单（编辑 / 清空）。
 */
@Composable
internal fun <T> GroupOptionsUI(
    currentOptions: T,
    favoriteType: FavoriteType,
    favoriteGroups: Map<FavoriteGroupData, List<FavoriteData>>,
    total: Int = favoriteGroups.values.sumOf { it.size },
    defaultText: String,
    onOptionsChanged: (T) -> Unit,
    getSelectedGroup: (T) -> FavoriteGroupData?,
    updateOptions: (T, FavoriteGroupData?) -> T,
    onClearGroup: ((FavoriteGroupData) -> Unit)? = null,
    canClearGroup: (FavoriteGroupData) -> Boolean = { false },
    clearingGroup: FavoriteGroupData? = null,
    clearGroupInProgress: Boolean = false,
    clearGroupContentDescription: String = "",
    onEditGroup: ((FavoriteGroupData) -> Unit)? = null,
    canEditGroup: (FavoriteGroupData) -> Boolean = { true },
    editGroupContentDescription: String = "",
    maxFavoritesPerGroup: (FavoriteGroupData) -> Int = koinInject<FavoriteService>()::getMaxFavoritesPerGroup,
    createdContent: CreatedContentOption? = null,
) {
    val selectedGroup = getSelectedGroup(currentOptions)
    val selectedGroupKey = selectedGroup?.stableGroupKey()
    val hasGroupActions = onEditGroup != null || onClearGroup != null
    val selectedCanManage = selectedGroup?.isManageableFor(favoriteType) == true && hasGroupActions
    val groupEntries = remember(favoriteGroups) {
        favoriteGroups.entries.filter { it.value.isNotEmpty() }.distinctBy { it.key.stableGroupKey() }
    }
    val groupKeys = remember(groupEntries) { groupEntries.map { it.key.stableGroupKey() } }
    val manageableGroupKeys = remember(groupEntries, favoriteType, hasGroupActions) {
        if (!hasGroupActions) {
            emptySet()
        } else {
            groupEntries.mapNotNullTo(mutableSetOf()) { (group, _) ->
                group.stableGroupKey().takeIf { group.isManageableFor(favoriteType) }
            }
        }
    }
    val selectedChipKey = if (createdContent?.selected == true) CreatedChipKey else selectedGroupKey
    val selectedChipIndex = remember(selectedChipKey, groupKeys) {
        when (selectedChipKey) {
            null -> 0
            CreatedChipKey -> groupKeys.size + 1
            else -> groupKeys.indexOf(selectedChipKey).takeIf { it >= 0 }?.plus(1)
        }
    }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val moreActionsLabel = strings.profileActionMore
    val editLabel = editGroupContentDescription.ifBlank { strings.favoriteGroupEditAction }
    val clearLabel = clearGroupContentDescription.ifBlank { strings.favoriteGroupClearAction }
    val longClickLabel = when {
        onEditGroup != null && onClearGroup != null -> moreActionsLabel
        onEditGroup != null -> editLabel
        onClearGroup != null -> clearLabel
        else -> null
    }
    var expandedMenuGroupKey by remember { mutableStateOf<String?>(null) }
    val lastSelectedChipKey = remember { ValueRef(selectedChipKey) }

    LaunchedEffect(manageableGroupKeys) {
        if (expandedMenuGroupKey != null && expandedMenuGroupKey !in manageableGroupKeys) {
            expandedMenuGroupKey = null
        }
    }

    LaunchedEffect(selectedChipKey, selectedChipIndex) {
        val newlySelected = lastSelectedChipKey.value != selectedChipKey
        lastSelectedChipKey.value = selectedChipKey
        val targetIndex = selectedChipIndex ?: return@LaunchedEffect
        val layoutInfo = snapshotFlow { listState.layoutInfo }
            .first { it.totalItemsCount > targetIndex && it.visibleItemsInfo.isNotEmpty() }
        val visibleTarget = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
        if (visibleTarget == null) {
            listState.animateScrollToItem(targetIndex)
            return@LaunchedEffect
        }
        val selectedAlreadyShowsClearing = clearGroupInProgress &&
            clearingGroup?.stableGroupKey() == selectedGroupKey
        val indicatorAllowancePx = if (newlySelected && selectedCanManage && !selectedAlreadyShowsClearing) {
            with(density) { (ChipContentSpacing + ChipTrailingIconSize).roundToPx() }
        } else {
            0
        }
        val contentViewportEnd = (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding).coerceAtLeast(0)
        val itemStart = visibleTarget.offset
        val itemEnd = visibleTarget.offset + visibleTarget.size + indicatorAllowancePx
        val scrollDelta = when {
            itemStart < 0 -> itemStart.toFloat()
            itemEnd > contentViewportEnd -> (itemEnd - contentViewportEnd).coerceAtMost(itemStart).toFloat()
            else -> 0f
        }
        if (scrollDelta != 0f) {
            listState.animateScrollBy(scrollDelta)
        }
    }

    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(horizontal = AppSpacing.page),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "all") {
            FavoriteGroupChip(
                label = defaultText,
                countText = total.toString(),
                selected = selectedChipKey == null,
                showMoreIndicator = false,
                isClearing = false,
                onClick = {
                    expandedMenuGroupKey = null
                    if (selectedChipKey != null) {
                        onOptionsChanged(updateOptions(currentOptions, null))
                    }
                },
            )
        }

        items(
            items = groupEntries,
            key = { (group, _) -> group.stableGroupKey() },
        ) { (group, data) ->
            val groupKey = group.stableGroupKey()
            val isSelected = selectedChipKey == groupKey
            val canManage = group.isManageableFor(favoriteType) && hasGroupActions
            val isClearingThisGroup = clearGroupInProgress &&
                clearingGroup?.stableGroupKey() == groupKey
            val menuExpanded = canManage && expandedMenuGroupKey == groupKey
            val editThisGroup = onEditGroup?.takeIf { canEditGroup(group) }
            val canClearThisGroup = canManage &&
                onClearGroup != null &&
                !clearGroupInProgress &&
                canClearGroup(group)
            val openMenu = {
                expandedMenuGroupKey = groupKey
            }

            Box {
                FavoriteGroupChip(
                    label = group.label(strings),
                    countText = "${data.size}/${maxFavoritesPerGroup(group)}",
                    selected = isSelected,
                    showMoreIndicator = isSelected && canManage,
                    isClearing = isClearingThisGroup,
                    onClick = {
                        when {
                            isSelected && canManage -> openMenu()
                            !isSelected -> {
                                expandedMenuGroupKey = null
                                onOptionsChanged(updateOptions(currentOptions, group))
                            }
                            else -> expandedMenuGroupKey = null
                        }
                    },
                    onClickLabel = if (isSelected && canManage) moreActionsLabel else null,
                    onLongClick = if (canManage) {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            openMenu()
                        }
                    } else {
                        null
                    },
                    onLongClickLabel = longClickLabel,
                    onSecondaryClick = if (canManage) openMenu else null,
                )

                if (canManage) {
                    AppMenu(
                        expanded = menuExpanded,
                        onDismissRequest = {
                            if (expandedMenuGroupKey == groupKey) {
                                expandedMenuGroupKey = null
                            }
                        },
                    ) {
                        if (editThisGroup != null) {
                            AppMenuItem(
                                text = { AppText(editLabel) },
                                leadingIcon = {
                                    AppIcon(
                                        imageVector = AppIcons.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    expandedMenuGroupKey = null
                                    editThisGroup(group)
                                },
                            )
                        }
                        if (editThisGroup != null && onClearGroup != null) {
                            AppDivider()
                        }
                        if (onClearGroup != null) {
                            AppMenuItem(
                                text = { AppText(clearLabel) },
                                leadingIcon = {
                                    AppIcon(
                                        imageVector = AppIcons.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                enabled = canClearThisGroup,
                                role = AppButtonRole.Destructive,
                                onClick = {
                                    expandedMenuGroupKey = null
                                    onClearGroup(group)
                                },
                            )
                        }
                    }
                }
            }
        }

        if (createdContent != null) {
            item(key = CreatedChipKey) {
                FavoriteGroupChip(
                    label = createdContent.label,
                    countText = createdContent.count.toString(),
                    selected = createdContent.selected,
                    showMoreIndicator = false,
                    isClearing = false,
                    onClick = {
                        expandedMenuGroupKey = null
                        if (!createdContent.selected) createdContent.onSelect()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoriteGroupChip(
    label: String,
    countText: String,
    selected: Boolean,
    showMoreIndicator: Boolean,
    isClearing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
) {
    val c = AppTheme.colors
    val motion = AppTheme.motion
    val container by animateColorAsState(
        targetValue = if (selected) c.tint else c.fill,
        animationSpec = tween(motion.fastMs),
        label = "groupChipContainer",
    )
    val foreground by animateColorAsState(
        targetValue = if (selected) c.onTint else c.label,
        animationSpec = tween(motion.fastMs),
        label = "groupChipForeground",
    )
    val countColor by animateColorAsState(
        targetValue = if (selected) c.onTint.copy(alpha = 0.8f) else c.secondaryLabel,
        animationSpec = tween(motion.fastMs),
        label = "groupChipCount",
    )
    val latestSecondaryClick by rememberUpdatedState(onSecondaryClick)
    val secondaryClickEnabled = onSecondaryClick != null && enabled
    val secondaryClickModifier = if (secondaryClickEnabled) {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val isFreshSecondaryPress = event.type == PointerEventType.Press &&
                        event.buttons.isSecondaryPressed &&
                        !event.buttons.isPrimaryPressed &&
                        event.changes.any { !it.isConsumed && it.pressed && !it.previousPressed }
                    if (isFreshSecondaryPress) {
                        event.changes.forEach { it.consume() }
                        latestSecondaryClick?.invoke()
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(container)
            .semantics { this.selected = selected }
            .then(secondaryClickModifier)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Tab,
                onClickLabel = onClickLabel,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            .enabledAlpha(enabled)
            .defaultMinSize(minHeight = 34.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(ChipContentSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProvideContentColor(foreground, AppTheme.type.footnoteEmphasized) {
            AppText(
                text = label,
                modifier = Modifier.widthIn(max = 180.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AppText(
                text = countText,
                style = AppTheme.type.caption1,
                color = countColor,
                maxLines = 1,
            )
            val lastIndicatorWasClearing = remember { ValueRef(isClearing) }
            val showClearingIndicator = when {
                isClearing -> true
                showMoreIndicator -> false
                else -> lastIndicatorWasClearing.value
            }
            SideEffect {
                lastIndicatorWasClearing.value = showClearingIndicator
            }
            AnimatedVisibility(
                visible = isClearing || showMoreIndicator,
                enter = fadeIn(tween(motion.fastMs)) + expandHorizontally(tween(motion.fastMs)),
                exit = fadeOut(tween(motion.fastMs)) + shrinkHorizontally(tween(motion.fastMs)),
            ) {
                if (showClearingIndicator) {
                    AppActivityIndicator(
                        modifier = Modifier.size(ChipTrailingIconSize),
                        color = foreground,
                    )
                } else {
                    AppIcon(
                        imageVector = AppIcons.More,
                        contentDescription = null,
                        modifier = Modifier.size(ChipTrailingIconSize),
                        tint = foreground,
                    )
                }
            }
        }
    }
}

private class ValueRef<T>(var value: T)

private const val CreatedChipKey = "created"
private val ChipContentSpacing = 6.dp
private val ChipTrailingIconSize = 14.dp

private fun FavoriteGroupData.stableGroupKey(): String = "$ownerId:$type:$name"

private fun FavoriteGroupData.isManageableFor(favoriteType: FavoriteType): Boolean =
    ownerId != "local" && this.favoriteType == favoriteType
