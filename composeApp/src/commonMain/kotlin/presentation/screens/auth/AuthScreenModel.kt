package io.github.vrcmteam.vrcm.presentation.screens.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.core.telemetry.NoOpTelemetry
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.core.telemetry.TelemetryEvents
import io.github.vrcmteam.vrcm.network.api.attributes.AuthState
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.extensions.onApiFailure
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthCardPage
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthUIState
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.BrowserLoginState
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.QrLoginState
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.normalizeVerifyCode
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceCodeStatus
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.DeviceLoginException
import io.github.vrcmteam.vrcm.service.ExternalLoginException
import io.github.vrcmteam.vrcm.service.ExternalLoginFailure
import io.github.vrcmteam.vrcm.service.ExternalLoginPages
import io.github.vrcmteam.vrcm.service.ExternalLoginProvider
import io.github.vrcmteam.vrcm.service.ExternalLoginSession
import io.github.vrcmteam.vrcm.service.data.AccountDto
import kotlinx.coroutines.*
import kotlin.time.Duration.Companion.minutes
import org.koin.core.logger.Logger


class AuthScreenModel(
    private val authService: AuthService,
    private val logger: Logger,
    private val telemetry: Telemetry = NoOpTelemetry,
) : ViewModel() {

    /** 本次登录使用的方式；登录卡片切到已登录时据此上报一次 login 事件，然后清空。 */
    private var loginMethod: String? = null

    private val _uiState = mutableStateOf(authService.accountDto().run {
        AuthUIState(
            userId = userId,
            iconUrl = iconUrl,
            username = username,
            password = password.orEmpty()
        )
    })

    private var _currentVerifyJob: Job? = null
    private var browserLoginJob: Job? = null
    private var qrLoginJob: Job? = null
    private var externalLoginSession: ExternalLoginSession? = null
    private var canAddAccount: (() -> Boolean)? = null
    private var accountAddition: AuthService.AccountAddition? = null

    fun accountDtoList():List<AccountDto> = authService.accountDtoList()

    val uiState: AuthUIState by _uiState

    fun onUsernameChange(username: String) {
        _uiState.value = _uiState.value.copy(username = username)
    }

    fun onPasswordChange(password: String) {
        _uiState.value = _uiState.value.copy(password = password)
    }

    fun onVerifyCodeChange(verifyCode: String) {
        _uiState.value = _uiState.value.copy(verifyCode = verifyCode)
    }

    fun onLoadingChange(isLoading: Boolean) {
        _uiState.value = _uiState.value.copy(btnIsLoading = isLoading)
    }

    fun onAccountChange(accountDto: AccountDto) {
        _uiState.value = _uiState.value.copy(
            userId = accountDto.userId,
            iconUrl = accountDto.iconUrl,
            username = accountDto.username,
            password = accountDto.password.orEmpty(),
        )
    }

    fun onErrorMessageChange(errorMsg: String) {
        if (_uiState.value.btnIsLoading) {
            _uiState.value = _uiState.value.copy(btnIsLoading = false)
        }
        logger.error(errorMsg)
        viewModelScope.launch {
            SharedFlowCentre.toastText.emit(ToastText.Error(errorMsg))
        }
    }

    fun onCardStateChange(cardState: AuthCardPage) {
        if (cardState == AuthCardPage.Authed) {
            loginMethod?.let { telemetry.logEvent(TelemetryEvents.LOGIN, mapOf("method" to it)) }
            loginMethod = null
        }
        _uiState.value = when (cardState) {
            AuthCardPage.Login -> {
                _uiState.value.copy(
                    cardState = cardState,
                    verifyCode = "",
                    btnIsLoading = false,
                )
            }

            else -> _uiState.value.copy(
                cardState = cardState,
                btnIsLoading = false,
            )
        }.copy(
            browserLogin = null,
            qrLogin = _uiState.value.qrLogin.takeIf { cardState == AuthCardPage.QrLogin },
        )
    }

    fun cancelJob() {
        _currentVerifyJob?.cancel()
        _currentVerifyJob = null
    }

    /**
     * 开启验证器 2FA 的账号既可以输验证器验证码，也可以用一次性恢复码登录（手机不在身边、或审核等无法生成验证码的场景）。
     * 切换时放弃进行中的验证并清空已输入的内容。
     */
    fun switchTwoFactorMethod() {
        val next = when (_uiState.value.cardState) {
            AuthCardPage.TTFACode -> AuthCardPage.TFACode
            AuthCardPage.TFACode -> AuthCardPage.TTFACode
            else -> return
        }
        cancelJob()
        _uiState.value = _uiState.value.copy(cardState = next, verifyCode = "", btnIsLoading = false)
    }

    fun tryAuth() {
        viewModelScope.launch {
            val cardState = awaitAuth().toCardPage()
            onCardStateChange(cardState)
        }
    }

    internal fun beginAccountAddition(canCommit: () -> Boolean) {
        canAddAccount = canCommit
        _uiState.value = AuthUIState(cardState = AuthCardPage.Login)
    }

    fun beginAccountLogin(userId: String) {
        val account = authService.accountDtoList().firstOrNull { it.userId == userId }
        _uiState.value = AuthUIState(
            userId = account?.userId.orEmpty(),
            iconUrl = account?.iconUrl,
            username = account?.username.orEmpty(),
            password = account?.password.orEmpty(),
        )
        loginMethod = "saved_account"
        viewModelScope.launch(Dispatchers.IO) {
            try {
                onCardStateChange(authService.beginAccountLogin(userId).toCardPage())
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                onCardStateChange(AuthCardPage.Login)
                Result.failure<Unit>(error).onAuthFailure()
            }
        }
    }

    fun returnToLogin() {
        cancelBrowserLogin()
        cancelQrLogin()
        // 浏览器登录即使在主登录页也走独立的 Cookie 存储，返回时只需丢弃它，不用登出。
        val addition = accountAddition
        if (canAddAccount != null || addition != null) {
            addition?.close()
            accountAddition = null
            onCardStateChange(AuthCardPage.Login)
            return
        }
        viewModelScope.launch {
            authService.logout()
            onCardStateChange(AuthCardPage.Login)
        }
    }

    private suspend fun awaitAuth(): AuthState? = viewModelScope.async(Dispatchers.IO) {
        runCatching { authService.restoreAuth() }
            .onAuthFailure()
            .getOrNull()
    }.await()

    private fun AuthState?.toCardPage(): AuthCardPage = when (this) {
        AuthState.Authed -> AuthCardPage.Authed
        AuthState.NeedEmailCode -> AuthCardPage.EmailCode
        AuthState.NeedTFA -> AuthCardPage.TFACode
        AuthState.NeedTTFA -> AuthCardPage.TTFACode
        is AuthState.Unauthorized, null -> AuthCardPage.Login
    }

    fun login() {
        if (_uiState.value.btnIsLoading) return
        cancelBrowserLogin()
        cancelQrLogin()
        loginMethod = "password"
        val username = _uiState.value.username.trim()
        val password = _uiState.value.password.trim()
        if (password.isEmpty() || username.isEmpty()) {
            onErrorMessageChange("Username or Password is empty")
        } else {
            onLoadingChange(true)
            val canCommit = canAddAccount
            if (canCommit == null) {
                accountAddition?.close()
                accountAddition = null
                viewModelScope.launch(Dispatchers.Default) { doLogin(username, password) }
            } else {
                viewModelScope.launch {
                    accountAddition?.close()
                    val addition = authService.startAccountAddition(canCommit)
                    accountAddition = addition
                    doLogin(username, password, addition)
                }
            }
        }
    }


    fun verify() {
        val cardState = _uiState.value.cardState
        val verifyCode = cardState.normalizeVerifyCode(_uiState.value.verifyCode) ?: return
        val password = _uiState.value.password.trim()
        if (_uiState.value.btnIsLoading) return
        onLoadingChange(true)
        val addition = accountAddition
        _currentVerifyJob = viewModelScope.launch {
            val result = authRequestCatching {
                if (addition == null) {
                    withContext(Dispatchers.IO) { authService.verify(password, verifyCode, cardState).getOrThrow() }
                } else {
                    addition.verify(verifyCode, cardState).getOrThrow()
                }
            }
            result.onSuccess { onCardStateChange(AuthCardPage.Authed) }.onAuthFailure()
        }
    }

    /**
     * 用第三方账号登录：应用在本机 127.0.0.1 开一个临时回调服务，界面在应用内浏览器打开登录页。
     * 用户在 [provider] 的页面登录后，浏览器跳回本机服务，这里再向 VRChat 换取会话，按密码登录的同一套规则保存账号。
     * 等待期间停留在登录卡片上，点过的按钮显示加载；再点一个账号或用密码登录会取代这次登录。
     * [returnUrl] 是浏览器在拿到结果后要跳回的应用地址，整个等待最长 [EXTERNAL_LOGIN_TIMEOUT]。
     */
    fun startBrowserLogin(provider: ExternalLoginProvider, strings: LocaleStrings, returnUrl: String?) {
        if (_uiState.value.btnIsLoading) return
        cancelBrowserLogin()
        cancelQrLogin()
        loginMethod = provider.name.lowercase()
        accountAddition?.close()
        val addition = authService.startAccountAddition(canAddAccount ?: { true })
        accountAddition = addition
        _uiState.value = _uiState.value.copy(browserLogin = BrowserLoginState(provider))
        val pages = ExternalLoginPages(
            completed = strings.authBrowserLoginPageCompleted,
            cancelled = strings.authBrowserLoginPageCancelled,
            returnUrl = returnUrl,
        )
        browserLoginJob = viewModelScope.launch {
            val result = authRequestCatching {
                addition.startExternalLogin(provider, pages).use { session ->
                    externalLoginSession = session
                    _uiState.value = _uiState.value.copy(browserLogin = BrowserLoginState(provider, session.browserUrl))
                    withTimeoutOrNull(EXTERNAL_LOGIN_TIMEOUT) {
                        // 结果已经送到本机服务，网页不再需要；能由应用收起弹窗的平台（iOS）在这里收起。
                        addition.awaitExternalLogin(session) {
                            _uiState.value = _uiState.value.copy(browserLogin = BrowserLoginState(provider))
                        }
                    }
                }
            }
            externalLoginSession = null
            val authState = result.getOrNull()
            if (authState != null) {
                if (authState is AuthState.Unauthorized) onErrorMessageChange(authState.message)
                onCardStateChange(authState.toCardPage())
                return@launch
            }
            when (val failure = (result.exceptionOrNull() as? ExternalLoginException)?.failure) {
                null -> if (result.isSuccess) onErrorMessageChange(strings.authBrowserLoginExpired) else result.onAuthFailure()
                ExternalLoginFailure.Cancelled -> Unit
                ExternalLoginFailure.WebsiteRequired -> onErrorMessageChange(strings.authBrowserLoginWebsiteRequired)
                ExternalLoginFailure.Rejected, ExternalLoginFailure.UnexpectedResponse ->
                    onErrorMessageChange(strings.authBrowserLoginFailed)
            }
            addition.close()
            if (accountAddition === addition) accountAddition = null
            onCardStateChange(AuthCardPage.Login)
        }
    }

    /**
     * 用户离开登录网页回到了应用。登录结果已经送到本机服务时，这是正常的回跳，交给进行中的换取流程；
     * 否则是用户自己关掉了网页，放弃这次登录，回到登录卡片的初始状态。
     */
    fun onBrowserReturned() {
        if (browserLoginJob?.isActive != true) return
        if (externalLoginSession?.callbackReceived == true) return
        cancelBrowserLogin()
    }

    /**
     * 扫码登录：向 VRChat 申请一个登录码，卡片显示它的二维码；另一台已登录的设备扫码批准后，这台设备得到会话。
     * 用于桌面端、平板、VR 一体机这类不方便输入密码的设备。登录码过期后卡片提供刷新，不自动续期。
     * 和第三方登录一样使用独立的 Cookie 存储，按密码登录的同一套规则保存账号。
     */
    fun startQrLogin(strings: LocaleStrings) {
        if (_uiState.value.btnIsLoading) return
        cancelBrowserLogin()
        cancelQrLogin()
        loginMethod = "qr"
        accountAddition?.close()
        val addition = authService.startAccountAddition(canAddAccount ?: { true })
        accountAddition = addition
        _uiState.value = _uiState.value.copy(
            cardState = AuthCardPage.QrLogin,
            qrLogin = QrLoginState.Requesting,
            browserLogin = null,
            btnIsLoading = false,
        )
        qrLoginJob = viewModelScope.launch {
            val result = authRequestCatching {
                val code = addition.requestDeviceCode()
                _uiState.value = _uiState.value.copy(
                    qrLogin = QrLoginState.Waiting(code.verificationUrlComplete, code.userCode),
                )
                addition.awaitDeviceApproval(code)
            }
            val authState = result.getOrNull()
            if (authState != null && authState !is AuthState.Unauthorized) {
                onCardStateChange(authState.toCardPage())
                return@launch
            }
            val status = (result.exceptionOrNull() as? DeviceLoginException)?.status
            when {
                authState is AuthState.Unauthorized -> onErrorMessageChange(authState.message)
                status == DeviceCodeStatus.Expired -> Unit
                status == DeviceCodeStatus.RateLimited -> onErrorMessageChange(strings.authQrLoginRateLimited)
                status != null -> onErrorMessageChange(strings.authQrLoginFailed)
                else -> result.onAuthFailure()
            }
            _uiState.value = _uiState.value.copy(qrLogin = QrLoginState.Ended(expired = status == DeviceCodeStatus.Expired))
        }
    }

    /** 停止等待扫码；独立 Cookie 存储由调用方（返回登录页、开始别的登录）处理。 */
    private fun cancelQrLogin() {
        qrLoginJob?.cancel()
        qrLoginJob = null
        if (_uiState.value.qrLogin != null) _uiState.value = _uiState.value.copy(qrLogin = null)
    }

    /** 放弃进行中的第三方登录：停止本机服务，丢弃它的独立 Cookie 存储。 */
    private fun cancelBrowserLogin() {
        val job = browserLoginJob ?: return
        browserLoginJob = null
        externalLoginSession = null
        if (!job.isActive) return
        job.cancel()
        accountAddition?.close()
        accountAddition = null
        _uiState.value = _uiState.value.copy(browserLogin = null)
    }

    private suspend fun doLogin(
        username: String,
        password: String,
        addition: AuthService.AccountAddition? = null,
    ) {
        val authState = authRequestCatching {
            addition?.login(username, password) ?: authService.login(username, password)
        }.onAuthFailure().getOrNull() ?: return

        if (authState is AuthState.Unauthorized) {
            onErrorMessageChange(authState.message)
            return
        }
        val authCardPage = when (authState) {
            AuthState.Authed -> AuthCardPage.Authed

            AuthState.NeedEmailCode -> AuthCardPage.EmailCode

            AuthState.NeedTFA -> AuthCardPage.TFACode

            AuthState.NeedTTFA -> AuthCardPage.TTFACode

            else -> error("not supported")

        }
        onCardStateChange(authCardPage)
    }

    private inline fun <T> authRequestCatching(request: () -> T): Result<T> =
        runCatching(request).onFailure { if (it is CancellationException) throw it }

    override fun onCleared() {
        accountAddition?.close()
    }

    private inline fun <T> Result<T>.onAuthFailure() =
        onApiFailure("Auth") {
            logger.error(it)
            onErrorMessageChange(it)
        }

    suspend fun removeAccount(userId: String) = authService.removeAccount(userId)

    private companion object {
        val EXTERNAL_LOGIN_TIMEOUT = 5.minutes
    }

}
