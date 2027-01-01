package io.github.vrcmteam.vrcm.presentation.screens.auth

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.presentation.designsystem.*
import io.github.vrcmteam.vrcm.presentation.navigation.AppRoute
import org.koin.compose.viewmodel.koinViewModel
import io.github.vrcmteam.vrcm.presentation.animations.fadeSlideHorizontally
import io.github.vrcmteam.vrcm.presentation.compoments.ABottomSheet
import io.github.vrcmteam.vrcm.presentation.compoments.AuthCardPreferredHeight
import io.github.vrcmteam.vrcm.presentation.compoments.AuthFold
import io.github.vrcmteam.vrcm.presentation.compoments.authCardHeight
import io.github.vrcmteam.vrcm.presentation.compoments.authIconYOffset
import io.github.vrcmteam.vrcm.presentation.compoments.TextLabel
import io.github.vrcmteam.vrcm.presentation.compoments.UserStateIcon
import io.github.vrcmteam.vrcm.presentation.extensions.currentNavigator
import io.github.vrcmteam.vrcm.presentation.screens.auth.card.rememberAuthBrowser
import io.github.vrcmteam.vrcm.presentation.screens.auth.card.LoginCardInput
import io.github.vrcmteam.vrcm.presentation.screens.auth.card.QrLoginCardInput
import io.github.vrcmteam.vrcm.presentation.screens.auth.card.VerifyCardInput
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthCardPage
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthUIState
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.data.AccountDto
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
object AuthScreen : AppRoute {
    @Composable
    override fun Content() {
        AuthContent()
    }
}

/** 账号管理入口。没有指定已保存的账号时打开添加账号表单。 */
@Serializable
data class AccountLoginScreen(val userId: String? = null) : AppRoute {
    @Composable
    override fun Content() {
        AuthContent(accountLogin = this)
    }
}

@Composable
private fun AuthContent(accountLogin: AccountLoginScreen? = null) {
    val currentNavigator = currentNavigator
    val authScreenModel: AuthScreenModel = koinViewModel()
    var showAccountMenu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        when {
            accountLogin == null -> authScreenModel.tryAuth()
            accountLogin.userId != null -> authScreenModel.beginAccountLogin(accountLogin.userId)
            else -> authScreenModel.beginAccountAddition { currentNavigator.lastItem === accountLogin }
        }
    }
    val authUIState = authScreenModel.uiState
    val localeStrings = strings
    // 登录网页的弹窗挂在整个页面上，卡片切换（例如进入两步验证）时不会被提前收起
    val authBrowser = rememberAuthBrowser(onReturn = authScreenModel::onBrowserReturned)
    val browserUrl = authUIState.browserLogin?.browserUrl
    LaunchedEffect(browserUrl) { if (browserUrl != null) authBrowser.open(browserUrl) else authBrowser.close() }
    DisposableEffect(authBrowser) { onDispose { authBrowser.close() } }
    val focusManager = LocalFocusManager.current
    BoxWithConstraints(
        // 在计算卡片高度前让出键盘区域。iOS 数字键盘没有完成键，点空白处也能收起。
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.ime)
            .pointerInput(focusManager) { detectTapGestures { focusManager.clearFocus() } },
        contentAlignment = Alignment.Center,
    ) {
        // 小屏或横屏下优先给可滚动的表单留空间，避免头像覆盖输入框。
        val formOnly = maxHeight < AuthCardPreferredHeight &&
            WindowInsets.ime.getBottom(LocalDensity.current) > 0
        AuthFold(
            authUIState = authUIState,
            clickIcon = if (authUIState.cardState == AuthCardPage.Login && !authUIState.btnIsLoading)
                { { showAccountMenu = true }} else  null
            ,
            iconYOffset = authIconYOffset(maxHeight),
            cardHeightDp = authCardHeight(maxHeight),
            formOnly = formOnly,
        ) {
            AuthCard(
                cardState = authUIState.cardState,
            ) { state ->
                when (state) {
                    AuthCardPage.Loading -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            AppActivityIndicator(
                                modifier = Modifier
                                    .size(60.dp)
                                    .align(Alignment.Center),
                                color = AppTheme.colors.tint
                            )
                        }
                    }

                    AuthCardPage.Login -> {
                        NavCard(strings.authLoginTitle) {
                            LoginCardInput(
                                uiState = authUIState,
                                onUsernameChange = authScreenModel::onUsernameChange,
                                onPasswordChange = authScreenModel::onPasswordChange,
                                onBrowserLogin = { authScreenModel.startBrowserLogin(it, localeStrings, authBrowser.returnUrl) },
                                onQrLogin = { authScreenModel.startQrLogin(localeStrings) },
                                onClick = authScreenModel::login
                            )
                        }
                    }

                    AuthCardPage.EmailCode, AuthCardPage.TFACode, AuthCardPage.TTFACode -> {
                        NavCard(strings.authVerifyTitle, barContent = {
                            ReturnIcon {
                                authScreenModel.cancelJob()
                                authScreenModel.returnToLogin()
                            }
                        }) {
                            VerifyCardInput(
                                uiState = authUIState,
                                onVerifyCodeChange = authScreenModel::onVerifyCodeChange,
                                onSwitchTwoFactorMethod = authScreenModel::switchTwoFactorMethod,
                                onClick = authScreenModel::verify
                            )
                        }
                    }

                    AuthCardPage.QrLogin -> {
                        NavCard(strings.authQrLoginTitle, barContent = {
                            ReturnIcon { authScreenModel.returnToLogin() }
                        }) {
                            QrLoginCardInput(
                                state = authUIState.qrLogin,
                                onRefresh = { authScreenModel.startQrLogin(localeStrings) },
                            )
                        }
                    }

                    AuthCardPage.Authed -> {
                        LaunchedEffect(Unit) {
                            if (accountLogin != null && accountLogin.userId == null) {
                                if (currentNavigator.lastItem === accountLogin) {
                                    currentNavigator replaceAll AuthAnimeScreen(true)
                                }
                            } else {
                                currentNavigator replace AuthAnimeScreen(true)
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
    AccountBottomSheet(
        showAccountMenu = showAccountMenu,
        onDismissRequest = { showAccountMenu = false },
        findAccountList = authScreenModel::accountDtoList,
        onAccountChange = authScreenModel::onAccountChange,
        removeAccount = authScreenModel::removeAccount,
        authUIState = authUIState
    )
}

@Composable
private fun AccountBottomSheet(
    showAccountMenu: Boolean,
    onDismissRequest: () -> Unit,
    findAccountList: ()-> List<AccountDto>,
    onAccountChange: (AccountDto) -> Unit,
    removeAccount: suspend (String) -> Result<Unit>,
    authUIState: AuthUIState,
) {
    val scope = rememberCoroutineScope()
    val sheetState: AppSheetState = rememberAppSheetState()
    val accountList = remember { mutableStateListOf<AccountDto>().apply { addAll(findAccountList()) } }
    ABottomSheet(
        isVisible = showAccountMenu,
        sheetState = sheetState,
        onDismissRequest = onDismissRequest,
    ) {
        AppSurface(
            modifier = Modifier.fillMaxWidth()
                .align(Alignment.CenterHorizontally)
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            shape = AppShapes.l,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                accountList.forEach { accountDto ->
                    AppListItem(
                        modifier = Modifier
                            .clip(AppShapes.l)
                            .clickable(enabled = authUIState.userId != accountDto.userId) {
                                onAccountChange(accountDto)
                                scope.launch { sheetState.hide() }
                                    .invokeOnCompletion {  onDismissRequest() }
                            },
                        leadingContent = {
                            UserStateIcon(
                                modifier = Modifier.size(60.dp),
                                iconUrl = accountDto.iconUrl,
                            )
                        },
                        headlineContent = {
                            AppText(
                                text = accountDto.username,
                                style = AppTheme.type.headline,
                                color = AppTheme.colors.tint,
                                textAlign = TextAlign.Center,
                            )
                        },
                        trailingContent = {
                            if (authUIState.userId == accountDto.userId){
                                TextLabel(
                                    text = strings.authCurrent,
                                    backgroundColor = AppTheme.colors.fill,
                                )
                            } else {
                                AppIcon(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            scope.launch {
                                                removeAccount(accountDto.userId)
                                                    .onSuccess { accountList.remove(accountDto) }
                                            }
                                        },
                                    imageVector = AppIcons.Clear,
                                    contentDescription = "ClearIcon",
                                    tint = AppTheme.colors.separator
                                )
                            }
                        }
                    )
                }
            }
        }

    }
}

@Composable
private fun AuthCard(
    modifier: Modifier = Modifier,
    cardState: AuthCardPage,
    content: @Composable (AuthCardPage) -> Unit,
) {
    val cardChangeDurationMillis = 600
    val cardChangeAnimationSpec =
        remember { tween<Float>(cardChangeDurationMillis, cardChangeDurationMillis) }
    val animationSpec = remember { tween<Float>(cardChangeDurationMillis) }
    AnimatedContent(
        modifier = modifier,
        label = "AuthSurfaceChange",
        targetState = cardState,
        transitionSpec = {
            when (this.targetState) {
                AuthCardPage.Loading -> fadeIn(cardChangeAnimationSpec)
                    .togetherWith(fadeOut(animationSpec))

                AuthCardPage.Login -> fadeSlideHorizontally(
                    cardChangeDurationMillis,
                    direction = -1
                )

                AuthCardPage.EmailCode, AuthCardPage.TFACode, AuthCardPage.TTFACode, AuthCardPage.QrLogin ->
                    fadeSlideHorizontally(cardChangeDurationMillis)

                AuthCardPage.Authed -> EnterTransition.None
                    .togetherWith(fadeOut(animationSpec))
            }
        },
    ) {
        content(it)
    }

}


@Composable
private fun ReturnIcon(onClick: () -> Unit) {
    AppIconButton(
        modifier = Modifier
            .padding(start = 6.dp, top = 6.dp),
        onClick = onClick
    ) {
        AppIcon(
            imageVector =AppIcons.KeyboardArrowLeft,
            contentDescription = "ReturnIcon",
            tint = AppTheme.colors.tint
        )
    }
}


@Composable
private fun NavCard(
    tileText: String,
    barContent: @Composable () -> Unit = {
//        Spacer(modifier = Modifier.height(42.dp))
    },
    content: @Composable ColumnScope.() -> Unit,
) {
    // 内容按固定间距排列并整体垂直居中；卡片放不下时（矮屏幕、大字号）改为滚动，不会被截掉。
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(top = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        ) {
            AppText(
                modifier = Modifier.fillMaxWidth(),
                text = tileText,
                style = AppTheme.type.title2,
                color = AppTheme.colors.tint,
                textAlign = TextAlign.Center
            )
            content()
        }
        // 返回按钮画在内容之上，保证滚动区域不会挡住点击
        barContent()
    }

}
