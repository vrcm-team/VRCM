package io.github.vrcmteam.vrcm.presentation.screens.user

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import io.github.vrcmteam.vrcm.presentation.compoments.AImage
import io.github.vrcmteam.vrcm.presentation.compoments.LocalSharedTransitionScreenScope
import io.github.vrcmteam.vrcm.presentation.compoments.ProfileScrollToTopController
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCard
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSurface
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.LocalGlassBackdrop
import io.github.vrcmteam.vrcm.presentation.designsystem.LocalPopupBackdrop
import io.github.vrcmteam.vrcm.presentation.designsystem.glassBackdropSource
import io.github.vrcmteam.vrcm.presentation.designsystem.rememberGlassBackdrop
import io.github.vrcmteam.vrcm.presentation.extensions.getInsetPadding
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.DecorationVisualImage
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.DecorationVisualState
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.rememberDecorationVisualState
import io.github.vrcmteam.vrcm.presentation.supports.thresholdNestedScrollConnection
import io.github.vrcmteam.vrcm.service.meetup.ResolvedDecoration
import kotlinx.coroutines.launch
import presentation.compoments.TopMenuBar
import kotlin.math.roundToInt

/** 底部卡片与顶部封面横幅接触点的圆角大小。 */
private const val HeaderContactCornerDp = 28

/** 简介区域最小高度估算：为世界/模型等子区域预留的空间。 */
private val UserBioReservedHeight = 200.dp
private val UserBioMinHeightFloor = 120.dp

private val TopBarHeight = 64.dp
private val HeaderMinHeight = 210.dp
private val HeaderMaxHeight = 280.dp

/** 头像展开/折叠态几何契约：大头像骑在横幅左下方，收起后连续缩放到顶栏正中央，外圈保留 130% 头像框。 */
internal val ExpandedProfileAvatarSize = 84.dp
internal val CollapsedProfileAvatarSize = 46.dp
internal val ExpandedProfileAvatarStartPadding = 16.dp
private val ExpandedProfileAvatarRingWidth = 3.dp
private const val IconFrameScale = 1.30f
private val ExpandedContentTopPadding = ExpandedProfileAvatarSize / 2 + 12.dp
private const val CollapseScrollToTopThreshold = 0.5f

/** 连贯变形头像在任意折叠进度下的精确位置与尺寸。 */
internal data class MorphingAvatarGeometry(
    val avatarSize: Dp,
    val frameSize: Dp,
    val containerLeft: Dp,
    val containerTop: Dp,
    val cutoutRingWidth: Dp,
    val morphProgress: Float,
)

internal fun computeMorphingAvatarGeometry(
    containerWidth: Dp,
    headerHeight: Dp,
    offsetDp: Dp,
    sysTopPadding: Dp,
    topBarHeight: Dp = TopBarHeight,
): MorphingAvatarGeometry {
    val topBarCenterY = sysTopPadding + topBarHeight / 2
    val travelDistance = (headerHeight - topBarCenterY).coerceAtLeast(1.dp)
    val linearProgress = (offsetDp / travelDistance).coerceIn(0f, 1f)
    val easedProgress = FastOutSlowInEasing.transform(linearProgress)
    val avatarSize = lerp(ExpandedProfileAvatarSize, CollapsedProfileAvatarSize, easedProgress)
    val frameSize = avatarSize * IconFrameScale
    val expandedCenterX = ExpandedProfileAvatarStartPadding + ExpandedProfileAvatarSize / 2
    val collapsedCenterX = containerWidth / 2
    val centerX = lerp(expandedCenterX, collapsedCenterX, easedProgress)
    // 纵坐标在未触顶前 1:1 贴合横幅底边随手指上移，避免头像滞后遮挡用户名；抵达顶栏中线后定格在顶栏中央。
    val centerYInViewport = (headerHeight - offsetDp).coerceAtLeast(topBarCenterY)
    return MorphingAvatarGeometry(
        avatarSize = avatarSize,
        frameSize = frameSize,
        containerLeft = centerX - frameSize / 2,
        containerTop = offsetDp + centerYInViewport - frameSize / 2,
        cutoutRingWidth = lerp(ExpandedProfileAvatarRingWidth, 0.dp, easedProgress),
        morphProgress = linearProgress,
    )
}

/**
 * 玩家个人资料页专用脚手架：
 * - 顶部图片区展示封面横幅（Banner）与资料特效（Profile Effect），不改变下方纯黑/分组背景；
 * - 个人头像（含 130% 外扩 Icon Frame）初始叠压在横幅左下沿，上滑时由同一个组件连续缩小平移到顶栏中央；
 * - 顶栏折叠后只保留小头像（含头像框），不显示额外用户名。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun UserProfileScaffold(
    modifier: Modifier = Modifier,
    bannerSharedModifier: Modifier = Modifier,
    bannerEffectSharedModifier: Modifier = Modifier,
    avatarSharedModifier: Modifier = Modifier,
    iconFrameSharedModifier: Modifier = Modifier,
    banner: ProfileBannerVisual,
    bannerCachedPlaceholderKey: String? = null,
    avatarUrl: String?,
    avatarCachedPlaceholderKey: String? = null,
    iconFrame: ResolvedDecoration?,
    profileEffect: ResolvedDecoration?,
    onReturn: () -> Unit,
    onMenu: (() -> Unit)? = null,
    onBannerClick: ((String) -> Unit)? = null,
    onAvatarClick: (() -> Unit)? = null,
    menuContentDescription: String = "MenuIcon",
    outerScrollState: ScrollState = rememberScrollState(),
    innerScrollState: ScrollState = rememberScrollState(),
    topBarActions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.(Float, Dp) -> Unit,
) {
    val isTransitionActive = LocalSharedTransitionScreenScope.current?.isTransitionActive == true

    BoxWithConstraints(modifier = modifier) {
        val scrollState = outerScrollState
        val sysTopPadding = getInsetPadding(WindowInsets::getTop)
        val headerHeight = remember(maxWidth, sysTopPadding) {
            (maxWidth * 0.56f + sysTopPadding).coerceIn(HeaderMinHeight, HeaderMaxHeight)
        }
        val offsetDp = with(LocalDensity.current) { scrollState.value.toDp() }
        val remainingDistance = (headerHeight - offsetDp).coerceAtLeast(0.dp)
        val expandRatio = (remainingDistance / headerHeight).coerceIn(0f, 1f)
        val easedExpandRatio = FastOutSlowInEasing.transform(expandRatio)
        val linearCollapseProgress = (offsetDp / headerHeight).coerceIn(0f, 1f)
        val blurDp = with(LocalDensity.current) {
            ((scrollState.value / headerHeight.value) * 20f).coerceAtLeast(0f).toDp()
        }

        // 装饰播放器使用延迟帧读取 + 跨页面共享池：逐帧刷新仅重组叶子 Image；
        // 共享元素转场期间暂停推进帧，直接复用抽屉当前帧无缝放大，转场落定后立刻续播。
        val iconFrameState = rememberDecorationVisualState(
            decoration = iconFrame,
            playing = !isTransitionActive,
        )
        val profileEffectState = rememberDecorationVisualState(
            decoration = profileEffect,
            playing = !isTransitionActive && expandRatio > 0.01f,
        )

        val scope = rememberCoroutineScope()
        val glassBackdrop = rememberGlassBackdrop()
        val scaffoldHeight = maxHeight
        val scrollToTopController = remember(scope) { ProfileScrollToTopController(scope) }
        val nestedScrollConnection =
            thresholdNestedScrollConnection({ scrollState.value < scrollState.maxValue }) {
                scope.launch { scrollState.scrollTo((scrollState.value + -it).roundToInt()) }
            }
        val avatarGeometry = computeMorphingAvatarGeometry(
            containerWidth = maxWidth,
            headerHeight = headerHeight,
            offsetDp = offsetDp,
            sysTopPadding = sysTopPadding,
        )

        CompositionLocalProvider(LocalPopupBackdrop provides glassBackdrop) {
            AppSurface(
                modifier = Modifier
                    .verticalScroll(
                        state = scrollState,
                        enabled = innerScrollState.value == 0,
                    )
                    .height(headerHeight + maxHeight)
                    .fillMaxWidth(),
                color = AppTheme.colors.groupedBackground,
            ) {
                // 头图与信息卡片是内容层：顶栏玻璃按钮采样它做模糊；
                // 转场期间暂不挂 Haze 采样源，避免 300ms 内每帧全屏离屏拷贝与 26dp 高斯模糊。
                val bannerTargetPx = with(LocalDensity.current) { maxWidth.roundToPx() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (!isTransitionActive) Modifier.glassBackdropSource(glassBackdrop) else Modifier),
                    propagateMinConstraints = true,
                ) {
                    ProfileHeaderBanner(
                        headerHeight = headerHeight,
                        offsetDp = offsetDp,
                        easedExpandRatio = easedExpandRatio,
                        blurDp = blurDp,
                        banner = banner,
                        bannerTargetPx = bannerTargetPx,
                        bannerSharedModifier = bannerSharedModifier,
                        bannerCachedPlaceholderKey = bannerCachedPlaceholderKey,
                        onBannerClick = if (expandRatio > 0.2f) onBannerClick else null,
                    )
                    UserProfileBottomCard(
                        headerHeight = headerHeight,
                        cardContentHeight = scaffoldHeight,
                        easedExpandRatio = easedExpandRatio,
                        collapseProgress = linearCollapseProgress,
                        sysTopPadding = sysTopPadding,
                        nestedScrollConnection = nestedScrollConnection,
                        scrollState = innerScrollState,
                        content = content,
                    )
                }

                // 资料特效叠在横幅之上、顶栏与头像之下，且位于 glassBackdropSource 之外，
                // 避免 60fps WebP 帧刷新反复触发 Haze 全屏离屏采样与高斯模糊。
                if (profileEffectState.hasVisual && expandRatio > 0.01f) {
                    ProfileEffectOverlay(
                        headerHeight = headerHeight,
                        offsetDp = offsetDp,
                        easedExpandRatio = easedExpandRatio,
                        profileEffectState = profileEffectState,
                        bannerEffectSharedModifier = bannerEffectSharedModifier,
                    )
                }

                // 顶部玻璃导航栏：转场期间走设计系统高填充回退，落定瞬间切回实时 Liquid Glass。
                CompositionLocalProvider(LocalGlassBackdrop provides glassBackdrop.takeUnless { isTransitionActive }) {
                    TopMenuBar(
                        topBarHeight = TopBarHeight,
                        sysTopPadding = sysTopPadding,
                        offsetDp = offsetDp,
                        ratio = easedExpandRatio,
                        onReturn = onReturn,
                        onMenu = onMenu,
                        menuContentDescription = menuContentDescription,
                        actions = topBarActions,
                    )
                }

                // 连贯变形的唯一头像 + 头像框实例：从横幅左下方连续缩放到顶栏正中央。
                MorphingProfileAvatar(
                    geometry = avatarGeometry,
                    avatarUrl = avatarUrl,
                    avatarCachedPlaceholderKey = avatarCachedPlaceholderKey,
                    iconFrameState = iconFrameState,
                    avatarSharedModifier = avatarSharedModifier,
                    iconFrameSharedModifier = iconFrameSharedModifier,
                    onClick = {
                        if (avatarGeometry.morphProgress >= CollapseScrollToTopThreshold) {
                            scrollToTopController.scrollToTop(
                                innerScrollState = innerScrollState,
                                outerScrollState = scrollState,
                            )
                        } else {
                            onAvatarClick?.invoke()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ProfileHeaderBanner(
    headerHeight: Dp,
    offsetDp: Dp,
    easedExpandRatio: Float,
    blurDp: Dp,
    banner: ProfileBannerVisual,
    bannerTargetPx: Int,
    bannerSharedModifier: Modifier,
    bannerCachedPlaceholderKey: String?,
    onBannerClick: ((String) -> Unit)?,
) {
    val bottomCorner = (HeaderContactCornerDp * easedExpandRatio).dp
    val shape = RoundedCornerShape(bottomStart = bottomCorner, bottomEnd = bottomCorner)
    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .height(headerHeight)
                .fillMaxWidth()
                .padding(top = offsetDp)
                .clip(shape)
                .then(
                    if (banner is ProfileBannerVisual.Image && onBannerClick != null) {
                        Modifier.clickable { onBannerClick(banner.previewUrl) }
                    } else {
                        Modifier
                    }
                ),
        ) {
            val contentModifier = Modifier
                .then(bannerSharedModifier)
                .fillMaxSize()
            when (banner) {
                is ProfileBannerVisual.Image -> {
                    val resolvedBannerUrl = remember(banner.displayUrl, bannerTargetPx) {
                        io.github.vrcmteam.vrcm.network.api.files.FileApi
                            .normalizeImageUrlForTargetPx(banner.displayUrl, bannerTargetPx)
                    }
                    AImage(
                        modifier = contentModifier
                            .then(if (blurDp > 0.dp) Modifier.blur(blurDp) else Modifier),
                        imageData = resolvedBannerUrl,
                        contentScale = ContentScale.Crop,
                        cachedPlaceholderKey = bannerCachedPlaceholderKey,
                    )
                }
                is ProfileBannerVisual.SolidColor -> Box(
                    modifier = contentModifier.background(Color(banner.argb)),
                )
                ProfileBannerVisual.Default -> Box(
                    modifier = contentModifier.background(AppTheme.colors.tintSoft),
                )
            }
        }
    }
}

@Composable
private fun ProfileEffectOverlay(
    headerHeight: Dp,
    offsetDp: Dp,
    easedExpandRatio: Float,
    profileEffectState: DecorationVisualState,
    bannerEffectSharedModifier: Modifier,
) {
    val bottomCorner = (HeaderContactCornerDp * easedExpandRatio).dp
    val shape = RoundedCornerShape(bottomStart = bottomCorner, bottomEnd = bottomCorner)
    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .height(headerHeight)
                .fillMaxWidth()
                .padding(top = offsetDp)
                .clip(shape),
        ) {
            DecorationVisualImage(
                state = profileEffectState,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .then(bannerEffectSharedModifier)
                    .fillMaxSize()
                    .alpha(easedExpandRatio),
            )
        }
    }
}

@Composable
private fun UserProfileBottomCard(
    headerHeight: Dp,
    cardContentHeight: Dp,
    easedExpandRatio: Float,
    collapseProgress: Float,
    sysTopPadding: Dp,
    nestedScrollConnection: NestedScrollConnection,
    scrollState: ScrollState,
    content: @Composable ColumnScope.(Float, Dp) -> Unit,
) {
    val topCorner = (HeaderContactCornerDp * easedExpandRatio).dp
    AppCard(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = headerHeight),
        shape = RoundedCornerShape(topStart = topCorner, topEnd = topCorner),
        color = AppTheme.colors.groupedBackground,
    ) {
        val spacerHeight = lerp(
            start = ExpandedContentTopPadding,
            stop = TopBarHeight + sysTopPadding,
            fraction = collapseProgress,
        )
        val bioMinHeight = (cardContentHeight - spacerHeight - UserBioReservedHeight)
            .coerceAtLeast(UserBioMinHeightFloor)
        Column(
            modifier = Modifier
                .nestedScroll(nestedScrollConnection)
                .verticalScroll(scrollState)
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = getInsetPadding(12, WindowInsets::getBottom),
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(spacerHeight))
            content(easedExpandRatio, bioMinHeight)
        }
    }
}

@Composable
private fun MorphingProfileAvatar(
    geometry: MorphingAvatarGeometry,
    avatarUrl: String?,
    avatarCachedPlaceholderKey: String?,
    iconFrameState: DecorationVisualState,
    avatarSharedModifier: Modifier,
    iconFrameSharedModifier: Modifier,
    onClick: () -> Unit,
) {
    val hasIconFrame = iconFrameState.hasVisual
    val cutoutColor = AppTheme.colors.groupedBackground
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .offset(x = geometry.containerLeft, y = geometry.containerTop)
                .size(geometry.frameSize),
            contentAlignment = Alignment.Center,
        ) {
            // 未佩戴头像框时保留背景切口描边，随上滑渐隐融入顶栏；佩戴头像框时取消切口避免穿帮。
            if (!hasIconFrame && geometry.cutoutRingWidth > 0.dp) {
                Box(
                    modifier = Modifier
                        .size(geometry.avatarSize + geometry.cutoutRingWidth * 2)
                        .background(cutoutColor, CircleShape),
                )
            }
            AImage(
                modifier = Modifier
                    .then(avatarSharedModifier)
                    .size(geometry.avatarSize)
                    .clip(CircleShape)
                    .clickable(onClick = onClick),
                imageData = avatarUrl,
                contentDescription = "UserIcon",
                contentScale = ContentScale.Crop,
                cachedPlaceholderKey = avatarCachedPlaceholderKey,
                memoryCacheKey = avatarCachedPlaceholderKey,
            )
            DecorationVisualImage(
                state = iconFrameState,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .then(if (hasIconFrame) iconFrameSharedModifier else Modifier)
                    .matchParentSize(),
            )
        }
    }
}
