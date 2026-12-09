package io.github.vrcmteam.vrcm.presentation.screens.home.drawer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.DecorationVisualImage
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.rememberDecorationVisual
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.meetup.DecorationRenderMode
import io.github.vrcmteam.vrcm.service.meetup.ResolvedDecoration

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
    val iconFrame: ResolvedDecoration? = null,
    val profileEffect: ResolvedDecoration? = null,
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
    val decorationsActive = drawerState.isOpen || drawerState.isAnimationRunning
    AppModalDrawer(
        drawerState = drawerState,
        gesturesEnabled = gesturesEnabled,
        drawerContent = {
            // 抽屉是盖在页面上的一层：深色下用抬升令牌，分组卡片才和抽屉底色分得开。
            val colors = AppTheme.colors.elevated()
            CompositionLocalProvider(LocalAppColors provides colors) {
                AppDrawerSheet(
                    modifier = Modifier
                        .fillMaxWidth(.82f)
                        .widthIn(max = 360.dp)
                        .semantics { contentDescription = drawerDescription },
                    containerColor = colors.groupedBackground,
                    windowInsets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Vertical + WindowInsetsSides.Start,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = AppSpacing.page, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ProfileCard(
                            user = user,
                            sharedSuffixKey = profileSharedSuffixKey,
                            sharedElementsEnabled = gesturesEnabled,
                            decorationsActive = decorationsActive,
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
    decorationsActive: Boolean,
    statusVisible: Boolean,
    onProfileClick: () -> Unit,
    onStatusClick: () -> Unit,
) {
    val loaded = user != null
    val userId = user?.id
    val cardColor = AppTheme.colors.secondaryGroupedBackground
    val hasIconFrame = user?.iconFrame?.let {
        it.asset != null && it.mode != DecorationRenderMode.Unavailable
    } == true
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
                    DrawerDecorationOverlay(
                        decoration = user?.profileEffect,
                        enabled = decorationsActive,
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
                        .size(frameSize),
                    contentAlignment = Alignment.Center,
                ) {
                    // 未佩戴头像框时保留卡片色切口描边；佩戴头像框时取消切口避免外圈穿帮。
                    if (!hasIconFrame) {
                        Box(
                            Modifier
                                .size(ProfileAvatarSize + ProfileAvatarRing * 2)
                                .background(cardColor, CircleShape),
                        )
                    }
                    UserStateIcon(
                        modifier = Modifier
                            .enableIf(loaded && sharedElementsEnabled) {
                                sharedBoundsBy(
                                    key = "${userId}UserIcon",
                                    suffixKey = sharedSuffixKey,
                                )
                            }
                            .size(ProfileAvatarSize),
                        iconUrl = user?.avatarUrl,
                    )
                    DrawerDecorationOverlay(
                        decoration = user?.iconFrame,
                        enabled = decorationsActive,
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

@Composable
private fun DrawerDecorationOverlay(
    decoration: ResolvedDecoration?,
    enabled: Boolean,
    contentScale: ContentScale,
    alignment: Alignment = Alignment.Center,
    modifier: Modifier = Modifier,
) {
    val visual = rememberDecorationVisual(decoration = decoration, enabled = enabled)
    DecorationVisualImage(
        visual = visual,
        contentScale = contentScale,
        alignment = alignment,
        modifier = modifier,
    )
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
