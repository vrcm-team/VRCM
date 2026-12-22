package io.github.vrcmteam.vrcm.network.api.favorite

import io.github.vrcmteam.vrcm.core.extensions.fetchDataList
import io.github.vrcmteam.vrcm.network.api.attributes.*
import io.github.vrcmteam.vrcm.network.api.favorite.data.AddFavoriteRequest
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteData
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteGroupData
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteLimits
import io.github.vrcmteam.vrcm.network.api.favorite.data.UpdateFavoriteGroupRequest
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList

class FavoriteApi(private val client: HttpClient) {

    fun fetchFavorite(
        favoriteType: FavoriteType,
        offset: Int = 0,
        n: Int = if (favoriteType == FavoriteType.World) 100 else 50,
    ): Flow<List<FavoriteData>> = flow {
        fetchDataList(offset, n) { currentOffset, pageSize ->
            client.get(FAVORITES_API_PREFIX) {
                if (favoriteType != FavoriteType.World) parameter("type", favoriteType.value)
                parameter("offset", currentOffset)
                parameter("n", pageSize)
            }.checkSuccess<List<FavoriteData>>()
        }
    }.map { page ->
        // 世界收藏需要两种类型。先按原始响应分页，避免整页都是其他类型时提前结束。
        page.filter { FavoriteType.fromApiValue(it.type) == favoriteType }
    }
        
    /**
     * 添加收藏
     *
     * @param favoriteId 收藏目标ID，可以是世界ID、用户ID或头像ID
     * @param group 目标收藏组
     * @return 返回添加的收藏数据
     */
    suspend fun addFavorite(
        favoriteId: String,
        group: FavoriteGroupData,
    ): FavoriteData {
        val request = AddFavoriteRequest(
            type = group.type,
            favoriteId = favoriteId,
            tags = listOf(group.name)
        )
        
        return client.post(FAVORITES_API_PREFIX) {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.checkSuccess()
    }

    
    /**
     * 获取指定类型的收藏组列表
     *
     * @param favoriteType 收藏类型
     * @param n 返回的对象数量，默认50，最大100
     * @param offset 偏移量，从0开始
     * @param ownerId 获取指定用户的收藏组，留空表示获取当前用户的收藏组
     * @return 指定类型的收藏组列表
     */
    suspend fun getFavoriteGroupsByType(
        favoriteType: FavoriteType,
        n: Int = 50,
        offset: Int = 0,
        ownerId: String? = null
    ): List<FavoriteGroupData> {
        return flow {
            fetchDataList(offset, n.coerceIn(1, 100)) { currentOffset, pageSize ->
                client.get("$FAVORITE_API_PREFIX/groups") {
                    parameter("n", pageSize)
                    parameter("offset", currentOffset)
                    if (favoriteType != FavoriteType.World) parameter("type", favoriteType.value)
                    if (ownerId != null) parameter("ownerId", ownerId)
                }.checkSuccess<List<FavoriteGroupData>>()
            }
        }.toList().flatten().filter { it.favoriteType == favoriteType }
    }

    /**
     * 删除收藏
     *
     * @param favoriteId 收藏记录 ID（FavoriteData.id）
     */
    suspend fun deleteFavorite(favoriteId: String) {
        client.delete("$FAVORITES_API_PREFIX/$favoriteId").checkSuccess<Unit>()
    }

    /** Clears every favorite relationship in an owned official group without deleting the group. */
    suspend fun clearFavoriteGroup(group: FavoriteGroupData) {
        client.delete {
            url { path(FAVORITE_API_PREFIX, "group", group.type, group.name, group.ownerId) }
        }.checkSuccess { Unit }
    }

    /**
     * 获取收藏限制信息
     * 
     * @return 返回用户的收藏限制数据
     */
    suspend fun getFavoriteLimits(): FavoriteLimits {
        return client.get("$AUTH_API_PREFIX/$USER_API_PREFIX/$FAVORITE_LIMITS_API_SUFFIX").checkSuccess()
    }

    suspend fun updateFavoriteGroup(
        group: FavoriteGroupData,
        displayName: String,
        visibility: FavoriteGroupVisibility,
    ) {
        client.put {
            url { path(FAVORITE_API_PREFIX, "group", group.type, group.name, group.ownerId) }
            contentType(ContentType.Application.Json)
            setBody(UpdateFavoriteGroupRequest(displayName, visibility))
        }.checkSuccess { Unit }
    }

}
