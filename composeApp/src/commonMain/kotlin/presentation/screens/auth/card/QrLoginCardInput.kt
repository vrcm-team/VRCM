package io.github.vrcmteam.vrcm.presentation.screens.auth.card

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.qrose.options.QrBallShape
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrFrameShape
import io.github.alexzhirkevich.qrose.options.roundCorners
import io.github.alexzhirkevich.qrose.options.solid
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppShapes
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.QrLoginState
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons

/**
 * 扫码登录卡片：二维码、可手动输入的代码和说明。二维码过期或登录结束后，用 [onRefresh] 申请新的二维码。
 */
@Composable
fun QrLoginCardInput(
    state: QrLoginState?,
    onRefresh: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 二维码在深色模式下也保持白底黑码，扫码端更容易识别
        Box(
            modifier = Modifier
                .size(QR_SIZE)
                .clip(AppShapes.l)
                .background(Color.White)
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                is QrLoginState.Waiting -> QrCodeImage(state.url)
                is QrLoginState.Ended -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.expired) {
                        AppText(
                            text = strings.authQrLoginExpired,
                            style = AppTheme.type.subheadline,
                            color = Color.Black,
                            textAlign = TextAlign.Center,
                        )
                    }
                    AppButton(
                        text = strings.authQrLoginRefresh,
                        onClick = onRefresh,
                        style = AppButtonStyle.Tinted,
                        icon = AppIcons.Refresh,
                    )
                }
                QrLoginState.Requesting, null -> AppActivityIndicator(
                    modifier = Modifier.size(32.dp),
                    color = AppTheme.colors.tint,
                )
            }
        }
        if (state is QrLoginState.Waiting) {
            AppText(
                text = state.userCode.chunked(4).joinToString(" "),
                style = AppTheme.type.title2.copy(fontFamily = FontFamily.Monospace),
                color = AppTheme.colors.label,
            )
        }
        AppText(
            text = strings.authQrLoginHint,
            style = AppTheme.type.footnote,
            color = AppTheme.colors.secondaryLabel,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun QrCodeImage(url: String) {
    val painter = rememberQrCodePainter(url) {
        shapes {
            frame = QrFrameShape.roundCorners(.25f)
            ball = QrBallShape.roundCorners(.25f)
        }
        colors {
            dark = QrBrush.solid(Color.Black)
        }
    }
    Image(
        painter = painter,
        contentDescription = strings.authQrLoginTitle,
        modifier = Modifier.fillMaxSize(),
    )
}

private val QR_SIZE = 200.dp
