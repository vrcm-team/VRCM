package io.github.vrcmteam.vrcm.presentation.screens.auth.card

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.core.shared.AppConst
import io.github.vrcmteam.vrcm.getAppPlatform
import io.github.vrcmteam.vrcm.presentation.compoments.IPasswordField
import io.github.vrcmteam.vrcm.presentation.compoments.ITextField
import io.github.vrcmteam.vrcm.presentation.compoments.LoadingButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppDivider
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.extensions.openUrl
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthUIState
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.displayName
import io.github.vrcmteam.vrcm.service.ExternalLoginProvider
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.presentation.supports.WebIcons

@Composable
fun LoginCardInput(
    uiState: AuthUIState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onBrowserLogin: (ExternalLoginProvider) -> Unit,
    onQrLogin: () -> Unit,
    onClick: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val usernameFocusRequester = remember { FocusRequester() }
    val passwordFocusRequester = remember { FocusRequester() }
    val canSubmit = uiState.username.isNotBlank() && uiState.password.isNotBlank() && !uiState.btnIsLoading
    val submit: () -> Unit = {
        if (canSubmit) {
            focusManager.clearFocus()
            onClick()
        }
    }
    val submitOnEnter = Modifier.onPreviewKeyEvent { event ->
        if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
            if (event.type == KeyEventType.KeyDown) submit()
            true
        } else {
            false
        }
    }
    var isFocus by remember { mutableStateOf(false) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ITextField(
            modifier = Modifier.padding(horizontal = 32.dp),
            textFieldModifier = Modifier
                .focusRequester(usernameFocusRequester)
                .focusProperties { next = passwordFocusRequester }
                .then(submitOnEnter),
            painter = rememberVectorPainter(AppIcons.AccountCircle),
            hintText = strings.authLoginUsername,
            textValue = uiState.username,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Next
            ),
            keyboardActions = KeyboardActions(onNext = { passwordFocusRequester.requestFocus() }),
            onValueChange = onUsernameChange
        )
        IPasswordField(
            modifier = Modifier.padding(horizontal = 32.dp),
            textFieldModifier = Modifier
                .focusRequester(passwordFocusRequester)
                .focusProperties { previous = usernameFocusRequester }
                .then(submitOnEnter),
            imageVector = AppIcons.Lock,
            hintText = strings.authLoginPassword,
            textValue = uiState.password,
            isFocus = isFocus,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            onFocusChanged = { focusState -> isFocus = focusState.isFocused },
            onValueChange = onPasswordChange
        )
    }
    // 登录按钮、第三方登录、条款说明是一组，组内间距比和输入框之间的间距小
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        LoadingButton(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .height(50.dp),
            text = strings.authLoginButton,
            enabled = canSubmit,
            isLoading = uiState.btnIsLoading,
            onClick = submit
        )
        ExternalLoginProviders(
            enabled = !uiState.btnIsLoading,
            pending = uiState.browserLogin?.provider,
            onSelect = onBrowserLogin,
            onQrLogin = onQrLogin,
        )
        AuthTermsNotice(modifier = Modifier.padding(horizontal = 32.dp))
    }
}

/**
 * 账号密码以外的登录方式：VRChat 支持的第三方账号，点击后在应用内浏览器里打开对应账号的登录页，[pending] 是正在等待结果的那个；
 * 最后一个是扫码登录，给桌面端、平板、VR 一体机这类不方便输密码的设备，让已登录的设备扫码批准。
 */
@Composable
private fun ExternalLoginProviders(
    enabled: Boolean,
    pending: ExternalLoginProvider?,
    onSelect: (ExternalLoginProvider) -> Unit,
    onQrLogin: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 两侧细线 + 中间文字，把第三方登录和上面的账号密码登录分开
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppDivider(modifier = Modifier.weight(1f))
            AppText(
                text = strings.authBrowserLoginDivider,
                style = AppTheme.type.footnote,
                color = AppTheme.colors.secondaryLabel,
                maxLines = 1,
            )
            AppDivider(modifier = Modifier.weight(1f))
        }
        // 均分排列，宽屏上最多占 340dp，不会散得太开；窄屏（320dp）上按钮按可用宽度缩小，六个也放得下
        BoxWithConstraints(modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth()) {
            val buttonSize = minOf(LOGIN_OPTION_SIZE, maxWidth / (ExternalLoginProvider.entries.size + 1.5f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ExternalLoginProvider.entries.forEach { provider ->
                    LoginOptionButton(
                        onClick = { onSelect(provider) },
                        enabled = enabled,
                        size = buttonSize,
                    ) {
                        // 正在等待网页登录的账号显示加载；再点一次会重新打开登录页
                        if (provider == pending) {
                            AppActivityIndicator(modifier = Modifier.size(22.dp), color = AppTheme.colors.secondaryLabel)
                        } else {
                            AppIcon(
                                imageVector = provider.icon,
                                contentDescription = strings.authBrowserLoginTitle.replace("%s", provider.displayName),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                LoginOptionButton(onClick = onQrLogin, enabled = enabled, size = buttonSize) {
                    AppIcon(
                        imageVector = AppIcons.QrCode,
                        contentDescription = strings.authQrLoginEntry,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginOptionButton(
    onClick: () -> Unit,
    enabled: Boolean,
    size: Dp,
    content: @Composable () -> Unit,
) {
    AppIconButton(
        onClick = onClick,
        enabled = enabled,
        style = AppButtonStyle.Gray,
        size = size,
        contentColor = AppTheme.colors.label,
        content = content,
    )
}

private val LOGIN_OPTION_SIZE = 44.dp

internal val ExternalLoginProvider.icon: ImageVector
    get() = when (this) {
        ExternalLoginProvider.Steam -> WebIcons.SteamCommunityIcon
        ExternalLoginProvider.Meta -> WebIcons.MetaIcon
        ExternalLoginProvider.Google -> WebIcons.GoogleIcon
        ExternalLoginProvider.Apple -> WebIcons.AppleIcon
        ExternalLoginProvider.Discord -> WebIcons.DiscordAppIcon
    }

/** 登录即同意 VRChat 条款：内容由 VRChat 托管与审核，使用本应用同样受其服务条款和社区准则约束。 */
@Composable
private fun AuthTermsNotice(modifier: Modifier = Modifier) {
    val platform = getAppPlatform()
    val template = strings.authTermsNotice
    // 顺序与文案中的两个 %s 对应
    val links = listOf(
        strings.authTermsOfService to AppConst.VRCHAT_TERMS_URL,
        strings.authCommunityGuidelines to AppConst.VRCHAT_COMMUNITY_GUIDELINES_URL,
    )
    val linkStyles = TextLinkStyles(style = SpanStyle(color = AppTheme.colors.tint))
    val text = remember(template, links, linkStyles, platform) {
        buildAnnotatedString {
            val parts = template.split("%s")
            parts.forEachIndexed { index, part ->
                append(part)
                if (index == parts.lastIndex) return@forEachIndexed
                val (label, url) = links.getOrNull(index) ?: return@forEachIndexed
                withLink(LinkAnnotation.Clickable(tag = url, styles = linkStyles) { platform.openUrl(url) }) {
                    append(label)
                }
            }
        }
    }
    AppText(
        text = text,
        modifier = modifier,
        style = AppTheme.type.footnote,
        color = AppTheme.colors.secondaryLabel,
        textAlign = TextAlign.Center,
    )
}
