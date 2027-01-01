package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.presentation.animations.IconBoundsTransform
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCard
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.extensions.enableIf
import io.github.vrcmteam.vrcm.presentation.extensions.getInsetPadding
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthUIState
import org.jetbrains.compose.resources.vectorResource
import vrcm.composeapp.generated.resources.Res
import vrcm.composeapp.generated.resources.logo

internal const val AuthHomeSharedSuffixKey = "auth-home"

/** 登录表单、第三方登录入口和条款说明按舒适间距排开需要的高度。 */
internal val AuthCardPreferredHeight = 440.dp

/** 卡片上方至少留给头像的高度：128dp 头像，加上状态栏和上下留白。 */
private val AuthIconAreaMinHeight = 220.dp

/**
 * 登录页底部卡片的高度：尽量给到 [AuthCardPreferredHeight]，但上方要留出 [AuthIconAreaMinHeight] 放头像；
 * 很高的窗口里不低于屏幕的 42%。放不下时卡片内容可以滚动。
 * 启动动画、登录页、登录成功动画三处共用，保证过渡时卡片高度一致。
 */
fun authCardHeight(maxHeight: Dp): Dp =
    maxOf(maxHeight * 0.42f, minOf(AuthCardPreferredHeight, maxHeight - AuthIconAreaMinHeight))

/** 头像相对屏幕中心的纵向偏移，让头像落在卡片上方空白区域的正中间。 */
fun authIconYOffset(maxHeight: Dp): Dp = -authCardHeight(maxHeight) / 2

/** [formOnly] 用于键盘展开后空间不足的窗口，让表单占满可用区域并避开系统栏。 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AuthFold(
    iconYOffset: Dp,
    authUIState: AuthUIState,
    clickIcon: (() -> Unit)? = null,
    enabledIconAnime: Boolean = false,
    cardYOffset: Dp = 0.dp,
    cardAlpha: Float = 1.00f,
    cardHeightDp: Dp,
    shapeDp: Dp = 30.dp,
    backgroundColor: Color = AppTheme.colors.tintSoft,
    formOnly: Boolean = false,
    cardContext: @Composable () -> Unit = {},
) {
    val cardHeight = if (formOnly) {
        Modifier.fillMaxHeight()
    } else {
        Modifier.height(cardHeightDp + getInsetPadding(WindowInsets::getBottom))
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(color = backgroundColor)
    ) {
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .offset(y = cardYOffset)
                .alpha(cardAlpha)
                .then(cardHeight)
                .align(Alignment.BottomCenter),
            color = AppTheme.colors.secondaryGroupedBackground,
            shape = RoundedCornerShape(topStart = shapeDp, topEnd = shapeDp),
        ) {
            Box(
                modifier = Modifier.fillMaxSize().enableIf(formOnly) {
                    windowInsetsPadding(WindowInsets.safeDrawing)
                },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .fillMaxHeight(),
                ) {
                    cardContext()
                }
            }
        }
        if (formOnly) return@Box
        val iconModifier = Modifier
            .offset(y = iconYOffset)
            .size(128.dp)
            .align(Alignment.Center)
            .enableIf(enabledIconAnime) {
                sharedBoundsBy(
                    key = "${authUIState.userId}UserIcon",
                    suffixKey = AuthHomeSharedSuffixKey,
                    boundsTransform = IconBoundsTransform
                )
            }
            .clip(CircleShape)
            .background(AppTheme.colors.groupedBackground)
            .enableIf(clickIcon != null && authUIState.iconUrl != null) {
                clickable(onClick = clickIcon!!)
            }
        val logo = rememberVectorPainter(vectorResource(Res.drawable.logo))
        if (authUIState.iconUrl == null) {
            // 没有头像时直接画本地 logo：不经过异步加载的占位和淡入，首帧就与 iOS 启动屏的徽标一致
            Image(
                painter = logo,
                contentDescription = "AuthFoldLogo",
                modifier = iconModifier,
                contentScale = ContentScale.Crop,
            )
        } else {
            AImage(
                modifier = iconModifier,
                imageData = authUIState.iconUrl,
                error = logo,
                contentDescription = "AuthFoldLogo"
            )
        }
    }
}
