package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.core.telemetry.NoOpTelemetry
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.core.telemetry.TelemetryEvents
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteGroupVisibility
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.favorite.FavoriteApi
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteData
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteGroupData
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteLimits
import io.github.vrcmteam.vrcm.storage.FavoriteLocalDao
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.toCollection
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.logger.Logger

/** 额度和历史收藏可能在会员到期后保留，只有分组所属账号的当前会员身份允许写入。 */
internal fun FavoriteGroupData.canWrite(user: CurrentUserData?): Boolean =
    type != FavoriteType.VRC_PLUS_WORLD || (user != null && user.id == ownerId && user.isSupporter)

internal fun FavoriteGroupData.checkWritable(user: CurrentUserData?) {
    check(canWrite(user)) { "VRC+ is required to write to this group" }
}

internal class FavoriteGroupCache {
    private val flows = FavoriteType.entries.associateWith {
        MutableStateFlow<Map<FavoriteGroupData, List<FavoriteData>>>(emptyMap())
    }

    fun flow(type: FavoriteType): StateFlow<Map<FavoriteGroupData, List<FavoriteData>>> =
        flows.getValue(type)

    fun replace(type: FavoriteType, favorites: Map<FavoriteGroupData, List<FavoriteData>>) {
        flows.getValue(type).value = favorites
    }

    fun clearGroupMembers(
        type: FavoriteType,
        ownerId: String,
        groupName: String,
    ): Pair<FavoriteGroupData, List<FavoriteData>>? {
        val current = flow(type).value
        val target = current.entries.firstOrNull { (group, _) ->
            group.ownerId == ownerId && group.name == groupName && group.favoriteType == type
        } ?: return null
        replace(
            type,
            buildMap {
                current.forEach { (group, favorites) ->
                    put(group, if (group == target.key) emptyList() else favorites)
                }
            },
        )
        return target.key to target.value
    }

    fun removeFavorite(type: FavoriteType, favorite: FavoriteData): Boolean {
        var removed = false
        val updated = buildMap {
            flow(type).value.forEach { (group, favorites) ->
                val remaining = favorites.filterNot { current -> current.id == favorite.id }
                if (remaining.size != favorites.size) removed = true
                put(group, remaining)
            }
        }
        if (removed) replace(type, updated)
        return removed
    }

    fun applyEdit(type: FavoriteType, removed: FavoriteData?, added: FavoriteData?) {
        replace(type, flow(type).value.mapValues { (group, favorites) ->
            val remaining = favorites.filterNot { it.id == removed?.id || it.id == added?.id }
            if (added != null && group.name in added.tags) remaining + added else remaining
        })
    }

    fun updateGroup(
        type: FavoriteType,
        ownerId: String,
        groupName: String,
        transform: (FavoriteGroupData) -> FavoriteGroupData,
    ): FavoriteGroupData? {
        var updatedGroup: FavoriteGroupData? = null
        val updated = buildMap {
            flow(type).value.forEach { (group, favorites) ->
                val nextGroup = if (group.ownerId == ownerId && group.name == groupName) {
                    transform(group).also { updatedGroup = it }
                } else {
                    group
                }
                put(nextGroup, favorites)
            }
        }
        if (updatedGroup != null) replace(type, updated)
        return updatedGroup
    }

    fun clear() {
        flows.values.forEach { it.value = emptyMap() }
    }
}

internal data class FavoriteGroupClearRequest(
    val favoriteType: FavoriteType,
    val group: FavoriteGroupData,
    val favorites: List<FavoriteData>,
    val ownerId: String,
) {
    val groupName: String get() = group.name
}

internal data class FavoriteGroupClearCommit(
    val group: FavoriteGroupData,
    val removedFavorites: List<FavoriteData>,
)

internal data class FavoriteGroupUpdate(
    val favoriteType: FavoriteType,
    val group: FavoriteGroupData,
    val displayName: String,
    val visibility: FavoriteGroupVisibility,
)

/**
 * 收藏服务类
 *
 * 用于处理所有类型的收藏操作，包括世界、头像等
 */
class FavoriteService(
    private val favoriteApi: FavoriteApi,
    private val favoriteLocalDao: FavoriteLocalDao,
    private val logger: Logger? = null,
    private val telemetry: Telemetry = NoOpTelemetry,
) {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val favoritesByGroupCache = FavoriteGroupCache()
    private var favoritesOwnerUserId: String? = SharedFlowCentre.currentSession.value?.token?.userId
    private var favoritesOwnerToken: AccountSessionToken? = null
    private val cacheMutex = Mutex()
    private val requestGenerations = mutableMapOf<FavoriteType, Long>()

    // 收藏限制信息缓存
    private var _favoriteLimits: FavoriteLimits? = null
    private var limitsJob: Job? = null

    init {
        serviceScope.launch(Dispatchers.IO) {
            SharedFlowCentre.currentSession.collectLatest {
                cacheMutex.withLock {
                    synchronizeFavoritesOwnerLocked(SharedFlowCentre.currentSession.value?.token)
                }
            }
        }
    }

    private suspend fun loadFavoriteLimits(token: AccountSessionToken) {
        val limits = try {
            favoriteApi.getFavoriteLimits()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // 限制接口不可用时，仍展示分组接口返回的收藏夹。
            logger?.warn("Unable to refresh favorite limits: ${error.message.orEmpty()}")
            return
        }
        cacheMutex.withLock {
            if (SharedFlowCentre.isCurrentSession(token)) _favoriteLimits = limits
        }
    }

    private fun synchronizeFavoritesOwnerLocked(nextToken: AccountSessionToken?) {
        if (favoritesOwnerToken == nextToken) return
        val nextUserId = nextToken?.userId
        if (favoritesOwnerUserId != nextUserId) favoritesByGroupCache.clear()
        favoritesOwnerUserId = nextUserId
        favoritesOwnerToken = nextToken
        limitsJob?.cancel()
        _favoriteLimits = null
        limitsJob = nextToken?.let { token -> serviceScope.launch(Dispatchers.IO) { loadFavoriteLimits(token) } }
        FavoriteType.entries.forEach { type ->
            requestGenerations[type] = (requestGenerations[type] ?: 0L) + 1L
        }
    }

    fun favoritesByGroup(favoriteType: FavoriteType): StateFlow<Map<FavoriteGroupData, List<FavoriteData>>> =
        favoritesByGroupCache.flow(favoriteType)

    /**
     * 获取指定类型的收藏组最大数量
     *
     * @param favoriteType 收藏类型
     * @return 该类型的收藏组最大数量，如未加载限制信息则返回默认值1
     */
    fun getMaxFavoriteGroups(favoriteType: FavoriteType): Int {
        val limits = _favoriteLimits ?: return 1
        return when (favoriteType) {
            FavoriteType.World -> limits.maxFavoriteGroups.world + (limits.maxFavoriteGroups.vrcPlusWorld ?: 0)
            FavoriteType.Avatar -> limits.maxFavoriteGroups.avatar
            FavoriteType.Friend -> limits.maxFavoriteGroups.friend
        }
    }

    fun getMaxFavoritesPerGroup(group: FavoriteGroupData): Int {
        val limits = _favoriteLimits?.maxFavoritesPerGroup ?: return 100
        return when (group.type) {
            FavoriteType.VRC_PLUS_WORLD -> limits.vrcPlusWorld ?: limits.world
            FavoriteType.World.value -> limits.world
            FavoriteType.Avatar.value -> limits.avatar
            FavoriteType.Friend.value -> limits.friend
            else -> 100
        }
    }

    private fun localGroupName(favoriteType: FavoriteType): String = "__local_${favoriteType.value}__"

    private fun localGroupOf(favoriteType: FavoriteType): FavoriteGroupData = FavoriteGroupData(
        id = "local-${favoriteType.value}",
        ownerId = "local",
        type = favoriteType.value,
        visibility = "public",
        displayName = "local",
        name = localGroupName(favoriteType),
        ownerDisplayName = "",
        tags = emptyList()
    )

    private fun toLocalFavoriteId(favoriteType: FavoriteType, favoriteId: String): String =
        "local|${favoriteType.value}|$favoriteId"

    fun parseLocalFavoriteId(id: String): Triple<Boolean, FavoriteType?, String?> {
        if (!id.startsWith("local|")) return Triple(false, null, null)
        val parts = id.split('|')
        if (parts.size != 3) return Triple(false, null, null)
        val type = when (parts[1]) {
            FavoriteType.World.value -> FavoriteType.World
            FavoriteType.Avatar.value -> FavoriteType.Avatar
            FavoriteType.Friend.value -> FavoriteType.Friend
            else -> return Triple(false, null, null)
        }
        return Triple(true, type, parts[2])
    }

    suspend fun loadFavoriteByGroup(favoriteType: FavoriteType): Result<Unit> {
        val result = runCatching {
            val (token, generation, limits) = cacheMutex.withLock {
                val currentToken = SharedFlowCentre.currentSession.value?.token
                    ?: error("No authenticated session")
                synchronizeFavoritesOwnerLocked(currentToken)
                requestGenerations[favoriteType] = (requestGenerations[favoriteType] ?: 0L) + 1L
                Triple(currentToken, requestGenerations.getValue(favoriteType), limitsJob)
            }
            val newFavoritesMap = mutableMapOf<String, MutableList<FavoriteData>>()
            favoriteApi.fetchFavorite(favoriteType)
                .toCollection(mutableListOf())
                .flatten()
                .forEach { favoriteData ->
                    val tag = favoriteData.tags.firstOrNull() ?: return@forEach
                    newFavoritesMap.getOrPut(tag) { mutableListOf() }.add(favoriteData)
                }

            val remoteGroups = favoriteApi.getFavoriteGroupsByType(favoriteType)
            if (favoriteType == FavoriteType.World) limits?.join()

            val localGroup = localGroupOf(favoriteType)
            val localIds = favoriteLocalDao.load(favoriteType)
            val localFavorites = localIds.map { fid ->
                FavoriteData(
                    favoriteId = fid,
                    id = toLocalFavoriteId(favoriteType, fid),
                    tags = listOf(localGroup.name),
                    type = favoriteType.value
                )
            }

            cacheMutex.withLock {
                val currentToken = SharedFlowCentre.currentSession.value?.token
                if (currentToken == token && favoritesOwnerToken == token &&
                    requestGenerations[favoriteType] == generation
                ) {
                    val groups = if (favoriteType == FavoriteType.World) {
                        completeWorldGroups(remoteGroups, newFavoritesMap, token.userId)
                    } else remoteGroups
                    favoritesByGroupCache.replace(
                        favoriteType,
                        groups.associateWith { newFavoritesMap[it.name].orEmpty() } +
                            (localGroup to localFavorites),
                    )
                }
            }
        }
        result.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
        }
        return result
    }


    /** 会员到期后即使额度和分组元数据消失，仍需保留有收藏记录的额外组供移出。 */
    private fun completeWorldGroups(
        groups: List<FavoriteGroupData>,
        favorites: Map<String, List<FavoriteData>>,
        ownerId: String,
    ): List<FavoriteGroupData> {
        val count = _favoriteLimits?.maxFavoriteGroups?.vrcPlusWorld ?: 0
        val byName = groups.associateByTo(linkedMapOf()) { it.name }
        val plusNames = (1..count).mapTo(linkedSetOf()) { "vrcPlusWorlds$it" }
        favorites.forEach { (tag, records) ->
            if (records.any { it.type == FavoriteType.VRC_PLUS_WORLD }) plusNames += tag
        }
        for (name in plusNames) {
            byName.getOrPut(name) {
                FavoriteGroupData(
                    id = name,
                    ownerId = ownerId,
                    type = FavoriteType.VRC_PLUS_WORLD,
                    visibility = FavoriteGroupVisibility.Private.value,
                    displayName = "",
                    name = name,
                    ownerDisplayName = "",
                    tags = emptyList(),
                )
            }
        }
        return byName.values.sortedBy { it.type == FavoriteType.VRC_PLUS_WORLD }
    }

    suspend fun addFavorite(
        favoriteId: String,
        group: FavoriteGroupData,
        currentUser: CurrentUserData?,
    ): FavoriteData {
        group.checkWritable(currentUser)
        val favoriteType = requireNotNull(group.favoriteType)
        val localName = localGroupName(favoriteType)
        val added = if (group.name == localName) {
            val current = favoriteLocalDao.load(favoriteType)
            if (!current.contains(favoriteId)) {
                favoriteLocalDao.save(favoriteType, current + favoriteId)
            }
            FavoriteData(
                favoriteId = favoriteId,
                id = toLocalFavoriteId(favoriteType, favoriteId),
                tags = listOf(localName),
                type = favoriteType.value
            )
        } else {
            favoriteApi.addFavorite(favoriteId, group)
        }
        telemetry.logEvent(TelemetryEvents.FAVORITE_ADD, mapOf("content_type" to favoriteType.value))
        return added
    }


    /**
     * 移除收藏
     *
     * @param favorite 收藏数据；远端和本地删除均以收藏记录 ID 为准
     */
    suspend fun removeFavorite(
        favorite: FavoriteData,
    ) {
        val (isLocal, type, favoriteId) = parseLocalFavoriteId(favorite.id)
        if (isLocal && type != null && favoriteId != null) {
            val current = favoriteLocalDao.load(type)
            favoriteLocalDao.save(type, current.filterNot { it == favoriteId })
        } else {
            favoriteApi.deleteFavorite(favorite.id)
        }
        val contentType = type ?: FavoriteType.fromApiValue(favorite.type) ?: return
        telemetry.logEvent(TelemetryEvents.FAVORITE_REMOVE, mapOf("content_type" to contentType.value))
    }

    internal suspend fun commitFavoriteRemoval(
        sessionToken: AccountSessionToken,
        favoriteType: FavoriteType,
        favorite: FavoriteData,
    ): Boolean = cacheMutex.withLock {
        check(SharedFlowCentre.isCurrentSession(sessionToken)) {
            "Authenticated session changed while removing a favorite"
        }
        synchronizeFavoritesOwnerLocked(sessionToken)
        requestGenerations[favoriteType] = (requestGenerations[favoriteType] ?: 0L) + 1L
        favoritesByGroupCache.removeFavorite(favoriteType, favorite)
    }

    internal suspend fun commitFavoriteEdit(
        sessionToken: AccountSessionToken,
        favoriteType: FavoriteType,
        removed: FavoriteData?,
        added: FavoriteData?,
    ) = cacheMutex.withLock {
        if (!SharedFlowCentre.isCurrentSession(sessionToken)) return@withLock
        synchronizeFavoritesOwnerLocked(sessionToken)
        requestGenerations[favoriteType] = (requestGenerations[favoriteType] ?: 0L) + 1L
        favoritesByGroupCache.applyEdit(favoriteType, removed, added)
    }

    internal suspend fun prepareFavoriteGroupClear(
        sessionToken: AccountSessionToken,
        favoriteType: FavoriteType,
        groupName: String,
    ): FavoriteGroupClearRequest = cacheMutex.withLock {
        check(SharedFlowCentre.isCurrentSession(sessionToken)) {
            "Authenticated session changed before clearing the favorite group"
        }
        synchronizeFavoritesOwnerLocked(sessionToken)
        val target = favoritesByGroupCache.flow(favoriteType).value.entries.firstOrNull { (group, _) ->
            group.ownerId == sessionToken.userId &&
                group.ownerId != "local" &&
                group.name == groupName &&
                group.favoriteType == favoriteType
        } ?: error("Favorite group is unavailable for the current account")
        check(target.value.isNotEmpty()) { "Favorite group is already empty" }
        FavoriteGroupClearRequest(
            favoriteType = favoriteType,
            group = target.key,
            favorites = target.value,
            ownerId = sessionToken.userId,
        )
    }

    internal suspend fun sendFavoriteGroupClear(request: FavoriteGroupClearRequest) {
        favoriteApi.clearFavoriteGroup(request.group)
    }

    internal suspend fun commitFavoriteGroupClear(
        sessionToken: AccountSessionToken,
        request: FavoriteGroupClearRequest,
    ): FavoriteGroupClearCommit = cacheMutex.withLock {
        check(SharedFlowCentre.isCurrentSession(sessionToken) && request.ownerId == sessionToken.userId) {
            "Authenticated session changed while clearing the favorite group"
        }
        // Authentication can publish a renewed token before this collector observes it.
        synchronizeFavoritesOwnerLocked(sessionToken)
        requestGenerations[request.favoriteType] =
            (requestGenerations[request.favoriteType] ?: 0L) + 1L
        val (group, removedFavorites) = favoritesByGroupCache.clearGroupMembers(
            type = request.favoriteType,
            ownerId = request.ownerId,
            groupName = request.groupName,
        ) ?: (request.group to request.favorites)
        FavoriteGroupClearCommit(group, removedFavorites)
    }

    internal suspend fun prepareFavoriteGroupUpdate(
        sessionToken: AccountSessionToken,
        favoriteType: FavoriteType,
        groupName: String,
        displayName: String,
        visibility: FavoriteGroupVisibility,
    ): FavoriteGroupUpdate {
        val normalizedDisplayName = displayName.trim()
        require(normalizedDisplayName.isNotEmpty()) { "Favorite group display name cannot be blank" }

        return cacheMutex.withLock {
            check(SharedFlowCentre.isCurrentSession(sessionToken)) {
                "Authenticated session changed before updating the favorite group"
            }
            synchronizeFavoritesOwnerLocked(sessionToken)
            val group = favoritesByGroupCache.flow(favoriteType).value.keys.firstOrNull {
                it.ownerId == sessionToken.userId && it.name == groupName &&
                    it.favoriteType == favoriteType
            } ?: error("Favorite group is unavailable for the current account")
            FavoriteGroupUpdate(
                favoriteType = favoriteType,
                group = group,
                displayName = normalizedDisplayName,
                visibility = visibility,
            )
        }
    }

    internal suspend fun sendFavoriteGroupUpdate(update: FavoriteGroupUpdate) {
        favoriteApi.updateFavoriteGroup(
            group = update.group,
            displayName = update.displayName,
            visibility = update.visibility,
        )
    }

    internal suspend fun commitFavoriteGroupUpdate(
        sessionToken: AccountSessionToken,
        update: FavoriteGroupUpdate,
    ): FavoriteGroupData {
        return cacheMutex.withLock {
            check(SharedFlowCentre.isCurrentSession(sessionToken) && update.group.ownerId == sessionToken.userId) {
                "Authenticated session changed while updating the favorite group"
            }
            // The auth flow can publish a renewed token before this service collector observes it.
            synchronizeFavoritesOwnerLocked(sessionToken)
            requestGenerations[update.favoriteType] =
                (requestGenerations[update.favoriteType] ?: 0L) + 1L
            favoritesByGroupCache.updateGroup(
                type = update.favoriteType,
                ownerId = sessionToken.userId,
                groupName = update.group.name,
            ) { currentGroup ->
                currentGroup.copy(
                    displayName = update.displayName,
                    visibility = update.visibility.value,
                )
            } ?: error("Favorite group disappeared while the update was in progress")
        }
    }


    fun getFavoriteByFavoriteId(favoriteType: FavoriteType, favoriteId: String): FavoriteData? =
        favoritesByGroup(favoriteType).value.values.flatten().firstOrNull { it.favoriteId == favoriteId }

    internal fun dispose() {
        serviceScope.cancel()
    }
}
