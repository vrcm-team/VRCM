package io.github.vrcmteam.vrcm.presentation.screens.home.drawer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalWindowControlsTopInset
import io.github.vrcmteam.vrcm.presentation.animations.NoClip
import io.github.vrcmteam.vrcm.presentation.animations.TextBoundsTransform
import io.github.vrcmteam.vrcm.presentation.compoments.AImage
import io.github.vrcmteam.vrcm.presentation.compoments.LocalSharedTransitionDialogScope
import io.github.vrcmteam.vrcm.presentation.compoments.SharedTextBoundsResizeMode
import io.github.vrcmteam.vrcm.presentation.compoments.UserStateIcon
import io.github.vrcmteam.vrcm.presentation.compoments.UserStatusIndicator
import io.github.vrcmteam.vrcm.presentation.compoments.VrcPlusIcon
import io.github.vrcmteam.vrcm.presentation.compoments.sharedBoundsBy
import io.github.vrcmteam.vrcm.presentation.designsystem.*
import io.github.vrcmteam.vrcm.presentation.extensions.enableIf
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.DecorationVisual
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.DecorationVisualImage
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons

/** Resolved visual representation for the drawer profile card top banner. */
sealed interface PersonalDrawerBanner {
    data class Image(val displayUrl: String) : PersonalDrawerBanner

    data class SolidColor(val argb: Long) : PersonalDrawerBanner

    data object Default : PersonalDrawerBanner
}

data class PersonalDrawerUser(
    val id: String,
    val avatarUrl: String?,
    val banner: PersonalDrawerBanner = PersonalDrawerBanner.Default,
    val displayName: String,
    val pronouns: String?,
    val isSupporter: Boolean,
    val status: UserStatus,
    val statusDescription: String,
    val location: String,
)

/** 资料卡片顶部横幅的高度；头像压在它的下沿上，外圈保留 130% 头像框。 */
private val ProfileBannerHeight = 80.dp
private val ProfileAvatarSize = 64.dp
/** 头像外圈的卡片色描边：未佩戴头像框时把头像从横幅上"切"出来。 */
private val ProfileAvatarRing = 3.dp
private const val ProfileIconFrameScale = 1.30f

/** Personal navigation drawer shell. Services and navigation remain owned by its caller. */
@Composable
fun PersonalNavigationDrawer(
    drawerState: AppDrawerState,
    gesturesEnabled: Boolean,
    user: PersonalDrawerUser?,
    profileSharedSuffixKey: String,
    statusVisible: Boolean,
    onProfileClick: () -> Unit,
    onStatusClick: () -> Unit,
    onFriendNetworkClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onInviteMessagesClick: () -> Unit,
    onPlayerManagementClick: () -> Unit,
    onRecentWorldsClick: () -> Unit,
    onInventoryClick: () -> Unit,
    onNameplateClick: () -> Unit,
    onSettingsClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val drawerDescription = strings.personalDrawerTitle
    val decorations = LocalPersonalDrawerDecorations.current?.takeIf { it.userId == user?.id }
    val visibleDrawers = decorations?.visibleDrawers
    val drawerIsVisible by remember(drawerState) { derivedStateOf { drawerState.openFraction > 0f } }
    DisposableEffect(visibleDrawers, drawerIsVisible) {
        if (drawerIsVisible && visibleDrawers != null) {
            visibleDrawers.intValue++
            onDispose { visibleDrawers.intValue-- }
        } else {
            onDispose {}
        }
    }
    AppModalDrawer(
        drawerState = drawerState,
        gesturesEnabled = gesturesEnabled,
        drawerContent = {
            // 抽屉是盖在页面上的一层：深色下用抬升令牌，分组卡片才和抽屉底色分得开。
            val colors = AppTheme.colors.elevated()
            // 红绿灯下缘距窗口顶部约 36 pt，额外留白固定在滚动区域之外。
            val drawerWindowControlsInset = LocalWindowControlsTopInset.current.coerceAtMost(36.dp)
            val contentVerticalPadding = 12.dp
            val fixedTopPadding = if (drawerWindowControlsInset > 0.dp) contentVerticalPadding else 0.dp
            CompositionLocalProvider(LocalAppColors provides colors) {
                AppDrawerSheet(
                    modifier = Modifier
                        .fillMaxWidth(.82f)
                        .widthIn(max = 360.dp)
                        .semantics { contentDescription = drawerDescription },
                    containerColor = colors.groupedBackground,
                    windowInsets = WindowInsets.safeDrawing
                        .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)
                        .union(WindowInsets(top = drawerWindowControlsInset)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .padding(top = fixedTopPadding)
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = AppSpacing.page,
                                top = contentVerticalPadding - fixedTopPadding,
                                end = AppSpacing.page,
                                bottom = contentVerticalPadding,
                            ),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ProfileCard(
                            user = user,
                            sharedSuffixKey = profileSharedSuffixKey,
                            sharedElementsEnabled = gesturesEnabled,
                            profileEffect = decorations?.profileEffect,
                            iconFrame = decorations?.iconFrame,
                            statusVisible = statusVisible,
                            onProfileClick = onProfileClick,
                            onStatusClick = onStatusClick,
                        )
                        // 社交
                        AppGroup {
                            DrawerRow(AppIcons.Person, AppRowIconColor.Blue, strings.drawerMyProfile, onProfileClick, enabled = user != null)
                            DrawerRowDivider()
                            DrawerRow(AppIcons.PersonSearch, AppRowIconColor.Indigo, strings.friendNetworkTitle, onFriendNetworkClick)
                            DrawerRowDivider()
                            DrawerRow(AppIcons.Envelope, AppRowIconColor.Green, strings.inviteMessageSlotsTitle, onInviteMessagesClick)
                            DrawerRowDivider()
                            DrawerRow(AppIcons.Shield, AppRowIconColor.Red, strings.playerModerationTitle, onPlayerManagementClick)
                        }
                        // 内容
                        AppGroup {
                            DrawerRow(AppIcons.Gallery, AppRowIconColor.Orange, strings.galleryScreenTitle, onGalleryClick)
                            DrawerRowDivider()
                            DrawerRow(AppIcons.Explore, AppRowIconColor.Teal, strings.recentWorldsTitle, onRecentWorldsClick)
                            DrawerRowDivider()
                            DrawerRow(AppIcons.Inventory, AppRowIconColor.Purple, strings.inventoryTitle, onInventoryClick)
                            DrawerRowDivider()
                            DrawerRow(AppIcons.AccountCircle, AppRowIconColor.Pink, strings.meetupCardTitle, onNameplateClick)
                        }
                        AppGroup {
                            DrawerRow(AppIcons.Settings, AppRowIconColor.Gray, strings.drawerSettings, onSettingsClick)
                        }
                    }
                }
            }
        },
        content = content,
    )
}

/**
 * 资料卡片：VRChat 横幅（含资料特效）+ 压在横幅下沿的头像（含头像框）+ 名字，整块点进个人资料；
 * 下面一行是当前状态，点开状态编辑。没有横幅时用主题的浅强调色垫一条，卡片结构保持一致。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ProfileCard(
    user: PersonalDrawerUser?,
    sharedSuffixKey: String,
    sharedElementsEnabled: Boolean,
    profileEffect: State<DecorationVisual?>?,
    iconFrame: State<DecorationVisual?>?,
    statusVisible: Boolean,
    onProfileClick: () -> Unit,
    onStatusClick: () -> Unit,
) {
    val loaded = user != null
    val userId = user?.id
    val cardColor = AppTheme.colors.secondaryGroupedBackground
    val frameSize = ProfileAvatarSize * ProfileIconFrameScale
    val frameOverhang = (frameSize - ProfileAvatarSize) / 2
    AppGroup(background = cardColor) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = loaded, onClick = onProfileClick),
        ) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(ProfileBannerHeight)
                        .clipToBounds(),
                ) {
                    val bannerModifier = Modifier.fillMaxSize()
                    when (val banner = user?.banner ?: PersonalDrawerBanner.Default) {
                        is PersonalDrawerBanner.Image -> AImage(
                            modifier = bannerModifier,
                            imageData = banner.displayUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                        )
                        is PersonalDrawerBanner.SolidColor -> Box(
                            bannerModifier.background(Color(banner.argb)),
                        )
                        PersonalDrawerBanner.Default -> Box(
                            bannerModifier.background(AppTheme.colors.tintSoft),
                        )
                    }
                    DecorationVisualImage(
                        visual = profileEffect?.value,
                        contentScale = ContentScale.FillWidth,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(
                            start = (AppSpacing.row - frameOverhang).coerceAtLeast(0.dp),
                            top = ProfileBannerHeight - frameSize / 2,
                        )
                        // 共享边界包含头像和整个外框，按正方形整体缩放，避免头像移动时外框先落位。
                        .enableIf(loaded && sharedElementsEnabled) {
                            sharedBoundsBy(
                                key = "${userId}UserIcon",
                                suffixKey = sharedSuffixKey,
                                resizeMode = ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.Center),
                            )
                        }
                        .size(frameSize),
                    contentAlignment = Alignment.Center,
                ) {
                    // 未佩戴头像框时保留卡片色切口描边；佩戴头像框时取消切口避免外圈穿帮。
                    val frame = iconFrame?.value
                    if (frame == null) {
                        Box(
                            Modifier
                                .size(ProfileAvatarSize + ProfileAvatarRing * 2)
                                .background(cardColor, CircleShape),
                        )
                    }
                    UserStateIcon(
                        modifier = Modifier.size(ProfileAvatarSize),
                        iconUrl = user?.avatarUrl,
                    )
                    DecorationVisualImage(
                        visual = frame,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppSpacing.row)
                    .padding(top = 6.dp, bottom = 12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AppText(
                        text = user?.displayName ?: strings.loading,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .enableIf(loaded && sharedElementsEnabled) {
                                sharedBoundsBy(
                                    key = "${userId}UserName",
                                    suffixKey = sharedSuffixKey,
                                    resizeMode = SharedTextBoundsResizeMode,
                                    boundsTransform = TextBoundsTransform,
                                    clipInOverlayDuringTransition = NoClip,
                                )
                            },
                        style = AppTheme.type.title3,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (user?.isSupporter == true) {
                        VrcPlusIcon(Modifier.size(16.dp))
                    }
                }
                user?.pronouns?.takeIf { it.isNotBlank() }?.let { pronouns ->
                    AppText(
                        pronouns,
                        style = AppTheme.type.subheadline,
                        color = AppTheme.colors.secondaryLabel,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        AnimatedVisibility(visible = statusVisible) {
            val visibilityScope = this
            val dialogSharedUserId = userId?.let(::drawerStatusSharedUserId).orEmpty()
            Column {
                AppDivider(Modifier.padding(horizontal = AppSpacing.row))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = loaded, onClick = onStatusClick)
                        .defaultMinSize(minHeight = AppSize.rowMinHeight)
                        .padding(horizontal = AppSpacing.row, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    UserStatusIndicator(
                        modifier = Modifier
                            .size(10.dp)
                            .enableIf(loaded && sharedElementsEnabled) {
                                sharedBoundsBy(
                                    key = "${dialogSharedUserId}UserStatusIcon",
                                    sharedTransitionScope = LocalSharedTransitionDialogScope.current,
                                    animatedVisibilityScope = visibilityScope,
                                )
                            },
                        userStatus = user?.status,
                        location = user?.location,
                        backgroundColor = cardColor,
                    )
                    AppText(
                        text = user?.statusDescription.orEmpty().ifBlank {
                            user?.status?.localizedLabel() ?: strings.loading
                        },
                        modifier = Modifier
                            .enableIf(loaded && sharedElementsEnabled) {
                                sharedBoundsBy(
                                    key = "${userId}UserStatusRow",
                                    suffixKey = sharedSuffixKey,
                                    resizeMode = SharedTextBoundsResizeMode,
                                    boundsTransform = TextBoundsTransform,
                                    clipInOverlayDuringTransition = NoClip,
                                )
                            }
                            .enableIf(loaded && sharedElementsEnabled) {
                                sharedBoundsBy(
                                    key = "${dialogSharedUserId}UserStatusText",
                                    sharedTransitionScope = LocalSharedTransitionDialogScope.current,
                                    animatedVisibilityScope = visibilityScope,
                                )
                            }
                            .weight(1f),
                        style = AppTheme.type.subheadline,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AppIcon(
                        AppChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = AppTheme.colors.tertiaryLabel,
                    )
                }
            }
        }
    }
}

/** 抽屉里的导航行：彩色图标方块 + 标题 + chevron。 */
@Composable
private fun DrawerRow(
    icon: ImageVector,
    iconColor: Color,
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    AppRow(
        title = text,
        leading = { AppRowIcon(icon, iconColor, Modifier.alpha(if (enabled) 1f else .38f)) },
        chevron = true,
        enabled = enabled,
        onClick = onClick,
    )
}

/** 行与行之间的发丝线：从标题起、到行尾内边距止，右端和 chevron 对齐。 */
@Composable
private fun DrawerRowDivider() {
    AppDivider(Modifier.padding(start = AppRowIconDividerInset, end = AppSpacing.row))
}

@Composable
private fun UserStatus.localizedLabel(): String = when (this) {
    UserStatus.Active -> strings.editProfileStatusOnline
    UserStatus.JoinMe -> strings.editProfileStatusJoinMe
    UserStatus.AskMe -> strings.editProfileStatusAskMe
    UserStatus.Busy -> strings.editProfileStatusBusy
    UserStatus.Offline -> strings.friendDirectoryOffline
}

internal fun drawerStatusSharedUserId(userId: String): String = "${userId}Drawer"

/** Resolves the drawer top banner strictly from VRChat's `bannerType` contract. */
internal fun resolvePersonalDrawerBanner(user: CurrentUserData): PersonalDrawerBanner =
    resolvePersonalDrawerBanner(
        bannerType = user.bannerType,
        bannerUrl = user.bannerUrl,
        bannerCustomUrl = user.bannerCustomUrl,
        bannerColor = user.bannerColor,
        currentAvatarImageUrl = user.currentAvatarImageUrl,
    )

internal fun resolvePersonalDrawerBanner(
    bannerType: String?,
    bannerUrl: String?,
    bannerCustomUrl: String?,
    bannerColor: String?,
    currentAvatarImageUrl: String?,
): PersonalDrawerBanner = when (bannerType?.trim()) {
    "color" -> parseDrawerHexRgbColor(bannerColor)
        ?.let(PersonalDrawerBanner::SolidColor)
        ?: PersonalDrawerBanner.Default
    "avatarBanner" -> (bannerUrl.normalizedNonBlank() ?: currentAvatarImageUrl.normalizedNonBlank())
        .toDrawerBannerImageOrDefault()
    "customImage" -> (bannerUrl.normalizedNonBlank() ?: bannerCustomUrl.normalizedNonBlank())
        .toDrawerBannerImageOrDefault()
    else -> (bannerUrl.normalizedNonBlank() ?: bannerCustomUrl.normalizedNonBlank())
        .toDrawerBannerImageOrDefault()
}

private fun parseDrawerHexRgbColor(raw: String?): Long? {
    val cleaned = raw?.trim()?.removePrefix("#") ?: return null
    if (cleaned.length != 6) return null
    val rgb = cleaned.toLongOrNull(16) ?: return null
    if (rgb < 0L) return null
    return 0xFF000000L or rgb
}

private fun String?.toDrawerBannerImageOrDefault(): PersonalDrawerBanner {
    val rawUrl = this ?: return PersonalDrawerBanner.Default
    val displayUrl = if (FileApi.findFileId(rawUrl).isNotBlank()) {
        FileApi.convertFileUrl(rawUrl).ifBlank { rawUrl }
    } else {
        rawUrl
    }
    return PersonalDrawerBanner.Image(displayUrl = displayUrl)
}

private fun String?.normalizedNonBlank(): String? = this?.trim()?.takeIf(String::isNotEmpty)
