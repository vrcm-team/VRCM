package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.di.supports.PersistentCookiesStorage
import io.github.vrcmteam.vrcm.network.api.attributes.AUTH_API_PREFIX
import io.github.vrcmteam.vrcm.network.api.attributes.AUTH_COOKIE
import io.github.vrcmteam.vrcm.network.api.attributes.AuthState
import io.github.vrcmteam.vrcm.network.api.attributes.AuthType
import io.github.vrcmteam.vrcm.network.api.attributes.TWO_FACTOR_AUTH_COOKIE
import io.github.vrcmteam.vrcm.network.api.attributes.USER_API_PREFIX
import io.github.vrcmteam.vrcm.network.api.attributes.VRC_API_URL
import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceCodeData
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceCodeStatus
import io.github.vrcmteam.vrcm.network.api.auth.data.Presence
import io.github.vrcmteam.vrcm.network.api.profile.ProfileAppearanceApi
import io.github.vrcmteam.vrcm.network.api.profile.data.ProfileAppearanceData
import io.github.vrcmteam.vrcm.network.api.users.data.UserData
import io.github.vrcmteam.vrcm.network.api.users.data.CurrentUpdateUserData
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.network.websocket.data.content.SocketUserUpdate
import io.github.vrcmteam.vrcm.network.websocket.WebSocketSessionRecovery
import io.github.vrcmteam.vrcm.presentation.screens.auth.data.AuthCardPage
import io.github.vrcmteam.vrcm.service.data.AccountDto
import io.github.vrcmteam.vrcm.storage.AccountCacheManager
import io.github.vrcmteam.vrcm.storage.AccountDao
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SessionBoundResponse<T>(
    val result: Result<T>,
    val sessionToken: AccountSessionToken,
)

internal enum class FallbackAvatarUpdateResult {
    Applied,
    Stale,
    InvalidResponse,
}

internal sealed interface HomeWorldMutationState {
    data class Ready(val revision: Long) : HomeWorldMutationState
    data object SessionChanged : HomeWorldMutationState
    data object HomeWorldChanged : HomeWorldMutationState
}

internal enum class HomeWorldMutationCommitResult {
    Applied,
    SessionChanged,
    StateChanged,
}

/**
 * 负责辅助登录验证的类
 * 主要作用是统一验证失效时的重试逻辑
 * @author kamosama
 */
class AuthService(
    private val authApi: AuthApi,
    private val accountDao: AccountDao,
    private val cookiesStorage: PersistentCookiesStorage,
    private val accountCacheManager: AccountCacheManager,
    private val profileAppearanceApi: ProfileAppearanceApi? = null,
) : WebSocketSessionRecovery, AutoCloseable {
    private val serviceJob = Job()
    private val scope = CoroutineScope(serviceJob)
    private val authMutex = Mutex()
    private val homeWorldMutationGate = Mutex()
    private val currentUserLock = SynchronizedObject()

    private var currentUser: CurrentUserData? = null
    private var homeWorldRevision = 0L
    private var socketPresence: Presence? = null
    private var socketPresenceRevision = 0L
    private val _currentUserState = MutableStateFlow<CurrentUserData?>(null)
    val currentUserState: StateFlow<CurrentUserData?> = _currentUserState.asStateFlow()

    private val avatarChanges = Channel<AccountAvatarActivity>(Channel.UNLIMITED)
    internal val ownAvatarActivity = avatarChanges.receiveAsFlow()

    private var currentAccountDto: AccountDto? = null

    init {
        scope.launch {
            SharedFlowCentre.authed.collect { session ->
                val accountDto = session.account
                homeWorldMutationGate.withLock {
                    if (!SharedFlowCentre.isCurrentSession(session.token)) return@withLock
                    synchronized(currentUserLock) {
                        if (currentUser?.id != accountDto.userId) clearCurrentUserLocked()
                    }
                    currentAccountDto = accountDto
                    accountDao.saveAccountInfo(accountDto)
                }
            }
        }
    }

    fun accountDto(): AccountDto = currentAccountDto ?: accountDao.currentAccountDto()

    fun accountDtoList(): List<AccountDto> = accountDao.accountDtoList()

    fun accountDtoOrNull(): AccountDto? = accountDao.currentAccountDtoOrNull()

    /** 停止旧会话但保留各账号凭据；已保存账号优先用 Cookie 快捷登录。 */
    suspend fun beginAccountLogin(userId: String): AuthState? = authMutex.withLock {
        val account = requireNotNull(accountDao.accountDtoList().firstOrNull { it.userId == userId }) {
            "Saved account is unavailable"
        }
        invalidateCurrentSessionLocked()
        cookiesStorage.removeCookie(AUTH_COOKIE)
        cookiesStorage.removeCookie(TWO_FACTOR_AUTH_COOKIE)
        currentAccountDto = account

        if (!account.authCookie.isNullOrBlank()) {
            applyAuthCookie(account.username)
            val response = authApi.userRes()
            when (response.status) {
                HttpStatusCode.OK -> {
                    emitAuthed(account.password, response, expectedUserId = account.userId).getOrThrow()
                    return@withLock AuthState.Authed
                }
                HttpStatusCode.Unauthorized -> clearAuthCookie(account.userId)
                else -> response.checkSuccess<CurrentUserData>().let { error("Unexpected response: $it") }
            }
        }
        val password = account.password?.takeIf(String::isNotEmpty) ?: return@withLock null
        loginLocked(account.username, password, expectedUserId = account.userId)
    }

    internal fun startAccountAddition(canCommit: () -> Boolean): AccountAddition =
        AccountAddition(canCommit)

    /**
     * Holds the credentials and challenges for one login in its own cookie jar until the route accepts the result.
     * Used for adding an account, and for every third-party login, which has no password to replay.
     */
    internal inner class AccountAddition(private val canCommit: () -> Boolean) : AutoCloseable {
        private val cookies = AcceptAllCookiesStorage()
        private val api = authApi.withCookies(cookies)
        private val authUrl = Url("$VRC_API_URL$AUTH_API_PREFIX/$USER_API_PREFIX")

        /** Password of the pending login; null for a third-party login, which keeps any password already saved. */
        private var password: String? = null

        suspend fun login(username: String, password: String): AuthState {
            this.password = password
            accountDao.accountDtoByUserName(username)?.let { account ->
                account.authCookie?.let { cookies.addCookie(authUrl, Cookie(AUTH_COOKIE, it, path = "/")) }
                account.twoFactorAuthCookie?.let {
                    cookies.addCookie(authUrl, Cookie(TWO_FACTOR_AUTH_COOKIE, it, path = "/"))
                }
            }
            return api.login(username, password).also {
                if (it == AuthState.Authed) complete()
            }
        }

        /** Starts a third-party login; the caller opens [ExternalLoginSession.browserUrl] in an in-app browser. */
        suspend fun startExternalLogin(provider: ExternalLoginProvider, pages: ExternalLoginPages): ExternalLoginSession {
            password = null
            return ExternalLoginSession.start(provider, api, pages)
        }

        /**
         * Waits for [session]'s browser callback and the VRChat exchange, then continues like a password login:
         * commits the session, or returns the two-factor page the account still needs.
         */
        suspend fun awaitExternalLogin(session: ExternalLoginSession, onCallback: () -> Unit = {}): AuthState {
            session.awaitSession(onCallback)
            return api.sessionState().also {
                if (it == AuthState.Authed) complete()
            }
        }

        /** Starts a QR code login; another signed-in device approves the returned code. */
        suspend fun requestDeviceCode(): DeviceCodeData {
            password = null
            return api.requestDeviceCode()
        }

        /**
         * Polls at the server's interval until another device approves [code], then continues like a password login.
         * Throws [DeviceLoginException] when the code expires or VRChat ends the login without a session.
         */
        suspend fun awaitDeviceApproval(code: DeviceCodeData): AuthState {
            val deadline = TimeSource.Monotonic.markNow() + code.expiresIn.coerceIn(1, MAX_DEVICE_CODE_SECONDS).seconds
            var interval = code.interval.coerceIn(MIN_DEVICE_POLL_SECONDS, MAX_DEVICE_POLL_SECONDS).seconds
            while (true) {
                delay(interval)
                if (deadline.hasPassedNow()) throw DeviceLoginException(DeviceCodeStatus.Expired)
                val status = api.deviceCodeStatus(code.deviceCode)
                if (status == DeviceCodeStatus.Approved || cookies.get(authUrl).any { it.name == AUTH_COOKIE }) break
                when (status) {
                    DeviceCodeStatus.Pending -> Unit
                    // RFC 8628: a client told to slow down waits 5 seconds longer from then on.
                    DeviceCodeStatus.SlowDown ->
                        interval = (interval + 5.seconds).coerceAtMost(MAX_DEVICE_POLL_SECONDS.seconds)
                    else -> throw DeviceLoginException(status)
                }
            }
            return api.sessionState().also {
                if (it == AuthState.Authed) complete()
            }
        }

        suspend fun verify(code: String, page: AuthCardPage): Result<Unit> =
            api.verify(code, page.toAuthType()).onSuccess { complete() }

        private suspend fun complete() {
            val user = enrichCurrentUser(api.currentUser())
            val receivedCookies = cookies.get(authUrl).associate { it.name to it.value }
            val authCookie = checkNotNull(receivedCookies[AUTH_COOKIE]) { "Missing auth cookie" }
            authMutex.withLock {
                publishAuthenticated(user, password, authCookie, receivedCookies[TWO_FACTOR_AUTH_COOKIE]) { account ->
                    currentCoroutineContext().ensureActive()
                    if (!canCommit()) throw CancellationException("Add account route was closed")
                    cookiesStorage.removeCookie(AUTH_COOKIE)
                    cookiesStorage.removeCookie(TWO_FACTOR_AUTH_COOKIE)
                    cookiesStorage.addCookie(AUTH_COOKIE, account.authCookie)
                    cookiesStorage.addCookie(TWO_FACTOR_AUTH_COOKIE, account.twoFactorAuthCookie)
                }
            }
        }

        override fun close() = api.close()
    }

    suspend fun restoreAuth(): AuthState? = authMutex.withLock {
        restoreAuthLocked()
    }

    private suspend fun restoreAuthLocked(): AuthState? {
        val account = accountDao.currentAccountDtoOrNull() ?: return null
        // No auth cookie means the user explicitly logged out (or has never logged in).
        // In that state we must not silently recreate a session from the saved password.
        if (account.authCookie.isNullOrBlank()) return null

        applyAuthCookie(account.username)
        val response = authApi.userRes()
        return when (response.status) {
            HttpStatusCode.OK -> {
                emitAuthed(account.password, response).getOrThrow()
                AuthState.Authed
            }

            HttpStatusCode.Unauthorized -> {
                clearAuthCookie(account.userId)
                val password = account.password
                    ?: return AuthState.Unauthorized(response.bodyAsText())
                loginLocked(account.username, password)
            }

            else -> response.checkSuccess<CurrentUserData>().let { error("Unexpected response: $it") }
        }
    }

    private fun applyAuthCookie(username: String) {
        cookiesStorage.removeCookie(AUTH_COOKIE)
        cookiesStorage.removeCookie(TWO_FACTOR_AUTH_COOKIE)
        accountDao.accountDtoByUserName(username)
            ?.let {
                cookiesStorage.addCookie(AUTH_COOKIE, it.authCookie)
                cookiesStorage.addCookie(TWO_FACTOR_AUTH_COOKIE, it.twoFactorAuthCookie)
            }
    }

    suspend fun currentUser(isRefresh: Boolean = false): CurrentUserData {
        return homeWorldMutationGate.withLock {
            val cached = synchronized(currentUserLock) { currentUser }
            if (cached != null && !isRefresh) return@withLock cached
            val refreshed = enrichCurrentUser(authApi.currentUser())
            synchronized(currentUserLock) {
                publishCurrentUserLocked(
                    refreshed.copy(
                        presence = selectCurrentPresence(refreshed.presence, socketPresence),
                    )
                )
            }
        }
    }

    internal suspend fun refreshCurrentUserPresence(
        sessionToken: AccountSessionToken,
    ): CurrentUserData? = homeWorldMutationGate.withLock {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@withLock null
        val requestSocketRevision = synchronized(currentUserLock) { socketPresenceRevision }
        val refreshed = enrichCurrentUser(authApi.currentUser())
        synchronized(currentUserLock) {
            if (!SharedFlowCentre.isCurrentSession(sessionToken) ||
                refreshed.id != sessionToken.userId
            ) {
                return@synchronized null
            }
            // A socket event received during this request is newer than its HTTP response.
            val presence = if (socketPresenceRevision == requestSocketRevision) {
                socketPresence = null
                refreshed.presence
            } else {
                selectCurrentPresence(refreshed.presence, socketPresence)
            }
            publishCurrentUserLocked(refreshed.copy(presence = presence))
        }
    }

    internal fun applyCurrentAvatarUpdate(
        sessionToken: AccountSessionToken,
        avatarId: String,
        imageUrl: String?,
        thumbnailUrl: String?,
    ) {
        synchronized(currentUserLock) {
            if (!SharedFlowCentre.isCurrentSession(sessionToken) || avatarId.isBlank()) return@synchronized
            val existing = currentUser?.takeIf { it.id == sessionToken.userId } ?: return@synchronized
            val updated = existing.withAvatar(avatarId, imageUrl, thumbnailUrl)
            publishAvatarUpdateLocked(sessionToken, existing, updated)
        }
    }

    internal fun applyBoopPrivacyUpdate(
        sessionToken: AccountSessionToken,
        userId: String,
        isEnabled: Boolean,
    ): Boolean {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return false
        return synchronized(currentUserLock) {
            if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@synchronized false
            val existing = currentUser ?: return@synchronized false
            if (existing.id != userId) return@synchronized false
            publishCurrentUserLocked(existing.copy(isBoopingEnabled = isEnabled))
            true
        }
    }

    internal suspend fun applyFallbackAvatarUpdate(
        sessionToken: AccountSessionToken,
        avatarId: String,
        response: CurrentUserData,
        commitIfCurrent: (update: () -> Unit) -> Boolean,
    ): FallbackAvatarUpdateResult = authMutex.withLock {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) {
            return@withLock FallbackAvatarUpdateResult.Stale
        }
        synchronized(currentUserLock) {
            val existing = currentUser ?: return@synchronized FallbackAvatarUpdateResult.Stale
            if (existing.id != sessionToken.userId) {
                return@synchronized FallbackAvatarUpdateResult.Stale
            }
            if (sessionToken.userId != response.id || response.fallbackAvatar != avatarId) {
                return@synchronized FallbackAvatarUpdateResult.InvalidResponse
            }
            val updated = existing.copy(fallbackAvatar = avatarId)
            // The caller keeps its page-target lock until this update has been published.
            if (!commitIfCurrent { publishCurrentUserLocked(updated) }) {
                return@synchronized FallbackAvatarUpdateResult.Stale
            }
            FallbackAvatarUpdateResult.Applied
        }
    }

    internal suspend fun applyAvatarCopyingUpdate(
        sessionToken: AccountSessionToken,
        allowAvatarCopying: Boolean,
    ): Boolean = authMutex.withLock {
        synchronized(currentUserLock) {
            if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@synchronized false
            val existing = currentUser?.takeIf { it.id == sessionToken.userId }
                ?: return@synchronized false
            publishCurrentUserLocked(
                existing.copy(allowAvatarCopying = allowAvatarCopying),
            )
            true
        }
    }

    internal suspend fun applyCurrentUserHomeLocation(
        sessionToken: AccountSessionToken,
        userId: String,
        homeLocation: String,
    ): Boolean = homeWorldMutationGate.withLock {
        applyCurrentUserHomeLocationLocked(sessionToken, userId, homeLocation)
    }

    internal fun applyCurrentUserHomeLocationLocked(
        sessionToken: AccountSessionToken,
        userId: String,
        homeLocation: String,
    ): Boolean = synchronized(currentUserLock) {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@synchronized false
        val existing = currentUser?.takeIf { it.id == userId } ?: return@synchronized false
        publishCurrentUserLocked(existing.copy(homeLocation = homeLocation))
        true
    }

    internal fun homeWorldMutationState(
        sessionToken: AccountSessionToken,
        expectedWorldId: String?,
    ): HomeWorldMutationState = synchronized(currentUserLock) {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) {
            return@synchronized HomeWorldMutationState.SessionChanged
        }
        val existing = currentUser?.takeIf { it.id == sessionToken.userId }
            ?: return@synchronized HomeWorldMutationState.SessionChanged
        if (expectedWorldId != null && existing.homeLocation != expectedWorldId) {
            return@synchronized HomeWorldMutationState.HomeWorldChanged
        }
        HomeWorldMutationState.Ready(homeWorldRevision)
    }

    internal fun commitHomeWorldMutationLocked(
        sessionToken: AccountSessionToken,
        userId: String,
        expectedRevision: Long,
        homeLocation: String,
    ): HomeWorldMutationCommitResult = synchronized(currentUserLock) {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) {
            return@synchronized HomeWorldMutationCommitResult.SessionChanged
        }
        val existing = currentUser?.takeIf { it.id == userId }
            ?: return@synchronized HomeWorldMutationCommitResult.SessionChanged
        if (homeWorldRevision != expectedRevision) {
            return@synchronized HomeWorldMutationCommitResult.StateChanged
        }
        publishCurrentUserLocked(existing.copy(homeLocation = homeLocation))
        HomeWorldMutationCommitResult.Applied
    }

    /** Runs a Home World check and the associated request as one serializable mutation. */
    internal suspend fun <T> withHomeWorldMutation(action: suspend () -> T): T =
        homeWorldMutationGate.withLock { action() }

    fun applySocketUserLocation(location: String, travelingToLocation: String) {
        synchronized(currentUserLock) {
            val existing = currentUser ?: return@synchronized
            val (world, instance) = socketLocationToPresenceParts(location)
            val (travelingToWorld, travelingToInstance) =
                socketLocationToPresenceParts(travelingToLocation)
            val updatedPresence = existing.presence.copy(
                world = world,
                instance = instance,
                travelingToWorld = travelingToWorld,
                travelingToInstance = travelingToInstance,
            )
            socketPresence = updatedPresence
            socketPresenceRevision++
            publishCurrentUserLocked(existing.copy(presence = updatedPresence))
        }
    }

    suspend fun applyOwnProfileRefresh(
        user: UserData,
        publicProfile: ProfileAppearanceData? = null,
    ): CurrentUserData? =
        homeWorldMutationGate.withLock {
            synchronized(currentUserLock) {
                val existing = currentUser ?: return@synchronized null
                if (existing.id != user.id) return@synchronized null
                val (world, instance) = socketLocationToPresenceParts(user.location)
                val (travelingToWorld, travelingToInstance) =
                    socketLocationToPresenceParts(user.travelingToLocation.orEmpty())
                val updatedPresence = existing.presence.copy(
                    world = world,
                    instance = instance,
                    travelingToWorld = travelingToWorld,
                    travelingToInstance = travelingToInstance,
                    platform = user.lastPlatform.ifBlank { existing.presence.platform },
                )
                socketPresence = updatedPresence
                socketPresenceRevision++
                publishCurrentUserLocked(
                    existing.copy(
                        allowAvatarCopying = user.allowAvatarCopying,
                        badges = user.badges ?: existing.badges,
                        bio = user.bio ?: existing.bio,
                        bioLinks = user.bioLinks.ifEmpty { existing.bioLinks },
                        currentAvatarImageUrl = user.currentAvatarImageUrl
                            .ifBlank { existing.currentAvatarImageUrl },
                        currentAvatarTags = user.currentAvatarTags.ifEmpty { existing.currentAvatarTags },
                        currentAvatarThumbnailImageUrl = user.currentAvatarThumbnailImageUrl
                            ?: existing.currentAvatarThumbnailImageUrl,
                        displayName = user.displayName.ifBlank { existing.displayName },
                        lastActivity = user.lastActivity.ifBlank { existing.lastActivity },
                        lastLogin = user.lastLogin.ifBlank { existing.lastLogin },
                        lastPlatform = user.lastPlatform.ifBlank { existing.lastPlatform },
                        profilePicOverride = user.profilePicOverride
                            .ifBlank { existing.profilePicOverride },
                        profileIconUrl = user.profileIconUrl
                            .ifBlank { existing.profileIconUrl },
                        state = user.state.value,
                        status = user.status,
                        statusDescription = user.statusDescription,
                        tags = user.tags,
                        userIcon = user.userIcon.ifBlank { existing.userIcon },
                        pronouns = user.pronouns ?: existing.pronouns,
                        bannerType = user.bannerType ?: existing.bannerType,
                        bannerUrl = user.bannerUrl ?: existing.bannerUrl,
                        presence = updatedPresence,
                    ).let { merged -> publicProfile?.let(merged::mergePublicProfile) ?: merged }
                )
            }
        }

    /** Publishes accepted profile edits only to the account that made the request. */
    internal suspend fun applyProfileUpdate(
        sessionToken: AccountSessionToken,
        profile: ProfileAppearanceData?,
        user: CurrentUpdateUserData?,
    ): CurrentUserData? = authMutex.withLock {
        synchronized(currentUserLock) {
            if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@synchronized null
            val existing = currentUser?.takeIf { it.id == sessionToken.userId }
                ?: return@synchronized null
            if ((profile != null && profile.id != existing.id) || (user != null && user.id != existing.id)) {
                return@synchronized null
            }
            val merged = profile?.let(existing::mergePublicProfile) ?: existing
            publishCurrentUserLocked(
                if (user == null) merged else merged.copy(
                    status = user.status,
                    statusDescription = user.statusDescription,
                    pronouns = user.pronouns ?: merged.pronouns,
                ),
            )
        }
    }

    internal fun applySocketUserUpdate(sessionToken: AccountSessionToken, user: SocketUserUpdate) {
        synchronized(currentUserLock) {
            if (!SharedFlowCentre.isCurrentSession(sessionToken) || user.id != sessionToken.userId) {
                return@synchronized
            }
            val existing = currentUser?.takeIf { it.id == user.id } ?: return@synchronized
            val updated = existing.withAvatar(
                avatarId = user.currentAvatar?.takeIf(String::isNotBlank) ?: existing.currentAvatar,
                imageUrl = user.currentAvatarImageUrl,
                thumbnailUrl = user.currentAvatarThumbnailImageUrl,
            ).copy(
                allowAvatarCopying = user.allowAvatarCopying ?: existing.allowAvatarCopying,
                bio = user.bio ?: existing.bio,
                bioLinks = user.bioLinks ?: existing.bioLinks,
                currentAvatarTags = user.currentAvatarTags ?: existing.currentAvatarTags,
                displayName = user.displayName ?: existing.displayName,
                lastActivity = user.lastActivity ?: existing.lastActivity,
                lastLogin = user.lastLogin ?: existing.lastLogin,
                lastPlatform = user.lastPlatform ?: existing.lastPlatform,
                profilePicOverride = user.profilePicOverride ?: existing.profilePicOverride,
                profileIconUrl = user.profileIconUrl ?: existing.profileIconUrl,
                state = user.state ?: existing.state,
                status = user.status ?: existing.status,
                statusDescription = user.statusDescription ?: existing.statusDescription,
                tags = user.tags ?: existing.tags,
                userIcon = user.userIcon ?: existing.userIcon,
                pronouns = user.pronouns ?: existing.pronouns,
                bannerType = user.bannerType ?: existing.bannerType,
                bannerUrl = user.bannerUrl ?: existing.bannerUrl,
            )
            publishAvatarUpdateLocked(sessionToken, existing, updated)
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun publishAvatarUpdateLocked(
        sessionToken: AccountSessionToken,
        previous: CurrentUserData,
        updated: CurrentUserData,
    ) {
        publishCurrentUserLocked(updated)
        updated.avatarActivitySince(previous, sessionToken, Clock.System.now().toEpochMilliseconds())
            ?.let { avatarChanges.trySend(it) }
    }

    suspend fun verify(
        password: String,
        verifyCode: String,
        authCardPage: AuthCardPage,
    ): Result<Unit> = authMutex.withLock {
        return authApi.verify(verifyCode, authCardPage.toAuthType())
            .let { if (it.isSuccess) emitAuthed(password) else it }
    }

    private suspend fun emitAuthed(
        password: String? = null,
        response: HttpResponse? = null,
        expectedUserId: String? = null,
    ): Result<Unit> = runCatching {
        (response ?: authApi.userRes()).let {
            val userData = enrichCurrentUser(it.checkSuccess<CurrentUserData>())
            require(expectedUserId == null || userData.id == expectedUserId) {
                "Authenticated account does not match the selected account"
            }
            publishAuthenticated(
                userData,
                password,
                cookiesStorage.cookieValue(AUTH_COOKIE),
                cookiesStorage.cookieValue(TWO_FACTOR_AUTH_COOKIE),
            )
        }
    }

    private suspend fun publishAuthenticated(
        user: CurrentUserData,
        password: String?,
        authCookie: String?,
        twoFactorAuthCookie: String?,
        beforePublish: suspend (AccountDto) -> Unit = {},
    ) {
        val account = AccountDto(
            userId = user.id,
            username = user.username,
            password = password,
            iconUrl = user.iconUrl,
            authCookie = authCookie,
            twoFactorAuthCookie = twoFactorAuthCookie,
        )
        homeWorldMutationGate.withLock {
            beforePublish(account)
            synchronized(currentUserLock) {
                if (currentUser?.id != user.id) {
                    socketPresence = null
                    socketPresenceRevision++
                }
                publishCurrentUserLocked(user.copy(presence = selectCurrentPresence(user.presence, socketPresence)))
            }
        }
        currentAccountDto = account
        accountDao.saveAccountInfo(account)
        withContext(NonCancellable) { SharedFlowCentre.emitAuthenticated(account) }
    }

    suspend fun login(username: String, password: String): AuthState = authMutex.withLock {
        loginLocked(username, password)
    }

    private suspend fun loginLocked(
        username: String,
        password: String,
        restoreStoredCookies: Boolean = true,
        invalidateOnIncompleteAuth: Boolean = true,
        expectedUserId: String? = null,
    ): AuthState {
        val activeUserId = SharedFlowCentre.currentSession.value?.account?.userId
        val targetUserId = accountDao.accountDtoByUserName(username)?.userId
        val isAccountSwitch = activeUserId != null && activeUserId != targetUserId
        if (restoreStoredCookies) applyAuthCookie(username)
        return try {
            authApi.login(username, password).also {
                if (it is AuthState.Authed) {
                    emitAuthed(password, expectedUserId = expectedUserId).getOrThrow()
                } else if (invalidateOnIncompleteAuth) {
                    invalidateCurrentSessionLocked()
                }
            }
        } catch (error: Throwable) {
            if (isAccountSwitch) invalidateCurrentSessionLocked()
            throw error
        }
    }

    private suspend fun invalidateCurrentSessionLocked() {
        if (SharedFlowCentre.currentSession.value == null) return
        homeWorldMutationGate.withLock {
            synchronized(currentUserLock) { clearCurrentUserLocked() }
        }
        currentAccountDto = accountDao.currentAccountDtoOrNull()
        SharedFlowCentre.emitLogout()
    }


    /**
     * 如果是失败的结果则会判断是否是验证失效了
     * 如果是则尝试重新登陆
     */
    private suspend fun <T> Result<T>.recoverLogin(callback: suspend () -> Result<T>): Result<T> {
        return when (val exception = exceptionOrNull()) {
            null -> this
            else -> if (exception is VRCApiException && exception.code == HttpStatusCode.Unauthorized.value && doReTryAuth()) {
                callback()
            } else {
                this
            }
        }
    }

    suspend fun doReTryAuth(): Boolean = authMutex.withLock {
        doReTryAuthLocked()
    }

    private suspend fun doReTryAuthLocked(expectedUserId: String? = null): Boolean {
        val sessionToken = SharedFlowCentre.currentSession.value?.token ?: return false
        if (expectedUserId != null && sessionToken.userId != expectedUserId) return false
        return recoverExpiredSessionLocked(sessionToken)
    }

    override suspend fun recoverExpiredSession(sessionToken: AccountSessionToken) {
        authMutex.withLock { recoverExpiredSessionLocked(sessionToken) }
    }

    private suspend fun recoverExpiredSessionLocked(sessionToken: AccountSessionToken): Boolean {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return false

        val account = accountDao.currentAccountDtoOrNull()
            ?.takeIf { it.userId == sessionToken.userId }
        val password = account?.password
        if (account == null || password == null) {
            clearAuthCookie(sessionToken.userId)
            invalidateCurrentSessionLocked()
            return false
        }

        // The server rejected this cookie. Keep the two-factor cookie available for the
        // credential request, but do not send the rejected auth cookie again.
        val rejectedAuthCookie = cookiesStorage.cookieValue(AUTH_COOKIE)
        cookiesStorage.removeCookie(AUTH_COOKIE)
        val authState = try {
            loginLocked(
                username = account.username,
                password = password,
                restoreStoredCookies = false,
                invalidateOnIncompleteAuth = false,
            )
        } catch (cancellation: CancellationException) {
            // Successful auth publishes a new session before the old connection job is
            // cancelled. Do not roll the rejected cookie back after that session change.
            if (SharedFlowCentre.isCurrentSession(sessionToken)) {
                rejectedAuthCookie?.let { cookiesStorage.addCookie(AUTH_COOKIE, it) }
            }
            throw cancellation
        } catch (error: Throwable) {
            // A temporary HTTP or I/O failure must leave the current session intact and
            // allow the next WebSocket attempt to use the existing authenticated state.
            if (SharedFlowCentre.isCurrentSession(sessionToken)) {
                rejectedAuthCookie?.let { cookiesStorage.addCookie(AUTH_COOKIE, it) }
            }
            throw error
        }

        if (authState !is AuthState.Authed && SharedFlowCentre.isCurrentSession(sessionToken)) {
            clearAuthCookie(account.userId)
            invalidateCurrentSessionLocked()
        }
        return authState is AuthState.Authed
    }

    internal suspend fun <T> runSessionBoundCatching(
        sessionToken: AccountSessionToken,
        callback: suspend () -> T,
    ): SessionBoundResponse<T>? = runSessionBoundCatchingWithToken(
        sessionToken = sessionToken,
        callback = { _: AccountSessionToken -> callback() },
    )

    internal suspend fun <T> runSessionBoundCatchingWithReauthentication(
        sessionToken: AccountSessionToken,
        onReauthentication: (() -> Unit)?,
        callback: suspend () -> T,
    ): SessionBoundResponse<T>? = authMutex.withLock {
        runSessionBoundCatchingLocked(
            sessionToken = sessionToken,
            callback = { _: AccountSessionToken -> callback() },
            onReauthentication = onReauthentication,
        )
    }

    internal suspend fun <T> runSessionBoundCatchingForUser(
        userId: String,
        callback: suspend (AccountSessionToken) -> T,
    ): SessionBoundResponse<T>? = authMutex.withLock {
        val sessionToken = SharedFlowCentre.currentSession.value
            ?.takeIf { it.account.userId == userId }
            ?.token
            ?: return@withLock null
        runSessionBoundCatchingLocked(sessionToken, callback)
    }

    internal suspend fun <T> runSessionBoundCatchingWithToken(
        sessionToken: AccountSessionToken,
        callback: suspend (AccountSessionToken) -> T,
    ): SessionBoundResponse<T>? = authMutex.withLock {
        runSessionBoundCatchingLocked(sessionToken, callback)
    }

    private suspend fun <T> runSessionBoundCatchingLocked(
        sessionToken: AccountSessionToken,
        callback: suspend (AccountSessionToken) -> T,
        onReauthentication: (() -> Unit)? = null,
    ): SessionBoundResponse<T>? {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return null

        val first = runRequestCatching { callback(sessionToken) }
        val firstError = first.exceptionOrNull()
        if (firstError !is VRCApiException ||
            firstError.code != HttpStatusCode.Unauthorized.value
        ) {
            return SessionBoundResponse(first, sessionToken)
        }
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return null
        onReauthentication?.invoke()
        val reauthenticated = runRequestCatching {
            doReTryAuthLocked(sessionToken.userId)
        }
        reauthenticated.exceptionOrNull()?.let { error ->
            return SessionBoundResponse(Result.failure(error), sessionToken)
        }
        if (!reauthenticated.getOrThrow()) {
            return SessionBoundResponse(first, sessionToken)
        }

        val refreshedSession = SharedFlowCentre.currentSession.value
        if (refreshedSession?.account?.userId != sessionToken.userId ||
            !SharedFlowCentre.isCurrentSession(refreshedSession.token)
        ) {
            return null
        }
        val retried = runRequestCatching { callback(refreshedSession.token) }
        if (!SharedFlowCentre.isCurrentSession(refreshedSession.token)) return null
        return SessionBoundResponse(retried, refreshedSession.token)
    }

    private suspend fun <T> runRequestCatching(callback: suspend () -> T): Result<T> = try {
        Result.success(callback())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        Result.failure(error)
    }

    /**
     * 如果验证过期了尝试登陆后再请求一次
     */
    suspend fun <T> reTryAuth(callback: suspend () -> Result<T>): Result<T> =
        callback().recoverLogin(callback)

    suspend fun <T> reTryAuthCatching(callback: suspend () -> T): Result<T> =
        reTryAuth {
            runCatching { callback() }
        }

    suspend fun logout() = authMutex.withLock {
        val userId = SharedFlowCentre.currentSession.value?.account?.userId
            ?: synchronized(currentUserLock) { currentUser?.id }
            ?: accountDto().userId
        clearAuthCookie(userId)
        homeWorldMutationGate.withLock {
            synchronized(currentUserLock) { clearCurrentUserLocked() }
        }
        currentAccountDto = accountDao.currentAccountDtoOrNull()
        SharedFlowCentre.emitLogout()
    }

    private fun clearAuthCookie(userId: String) {
        clearSessionCookies()
        if (userId.isNotEmpty()) accountDao.logout(userId)
    }

    private fun clearSessionCookies() {
        cookiesStorage.removeCookie(AUTH_COOKIE)
        cookiesStorage.removeCookie(TWO_FACTOR_AUTH_COOKIE)
    }

    /** 移除本机保存的凭据。若对应当前会话，在通知导航退出前完成凭据删除。 */
    internal suspend fun forgetSavedAccount(userId: String): Result<Unit> = runRequestCatching {
        authMutex.withLock {
            homeWorldMutationGate.withLock {
                val isCurrent = SharedFlowCentre.currentSession.value?.account?.userId == userId
                accountDao.removeAccount(userId)
                if (currentAccountDto?.userId == userId) currentAccountDto = null
                if (isCurrent) {
                    clearSessionCookies()
                    synchronized(currentUserLock) { clearCurrentUserLocked() }
                    withContext(NonCancellable) { SharedFlowCentre.emitLogout() }
                }
            }
        }
    }

    suspend fun removeAccount(userId: String) = runCatching {
        accountCacheManager.clearAccount(userId)
        accountDao.removeAccount(userId)
    }

    override fun close() {
        serviceJob.cancel()
    }

    internal suspend fun closeAndJoin() {
        serviceJob.cancelAndJoin()
    }

    private fun publishCurrentUserLocked(user: CurrentUserData): CurrentUserData {
        if (currentUser?.id != user.id || currentUser?.homeLocation != user.homeLocation) {
            homeWorldRevision++
        }
        currentUser = user
        _currentUserState.value = user
        return user
    }

    private fun clearCurrentUserLocked() {
        if (currentUser != null) homeWorldRevision++
        currentUser = null
        socketPresence = null
        socketPresenceRevision++
        _currentUserState.value = null
    }

    private suspend fun enrichCurrentUser(user: CurrentUserData): CurrentUserData {
        val profileApi = profileAppearanceApi ?: return user
        val profile = try {
            profileApi.get(user.id, withGroupsAndWorlds = false)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return user
        }
        return user.mergePublicProfile(profile)
    }

}

private fun CurrentUserData.withAvatar(
    avatarId: String,
    imageUrl: String?,
    thumbnailUrl: String?,
): CurrentUserData = copy(
    currentAvatar = avatarId,
    currentAvatarImageUrl = imageUrl ?: currentAvatarImageUrl.takeIf { avatarId == currentAvatar }.orEmpty(),
    currentAvatarThumbnailImageUrl = thumbnailUrl ?: currentAvatarThumbnailImageUrl.takeIf { avatarId == currentAvatar },
)

private fun AuthCardPage.toAuthType(): AuthType = when (this) {
    AuthCardPage.EmailCode -> AuthType.Email
    AuthCardPage.TFACode -> AuthType.TFA
    AuthCardPage.TTFACode -> AuthType.TTFA
    else -> error("not supported")
}

/** Merges fields moved from the user endpoint to the public profile endpoint. */
internal fun CurrentUserData.mergePublicProfile(profile: ProfileAppearanceData): CurrentUserData = copy(
    badges = profile.badges ?: badges,
    bio = profile.bio ?: bio,
    bioLinks = profile.bioLinks ?: bioLinks,
    tags = profile.languages?.let { languages ->
        tags.filterNot { it.startsWith("language_") } + languages.map { "language_$it" }
    } ?: tags,
    displayName = profile.displayName?.takeIf(String::isNotBlank) ?: displayName,
    profileIconUrl = profile.iconUrl?.takeIf(String::isNotBlank) ?: profileIconUrl,
    userIcon = profile.iconUrl?.takeIf(String::isNotBlank) ?: userIcon,
    pronouns = profile.pronouns ?: pronouns,
    bannerType = profile.bannerType ?: bannerType,
    bannerUrl = profile.bannerUrl ?: bannerUrl,
    bannerCustomUrl = profile.bannerCustomUrl ?: bannerCustomUrl,
    bannerColor = profile.bannerColor ?: bannerColor,
    iconFrame = profile.iconFrame ?: iconFrame,
    profileEffect = profile.profileEffect ?: profileEffect,
)

internal fun socketLocationToPresenceParts(location: String): Pair<String, String> =
    if (location.startsWith("wrld_") && location.contains(':')) {
        location.substringBefore(':') to location.substringAfter(':')
    } else {
        "" to location
    }

internal fun selectCurrentPresence(restPresence: Presence, socketPresence: Presence?): Presence =
    socketPresence ?: restPresence

/** A QR code login ended without a session; [status] is why. */
class DeviceLoginException(val status: DeviceCodeStatus) : Exception("Device login ended: $status")

private const val MAX_DEVICE_CODE_SECONDS = 600
private const val MIN_DEVICE_POLL_SECONDS = 5
private const val MAX_DEVICE_POLL_SECONDS = 60
