package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.core.telemetry.NoOpTelemetry
import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.core.telemetry.TelemetryEvents
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteGroupVisibility
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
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
            group.ownerId == ownerId && group.name == groupName && group.type == type.value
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
    val groupName: String,
    val ownerId: String,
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
    private var favoritesOwnerToken: AccountSessionToken? =
        SharedFlowCentre.currentSession.value?.token
    private val cacheMutex = Mutex()
    private val requestGenerations = mutableMapOf<FavoriteType, Long>()

    // 收藏限制信息缓存
    private var _favoriteLimits: FavoriteLimits? = null

    init {
        serviceScope.launch(Dispatchers.IO) {
            SharedFlowCentre.currentSession.collectLatest { session ->
                cacheMutex.withLock {
                    synchronizeFavoritesOwnerLocked(session?.token)
                    // 限制接口按账号加载，登出或切换账号后不能继续使用上一个账号的结果。
                    _favoriteLimits = null
                }
                if (session == null) return@collectLatest
                val limits = try {
                    favoriteApi.getFavoriteLimits()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // 收藏限制只是界面上的能力提示，未登录、网络不可用或会话过期时使用默认值；
                    // 不能让这个可选请求的 401 冒泡到应用启动协程。
                    logger?.warn("Unable to refresh favorite limits: ${error.message.orEmpty()}")
                    return@collectLatest
                }
                cacheMutex.withLock {
                    if (SharedFlowCentre.isCurrentSession(session.token)) {
                        _favoriteLimits = limits
                    }
                }
            }
        }
    }

    private fun synchronizeFavoritesOwnerLocked(nextToken: AccountSessionToken?) {
        if (favoritesOwnerToken == nextToken) return
        val nextUserId = nextToken?.userId
        if (favoritesOwnerUserId != nextUserId) favoritesByGroupCache.clear()
        favoritesOwnerUserId = nextUserId
        favoritesOwnerToken = nextToken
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
            FavoriteType.World -> limits.maxFavoriteGroups.world
            FavoriteType.Avatar -> limits.maxFavoriteGroups.avatar
            FavoriteType.Friend -> limits.maxFavoriteGroups.friend
        }
    }

    /**
     * 获取指定类型每组的最大收藏数量
     *
     * @param favoriteType 收藏类型
     * @return 该类型每组的最大收藏数量，如未加载限制信息则返回默认值100
     */
    fun getMaxFavoritesPerGroup(favoriteType: FavoriteType): Int {
        val limits = _favoriteLimits ?: return 100
        return when (favoriteType) {
            FavoriteType.World -> limits.maxFavoritesPerGroup.world
            FavoriteType.Avatar -> limits.maxFavoritesPerGroup.avatar
            FavoriteType.Friend -> limits.maxFavoritesPerGroup.friend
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
            val sessionToken = cacheMutex.withLock {
                val currentToken = SharedFlowCentre.currentSession.value?.token
                    ?: error("No authenticated session")
                synchronizeFavoritesOwnerLocked(currentToken)
                requestGenerations[favoriteType] = (requestGenerations[favoriteType] ?: 0L) + 1L
                currentToken to requestGenerations.getValue(favoriteType)
            }
            val token = sessionToken.first
            val generation = sessionToken.second
            val newFavoritesMap = mutableMapOf<String, MutableList<FavoriteData>>()
            favoriteApi.fetchFavorite(favoriteType)
                .toCollection(mutableListOf())
                .flatten()
                .forEach { favoriteData ->
                    val tag = favoriteData.tags.firstOrNull() ?: return@forEach
                    newFavoritesMap.getOrPut(tag) { mutableListOf() }.add(favoriteData)
                }

            val remoteGroups = favoriteApi.getFavoriteGroupsByType(favoriteType)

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
                    favoritesByGroupCache.replace(
                        favoriteType,
                        remoteGroups.associateWith { newFavoritesMap[it.name] ?: listOf() } +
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


    /**
     * 添加收藏
     *
     * @param favoriteId 收藏目标ID
     * @param favoriteType 收藏类型
     * @param groupName 收藏组名
     */
    suspend fun addFavorite(
        favoriteId: String,
        favoriteType: FavoriteType,
        groupName: String,
    ): FavoriteData {
        val localName = localGroupName(favoriteType)
        val added = if (groupName == localName) {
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
            favoriteApi.addFavorite(
                favoriteId = favoriteId,
                favoriteType = favoriteType,
                tag = groupName
            )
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
        telemetry.logEvent(TelemetryEvents.FAVORITE_REMOVE, mapOf("content_type" to (type?.value ?: favorite.type)))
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
                group.type == favoriteType.value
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
        favoriteApi.clearFavoriteGroup(
            favoriteType = request.favoriteType,
            favoriteGroupName = request.groupName,
            userId = request.ownerId,
        )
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
                    it.type == favoriteType.value
            } ?: error("Favorite group is unavailable for the current account")
            FavoriteGroupUpdate(
                favoriteType = favoriteType,
                groupName = group.name,
                ownerId = sessionToken.userId,
                displayName = normalizedDisplayName,
                visibility = visibility,
            )
        }
    }

    internal suspend fun sendFavoriteGroupUpdate(update: FavoriteGroupUpdate) {
        favoriteApi.updateFavoriteGroup(
            favoriteType = update.favoriteType,
            favoriteGroupName = update.groupName,
            userId = update.ownerId,
            displayName = update.displayName,
            visibility = update.visibility,
        )
    }

    internal suspend fun commitFavoriteGroupUpdate(
        sessionToken: AccountSessionToken,
        update: FavoriteGroupUpdate,
    ): FavoriteGroupData {
        return cacheMutex.withLock {
            check(SharedFlowCentre.isCurrentSession(sessionToken) && update.ownerId == sessionToken.userId) {
                "Authenticated session changed while updating the favorite group"
            }
            // The auth flow can publish a renewed token before this service collector observes it.
            synchronizeFavoritesOwnerLocked(sessionToken)
            requestGenerations[update.favoriteType] =
                (requestGenerations[update.favoriteType] ?: 0L) + 1L
            favoritesByGroupCache.updateGroup(
                type = update.favoriteType,
                ownerId = sessionToken.userId,
                groupName = update.groupName,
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
