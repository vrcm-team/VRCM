package io.github.vrcmteam.vrcm.storage

import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryData
import kotlinx.coroutines.CancellationException
import org.koin.core.logger.Logger

/** Stores the first server page for an account and inventory query. */
interface InventoryPageCacheStore {
    suspend fun load(userId: String, queryKey: String): InventoryData?

    suspend fun save(userId: String, queryKey: String, page: InventoryData)

    suspend fun clear(userId: String)

    suspend fun clearAll()
}

internal class RoomInventoryPageCacheStore(
    dao: CachedBlobDao,
    nowMillis: () -> Long,
    private val logger: Logger,
) : InventoryPageCacheStore {
    private val cache = JsonBlobCache(
        dao = dao,
        scope = CacheScopes.INVENTORY_FIRST_PAGE,
        serializer = InventoryData.serializer(),
        nowMillis = nowMillis,
        retained = 16,
    )

    override suspend fun load(userId: String, queryKey: String): InventoryData? = try {
        cache.load("$userId|$queryKey")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        logger.error("Could not read inventory cache: ${error.message}")
        null
    }

    override suspend fun save(userId: String, queryKey: String, page: InventoryData) {
        try {
            cache.save("$userId|$queryKey", page, groupKey = userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logger.error("Could not save inventory cache: ${error.message}")
        }
    }

    override suspend fun clear(userId: String) = cache.deleteGroup(userId)

    override suspend fun clearAll() = cache.clear()
}
