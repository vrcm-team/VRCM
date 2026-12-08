package io.github.vrcmteam.vrcm.presentation.screens.user

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vrcmteam.vrcm.core.extensions.pretty
import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.GroupRepresentationState
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.BlueprintType
import io.github.vrcmteam.vrcm.network.api.attributes.LocationType
import io.github.vrcmteam.vrcm.network.api.attributes.NotificationType
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.attributes.UserState
import io.github.vrcmteam.vrcm.network.api.avatars.AvatarsApi
import io.github.vrcmteam.vrcm.network.api.avatars.data.AvatarData
import io.github.vrcmteam.vrcm.network.api.favorite.FavoriteApi
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.friends.date.FriendData
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.instances.InstancesApi
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryItemData
import io.github.vrcmteam.vrcm.network.api.invite.InviteApi
import io.github.vrcmteam.vrcm.network.api.invite.data.InviteMessageData
import io.github.vrcmteam.vrcm.network.api.notification.NotificationApi
import io.github.vrcmteam.vrcm.network.api.playermoderation.PlayerChatboxModerationApi
import io.github.vrcmteam.vrcm.network.api.playermoderation.PlayerModerationApi
import io.github.vrcmteam.vrcm.network.api.playermoderation.data.PlayerModerationType
import io.github.vrcmteam.vrcm.network.api.profile.ProfileAppearanceApi
import io.github.vrcmteam.vrcm.network.api.profile.data.ProfileAppearanceData
import io.github.vrcmteam.vrcm.network.api.profile.data.UpdateProfileData
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.users.data.UserBadge
import io.github.vrcmteam.vrcm.network.api.users.data.UserData
import io.github.vrcmteam.vrcm.network.api.users.data.mergeCurrentUserProfile
import io.github.vrcmteam.vrcm.network.api.users.data.mergePublicProfile
import io.github.vrcmteam.vrcm.network.api.users.data.LimitedUserGroup
import io.github.vrcmteam.vrcm.network.api.users.data.UpdateUserInfoData
import io.github.vrcmteam.vrcm.network.api.users.data.PlayerInteractionOverride
import io.github.vrcmteam.vrcm.network.api.worlds.WorldsApi
import io.github.vrcmteam.vrcm.network.api.worlds.data.FavoritedWorld
import io.github.vrcmteam.vrcm.network.api.worlds.data.WorldData
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.screens.gallery.GallerySelectionSessionStore
import io.github.vrcmteam.vrcm.presentation.screens.home.data.FriendLocation
import io.github.vrcmteam.vrcm.presentation.screens.home.data.HomeInstanceVo
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.FriendLocationPagerModel
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.FriendService
import io.github.vrcmteam.vrcm.service.FriendActivityEvent
import io.github.vrcmteam.vrcm.service.FriendActivityService
import io.github.vrcmteam.vrcm.service.FriendActivitySummary
import io.github.vrcmteam.vrcm.service.ImageInviteRemote
import io.github.vrcmteam.vrcm.service.BoopResult
import io.github.vrcmteam.vrcm.service.BoopService
import io.github.vrcmteam.vrcm.service.BoopPayload
import io.github.vrcmteam.vrcm.service.BoopPrivacyService
import io.github.vrcmteam.vrcm.service.BoopPrivacyUpdateResult
import io.github.vrcmteam.vrcm.service.InviteMessageAction
import io.github.vrcmteam.vrcm.service.InviteMessageActionService
import io.github.vrcmteam.vrcm.service.InviteMessageLoadResult
import io.github.vrcmteam.vrcm.service.InviteMessageSendResult
import io.github.vrcmteam.vrcm.service.meetup.DecorationResolver
import io.github.vrcmteam.vrcm.service.meetup.ResolvedDecoration
import io.github.vrcmteam.vrcm.storage.AccountCacheManager
import io.github.vrcmteam.vrcm.storage.FavoriteListCacheStore
import io.github.vrcmteam.vrcm.storage.UserProfileCacheStore
import io.github.vrcmteam.vrcm.storage.data.FavoritedWorldGroup
import io.github.vrcmteam.vrcm.storage.data.UserProfileCache
import io.github.vrcmteam.vrcm.storage.data.WorldDetailRevision
import io.ktor.client.call.*
import io.ktor.client.statement.*
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.logger.Logger

internal const val MAX_PROFILE_BIO_LINKS = 3
private const val COSMETIC_INVENTORY_PAGE_SIZE = 100
private const val MAX_COSMETIC_INVENTORY_PAGES = 20

/** Editable VRChat profile cosmetic categories backed by `/profile/{userId}` and `/inventory`. */
enum class ProfileCosmeticCategory(val apiType: String) {
    IconFrame("iconFrame"),
    ProfileEffect("profileEffect"),
    NameplateEffect("nameplateEffect"),
}

/** A single selectable profile cosmetic option keyed by its inventory template ID. */
data class ProfileCosmeticOption(
    val templateId: String,
    val name: String,
    val imageUrl: String?,
)

/** Available profile cosmetics grouped by category for the edit-profile sheet. */
data class EditableProfileCosmetics(
    val iconFrames: List<ProfileCosmeticOption> = emptyList(),
    val profileEffects: List<ProfileCosmeticOption> = emptyList(),
    val nameplateEffects: List<ProfileCosmeticOption> = emptyList(),
) {
    fun optionsFor(category: ProfileCosmeticCategory): List<ProfileCosmeticOption> = when (category) {
        ProfileCosmeticCategory.IconFrame -> iconFrames
        ProfileCosmeticCategory.ProfileEffect -> profileEffects
        ProfileCosmeticCategory.NameplateEffect -> nameplateEffects
    }

    fun labelFor(category: ProfileCosmeticCategory, templateId: String?): String? {
        val normalized = templateId?.trim().orEmpty()
        if (normalized.isEmpty()) return null
        return optionsFor(category).firstOrNull { it.templateId == normalized }?.name
    }
}

/** Normalizes and deduplicates owned + global inventory items for [category] by `templateId`. */
internal fun toProfileCosmeticOptions(
    ownedItems: List<InventoryItemData>,
    globalItems: List<InventoryItemData>,
    category: ProfileCosmeticCategory,
): List<ProfileCosmeticOption> {
    val byTemplateId = linkedMapOf<String, ProfileCosmeticOption>()
    val matchingGlobal = globalItems.filter { it.itemType == category.apiType }
    (ownedItems + matchingGlobal).forEach { item ->
        val templateId = item.templateId?.trim().orEmpty()
        if (templateId.isEmpty()) return@forEach
        val name = item.name?.trim()?.takeIf(String::isNotEmpty) ?: templateId
        val imageUrl = item.displayImageUrl
        val existing = byTemplateId[templateId]
        if (existing == null) {
            byTemplateId[templateId] = ProfileCosmeticOption(
                templateId = templateId,
                name = name,
                imageUrl = imageUrl,
            )
        } else if (existing.imageUrl.isNullOrBlank() && !imageUrl.isNullOrBlank()) {
            byTemplateId[templateId] = existing.copy(
                name = if (existing.name == templateId) name else existing.name,
                imageUrl = imageUrl,
            )
        }
    }
    return byTemplateId.values.toList()
}

/** Removes old selections before adding their replacements. */
internal fun planBadgeShowcaseChanges(
    badges: List<UserBadge>,
    selectedIds: Set<String>,
): List<UserBadge> {
    require(selectedIds.all { id -> badges.any { it.badgeId == id } })
    return badges.mapNotNull { badge ->
        val selected = badge.badgeId in selectedIds
        if (selected == badge.isShowcased) null else badge.copy(
            showcased = selected,
            hidden = false,
        )
    }.sortedBy(UserBadge::showcased)
}

private enum class UserLoadState {
    Idle,
    Loading,
    Loaded,
}

data class InviteMessageSelectionState(
    val action: InviteMessageAction,
    val targetUserId: String,
    val targetDisplayName: String,
    val messages: List<InviteMessageData> = emptyList(),
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val sendingSlot: Int? = null,
)

internal class UserProfileLoadGate {
    private val mutex = Mutex()
    private var state = UserLoadState.Idle
    private var pendingForceRefresh = false

    suspend fun runLoad(
        forceRefresh: Boolean = false,
        load: suspend () -> Boolean,
    ): Boolean {
        if (!tryStart(forceRefresh)) return false

        var failure: Throwable? = null
        try {
            do {
                val succeeded = try {
                    load()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    failure = failure ?: error
                    false
                }
            } while (finish(succeeded))
        } catch (error: CancellationException) {
            withContext(NonCancellable) { abort() }
            throw error
        }
        failure?.let { throw it }
        return true
    }

    private suspend fun tryStart(forceRefresh: Boolean): Boolean = mutex.withLock {
        when (state) {
            UserLoadState.Idle -> {
                state = UserLoadState.Loading
                true
            }
            UserLoadState.Loading -> {
                pendingForceRefresh = pendingForceRefresh || forceRefresh
                false
            }
            UserLoadState.Loaded -> {
                if (forceRefresh) {
                    state = UserLoadState.Loading
                    true
                } else {
                    false
                }
            }
        }
    }

    private suspend fun finish(succeeded: Boolean): Boolean = mutex.withLock {
        if (pendingForceRefresh) {
            pendingForceRefresh = false
            true
        } else {
            state = if (succeeded) UserLoadState.Loaded else UserLoadState.Idle
            false
        }
    }

    private suspend fun abort() = mutex.withLock {
        state = UserLoadState.Idle
        pendingForceRefresh = false
    }
}

internal class UserProfileLoadCoordinator {
    private val userGate = UserProfileLoadGate()
    private val groupsGate = UserProfileLoadGate()

    suspend fun runLoads(
        forceRefresh: Boolean = false,
        loadUser: suspend () -> Boolean,
        loadGroups: suspend () -> Boolean,
    ) {
        userGate.runLoad(forceRefresh, loadUser)
        groupsGate.runLoad(forceRefresh, loadGroups)
    }
}

/** Result and progress of the current profile edit, shared by all editable fields. */
data class ProfileUpdateState(
    val isSaving: Boolean = false,
    val completedRequestId: Long = 0,
    val savedProfile: UserProfileVo? = null,
)

/** UI projection of the current account's server-backed privacy setting. */
data class BoopPrivacyUiState(
    val isEnabled: Boolean = true,
    val isLoading: Boolean = true,
    val isUpdating: Boolean = false,
)

internal fun resolveBoopPrivacyUiState(
    currentUserId: String?,
    sessionUserId: String?,
    isBoopingEnabled: Boolean?,
    updatingUserId: String?,
): BoopPrivacyUiState {
    val hasCurrentUser = currentUserId != null && currentUserId == sessionUserId
    return BoopPrivacyUiState(
        isEnabled = !hasCurrentUser || isBoopingEnabled != false,
        isLoading = !hasCurrentUser,
        isUpdating = hasCurrentUser && updatingUserId == currentUserId,
    )
}

internal class ProfileUpdateStateMachine {
    private val _state = MutableStateFlow(ProfileUpdateState())
    val state: StateFlow<ProfileUpdateState> = _state.asStateFlow()

    fun tryStart(): Boolean {
        val current = _state.value
        if (current.isSaving) return false
        return _state.compareAndSet(
            expect = current,
            update = current.copy(isSaving = true, savedProfile = null),
        )
    }

    fun complete(savedProfile: UserProfileVo) = finish(savedProfile)

    fun fail() = finish(savedProfile = null)

    private fun finish(savedProfile: UserProfileVo?) {
        val current = _state.value
        if (!current.isSaving) return
        _state.value = current.copy(
            isSaving = false,
            completedRequestId = current.completedRequestId + 1,
            savedProfile = savedProfile,
        )
    }
}

internal data class PlayerBlockState(
    val isBlocked: Boolean? = null,
    val isLoading: Boolean = false,
    val isUpdating: Boolean = false,
    val loadFailed: Boolean = false,
    val isSessionAvailable: Boolean = true,
)

/** Serializes profile block reads and writes so stale completions cannot replace newer state. */
internal class PlayerBlockStateMachine {
    private val lock = SynchronizedObject()
    private val _state = MutableStateFlow(PlayerBlockState())
    val state: StateFlow<PlayerBlockState> = _state.asStateFlow()
    private var revision = 0L
    private var pendingBlockedState: Boolean? = null

    fun tryStartLoad(): Long? = synchronized(lock) {
        val current = _state.value
        if (current.isLoading || current.isUpdating) return@synchronized null
        (++revision).also {
            pendingBlockedState = null
            _state.value = current.copy(
                isLoading = true,
                loadFailed = false,
                isSessionAvailable = true,
            )
        }
    }

    fun completeLoad(operationId: Long, isBlocked: Boolean): Boolean = synchronized(lock) {
        if (operationId != revision || !_state.value.isLoading) return@synchronized false
        _state.value = PlayerBlockState(isBlocked = isBlocked)
        true
    }

    fun failLoad(operationId: Long): Boolean = synchronized(lock) {
        if (operationId != revision || !_state.value.isLoading) return@synchronized false
        _state.value = _state.value.copy(
            isBlocked = null,
            isLoading = false,
            loadFailed = true,
        )
        true
    }

    fun tryStartUpdate(blocked: Boolean): Long? = synchronized(lock) {
        val current = _state.value
        if (!current.isSessionAvailable ||
            current.isLoading ||
            current.isUpdating ||
            current.isBlocked == null ||
            current.isBlocked == blocked
        ) {
            return@synchronized null
        }
        (++revision).also {
            pendingBlockedState = blocked
            _state.value = current.copy(isUpdating = true)
        }
    }

    fun completeUpdate(operationId: Long): Boolean = synchronized(lock) {
        val blocked = pendingBlockedState
        if (operationId != revision || !_state.value.isUpdating || blocked == null) {
            return@synchronized false
        }
        pendingBlockedState = null
        _state.value = PlayerBlockState(isBlocked = blocked)
        true
    }

    fun failUpdate(operationId: Long): Boolean = synchronized(lock) {
        if (operationId != revision || !_state.value.isUpdating) return@synchronized false
        pendingBlockedState = null
        _state.value = _state.value.copy(isUpdating = false)
        true
    }

    fun invalidate() = synchronized(lock) {
        revision++
        pendingBlockedState = null
        _state.value = PlayerBlockState(isSessionAvailable = false)
    }
}

/** State shown for the current account's avatar-copying privacy control. */
data class AvatarCopyingPrivacyState(
    val accountUserId: String? = null,
    val isAllowed: Boolean? = null,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val loadFailed: Boolean = false,
    val updateFailed: Boolean = false,
)

internal data class AvatarCopyingPrivacyRequest(
    val id: Long,
    val userId: String,
    val requestedValue: Boolean?,
)

internal class AvatarCopyingPrivacyStateMachine {
    private val lock = SynchronizedObject()
    private val _state = MutableStateFlow(AvatarCopyingPrivacyState())
    val state: StateFlow<AvatarCopyingPrivacyState> = _state.asStateFlow()
    private var nextRequestId = 0L
    private var activeRequest: AvatarCopyingPrivacyRequest? = null

    fun bindAccount(userId: String?, isAllowed: Boolean?) = synchronized(lock) {
        val current = _state.value
        if (userId == null) {
            activeRequest = null
            _state.value = AvatarCopyingPrivacyState()
            return@synchronized
        }
        if (current.accountUserId != userId) {
            activeRequest = null
            _state.value = AvatarCopyingPrivacyState(
                accountUserId = userId,
                isAllowed = isAllowed,
            )
            return@synchronized
        }
        if (isAllowed == null) return@synchronized

        val loadingRequest = activeRequest?.takeIf { it.requestedValue == null }
        if (loadingRequest != null) activeRequest = null
        _state.value = current.copy(
            isAllowed = isAllowed,
            isLoading = false,
            loadFailed = false,
            updateFailed = false,
        )
    }

    fun tryStartLoad(userId: String): AvatarCopyingPrivacyRequest? = synchronized(lock) {
        val current = _state.value
        if (current.accountUserId != userId || current.isAllowed != null || activeRequest != null) {
            return@synchronized null
        }
        AvatarCopyingPrivacyRequest(
            id = ++nextRequestId,
            userId = userId,
            requestedValue = null,
        ).also { request ->
            activeRequest = request
            _state.value = current.copy(
                isLoading = true,
                loadFailed = false,
                updateFailed = false,
            )
        }
    }

    fun tryStartUpdate(
        userId: String,
        requestedValue: Boolean,
    ): AvatarCopyingPrivacyRequest? = synchronized(lock) {
        val current = _state.value
        if (current.accountUserId != userId ||
            current.isAllowed == null ||
            current.isAllowed == requestedValue ||
            activeRequest != null
        ) {
            return@synchronized null
        }
        AvatarCopyingPrivacyRequest(
            id = ++nextRequestId,
            userId = userId,
            requestedValue = requestedValue,
        ).also { request ->
            activeRequest = request
            _state.value = current.copy(
                isSaving = true,
                loadFailed = false,
                updateFailed = false,
            )
        }
    }

    fun completeLoad(request: AvatarCopyingPrivacyRequest, isAllowed: Boolean): Boolean =
        finish(request) { current ->
            current.copy(
                isAllowed = isAllowed,
                isLoading = false,
                loadFailed = false,
            )
        }

    fun failLoad(request: AvatarCopyingPrivacyRequest): Boolean = finish(request) { current ->
        current.copy(isLoading = false, loadFailed = true)
    }

    fun completeUpdate(request: AvatarCopyingPrivacyRequest, isAllowed: Boolean): Boolean =
        finish(request) { current ->
            current.copy(
                isAllowed = isAllowed,
                isSaving = false,
                updateFailed = false,
            )
        }

    fun failUpdate(request: AvatarCopyingPrivacyRequest): Boolean = finish(request) { current ->
        current.copy(isSaving = false, updateFailed = true)
    }

    fun abandon(request: AvatarCopyingPrivacyRequest): Boolean = finish(request) { current ->
        current.copy(isLoading = false, isSaving = false)
    }

    private fun finish(
        request: AvatarCopyingPrivacyRequest,
        update: (AvatarCopyingPrivacyState) -> AvatarCopyingPrivacyState,
    ): Boolean = synchronized(lock) {
        if (activeRequest != request || _state.value.accountUserId != request.userId) {
            return@synchronized false
        }
        activeRequest = null
        _state.value = update(_state.value)
        true
    }
}

internal fun resolveFriendLocation(
    userId: String,
    location: String?,
    locationsByUser: Map<String, FriendLocation>,
): FriendLocation? {
    if (location == null || LocationType.fromValue(location) != LocationType.Instance) return null
    return locationsByUser[userId]?.takeIf { it.location == location }
}

internal data class FavoritedWorldGroupLoad(
    val groupKey: String,
    val displayName: String,
    val result: Result<List<FavoritedWorld>>,
)

internal fun mergeFavoritedWorldGroups(
    cachedGroups: List<FavoritedWorldGroup>,
    loads: List<FavoritedWorldGroupLoad>,
): List<FavoritedWorldGroup> {
    val remoteGroups = loads.mapNotNull { load ->
        if (load.result.isSuccess) {
            FavoritedWorldGroup(
                name = load.displayName,
                worlds = load.result.getOrThrow(),
                groupKey = load.groupKey,
            )
        } else {
            cachedGroups.firstOrNull { cached ->
                cached.groupKey == load.groupKey || cached.name == load.displayName
            }?.copy(name = load.displayName, groupKey = load.groupKey)
        }
    }
    val loadedKeys = loads.mapTo(mutableSetOf()) { it.groupKey }
    val localGroups = cachedGroups.filter { cached ->
        cached.groupKey !in loadedKeys && cached.isLocalWorldGroup()
    }
    return remoteGroups + localGroups
}

private fun FavoritedWorldGroup.isLocalWorldGroup(): Boolean =
    groupKey == "__local_world__" || worlds.any { it.favoriteId.startsWith("local|world|") }

/** 迁移未成功时保留旧资料字段，避免异步迁移期间用空快照覆盖旧收藏。 */
internal fun profileFavoritedWorldsForCache(
    userId: String,
    cacheOwnerUserId: String,
    migrationSucceeded: Boolean,
    favoritedWorldGroups: List<FavoritedWorldGroup>,
): List<FavoritedWorldGroup> =
    if (userId == cacheOwnerUserId && migrationSucceeded) {
        emptyList()
    } else {
        favoritedWorldGroups
    }

internal data class CreatedWorldRefreshPlan(
    val worlds: List<WorldData>,
    val worldIdsToRefresh: List<String>,
    val detailRevisions: Map<String, WorldDetailRevision>,
    val summaryRevisions: Map<String, WorldDetailRevision>,
)

internal data class CreatedWorldRefreshResult(
    val worlds: List<WorldData>,
    val detailRevisions: Map<String, WorldDetailRevision>,
)

/** Keeps cached descriptions visible while identifying only stale world details for refresh. */
internal fun planCreatedWorldRefresh(
    summaries: List<WorldData>,
    cachedWorlds: List<WorldData>,
    cachedDetailRevisions: Map<String, WorldDetailRevision>,
): CreatedWorldRefreshPlan {
    val cachedById = cachedWorlds.associateBy(WorldData::id)
    val currentIds = summaries.mapTo(mutableSetOf(), WorldData::id)
    val retainedRevisions = cachedDetailRevisions.filterKeys { it in currentIds }
    val summaryRevisions = summaries.associate { it.id to it.detailRevision() }
    val worlds = summaries.map { summary ->
        val cachedDescription = cachedById[summary.id]?.description
        if (cachedDescription != null && summary.description == null) {
            summary.copy(description = cachedDescription)
        } else {
            summary
        }
    }
    val worldIdsToRefresh = summaries.mapNotNull { summary ->
        val cachedRevision = retainedRevisions[summary.id]
        summary.id.takeUnless { cachedRevision?.matches(summary) == true }
    }
    return CreatedWorldRefreshPlan(
        worlds = worlds,
        worldIdsToRefresh = worldIdsToRefresh,
        detailRevisions = retainedRevisions,
        summaryRevisions = summaryRevisions,
    )
}

/** Applies successful detail responses without marking failed requests as current. */
internal fun mergeCreatedWorldDetails(
    plan: CreatedWorldRefreshPlan,
    refreshedWorlds: List<WorldData>,
): CreatedWorldRefreshResult {
    val visibleIds = plan.worlds.mapTo(mutableSetOf(), WorldData::id)
    val refreshedById = refreshedWorlds
        .filter { it.id in visibleIds }
        .associateBy(WorldData::id)
    val revisions = plan.detailRevisions.toMutableMap()
    refreshedById.forEach { (id, _) ->
        revisions[id] = plan.summaryRevisions.getValue(id)
    }
    return CreatedWorldRefreshResult(
        worlds = plan.worlds.map { refreshedById[it.id] ?: it },
        detailRevisions = revisions,
    )
}

internal fun WorldData.detailRevision() = WorldDetailRevision(
    updatedAt = updatedAt,
    version = version,
)

private fun WorldDetailRevision.matches(world: WorldData): Boolean =
    (updatedAt != null || version != null) && updatedAt == world.updatedAt && version == world.version

internal data class ProfileSessionBinding(
    val ownerUserId: String,
    val sessionToken: AccountSessionToken?,
)

internal fun resolveProfileSessionBinding(
    activeSessionToken: AccountSessionToken?,
    persistedOwnerUserId: String,
) = ProfileSessionBinding(
    ownerUserId = activeSessionToken?.userId ?: persistedOwnerUserId,
    sessionToken = activeSessionToken,
)

/** Resolved profile header decorations (icon frame and profile effect) for a user profile. */
data class UserProfileDecorations(
    val iconFrame: ResolvedDecoration? = null,
    val profileEffect: ResolvedDecoration? = null,
)

class UserProfileScreenModel internal constructor(
    userProfileVO: UserProfileVo,
    private val authService: AuthService,
    private val usersApi: UsersApi,
    private val profileAppearanceApi: ProfileAppearanceApi,
    private val groupsApi: GroupsApi,
    private val friendService: FriendService,
    private val notificationApi: NotificationApi,
    private val playerChatboxModerationApi: PlayerChatboxModerationApi,
    private val playerModerationApi: PlayerModerationApi,
    private val logger: Logger,
    private val instancesApi: InstancesApi,
    private val worldsApi: WorldsApi,
    private val avatarsApi: AvatarsApi,
    private val favoriteApi: FavoriteApi,
    private val inviteApi: InviteApi,
    gallerySelectionSessionStore: GallerySelectionSessionStore,
    imageInviteRemote: ImageInviteRemote,
    private val inviteMessageActionService: InviteMessageActionService,
    private val userProfileCacheStore: UserProfileCacheStore,
    private val favoriteListCacheStore: FavoriteListCacheStore,
    private val accountCacheManager: AccountCacheManager,
    private val friendLocationPagerModel: FriendLocationPagerModel,
    friendActivityService: FriendActivityService,
    private val boopService: BoopService,
    private val boopPrivacyService: BoopPrivacyService,
    private val decorationResolver: DecorationResolver? = null,
    private val inventoryApi: InventoryApi? = null,
) : ViewModel() {

    private val imageInviteCoordinator = ImageInviteCoordinator(
        gallerySessions = gallerySelectionSessionStore,
        remote = imageInviteRemote,
    )
    internal val imageInviteState: StateFlow<ImageInviteUiState> = imageInviteCoordinator.state

    private val profileSessionBinding = resolveProfileSessionBinding(
        activeSessionToken = SharedFlowCentre.currentSession.value?.token,
        persistedOwnerUserId = authService.accountDto().userId,
    )
    private val profileSessionToken = profileSessionBinding.sessionToken
    private val cacheOwnerUserId = profileSessionBinding.ownerUserId
    private val profileTargetUserId = userProfileVO.id
    private val playerModerationCache = ProfilePlayerModerationCache(playerModerationApi)
    private val playerChatboxModerationController = PlayerChatboxModerationController(
        initialTargetUserId = profileTargetUserId,
        authService = authService,
        moderationApi = playerChatboxModerationApi,
        moderationCache = playerModerationCache,
        scope = viewModelScope,
    )
    internal val playerChatboxModerationState: StateFlow<PlayerChatboxModerationState> =
        playerChatboxModerationController.state
    private val playerVoiceModerationController = PlayerVoiceModerationController(
        initialTargetUserId = profileTargetUserId,
        authService = authService,
        playerModerationApi = playerModerationApi,
        moderationCache = playerModerationCache,
        scope = viewModelScope,
    )
    internal val playerVoiceModerationState: StateFlow<PlayerVoiceModerationState> =
        playerVoiceModerationController.state
    private val favoriteCacheWriteToken = accountCacheManager.captureWriteToken(cacheOwnerUserId)
    private val _userState = mutableStateOf(userProfileVO.withSelfIdentity())
    val userState by _userState

    private val decorationSyncLock = SynchronizedObject()
    private var syncedDecorationIds: Pair<String, String>? = null
    private var decorationSyncJob: Job? = null
    private val _decorations = MutableStateFlow(UserProfileDecorations())
    internal val decorations: StateFlow<UserProfileDecorations> = _decorations.asStateFlow()

    private val _friendLocation = mutableStateOf<FriendLocation?>(null)
    val friendLocation by _friendLocation

    private val _userJson = mutableStateOf("")
    val userJson by _userJson

    private val _userGroups = mutableStateOf<List<LimitedUserGroup>>(emptyList())
    val userGroups by _userGroups

    private var representationState: GroupRepresentationState? = null

    private val _mutualGroups = mutableStateOf<List<LimitedUserGroup>>(emptyList())
    val mutualGroups by _mutualGroups

    private val _friendActivitySummary = mutableStateOf<FriendActivitySummary?>(null)
    val friendActivitySummary by _friendActivitySummary

    private val _friendActivityEvents = mutableStateOf<List<FriendActivityEvent>>(emptyList())
    val friendActivityEvents by _friendActivityEvents

    private val _isBoopAllowed = mutableStateOf(authService.currentUserState.value?.isBoopingEnabled != false)
    val isBoopAllowed by _isBoopAllowed

    private val _inviteMessageSelection = MutableStateFlow<InviteMessageSelectionState?>(null)
    val inviteMessageSelection: StateFlow<InviteMessageSelectionState?> =
        _inviteMessageSelection.asStateFlow()
    private var inviteMessageSelectionGeneration = 0L

    private val _createdWorlds = mutableStateOf<List<WorldData>>(emptyList())
    val createdWorlds by _createdWorlds

    private val _createdAvatars = mutableStateOf<List<AvatarData>>(emptyList())
    val createdAvatars by _createdAvatars

    private val _isLoadingWorlds = mutableStateOf(false)
    val isLoadingWorlds by _isLoadingWorlds

    private val _isLoadingAvatars = mutableStateOf(false)
    val isLoadingAvatars by _isLoadingAvatars

    private val _isLoadingFavoritedWorlds = mutableStateOf(false)

    private val _favoritedWorlds = mutableStateOf<List<Pair<String, List<FavoritedWorld>>>>(emptyList())
    val favoritedWorlds by _favoritedWorlds
    private var favoritedWorldGroups = emptyList<FavoritedWorldGroup>()

    // 保存滚动位置，用于导航返回时恢复
    var savedOuterScrollPosition: Int = 0
    var savedInnerScrollPosition: Int = 0

    private val loadCoordinator = UserProfileLoadCoordinator()
    private val cacheMutex = Mutex()
    private val cacheRestoreCompleted = CompletableDeferred<Unit>()
    /** 本人资料的旧收藏世界只有迁移成功后才能从旧缓存字段移除。 */
    private val selfFavoriteWorldMigration = CompletableDeferred<Boolean>()
    private var cachedUserData: UserData? = null
    private var createdWorldDetailRevisions = emptyMap<String, WorldDetailRevision>()
    private val profileCacheRestored = CompletableDeferred<Unit>()
    private val profileUpdateStateMachine = ProfileUpdateStateMachine()
    internal val profileUpdateState: StateFlow<ProfileUpdateState> =
        profileUpdateStateMachine.state
    private val _editableProfileBadges = MutableStateFlow<Result<List<UserBadge>>?>(null)
    internal val editableProfileBadges = _editableProfileBadges.asStateFlow()
    private var badgeLoadJob: Job? = null
    private val _editableProfileCosmetics = MutableStateFlow<Result<EditableProfileCosmetics>?>(null)
    internal val editableProfileCosmetics = _editableProfileCosmetics.asStateFlow()
    private var cosmeticLoadJob: Job? = null
    internal val boopPrivacyState: StateFlow<BoopPrivacyUiState> = combine(
        authService.currentUserState,
        SharedFlowCentre.currentSession,
        boopPrivacyService.updatingUserId,
    ) { currentUser, session, updatingUserId ->
        resolveBoopPrivacyUiState(
            currentUserId = currentUser?.id,
            sessionUserId = session?.account?.userId,
            isBoopingEnabled = currentUser?.isBoopingEnabled,
            updatingUserId = updatingUserId,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = resolveBoopPrivacyUiState(
            currentUserId = authService.currentUserState.value?.id,
            sessionUserId = SharedFlowCentre.currentSession.value?.account?.userId,
            isBoopingEnabled = authService.currentUserState.value?.isBoopingEnabled,
            updatingUserId = boopPrivacyService.updatingUserId.value,
        ),
    )
    private val playerInteractionController = PlayerInteractionOverrideController(
        ownerUserId = cacheOwnerUserId,
        initialSessionToken = profileSessionToken,
        authService = authService,
        usersApi = usersApi,
        moderationCache = playerModerationCache,
    )
    internal val playerInteractionState: StateFlow<PlayerInteractionState> =
        playerInteractionController.state
    private val playerBlockStateMachine = PlayerBlockStateMachine()
    internal val playerBlockState: StateFlow<PlayerBlockState> =
        playerBlockStateMachine.state
    private val avatarCopyingPrivacyStateMachine = AvatarCopyingPrivacyStateMachine()
    internal val avatarCopyingPrivacyState: StateFlow<AvatarCopyingPrivacyState> =
        avatarCopyingPrivacyStateMachine.state

    /**
     * The user endpoint does not reliably include the fields used by
     * UserProfileVo's UserData constructor to identify the current user.
     * The account id is the authoritative source for this screen.
     */
    private fun UserProfileVo.withSelfIdentity(): UserProfileVo =
        copy(isSelf = id == cacheOwnerUserId)

    private fun syncProfileDecorations(profile: UserProfileVo) {
        val resolver = decorationResolver ?: return
        val iconFrameId = profile.iconFrame?.trim().orEmpty()
        val profileEffectId = profile.profileEffect?.trim().orEmpty()
        val key = iconFrameId to profileEffectId
        val previousJob = synchronized(decorationSyncLock) {
            if (syncedDecorationIds == key) return
            syncedDecorationIds = key
            decorationSyncJob.also { decorationSyncJob = null }
        }
        previousJob?.cancel()

        val templateIds = listOf(iconFrameId, profileEffectId).filter(String::isNotEmpty)
        if (templateIds.isEmpty()) {
            _decorations.value = UserProfileDecorations()
            return
        }

        // 只做纯内存命中，避免导航入场首帧在主线程读取本地数据库或磁盘。
        val memoryCached = resolver.peekMemoryCached(templateIds)
        _decorations.value = UserProfileDecorations(
            iconFrame = memoryCached[iconFrameId],
            profileEffect = memoryCached[profileEffectId],
        )

        val missingMemoryIds = templateIds.filterNot(memoryCached::containsKey)
        val refreshIds = resolver.needsSessionRefresh(templateIds)
        if (missingMemoryIds.isEmpty() && refreshIds.isEmpty()) {
            return
        }

        val job = viewModelScope.launch(Dispatchers.IO) {
            val merged = memoryCached.toMutableMap()
            if (missingMemoryIds.isNotEmpty()) {
                val diskCached = try {
                    resolver.restoreCached(missingMemoryIds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
                if (diskCached.isNotEmpty()) {
                    merged.putAll(diskCached)
                    val stillCurrent = synchronized(decorationSyncLock) { syncedDecorationIds == key }
                    if (stillCurrent) {
                        _decorations.value = UserProfileDecorations(
                            iconFrame = merged[iconFrameId],
                            profileEffect = merged[profileEffectId],
                        )
                    }
                }
            }
            if (refreshIds.isEmpty()) return@launch
            val resolved = try {
                resolver.refresh(refreshIds)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            merged.putAll(resolved)
            val stillCurrent = synchronized(decorationSyncLock) { syncedDecorationIds == key }
            if (stillCurrent) {
                _decorations.value = UserProfileDecorations(
                    iconFrame = merged[iconFrameId],
                    profileEffect = merged[profileEffectId],
                )
            }
        }
        synchronized(decorationSyncLock) {
            if (syncedDecorationIds == key) {
                decorationSyncJob = job
            } else {
                job.cancel()
            }
        }
    }

    init {
        syncProfileDecorations(_userState.value)
        var observedBlockSessionToken = profileSessionToken
        viewModelScope.launch {
            SharedFlowCentre.currentSession.collect { session ->
                val shouldReload = playerInteractionController.onSessionChanged(session?.token)
                if (shouldReload && profileTargetUserId != cacheOwnerUserId) {
                    refreshPlayerInteractionStatus()
                }
                val nextBlockSessionToken = session?.token
                val blockSessionChanged = nextBlockSessionToken != observedBlockSessionToken
                observedBlockSessionToken = nextBlockSessionToken
                if (session?.account?.userId != cacheOwnerUserId) {
                    playerBlockStateMachine.invalidate()
                } else if (blockSessionChanged && profileTargetUserId != cacheOwnerUserId) {
                    playerBlockStateMachine.invalidate()
                    refreshPlayerBlockStatus()
                }
                if (_inviteMessageSelection.value != null && session?.account?.userId != cacheOwnerUserId) {
                    clearInviteMessageSelection(force = true)
                }
            }
        }
        viewModelScope.launch {
            SharedFlowCentre.groupRepresentationState.collect { state ->
                if (state == null) {
                    representationState = null
                    return@collect
                }
                if (
                    profileTargetUserId != cacheOwnerUserId ||
                    state.sessionToken.userId != profileTargetUserId ||
                    !SharedFlowCentre.isCurrentSession(state.sessionToken)
                ) {
                    return@collect
                }
                representationState = state
                val groups = applyRepresentationChange(_userGroups.value, state.representedGroupId)
                val mutual = applyRepresentationChange(_mutualGroups.value, state.representedGroupId)
                val groupsChanged = _userGroups.value != groups
                val mutualChanged = _mutualGroups.value != mutual
                if (groupsChanged) _userGroups.value = groups
                if (mutualChanged) _mutualGroups.value = mutual
                if (groupsChanged || mutualChanged) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching { saveCache() }
                            .onFailure { logger.error("GroupRepresentationCache: ${it.message.orEmpty()}") }
                    }
                }
            }
        }
        viewModelScope.launch {
            authService.currentUserState.collect { currentUser ->
                _isBoopAllowed.value = currentUser?.isBoopingEnabled != false
            }
        }
        viewModelScope.launch {
            friendActivityService.observeSummary(userProfileVO.id).collect {
                _friendActivitySummary.value = it
            }
        }
        viewModelScope.launch {
            friendActivityService.observeEvents(userProfileVO.id).collect {
                _friendActivityEvents.value = it
            }
        }
        viewModelScope.launch {
            // Room 读取是挂起的，缓存会比首帧稍晚一点到；只回填静态资料，
            // 在线状态一律沿用内存里的实时来源，不被上次运行的历史值压回离线。
            var migrationSucceeded = userProfileVO.id != cacheOwnerUserId
            try {
                val profileCache = userProfileCacheStore.load(cacheOwnerUserId, userProfileVO.id)
                profileCache?.let(::restoreCachedProfile)
                if (userProfileVO.id == cacheOwnerUserId) {
                    migrationSucceeded = restoreSelfFavoriteWorldCache(profileCache)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                handleError(error)
            } finally {
                selfFavoriteWorldMigration.complete(migrationSucceeded)
                cacheRestoreCompleted.complete(Unit)
                profileCacheRestored.complete(Unit)
            }
        }
        if (userProfileVO.id == cacheOwnerUserId) {
            viewModelScope.launch {
                authService.currentUserState.collect { currentUser ->
                    currentUser?.let {
                        val existing = _userState.value
                        val updated = UserProfileVo(it).copy(
                            bannerType = it.bannerType ?: existing.bannerType,
                            bannerUrl = it.bannerUrl ?: existing.bannerUrl,
                            bannerCustomUrl = it.bannerCustomUrl ?: existing.bannerCustomUrl,
                            bannerColor = it.bannerColor ?: existing.bannerColor,
                            iconFrame = it.iconFrame ?: existing.iconFrame,
                            profileEffect = it.profileEffect ?: existing.profileEffect,
                        ).withSelfIdentity()
                        _userState.value = updated
                        syncProfileDecorations(updated)
                    }
                }
            }
            viewModelScope.launch {
                combine(
                    SharedFlowCentre.currentSession,
                    authService.currentUserState,
                ) { session, currentUser -> session to currentUser }
                    .collect { (session, currentUser) ->
                        val ownSession = session?.takeIf {
                            it.account.userId == cacheOwnerUserId
                        }
                        val ownUser = currentUser?.takeIf {
                            it.id == ownSession?.account?.userId
                        }
                        avatarCopyingPrivacyStateMachine.bindAccount(
                            userId = ownSession?.account?.userId,
                            isAllowed = ownUser?.allowAvatarCopying,
                        )
                        if (ownSession != null && ownUser == null) {
                            loadAvatarCopyingPrivacy(ownSession.token)
                        }
                    }
            }
        }
        viewModelScope.launch {
            combine(
                friendService.friendState,
                friendLocationPagerModel.friendLocationsByUser,
                friendService.currentUserLocation,
            ) { friends, locationsByUser, ownLocation ->
                val friend = friends[userProfileVO.id]
                friend to resolveFriendLocation(
                    userId = userProfileVO.id,
                    location = friend?.location
                        ?: ownLocation?.location.takeIf { userProfileVO.id == cacheOwnerUserId },
                    locationsByUser = locationsByUser,
                )
            }.collect { (friend, location) ->
                _friendLocation.value = location
                if (friend != null && userProfileVO.id != cacheOwnerUserId) {
                    _userState.value = _userState.value.withCurrentFriendPresence(friend)
                }
            }
        }
    }

    private fun restoreCachedProfile(cache: UserProfileCache) {
        cachedUserData = cache.user
        val currentUser = authService.currentUserState.value
            ?.takeIf { it.id == cache.user.id && cache.user.id == cacheOwnerUserId }
        val profile = if (currentUser != null) {
            UserProfileVo(currentUser).copy(
                friendRequestStatus = cache.user.friendRequestStatus,
                note = cache.user.note,
                bannerType = currentUser.bannerType ?: cache.user.bannerType,
                bannerUrl = currentUser.bannerUrl ?: cache.user.bannerUrl,
                bannerCustomUrl = currentUser.bannerCustomUrl ?: cache.user.bannerCustomUrl,
                bannerColor = currentUser.bannerColor ?: cache.user.bannerColor,
                iconFrame = currentUser.iconFrame ?: cache.user.iconFrame,
                profileEffect = currentUser.profileEffect ?: cache.user.profileEffect,
            ).withSelfIdentity()
        } else {
            mergeCachedProfile(
                cachedUser = cache.user,
                livePresence = _userState.value,
                currentFriend = friendService.friendState.value[cache.user.id],
            ).withSelfIdentity()
        }
        _userState.value = profile
        syncProfileDecorations(profile)
        computeFriendLocation(profile.location)
        val cachedVisibleGroups = visibleUserGroups(cache.groups, profile.isSelf)
        _userGroups.value = applyCurrentRepresentationState(
            prioritizeRepresentedGroup(
                groups = cachedVisibleGroups,
                representedGroup = cachedVisibleGroups.firstOrNull { it.isRepresenting },
            )
        )
        _mutualGroups.value = applyCurrentRepresentationState(
            prioritizeRepresentedGroup(
                groups = cache.mutualGroups,
                representedGroup = cache.mutualGroups.firstOrNull { it.isRepresenting },
            )
        )
        _createdWorlds.value = cache.createdWorlds
        createdWorldDetailRevisions = cache.createdWorldDetailRevisions
        _createdAvatars.value = cache.createdAvatars
        setFavoritedWorldGroups(cache.favoritedWorlds)
    }

    private fun applyCurrentRepresentationState(
        groups: List<LimitedUserGroup>,
    ): List<LimitedUserGroup> {
        val state = representationState ?: return groups
        if (
            profileTargetUserId != cacheOwnerUserId ||
            state.sessionToken.userId != profileTargetUserId ||
            !SharedFlowCentre.isCurrentSession(state.sessionToken)
        ) {
            return groups
        }
        return applyRepresentationChange(groups, state.representedGroupId)
    }

    private suspend fun restoreSelfFavoriteWorldCache(profileCache: UserProfileCache?): Boolean {
        if (!isProfileSessionCurrent()) return false
        val sharedCache = try {
            favoriteListCacheStore.load(cacheOwnerUserId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            handleError(error)
            return false
        }
        if (!isProfileSessionCurrent()) return false

        if (sharedCache != null) {
            setFavoritedWorldGroups(sharedCache.favoritedWorlds)
            return true
        } else {
            val legacyWorlds = profileCache?.favoritedWorlds.orEmpty()
            if (legacyWorlds.isEmpty()) return true
            return accountCacheManager.saveFavoriteWorldsIfCurrent(
                favoriteCacheWriteToken,
                legacyWorlds,
            )
        }
    }

    private fun isProfileSessionCurrent(): Boolean =
        profileSessionToken?.let(SharedFlowCentre::isCurrentSession) == true

    private suspend fun saveCache(user: UserData? = null, badges: List<UserBadge>? = null) {
        val migrationSucceeded = selfFavoriteWorldMigration.await()
        cacheMutex.withLock {
            val previous = user ?: cachedUserData ?: return
            val cachedUser = badges?.let { previous.copy(badges = it) } ?: previous
            cachedUserData = cachedUser
            userProfileCacheStore.save(
                ownerUserId = cacheOwnerUserId,
                userId = cachedUser.id,
                cache = UserProfileCache(
                    user = cachedUser,
                    groups = _userGroups.value,
                    mutualGroups = _mutualGroups.value,
                    createdWorlds = _createdWorlds.value,
                    createdWorldDetailRevisions = createdWorldDetailRevisions,
                    createdAvatars = _createdAvatars.value,
                    favoritedWorlds = profileFavoritedWorldsForCache(
                        userId = cachedUser.id,
                        cacheOwnerUserId = cacheOwnerUserId,
                        migrationSucceeded = migrationSucceeded,
                        favoritedWorldGroups = favoritedWorldGroups,
                    ),
                ),
            )
        }
    }

    fun refreshUser(userId: String, forceRefresh: Boolean = false) =
        viewModelScope.launch(Dispatchers.IO) {
            loadCoordinator.runLoads(
                forceRefresh = forceRefresh,
                loadUser = {
                    val responseResult = authService.reTryAuthCatching {
                        usersApi.fetchUserResponse(userId)
                    }
                    responseResult.exceptionOrNull()?.let { error -> handleError(error) }
                    val response = responseResult.getOrNull()
                    if (response != null) {
                        // 防止body序列化异常
                        val userResult = runCatching { response.body<UserData>() }
                        userResult.exceptionOrNull()?.let { error -> handleError(error) }
                        val user = userResult.getOrNull()
                        if (user != null) {
                            val profileDetails = authService.reTryAuthCatching {
                                if (user.id == cacheOwnerUserId) {
                                    profileAppearanceApi.get(user.id)
                                } else {
                                    profileAppearanceApi.getPublicProfile(user.id)
                                }
                            }.getOrNull()
                            val mergedUserData = user.mergePublicProfile(profileDetails)
                            val currentUser = if (mergedUserData.id == cacheOwnerUserId) {
                                authService.applyOwnProfileRefresh(mergedUserData, profileDetails)
                            } else {
                                null
                            }
                            val profile = if (currentUser != null) {
                                UserProfileVo(currentUser).copy(
                                    friendRequestStatus = mergedUserData.friendRequestStatus,
                                    note = mergedUserData.note,
                                ).withSelfIdentity()
                            } else {
                                UserProfileVo(mergedUserData).withSelfIdentity()
                            }
                            if (_userState.value != profile) {
                                _userState.value = profile
                                computeFriendLocation(profile.location)
                            }
                            syncProfileDecorations(profile)
                            saveCache(mergedUserData.mergeCurrentUserProfile(currentUser))
                        }
                        _userJson.value = response.bodyAsText().pretty()
                        user != null
                    } else {
                        false
                    }
                },
                loadGroups = { loadUserGroups(userId) },
            )
        }

    fun refreshPlayerBlockStatus(failureMessage: String? = null) {
        if (profileTargetUserId == cacheOwnerUserId) return
        val sessionToken = currentProfileSessionToken() ?: run {
            playerBlockStateMachine.invalidate()
            return
        }
        val operationId = playerBlockStateMachine.tryStartLoad() ?: return
        val targetUserId = profileTargetUserId
        viewModelScope.launch(Dispatchers.IO) {
            val response = authService.runSessionBoundCatching(sessionToken) {
                playerModerationCache.get(sessionToken, targetUserId).any { moderation ->
                    moderation.targetUserId == targetUserId &&
                        moderation.type == PlayerModerationType.Block.apiValue
                }
            }
            if (response == null || !SharedFlowCentre.isCurrentSession(response.sessionToken)) {
                playerBlockStateMachine.invalidate()
                return@launch
            }
            response.result.onSuccess { isBlocked ->
                playerBlockStateMachine.completeLoad(operationId, isBlocked)
            }.onFailure { error ->
                if (playerBlockStateMachine.failLoad(operationId)) {
                    failureMessage?.let { handleActionError(error, it) }
                }
            }
        }
    }

    suspend fun setPlayerBlocked(
        blocked: Boolean,
        successMessage: String,
        failureMessage: String,
    ): Boolean = viewModelScope.async(Dispatchers.IO) {
        if (profileTargetUserId == cacheOwnerUserId) return@async false
        val sessionToken = currentProfileSessionToken() ?: run {
            playerBlockStateMachine.invalidate()
            return@async false
        }
        val operationId = playerBlockStateMachine.tryStartUpdate(blocked) ?: return@async false
        val targetUserId = profileTargetUserId
        val response = authService.runSessionBoundCatching(sessionToken) {
            playerModerationCache.invalidate(sessionToken, targetUserId)
            if (blocked) usersApi.blockUser(targetUserId) else usersApi.unblockUser(targetUserId)
        }
        if (response == null || !SharedFlowCentre.isCurrentSession(response.sessionToken)) {
            playerBlockStateMachine.invalidate()
            return@async false
        }
        val error = response.result.exceptionOrNull()
        if (error != null) {
            if (playerBlockStateMachine.failUpdate(operationId)) {
                handleActionError(error, failureMessage)
            }
            return@async false
        }
        if (!playerBlockStateMachine.completeUpdate(operationId)) return@async false
        SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
        true
    }.await()

    fun refreshPlayerInteractionStatus(failureMessage: String? = null) {
        if (profileTargetUserId == cacheOwnerUserId) return
        val targetUserId = profileTargetUserId
        viewModelScope.launch(Dispatchers.IO) {
            var result = playerInteractionController.refresh(targetUserId)
            if (result is PlayerInteractionRequestResult.Stale && result.canReload) {
                result = playerInteractionController.refresh(targetUserId)
            }
            if (result is PlayerInteractionRequestResult.Failed && failureMessage != null) {
                handleActionError(result.error, failureMessage)
            }
        }
    }

    internal suspend fun setPlayerInteractionOverride(
        override: PlayerInteractionOverride,
        successMessage: String,
        failureMessage: String,
    ): Boolean = viewModelScope.async(Dispatchers.IO) {
        if (profileTargetUserId == cacheOwnerUserId) return@async false
        val targetUserId = profileTargetUserId
        when (val result = playerInteractionController.setOverride(targetUserId, override)) {
            PlayerInteractionRequestResult.Succeeded -> {
                SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
                true
            }
            is PlayerInteractionRequestResult.Failed -> {
                handleActionError(result.error, failureMessage)
                false
            }
            is PlayerInteractionRequestResult.Stale -> {
                if (result.canReload) playerInteractionController.refresh(targetUserId)
                false
            }
            PlayerInteractionRequestResult.Ignored -> false
        }
    }.await()

    private fun currentProfileSessionToken(): AccountSessionToken? =
        SharedFlowCentre.currentSession.value
            ?.takeIf { it.account.userId == cacheOwnerUserId }
            ?.token

    private suspend fun handleActionError(error: Throwable, message: String) {
        logger.error(error.message.toString())
        SharedFlowCentre.toastText.emit(ToastText.Error(message))
    }

    fun updateBoopPrivacy(
        isEnabled: Boolean,
        successMessage: String,
        failureMessage: String,
    ) {
        if (!userState.isSelf) return
        viewModelScope.launch(Dispatchers.IO) {
            when (val result = boopPrivacyService.update(isEnabled)) {
                is BoopPrivacyUpdateResult.Updated -> {
                    SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
                }
                is BoopPrivacyUpdateResult.Failed -> {
                    logger.error(result.error.message.toString())
                    SharedFlowCentre.toastText.emit(ToastText.Error(failureMessage))
                }
                BoopPrivacyUpdateResult.InFlight,
                BoopPrivacyUpdateResult.SessionChanged,
                BoopPrivacyUpdateResult.Unavailable,
                BoopPrivacyUpdateResult.Unchanged -> Unit
            }
        }
    }

    fun retryAvatarCopyingPrivacyLoad() {
        val sessionToken = SharedFlowCentre.currentSession.value?.token
            ?.takeIf { it.userId == cacheOwnerUserId }
            ?: return
        loadAvatarCopyingPrivacy(sessionToken)
    }

    private fun loadAvatarCopyingPrivacy(sessionToken: AccountSessionToken) {
        val request = avatarCopyingPrivacyStateMachine.tryStartLoad(sessionToken.userId) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val response = authService.runSessionBoundCatching(sessionToken) {
                authService.currentUser()
            }
            if (response == null) {
                avatarCopyingPrivacyStateMachine.abandon(request)
                return@launch
            }
            if (!SharedFlowCentre.isCurrentSession(response.sessionToken)) {
                avatarCopyingPrivacyStateMachine.abandon(request)
                return@launch
            }
            response.result
                .mapCatching { currentUser ->
                    check(currentUser.id == response.sessionToken.userId) {
                        "Current user response did not match the authenticated account"
                    }
                    currentUser.allowAvatarCopying
                }
                .fold(
                    onSuccess = { isAllowed ->
                        avatarCopyingPrivacyStateMachine.completeLoad(request, isAllowed)
                    },
                    onFailure = { error ->
                        if (avatarCopyingPrivacyStateMachine.failLoad(request)) {
                            handleError(error)
                        }
                    },
                )
        }
    }

    fun updateAvatarCopyingPrivacy(
        isAllowed: Boolean,
        successMessage: String,
    ) {
        val sessionToken = SharedFlowCentre.currentSession.value?.token
            ?.takeIf { it.userId == cacheOwnerUserId }
            ?: return
        val request = avatarCopyingPrivacyStateMachine.tryStartUpdate(
            userId = sessionToken.userId,
            requestedValue = isAllowed,
        ) ?: return

        viewModelScope.launch(Dispatchers.IO) {
            val response = authService.runSessionBoundCatching(sessionToken) {
                usersApi.updateUserInfo(
                    userId = sessionToken.userId,
                    updateUserInfoData = UpdateUserInfoData(
                        allowAvatarCopying = isAllowed,
                    ),
                )
            }
            if (response == null || !SharedFlowCentre.isCurrentSession(response.sessionToken)) {
                avatarCopyingPrivacyStateMachine.abandon(request)
                return@launch
            }
            val updateResult = response.result.mapCatching { updatedUser ->
                check(updatedUser.id == response.sessionToken.userId) {
                    "Profile update returned a different user"
                }
                check(updatedUser.allowAvatarCopying == isAllowed) {
                    "Profile update did not apply the requested privacy value"
                }
                updatedUser.allowAvatarCopying
            }
            updateResult.exceptionOrNull()?.let { error ->
                if (avatarCopyingPrivacyStateMachine.failUpdate(request)) {
                    handleError(error)
                }
                return@launch
            }
            val acceptedValue = updateResult.getOrThrow()
            if (!authService.applyAvatarCopyingUpdate(
                    sessionToken = response.sessionToken,
                    allowAvatarCopying = acceptedValue,
                )
            ) {
                avatarCopyingPrivacyStateMachine.abandon(request)
                return@launch
            }
            if (avatarCopyingPrivacyStateMachine.completeUpdate(request, acceptedValue)) {
                SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
            }
        }
    }

    internal fun loadEditableProfileBadges() {
        val sessionToken = currentProfileSessionToken()?.takeIf { it.userId == profileTargetUserId }
        if (badgeLoadJob?.isActive == true || profileUpdateState.value.isSaving) return
        _editableProfileBadges.value = null
        badgeLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val response = sessionToken?.let { token ->
                authService.runSessionBoundCatching(token) {
                    val profile = profileAppearanceApi.get(token.userId, withGroupsAndWorlds = false)
                    check(profile.id == token.userId) { "Badge list returned for a different user" }
                    profile.badges.orEmpty().filter { it.badgeId.isNotBlank() }.distinctBy(UserBadge::badgeId)
                }
            }
            _editableProfileBadges.value = response
                ?.takeIf { SharedFlowCentre.isCurrentSession(it.sessionToken) }
                ?.result
                ?: Result.failure(IllegalStateException("Badge list session is unavailable"))
        }
    }

    internal fun updateProfileBadges(
        selectedIds: Set<String>,
        successMessage: String,
        failureMessage: String,
    ) {
        val sessionToken = currentProfileSessionToken()
            ?.takeIf { it.userId == profileTargetUserId } ?: return
        val initialBadges = _editableProfileBadges.value?.getOrNull() ?: return
        if (!profileUpdateStateMachine.tryStart()) return

        viewModelScope.launch(Dispatchers.IO) {
            var completed = false
            try {
                var confirmedBadges = initialBadges
                val response = authService.runSessionBoundCatching(sessionToken) {
                    for (change in planBadgeShowcaseChanges(confirmedBadges, selectedIds)) {
                        usersApi.updateBadgeShowcase(sessionToken.userId, change.badgeId, change.showcased)
                        confirmedBadges = confirmedBadges.map { if (it.badgeId == change.badgeId) change else it }
                    }
                } ?: return@launch
                if (!SharedFlowCentre.isCurrentSession(response.sessionToken)) return@launch

                val currentUser = authService.applyProfileUpdate(
                    sessionToken = response.sessionToken,
                    profile = ProfileAppearanceData(id = response.sessionToken.userId, badges = confirmedBadges),
                    user = null,
                ) ?: return@launch
                val savedProfile = UserProfileVo(currentUser).withSelfIdentity()
                _userState.value = savedProfile
                _editableProfileBadges.value = Result.success(confirmedBadges)

                if (confirmedBadges != initialBadges) {
                    try {
                        saveCache(badges = confirmedBadges)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (cacheError: Exception) {
                        logger.error("BadgeShowcaseCache: ${cacheError.message.orEmpty()}")
                    }
                }
                val error = response.result.exceptionOrNull()
                if (error == null) {
                    profileUpdateStateMachine.complete(savedProfile)
                    completed = true
                    SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
                } else {
                    handleActionError(error, failureMessage)
                }
            } finally {
                if (!completed) profileUpdateStateMachine.fail()
            }
        }
    }

    internal fun loadEditableProfileCosmetics(forceReload: Boolean = false) {
        if (!forceReload && _editableProfileCosmetics.value?.isSuccess == true) return
        if (cosmeticLoadJob?.isActive == true || profileUpdateState.value.isSaving) return
        val sessionToken = currentProfileSessionToken()?.takeIf { it.userId == profileTargetUserId }
        val api = inventoryApi
        _editableProfileCosmetics.value = null
        cosmeticLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val response = if (sessionToken != null && api != null) {
                authService.runSessionBoundCatching(sessionToken) {
                    coroutineScope {
                        val iconFramesDeferred = async {
                            fetchOwnedCosmeticItems(api, ProfileCosmeticCategory.IconFrame)
                        }
                        val profileEffectsDeferred = async {
                            fetchOwnedCosmeticItems(api, ProfileCosmeticCategory.ProfileEffect)
                        }
                        val nameplateEffectsDeferred = async {
                            fetchOwnedCosmeticItems(api, ProfileCosmeticCategory.NameplateEffect)
                        }
                        val globalItemsDeferred = async {
                            try {
                                api.getGlobalInventory()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                        val globalItems = globalItemsDeferred.await()
                        EditableProfileCosmetics(
                            iconFrames = toProfileCosmeticOptions(
                                ownedItems = iconFramesDeferred.await(),
                                globalItems = globalItems,
                                category = ProfileCosmeticCategory.IconFrame,
                            ),
                            profileEffects = toProfileCosmeticOptions(
                                ownedItems = profileEffectsDeferred.await(),
                                globalItems = globalItems,
                                category = ProfileCosmeticCategory.ProfileEffect,
                            ),
                            nameplateEffects = toProfileCosmeticOptions(
                                ownedItems = nameplateEffectsDeferred.await(),
                                globalItems = globalItems,
                                category = ProfileCosmeticCategory.NameplateEffect,
                            ),
                        )
                    }
                }
            } else {
                null
            }
            _editableProfileCosmetics.value = response
                ?.takeIf { SharedFlowCentre.isCurrentSession(it.sessionToken) }
                ?.result
                ?: Result.failure(IllegalStateException("Cosmetics inventory session is unavailable"))
        }
    }

    private suspend fun fetchOwnedCosmeticItems(
        api: InventoryApi,
        category: ProfileCosmeticCategory,
    ): List<InventoryItemData> = buildList {
        var offset = 0
        repeat(MAX_COSMETIC_INVENTORY_PAGES) {
            val page = api.getCosmeticInventory(
                cosmeticType = category.apiType,
                n = COSMETIC_INVENTORY_PAGE_SIZE,
                offset = offset,
            )
            addAll(page.data)
            if (page.data.isEmpty()) return@buildList
            offset += page.data.size
            val totalCount = page.totalCount
            if (totalCount != null && offset >= totalCount) return@buildList
            if (totalCount == null && page.data.size < COSMETIC_INVENTORY_PAGE_SIZE) return@buildList
        }
    }

    fun updateUserProfile(
        bio: String? = null,
        bioLinks: List<String>? = null,
        status: UserStatus? = null,
        statusDescription: String? = null,
        pronouns: String? = null,
        languages: List<String>? = null,
        iconFrame: String? = null,
        profileEffect: String? = null,
        nameplateEffect: String? = null,
        successMessage: String,
        failureMessage: String,
    ) {
        val sessionToken = currentProfileSessionToken()
            ?.takeIf { it.userId == userState.id } ?: return
        val hasProfileUpdate = bio != null || bioLinks != null || languages != null ||
            iconFrame != null || profileEffect != null || nameplateEffect != null
        val hasUserUpdate = status != null || statusDescription != null || pronouns != null
        if (!hasProfileUpdate && !hasUserUpdate) return
        if (!profileUpdateStateMachine.tryStart()) return

        viewModelScope.launch(Dispatchers.IO) {
            var completed = false
            try {
                val response = authService.runSessionBoundCatching(sessionToken) {
                    val profile = if (hasProfileUpdate) {
                        profileAppearanceApi.update(
                            userId = sessionToken.userId,
                            data = UpdateProfileData(
                                bio = bio,
                                bioLinks = bioLinks?.take(MAX_PROFILE_BIO_LINKS),
                                languages = languages,
                                iconFrame = iconFrame,
                                profileEffect = profileEffect,
                                nameplateEffect = nameplateEffect,
                            ),
                        )
                    } else null
                    val user = if (hasUserUpdate) {
                        usersApi.updateUserInfo(
                            userId = sessionToken.userId,
                            updateUserInfoData = UpdateUserInfoData(
                                status = status,
                                statusDescription = statusDescription,
                                pronouns = pronouns,
                            ),
                        ).also { updated ->
                            check(updated.id == sessionToken.userId) {
                                "Profile update returned a different user"
                            }
                            check(status == null || updated.status == status) {
                                "Profile update did not apply the requested status"
                            }
                            check(statusDescription == null || updated.statusDescription == statusDescription) {
                                "Profile update did not apply the requested status description"
                            }
                            check(pronouns == null || updated.pronouns == pronouns) {
                                "Profile update did not apply the requested pronouns"
                            }
                        }
                    } else null
                    profile to user
                } ?: return@launch
                if (!SharedFlowCentre.isCurrentSession(response.sessionToken)) return@launch
                val result = response.result
                result.exceptionOrNull()?.let { error ->
                    handleActionError(error, failureMessage)
                    return@launch
                }
                val (profile, user) = result.getOrThrow()
                val currentUser = authService.applyProfileUpdate(response.sessionToken, profile, user)
                    ?: return@launch
                val savedProfile = UserProfileVo(currentUser).withSelfIdentity()
                _userState.value = savedProfile
                if (iconFrame != null || profileEffect != null) {
                    syncProfileDecorations(savedProfile)
                }
                completed = true
                profileUpdateStateMachine.complete(savedProfile)
                SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
                refreshUser(sessionToken.userId, forceRefresh = true)
            } finally {
                if (!completed) profileUpdateStateMachine.fail()
            }
        }
    }

    suspend fun sendFriendRequest(userId: String, message: String): Boolean =
        friendAction(message) {
            friendService.sendFriendRequest(userId)
        }

    fun setPlayerChatboxModerationTarget(userId: String) {
        playerChatboxModerationController.setTargetUserId(userId)
    }

    fun retryPlayerChatboxModeration() {
        playerChatboxModerationController.retry()
    }

    fun togglePlayerChatboxModeration(
        mutedMessage: String,
        unmutedMessage: String,
        failureMessage: String,
    ) {
        playerChatboxModerationController.toggle(
            onSuccess = { isMuted ->
                SharedFlowCentre.toastText.emit(
                    ToastText.Success(if (isMuted) mutedMessage else unmutedMessage),
                )
            },
            onFailure = { error ->
                logger.error(error.message.orEmpty())
                SharedFlowCentre.toastText.emit(ToastText.Error(failureMessage))
            },
        )
    }

    fun setPlayerVoiceModerationTarget(userId: String) {
        playerVoiceModerationController.setTargetUserId(userId)
    }

    fun retryPlayerVoiceModeration() {
        playerVoiceModerationController.retry()
    }

    fun togglePlayerVoiceModeration(
        mutedMessage: String,
        unmutedMessage: String,
        failureMessage: String,
    ) {
        playerVoiceModerationController.toggle(
            onSuccess = { isMuted ->
                SharedFlowCentre.toastText.emit(
                    ToastText.Success(if (isMuted) mutedMessage else unmutedMessage),
                )
            },
            onFailure = { error ->
                logger.error(error.message.orEmpty())
                SharedFlowCentre.toastText.emit(ToastText.Error(failureMessage))
            },
        )
    }

    suspend fun deleteFriendRequest(userId: String, message: String): Boolean = friendAction(message) {
        friendService.deleteFriendRequest(userId)
    }

    suspend fun unfriend(userId: String, message: String): Boolean = friendAction(message) {
        friendService.unfriend(userId)
    }

    suspend fun acceptFriendRequest(userId: String, message: String) = friendAction(message) {
        // 看看要不要加载大于 100 条的通知
        // 先看没有hidden的, 如果没有再看hidden的 TODO:是不是要单独抽成一个独立方法
        return@friendAction authService.reTryAuthCatching {
            (notificationApi.fetchNotificationsV2(
                type = NotificationType.FriendRequest.value,
            ).firstOrNull { it.senderUserId == userId }
                ?: notificationApi.fetchNotificationsV2(
                    type = NotificationType.FriendRequest.value,
                    hidden = true
                ).firstOrNull { it.senderUserId == userId })
                ?.let {
                    notificationApi.acceptFriendRequest(it.id).isSuccess
                } ?: error("Not found notification")
        }
    }

    private suspend fun friendAction(message: String, action: suspend () -> Result<*>): Boolean =
        viewModelScope.async(Dispatchers.IO) {
            action()
                .onFailure {
                    handleError(it)
                }.onSuccess {
                    SharedFlowCentre.toastText.emit(ToastText.Success(message))
                    runCatching { _userState.value.id.also { refreshUser(it, forceRefresh = true) } }
                        .onFailure { handleError(it) }
                }.isSuccess
        }.await()

    private suspend fun handleError(it: Throwable) {
        logger.error(it.message.toString())
        SharedFlowCentre.toastText.emit(ToastText.Error(it.message.toString()))
    }

    private suspend fun loadUserGroups(userId: String): Boolean {
        val groupsResult = authService.reTryAuthCatching {
            usersApi.getUserGroups(userId)
        }
        val groups = groupsResult.getOrNull()
        if (groups == null) {
            groupsResult.exceptionOrNull()?.let { handleError(it) }
            return false
        }

        val representedResult = authService.reTryAuthCatching {
            usersApi.getRepresentedGroup(userId)
        }
        representedResult.exceptionOrNull()?.let {
            logger.error("Loading represented group failed: ${it.message}")
        }

        val mergedGroups = applyCurrentRepresentationState(prioritizeRepresentedGroup(
            groups = groups,
            representedGroup = representedResult.getOrNull(),
        ))
        val visibleGroups = visibleUserGroups(mergedGroups, userState.isSelf)
        val mutual = mergedGroups.filter { it.mutualGroup }
        if (_userGroups.value != visibleGroups) _userGroups.value = visibleGroups
        if (_mutualGroups.value != mutual) _mutualGroups.value = mutual
        saveCache()
        return true
    }

    /**
     * 加载用户创建的世界列表
     * 先用搜索API快速展示卡片，再懒加载description
     */
    fun loadCreatedWorlds(userId: String) {
        if (_isLoadingWorlds.value) return
        _isLoadingWorlds.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                profileCacheRestored.await()
                val isSelf = userState.isSelf
                val allWorlds = mutableListOf<WorldData>()
                worldsApi.userWorldsFlow(
                    user = if (isSelf) "me" else null,
                    userId = if (isSelf) null else userId,
                    sort = "updated",
                    order = "descending",
                    releaseStatus = if (isSelf) "all" else "public",
                    n = 100,
                ).collect { worldList ->
                    allWorlds.addAll(worldList)
                }
                val refreshPlan = planCreatedWorldRefresh(
                    summaries = allWorlds,
                    cachedWorlds = _createdWorlds.value,
                    cachedDetailRevisions = createdWorldDetailRevisions,
                )
                if (_createdWorlds.value != refreshPlan.worlds) {
                    _createdWorlds.value = refreshPlan.worlds
                }
                _isLoadingWorlds.value = false

                val result = if (refreshPlan.worldIdsToRefresh.isNotEmpty()) {
                    mergeCreatedWorldDetails(
                        plan = refreshPlan,
                        refreshedWorlds = worldsApi.fetchWorldsByIds(refreshPlan.worldIdsToRefresh),
                    )
                } else {
                    CreatedWorldRefreshResult(
                        worlds = refreshPlan.worlds,
                        detailRevisions = refreshPlan.detailRevisions,
                    )
                }
                if (_createdWorlds.value != result.worlds) _createdWorlds.value = result.worlds
                createdWorldDetailRevisions = result.detailRevisions
                saveCache()
            } catch (e: Exception) {
                handleError(e)
                _isLoadingWorlds.value = false
            }
        }
    }

    /**
     * 加载用户创建的模型列表
     * 注意：VRChat API 仅支持 user=me 查询自己的模型，不支持查询他人模型
     */
    fun loadCreatedAvatars() {
        if (_isLoadingAvatars.value) return
        if (!userState.isSelf) return
        _isLoadingAvatars.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allAvatars = mutableListOf<AvatarData>()
                avatarsApi.avatarsFlow(
                    user = "me",
                    sort = "updated",
                    order = "descending",
                    releaseStatus = "all",
                    n = 50,
                ).collect { avatarList ->
                    allAvatars.addAll(avatarList)
                    val avatars = allAvatars.toList()
                    if (_createdAvatars.value != avatars) _createdAvatars.value = avatars
                }
                saveCache()
            } catch (e: Exception) {
                handleError(e)
            }
            _isLoadingAvatars.value = false
        }
    }

    /**
     * 加载用户收藏的世界列表（按分组并行获取）
     */
    fun loadFavoritedWorlds(userId: String) {
        if (_isLoadingFavoritedWorlds.value) return
        _isLoadingFavoritedWorlds.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                cacheRestoreCompleted.await()
                val groups = authService.reTryAuthCatching {
                    favoriteApi.getFavoriteGroupsByType(
                        favoriteType = FavoriteType.World,
                        ownerId = userId,
                        n = 100
                    )
                }.getOrNull() ?: run {
                    return@launch
                }

                val deferreds = groups.map { group ->
                    async {
                        FavoritedWorldGroupLoad(
                            groupKey = group.name,
                            displayName = group.displayName,
                            result = authService.reTryAuthCatching {
                                worldsApi.getFavoritedWorlds(
                                    ownerId = userId,
                                    userId = userId,
                                    tag = group.name,
                                    n = 100
                                )
                            },
                        )
                    }
                }
                val mergedGroups = mergeFavoritedWorldGroups(
                    cachedGroups = favoritedWorldGroups,
                    loads = deferreds.map { it.await() },
                )
                setFavoritedWorldGroups(mergedGroups)
                if (userId == cacheOwnerUserId && isProfileSessionCurrent()) {
                    accountCacheManager.saveFavoriteWorldsIfCurrent(
                        favoriteCacheWriteToken,
                        mergedGroups,
                    )
                }
                saveCache()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                handleError(error)
            } finally {
                _isLoadingFavoritedWorlds.value = false
            }
        }
    }

    private fun setFavoritedWorldGroups(groups: List<FavoritedWorldGroup>) {
        favoritedWorldGroups = groups
        val worlds = groups.map { it.name to it.worlds }
        if (_favoritedWorlds.value != worlds) _favoritedWorlds.value = worlds
    }

    fun saveUserNote(note: String, successMessage: String) {
        viewModelScope.launch(Dispatchers.IO) {
            authService.reTryAuthCatching {
                usersApi.saveUserNote(userState.id, note)
            }.onFailure {
                handleError(it)
            }.onSuccess {
                _userState.value = _userState.value.copy(note = note)
                SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
            }
        }
    }

    suspend fun boop(
        userId: String,
        payload: BoopPayload,
        successMessage: String,
        cooldownMessage: String,
        disabledMessage: String,
    ): BoopResult = when (val result = boopService.send(userId, payload)) {
        BoopResult.Sent -> result.also {
            SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
        }
        BoopResult.Cooldown -> result.also {
            SharedFlowCentre.toastText.emit(ToastText.Info(cooldownMessage))
        }
        BoopResult.Disabled -> result.also {
            SharedFlowCentre.toastText.emit(ToastText.Error(disabledMessage))
        }
        is BoopResult.Failed -> result.also { handleError(it.error) }
        BoopResult.InFlight, BoopResult.SessionChanged -> result
    }

    fun openInviteMessageSelection(
        action: InviteMessageAction,
        targetUserId: String,
        targetDisplayName: String,
    ) {
        if (_inviteMessageSelection.value?.sendingSlot != null) return
        val generation = ++inviteMessageSelectionGeneration
        _inviteMessageSelection.value = InviteMessageSelectionState(
            action = action,
            targetUserId = targetUserId,
            targetDisplayName = targetDisplayName,
        )
        loadInviteMessages(generation, action, targetUserId)
    }

    fun retryInviteMessageSelection() {
        val selection = _inviteMessageSelection.value ?: return
        if (selection.isLoading || selection.sendingSlot != null) return
        val generation = ++inviteMessageSelectionGeneration
        _inviteMessageSelection.value = selection.copy(
            messages = emptyList(),
            isLoading = true,
            loadFailed = false,
        )
        loadInviteMessages(generation, selection.action, selection.targetUserId)
    }

    fun dismissInviteMessageSelection() {
        clearInviteMessageSelection(force = false)
    }

    fun sendInviteMessage(
        slot: Int,
        successMessage: String,
        notInInstanceMessage: String,
    ) {
        val selection = _inviteMessageSelection.value ?: return
        if (selection.isLoading || selection.loadFailed || selection.sendingSlot != null) return
        if (selection.messages.none { it.slot == slot }) return
        val generation = inviteMessageSelectionGeneration
        _inviteMessageSelection.value = selection.copy(sendingSlot = slot)
        viewModelScope.launch {
            when (
                val result = inviteMessageActionService.send(
                    targetUserId = selection.targetUserId,
                    action = selection.action,
                    slot = slot,
                )
            ) {
                is InviteMessageSendResult.Sent -> {
                    if (generation != inviteMessageSelectionGeneration ||
                        !SharedFlowCentre.isCurrentSession(result.sessionToken)
                    ) {
                        return@launch
                    }
                    clearInviteMessageSelection(force = true)
                    SharedFlowCentre.toastText.emit(ToastText.Success(successMessage))
                }

                is InviteMessageSendResult.Failed -> {
                    if (generation == inviteMessageSelectionGeneration &&
                        SharedFlowCentre.isCurrentSession(result.sessionToken)
                    ) {
                        _inviteMessageSelection.value = _inviteMessageSelection.value
                            ?.takeIf { it.targetUserId == selection.targetUserId && it.action == selection.action }
                            ?.copy(sendingSlot = null)
                        handleError(result.error)
                    }
                }

                is InviteMessageSendResult.NotInInstance -> {
                    if (generation == inviteMessageSelectionGeneration &&
                        SharedFlowCentre.isCurrentSession(result.sessionToken)
                    ) {
                        _inviteMessageSelection.value = _inviteMessageSelection.value?.copy(sendingSlot = null)
                        SharedFlowCentre.toastText.emit(ToastText.Error(notInInstanceMessage))
                    }
                }

                InviteMessageSendResult.InFlight -> {
                    if (generation == inviteMessageSelectionGeneration) {
                        _inviteMessageSelection.value = _inviteMessageSelection.value?.copy(sendingSlot = null)
                    }
                }

                InviteMessageSendResult.SessionChanged -> clearInviteMessageSelection(force = true)
            }
        }
    }

    internal fun beginImageInvite(userId: String): String? =
        imageInviteCoordinator.beginSelection(userId)

    internal fun isImageInviteSelectionPending(selectionSessionId: String): Boolean =
        imageInviteCoordinator.isSelectionPending(selectionSessionId)

    internal suspend fun finishImageInviteSelection(selectionSessionId: String) =
        imageInviteCoordinator.finishSelection(selectionSessionId)

    internal fun retryImageInvitePreparation() {
        viewModelScope.launch(Dispatchers.IO) {
            imageInviteCoordinator.retryPreparation()
        }
    }

    internal fun sendImageInvite() {
        viewModelScope.launch(Dispatchers.IO) {
            imageInviteCoordinator.send()
        }
    }

    internal fun dismissImageInvite() = imageInviteCoordinator.dismiss()
    private fun loadInviteMessages(
        generation: Long,
        action: InviteMessageAction,
        targetUserId: String,
    ) {
        viewModelScope.launch {
            when (val result = inviteMessageActionService.load(action)) {
                is InviteMessageLoadResult.Loaded -> {
                    if (generation != inviteMessageSelectionGeneration ||
                        !SharedFlowCentre.isCurrentSession(result.sessionToken)
                    ) {
                        return@launch
                    }
                    val current = _inviteMessageSelection.value
                        ?.takeIf { it.action == action && it.targetUserId == targetUserId }
                        ?: return@launch
                    _inviteMessageSelection.value = current.copy(
                        messages = result.messages
                            .sortedBy { it.slot },
                        isLoading = false,
                        loadFailed = false,
                    )
                }

                is InviteMessageLoadResult.Failed -> {
                    if (generation == inviteMessageSelectionGeneration &&
                        SharedFlowCentre.isCurrentSession(result.sessionToken)
                    ) {
                        logger.error(result.error.message.toString())
                        _inviteMessageSelection.value = _inviteMessageSelection.value
                            ?.takeIf { it.action == action && it.targetUserId == targetUserId }
                            ?.copy(isLoading = false, loadFailed = true)
                    }
                }

                InviteMessageLoadResult.SessionChanged -> clearInviteMessageSelection(force = true)
            }
        }
    }

    private fun clearInviteMessageSelection(force: Boolean) {
        if (!force && _inviteMessageSelection.value?.sendingSlot != null) return
        inviteMessageSelectionGeneration++
        _inviteMessageSelection.value = null
    }

    fun computeFriendLocation(location: String) {
        val type = LocationType.fromValue(location)
        // 防止从用户详情页跳到世界页再点进非好友主页时 friendLocation 不刷新(按理来说看不到非好友位置)
        if (type == LocationType.Offline) {
            _friendLocation.value = null
            return
        }
        if (location.isEmpty() || type != LocationType.Instance) {
            _friendLocation.value = null
            return
        }
        if (_friendLocation.value != null) {
            return
        }

        _friendLocation.value = resolveFriendLocation(
            userId = userState.id,
            location = location,
            locationsByUser = friendLocationPagerModel.friendLocationsByUser.value,
        )
    }

    /**
     * 获取房间实例的拥有者名称
     *
     * @param instance 房间实例
     * @param instantsVo 房间实例的视图对象
     */
    private suspend fun fetchAndSetOwner(
        ownerId: String?,
        instantsVo: HomeInstanceVo,
    ) {
        val ownerId = ownerId ?: return
        val fetchOwner: suspend (String) -> HomeInstanceVo.Owner =
            when (BlueprintType.fromValue(ownerId)) {
                BlueprintType.User -> {
                    {
                        val user = usersApi.fetchUser(ownerId)
                        HomeInstanceVo.Owner(
                            id = user.id,
                            displayName = user.displayName,
                            type = BlueprintType.User
                        )
                    }
                }

                BlueprintType.Group -> {
                    {
                        val group = groupsApi.fetchGroup(ownerId)
                        HomeInstanceVo.Owner(
                            id = group.id,
                            displayName = group.name,
                            type = BlueprintType.Group
                        )

                    }
                }

                else -> return
            }
        authService.reTryAuthCatching {
            fetchOwner(ownerId)
        }.onSuccess {
            instantsVo.owner = it
        }.onFailure {
            SharedFlowCentre.toastText.emit(ToastText.Error(it.message.toString()))
        }
    }
}

internal fun visibleUserGroups(
    groups: List<LimitedUserGroup>,
    isSelf: Boolean,
): List<LimitedUserGroup> = if (isSelf) groups else groups.filterNot { it.mutualGroup }

internal fun applyRepresentationChange(
    groups: List<LimitedUserGroup>,
    representedGroupId: String?,
): List<LimitedUserGroup> {
    val normalizedId = representedGroupId?.takeIf { it.isNotBlank() }
    val markedGroups = groups.map { group ->
        group.copy(isRepresenting = normalizedId != null && group.stableGroupId() == normalizedId)
    }
    val represented = markedGroups.firstOrNull { it.isRepresenting }
    return if (represented == null) markedGroups else prioritizeRepresentedGroup(markedGroups, represented)
}

internal fun prioritizeRepresentedGroup(
    groups: List<LimitedUserGroup>,
    representedGroup: LimitedUserGroup?,
): List<LimitedUserGroup> {
    val representedGroupId = representedGroup?.groupId?.takeIf { it.isNotBlank() }
        ?: groups.firstOrNull { it.isRepresenting }?.stableGroupId()
        ?: return groups
    val existing = groups.firstOrNull { it.stableGroupId() == representedGroupId }
    val prioritizedSource = existing ?: representedGroup ?: return groups
    val prioritized = prioritizedSource.copy(
        groupId = representedGroupId,
        isRepresenting = true,
    )
    return buildList {
        add(prioritized)
        groups
            .filterNot { it.stableGroupId() == representedGroupId }
            .map { group ->
                if (group.isRepresenting) group.copy(isRepresenting = false) else group
            }
            .forEach(::add)
    }
}

private fun LimitedUserGroup.stableGroupId(): String = groupId.ifBlank { id }

private fun UserProfileVo.toFriendData() =
    FriendData(
        bio = bio,
        bioLinks = bioLinks,
        currentAvatarImageUrl = currentAvatarImageUrl,
        currentAvatarTags = currentAvatarTags,
        currentAvatarThumbnailImageUrl = currentAvatarThumbnailImageUrl,
        developerType = developerType,
        displayName = displayName,
        friendKey = "",
        id = id,
        imageUrl = profileImageUrl,
        profileIconUrl = iconUrl,
        isFriend = isFriend,
        lastLogin = lastLogin,
        lastPlatform = lastPlatform,
        location = location,
        profilePicOverride = profilePicOverride,
        status = status,
        statusDescription = statusDescription,
        userIcon = userIcon,
        pronouns = pronouns,
    )

internal fun UserData.asCachedOffline(): UserData = copy(
    state = UserState.Offline,
    status = UserStatus.Offline,
    location = LocationType.Offline.value,
    instanceId = "",
    worldId = "",
    travelingToInstance = null,
    travelingToLocation = null,
    travelingToWorld = null,
)

internal fun UserProfileVo.withCurrentFriendPresence(friend: FriendData): UserProfileVo = copy(
    status = friend.status,
    statusDescription = friend.statusDescription,
    location = friend.location,
    lastLogin = friend.lastLogin.orEmpty(),
    lastPlatform = friend.lastPlatform,
)

/**
 * 用缓存回填页面资料：静态信息来自缓存，在线状态只能来自实时来源。
 *
 * 缓存里的在线状态是上次运行留下的历史值（[asCachedOffline] 会先抹成离线），
 * 直接发布就会把页面已有的实时状态压回离线，等网络结果到达后再跳回去。
 * 因此这里保留 [livePresence]（导航入参 / 当前账号 / 已到达的网络结果）的在线状态，
 * 好友快照 [currentFriend] 更新则继续覆盖它。
 */
internal fun mergeCachedProfile(
    cachedUser: UserData,
    livePresence: UserProfileVo,
    currentFriend: FriendData?,
): UserProfileVo {
    val restored = UserProfileVo(cachedUser.asCachedOffline()).copy(
        status = livePresence.status,
        statusDescription = livePresence.statusDescription,
        location = livePresence.location,
    )
    return currentFriend?.let(restored::withCurrentFriendPresence) ?: restored
}
