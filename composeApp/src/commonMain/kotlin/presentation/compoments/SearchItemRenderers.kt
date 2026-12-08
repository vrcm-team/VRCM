package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.core.extensions.toLocalDateTime
import io.github.vrcmteam.vrcm.network.api.attributes.IUser
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.attributes.lastSeenAt
import io.github.vrcmteam.vrcm.network.api.avatars.data.AvatarData
import io.github.vrcmteam.vrcm.network.api.avatars.data.playableUnityPackages
import io.github.vrcmteam.vrcm.network.api.files.data.PlatformType.*
import io.github.vrcmteam.vrcm.network.api.groups.data.LimitedGroup
import io.github.vrcmteam.vrcm.network.api.worlds.data.WorldData
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCheckbox
import io.github.vrcmteam.vrcm.presentation.designsystem.AppGroupedItem
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppShapes
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.appRowDividerInset
import io.github.vrcmteam.vrcm.presentation.extensions.ignoredFormat
import io.github.vrcmteam.vrcm.presentation.navigation.rememberContainerTransformToken
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.platformPackages

/**
 * 用户列表渲染
 */
fun LazyListScope.renderUserItems(
    users: List<IUser>,
    onUserLongClick: ((IUser) -> Unit)? = null,
    grouped: Boolean = false,
    onUserClick: (IUser, String) -> Unit
) {
    if (!grouped) {
        items(users, key = { it.id }) { user ->
            renderUserItem(user, onUserLongClick, onUserClick)
        }
        return
    }
    // 放在分组灰底的页面里（群组成员）：整个列表拼成一张白色分组卡片，分隔线由卡片画
    itemsIndexed(users, key = { _, user -> user.id }) { index, user ->
        AppGroupedItem(
            index = index,
            count = users.size,
            modifier = Modifier.animateItem(),
            dividerInset = appRowDividerInset(SearchResultLeadingSize),
        ) {
            renderUserItem(
                user = user,
                onUserLongClick = onUserLongClick,
                onUserClick = onUserClick,
                modifier = Modifier,
                showDivider = false,
            )
        }
    }
}

fun LazyListScope.renderSelectableUserItems(
    users: List<IUser>,
    selectedUserIds: Set<String>,
    enabled: Boolean,
    onSelectionToggle: (String) -> Unit,
) {
    items(users, key = { it.id }) { user ->
        renderUserItem(
            user = user,
            onUserClick = { selectedUser, _ -> onSelectionToggle(selectedUser.id) },
            selected = user.id in selectedUserIds,
            enabled = enabled,
        )
    }
}

/**
 * 单个用户项渲染
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LazyItemScope.renderUserItem(
    user: IUser,
    onUserLongClick: ((IUser) -> Unit)? = null,
    onUserClick: (IUser, String) -> Unit,
    selected: Boolean? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.animateItem(),
    showDivider: Boolean = true,
) {
    val sharedSuffixKey = rememberContainerTransformToken("user:${user.id}")
        ?: LocalSharedSuffixKey.current
    SearchResultItem(
        item = user,
        onClick = { onUserClick(it, sharedSuffixKey) },
        onLongClick = onUserLongClick,
        modifier = modifier,
        enabled = enabled,
        showDivider = showDivider,
        leadingContent = {
            UserStateIcon(
                modifier = Modifier.sharedBoundsBy(
                    key = "${user.id}UserIcon",
                    suffixKey = sharedSuffixKey,
                    resizeMode = ResizeMode.scaleToBounds(ContentScale.Crop, Alignment.Center),
                    zIndexInOverlay = 2f,
                ).size(SearchResultLeadingSize),
                iconUrl = user.iconUrl,
            )
        },
        headlineContent = {
            UserInfoRow(
                iconSize = 16.dp,
                style = AppTheme.type.headline,
                user = user,
                sharedSuffixKey = sharedSuffixKey,
                pronouns = user.pronouns,
            )
        },
        supportingContent = {
            UserStatusRow(
                iconSize = 8.dp,
                style = AppTheme.type.subheadline,
                user = user,
                sharedSuffixKey = sharedSuffixKey,
            )
        },
        trailingContent = {
            if (selected != null) {
                AppCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                    enabled = enabled,
                )
                return@SearchResultItem
            }
            // 离线用户显示最后活动时间（记住格式化结果避免列表滑动重组反复解析 ISO 时间）
            val lastSeenText = remember(user.status, user.lastLogin, user.lastActivity) {
                if (user.status != UserStatus.Offline) {
                    null
                } else {
                    user.lastSeenAt()?.toLocalDateTime()?.ignoredFormat?.takeIf(String::isNotBlank)
                }
            }
            if (lastSeenText == null) return@SearchResultItem
            AppText(
                text = lastSeenText,
                style = AppTheme.type.caption2Emphasized,
                maxLines = 1,
            )
        }
    )
}

/**
 * 判断世界是否被隐藏（API对不可见世界返回id为"???"）
 */
fun WorldData.isHiddenWorld(): Boolean = id == "???"

/**
 * 获取世界的安全图片URL，空字符串视为无图片
 */
fun WorldData.safeImageUrl(): String? = imageUrl.ifBlank { null }

/**
 * 获取隐藏世界的显示名称（使用favoriteId替代"???"）
 */
fun WorldData.hiddenWorldDisplayName(): String = favoriteId ?: name

/**
 * 世界列表渲染
 */
fun LazyListScope.renderWorldItems(
    worlds: List<WorldData>,
    onWorldLongClick: ((WorldData) -> Unit)? = null,
    onWorldClick: (WorldData, String) -> Unit
) {
    items(worlds, key = { it.favoriteId ?: it.id }) { world ->
        renderWorldItem(
            world = world,
            onWorldClick = onWorldClick,
            onWorldLongClick = onWorldLongClick,
        )
    }
}

fun LazyListScope.renderSelectableWorldItems(
    worlds: List<WorldData>,
    selectedWorldIds: Set<String>,
    selectableWorldIds: Set<String>,
    enabled: Boolean,
    onSelectionToggle: (String) -> Unit,
) {
    items(worlds, key = { it.favoriteId ?: it.id }) { world ->
        val selectionId = world.favoriteId ?: world.id
        renderWorldItem(
            world = world,
            onWorldClick = { _, _ -> onSelectionToggle(selectionId) },
            selected = selectionId in selectedWorldIds,
            enabled = enabled && selectionId in selectableWorldIds,
        )
    }
}

/**
 * 单个世界项渲染
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LazyItemScope.renderWorldItem(
    world: WorldData,
    onWorldClick: (WorldData, String) -> Unit,
    onWorldLongClick: ((WorldData) -> Unit)? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val sharedSuffixKey = rememberContainerTransformToken("world:${world.favoriteId ?: world.id}")
        ?: LocalSharedSuffixKey.current
    SearchResultItem(
        item = world,
        onClick = { onWorldClick(it, sharedSuffixKey) },
        onLongClick = onWorldLongClick,
        modifier = Modifier.animateItem(),
        enabled = enabled,
        leadingContent = {
            if (world.isHiddenWorld()) {
                Box(
                    modifier = Modifier.sharedBoundsBy(
                        key = "${world.id}WorldImage",
                        suffixKey = sharedSuffixKey,
                    ).size(SearchResultLeadingSize)
                        .clip(AppShapes.m)
                        .background(AppTheme.colors.fill),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon(
                        imageVector = AppIcons.VisibilityOff,
                        contentDescription = null,
                        tint = AppTheme.colors.secondaryLabel,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                AImage(
                    modifier = Modifier.sharedBoundsBy(
                        key = "${world.id}WorldImage",
                        suffixKey = sharedSuffixKey,
                    ).size(SearchResultLeadingSize)
                        .clip(AppShapes.m),
                    imageData = world.safeImageUrl(),
                )
            }
        },
        headlineContent = {
            AppText(
                text = if (world.isHiddenWorld()) world.hiddenWorldDisplayName() else world.name,
                style = AppTheme.type.headline,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1
            )
        },
        supportingContent = {
            AppText(
                text = if (world.isHiddenWorld()) strings.hiddenWorld else world.authorName,
                style = AppTheme.type.subheadline,
                maxLines = 1
            )
        },
        trailingContent = {
            if (selected != null) {
                AppCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                    enabled = enabled,
                )
                return@SearchResultItem
            }
            // 显示世界平台类型
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ){
               // 缓存里的世界可能还没有包信息，刷新后同一个列表项要跟着更新
               remember(world.unityPackages) { world.unityPackages.platformPackages.keys.sortedBy { it.name } }.forEach {
                    val icon = when(it){
                        Android -> AppIcons.VrHeadset
                        Ios -> AppIcons.Phone
                        Windows -> AppIcons.Computer
                    }
                    AppIcon(
                        imageVector = icon,
                        contentDescription = "PlatformIcon",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

        }
    )
}

/**
 * 模型列表渲染
 */
fun LazyListScope.renderAvatarItems(
    avatars: List<AvatarData>,
    onAvatarLongClick: ((AvatarData) -> Unit)? = null,
    onAvatarClick: (AvatarData, String) -> Unit
) {
    items(avatars, key = { it.id }) { avatar ->
        renderAvatarItem(
            avatar = avatar,
            onAvatarClick = onAvatarClick,
            onAvatarLongClick = onAvatarLongClick,
        )
    }
}

fun LazyListScope.renderSelectableAvatarItems(
    avatars: List<AvatarData>,
    selectedAvatarIds: Set<String>,
    selectableAvatarIds: Set<String>,
    enabled: Boolean,
    onSelectionToggle: (String) -> Unit,
) {
    items(avatars, key = { it.id }) { avatar ->
        renderAvatarItem(
            avatar = avatar,
            onAvatarClick = { selectedAvatar, _ -> onSelectionToggle(selectedAvatar.id) },
            selected = avatar.id in selectedAvatarIds,
            enabled = enabled && avatar.id in selectableAvatarIds,
        )
    }
}

/**
 * 单个模型项渲染
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LazyItemScope.renderAvatarItem(
    avatar: AvatarData,
    onAvatarClick: (AvatarData, String) -> Unit,
    onAvatarLongClick: ((AvatarData) -> Unit)? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val sharedSuffixKey = rememberContainerTransformToken("avatar:${avatar.id}")
        ?: LocalSharedSuffixKey.current
    SearchResultItem(
        item = avatar,
        onClick = { onAvatarClick(it, sharedSuffixKey) },
        onLongClick = onAvatarLongClick,
        modifier = Modifier.animateItem(),
        enabled = enabled,
        leadingContent = {
            if (avatar.releaseStatus == "hidden") {
                Box(
                    modifier = Modifier.sharedBoundsBy(
                        key = "${avatar.id}AvatarImage",
                        suffixKey = sharedSuffixKey,
                    ).size(SearchResultLeadingSize)
                        .clip(AppShapes.m)
                        .background(AppTheme.colors.fill),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon(
                        imageVector = AppIcons.VisibilityOff,
                        contentDescription = null,
                        tint = AppTheme.colors.secondaryLabel,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                AImage(
                    modifier = Modifier.sharedBoundsBy(
                        key = "${avatar.id}AvatarImage",
                        suffixKey = sharedSuffixKey,
                    ).size(SearchResultLeadingSize)
                        .clip(AppShapes.m),
                    imageData = avatar.thumbnailImageUrl,
                )
            }
        },
        headlineContent = {
            AppText(
                text = if (avatar.releaseStatus == "hidden") avatar.id else avatar.name,
                style = AppTheme.type.headline,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1
            )
        },
        supportingContent = {
            AppText(
                text = if (avatar.releaseStatus == "hidden") strings.hiddenModel else avatar.authorName,
                style = AppTheme.type.subheadline,
                maxLines = 1
            )
        },
        trailingContent = {
            if (selected != null) {
                AppCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                    enabled = enabled,
                )
                return@SearchResultItem
            }
            // 显示模型平台类型
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                remember(avatar.unityPackages) {
                    avatar.playableUnityPackages.mapNotNull { pkg ->
                        when (pkg.platform?.lowercase()) {
                            "android" -> Android
                            "ios" -> Ios
                            "standalonewindows", "windows" -> Windows
                            else -> null
                        }
                    }.distinct().sortedBy { it.name }
                }.forEach {
                    val icon = when (it) {
                        Android -> AppIcons.VrHeadset
                        Ios -> AppIcons.Phone
                        Windows -> AppIcons.Computer
                    }
                    AppIcon(
                        imageVector = icon,
                        contentDescription = "PlatformIcon",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    )
}

/**
 * 群组列表渲染
 */
fun LazyListScope.renderGroupItems(
    groups: List<LimitedGroup>,
    onGroupLongClick: ((LimitedGroup) -> Unit)? = null,
    onGroupClick: (LimitedGroup, String) -> Unit
) {
    items(groups, key = { it.id }) { group ->
        renderGroupItem(
            group = group,
            onGroupClick = onGroupClick,
            onGroupLongClick = onGroupLongClick,
        )
    }
}

fun LazyListScope.renderSelectableGroupItems(
    groups: List<LimitedGroup>,
    selectedGroupIds: Set<String>,
    enabled: Boolean,
    onSelectionToggle: (String) -> Unit,
) {
    items(groups, key = { it.id }) { group ->
        renderGroupItem(
            group = group,
            onGroupClick = { selectedGroup, _ -> onSelectionToggle(selectedGroup.id) },
            selected = group.id in selectedGroupIds,
            enabled = enabled,
        )
    }
}

/**
 * 单个群组项渲染
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LazyItemScope.renderGroupItem(
    group: LimitedGroup,
    onGroupClick: (LimitedGroup, String) -> Unit,
    onGroupLongClick: ((LimitedGroup) -> Unit)? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val sharedSuffixKey = rememberContainerTransformToken("group:${group.id}")
        ?: LocalSharedSuffixKey.current
    SearchResultItem(
        item = group,
        onClick = { onGroupClick(it, sharedSuffixKey) },
        onLongClick = onGroupLongClick,
        modifier = Modifier.animateItem(),
        enabled = enabled,
        leadingContent = {
            GroupIcon(
                iconUrl = group.iconUrl,
                modifier = Modifier.sharedBoundsBy(
                    key = "${group.id}GroupIcon",
                    suffixKey = sharedSuffixKey,
                ),
                size = SearchResultLeadingSize
            )
        },
        headlineContent = {
            AppText(
                modifier = Modifier.sharedBoundsBy(
                    key = groupNameSharedKey(group.id),
                    suffixKey = sharedSuffixKey,
                    resizeMode = SharedTextBoundsResizeMode,
                ),
                text = group.name,
                style = AppTheme.type.headline,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1
            )
        },
        supportingContent = {
            AppText(
                text = group.description,
                style = AppTheme.type.subheadline,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1
            )
        },
        trailingContent = {
            if (selected != null) {
                AppCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                    enabled = enabled,
                )
                return@SearchResultItem
            }
            // 显示成员数量
            AppText(
                text = "${group.memberCount}",
                style = AppTheme.type.caption2Emphasized,
                maxLines = 1
            )
        }
    )
}
