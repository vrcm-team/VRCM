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
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.FavoriteService
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

/**
 * 通用收藏分组横向胶囊选择栏。
 *
 * 点击胶囊切换筛选分组；对可管理的云端收藏组，支持长按、桌面端鼠标右键、
 * 以及再次点击已选中胶囊来打开分组操作菜单（编辑 / 清空）。
 */
@Composable
fun <T> GroupOptionsUI(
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
    editGroupContentDescription: String = "",
    maxFavoritesPerGroup: Int = koinInject<FavoriteService>().getMaxFavoritesPerGroup(favoriteType),
) {
    val selectedGroup = getSelectedGroup(currentOptions)
    val selectedGroupKey = selectedGroup?.stableGroupKey()
    val selectedCanManage = selectedGroup?.isManageableFor(favoriteType) == true &&
        (onEditGroup != null || onClearGroup != null)
    val groupEntries = remember(favoriteGroups) { favoriteGroups.entries.toList() }
    val groupKeys = remember(groupEntries) { groupEntries.map { it.key.stableGroupKey() } }
    val selectedGroupIndex = remember(selectedGroupKey, groupKeys) {
        if (selectedGroupKey == null) 0 else groupKeys.indexOf(selectedGroupKey).takeIf { it >= 0 }?.plus(1)
    }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val moreActionsLabel = strings.profileActionMore
    val longClickLabel = when {
        onEditGroup != null && onClearGroup != null -> moreActionsLabel
        onEditGroup != null -> editGroupContentDescription.ifBlank { moreActionsLabel }
        onClearGroup != null -> clearGroupContentDescription.ifBlank { moreActionsLabel }
        else -> null
    }
    var expandedMenuGroupKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(groupKeys) {
        if (expandedMenuGroupKey != null && expandedMenuGroupKey !in groupKeys) {
            expandedMenuGroupKey = null
        }
    }

    LaunchedEffect(selectedGroupKey, selectedGroupIndex) {
        val targetIndex = selectedGroupIndex ?: return@LaunchedEffect
        val layoutInfo = snapshotFlow { listState.layoutInfo }
            .first { it.visibleItemsInfo.isNotEmpty() }
        val visibleTarget = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
        val indicatorAllowancePx = if (selectedCanManage) {
            with(density) { SelectedIndicatorAllowance.roundToPx() }
        } else {
            0
        }
        val contentViewportEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
        val isFullyVisible = visibleTarget != null &&
            visibleTarget.offset >= 0 &&
            visibleTarget.offset + visibleTarget.size + indicatorAllowancePx <= contentViewportEnd
        if (!isFullyVisible) {
            listState.animateScrollToItem(targetIndex)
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
                selected = selectedGroup == null,
                showMoreIndicator = false,
                isClearing = false,
                onClick = {
                    expandedMenuGroupKey = null
                    onOptionsChanged(updateOptions(currentOptions, null))
                },
            )
        }

        items(
            items = groupEntries,
            key = { (group, _) -> group.stableGroupKey() },
        ) { (group, data) ->
            val groupKey = group.stableGroupKey()
            val isSelected = selectedGroupKey == groupKey
            val canManage = group.isManageableFor(favoriteType) &&
                (onEditGroup != null || onClearGroup != null)
            val isClearingThisGroup = clearGroupInProgress &&
                clearingGroup?.stableGroupKey() == groupKey
            val menuExpanded = canManage && expandedMenuGroupKey == groupKey
            val canClearThisGroup = canManage &&
                onClearGroup != null &&
                !clearGroupInProgress &&
                canClearGroup(group)
            val openMenu = {
                expandedMenuGroupKey = groupKey
            }

            Box {
                FavoriteGroupChip(
                    label = group.displayName,
                    countText = "${data.size}/$maxFavoritesPerGroup",
                    selected = isSelected,
                    showMoreIndicator = isSelected && canManage,
                    isClearing = isClearingThisGroup,
                    onClick = {
                        if (isSelected && canManage) {
                            openMenu()
                        } else {
                            expandedMenuGroupKey = null
                            onOptionsChanged(updateOptions(currentOptions, group))
                        }
                    },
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
                        if (onEditGroup != null) {
                            AppMenuItem(
                                text = { AppText(editGroupContentDescription) },
                                leadingIcon = {
                                    AppIcon(
                                        imageVector = AppIcons.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    expandedMenuGroupKey = null
                                    onEditGroup(group)
                                },
                            )
                        }
                        if (onEditGroup != null && onClearGroup != null) {
                            AppDivider()
                        }
                        if (onClearGroup != null) {
                            AppMenuItem(
                                text = { AppText(clearGroupContentDescription) },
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
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            .enabledAlpha(enabled)
            .defaultMinSize(minHeight = 34.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
            val lastIndicatorWasClearing = remember { mutableStateOf(isClearing) }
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
                        modifier = Modifier.size(14.dp),
                        color = foreground,
                    )
                } else {
                    AppIcon(
                        imageVector = AppIcons.More,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = foreground,
                    )
                }
            }
        }
    }
}

private val SelectedIndicatorAllowance = 20.dp

private fun FavoriteGroupData.stableGroupKey(): String = "$ownerId:$type:$name"

private fun FavoriteGroupData.isManageableFor(favoriteType: FavoriteType): Boolean =
    ownerId != "local" && type == favoriteType.value
