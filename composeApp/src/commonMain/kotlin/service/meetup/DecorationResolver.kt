package io.github.vrcmteam.vrcm.service.meetup

import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.inventory.data.InventoryTemplateData
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.github.vrcmteam.vrcm.presentation.screens.meetup.animation.AnimatedWebpDecoder
import io.github.vrcmteam.vrcm.storage.meetup.DecorationAssetType
import io.github.vrcmteam.vrcm.storage.meetup.DecorationTemplateCache
import io.github.vrcmteam.vrcm.storage.meetup.DecorationTemplateCacheDao
import io.github.vrcmteam.vrcm.storage.meetup.MeetupAssetRef
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.IOException

/** Rendering strategy selected for a resolved profile decoration. */
enum class DecorationRenderMode {
    Animated,
    Static,
    Unavailable,
}

/** A decoration asset and gradient ready for the meetup card renderer. */
data class ResolvedDecoration(
    val templateId: String,
    val mode: DecorationRenderMode,
    val asset: MeetupAssetRef?,
    val gradientStart: String,
    val gradientEnd: String,
    /** Animated 模式下运行期解码失败时可用的静态 base 兜底。 */
    val staticFallback: MeetupAssetRef? = null,
)

/** Supplies inventory template metadata without coupling the resolver to a network implementation. */
interface DecorationTemplateSource {
    suspend fun getTemplate(templateId: String): InventoryTemplateData
}

/**
 * Adapts VRChat's public cosmetics index and inventory template API to [DecorationTemplateSource].
 *
 * `GET inventory/template/{id}` can fail for cosmetics not owned by the signed-in account,
 * so other players' `iconFrame` / `profileEffect` templates are resolved from the public
 * `GET cosmetics/index/{type}` catalog first (cached in memory for the session), with
 * `inventory/template/{id}` retained as fallback.
 */
class InventoryDecorationTemplateSource(
    private val inventoryApi: InventoryApi,
) : DecorationTemplateSource {
    private val indexMutex = Mutex()
    private val indexedTemplates = mutableMapOf<String, InventoryTemplateData>()
    private val loadedCategories = mutableSetOf<String>()

    override suspend fun getTemplate(templateId: String): InventoryTemplateData {
        val normalizedId = templateId.trim()
        val indexed = lookupOrLoadCosmeticsIndex(normalizedId)
        if (indexed != null) return indexed
        return inventoryApi.getTemplate(normalizedId)
    }

    private suspend fun lookupOrLoadCosmeticsIndex(templateId: String): InventoryTemplateData? =
        indexMutex.withLock {
            indexedTemplates[templateId]?.let { return it }
            for (category in COSMETIC_INDEX_CATEGORIES) {
                if (category in loadedCategories) continue
                val entries = try {
                    inventoryApi.getCosmeticsIndex(category)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    continue
                }
                entries.forEach { entry ->
                    val id = entry.id.trim()
                    if (id.isNotEmpty()) {
                        indexedTemplates[id] = entry
                    }
                }
                loadedCategories.add(category)
                indexedTemplates[templateId]?.let { return it }
            }
            indexedTemplates[templateId]
        }

    private companion object {
        val COSMETIC_INDEX_CATEGORIES = listOf("iconFrame", "profileEffect", "nameplateEffect")
    }
}

/** Loads remote meetup assets while enforcing a caller-provided byte limit. */
fun interface MeetupRemoteBytesLoader {
    suspend fun load(url: String, maxBytes: Long): ByteArray
}

/** Streams remote meetup assets through an injected Ktor client with a strict size bound. */
class HttpMeetupRemoteBytesLoader(
    private val client: HttpClient,
) : MeetupRemoteBytesLoader {
    override suspend fun load(url: String, maxBytes: Long): ByteArray {
        require(maxBytes > 0 && maxBytes < Int.MAX_VALUE) {
            "maxBytes must be positive and smaller than Int.MAX_VALUE"
        }

        return client.prepareGet(url) {
            // 共享 client 的 15 秒整体超时对 20/50 MiB 素材下载不可行；按弱网大文件放宽。
            timeout {
                requestTimeoutMillis = ASSET_REQUEST_TIMEOUT_MILLIS
                socketTimeoutMillis = ASSET_SOCKET_TIMEOUT_MILLIS
            }
        }.execute { response ->
            if ((response.contentLength() ?: 0L) > maxBytes) {
                throw IOException("Remote meetup asset exceeds $maxBytes bytes")
            }

            val bytes = response.bodyAsChannel()
                .readRemaining(maxBytes + 1L)
                .readByteArray()
            if (bytes.size.toLong() > maxBytes) {
                throw IOException("Remote meetup asset exceeds $maxBytes bytes")
            }
            if (response.status.value != 200) {
                throw VRCApiException(
                    description = response.status.description,
                    code = response.status.value,
                    bodyText = bytes.decodeToString(),
                )
            }
            bytes
        }
    }
}

/** Resolves remote or cached decoration templates into independently usable render assets. */
class DecorationResolver(
    private val source: DecorationTemplateSource,
    private val remoteBytesLoader: MeetupRemoteBytesLoader,
    private val assetStore: MeetupCardAssetStore,
    private val animatedWebpDecoder: AnimatedWebpDecoder,
    private val cacheDao: DecorationTemplateCacheDao,
) {
    private val memoryLock = SynchronizedObject()
    private val memoryCache = mutableMapOf<String, ResolvedDecoration>()
    private val refreshedInSession = mutableSetOf<String>()
    private var syncedAssetEpoch: Long = assetStore.decorationCacheEpoch.value
    private var manualClearGeneration: Long = 0L

    /** 底层装饰磁盘缓存被清理或回收时递增，供常驻页面重新同步装饰状态。 */
    val cacheInvalidationEpoch: StateFlow<Long>
        get() = assetStore.decorationCacheEpoch

    /** 清空会话内存缓存与刷新标记，避免缓存被清理后继续返回已删除的本地文件引用。 */
    fun clearMemoryCache() = synchronized(memoryLock) {
        memoryCache.clear()
        refreshedInSession.clear()
        syncedAssetEpoch = assetStore.decorationCacheEpoch.value
        manualClearGeneration++
    }

    private fun ensureMemorySyncedLocked(): Long {
        val currentEpoch = assetStore.decorationCacheEpoch.value
        if (syncedAssetEpoch != currentEpoch) {
            memoryCache.clear()
            refreshedInSession.clear()
            syncedAssetEpoch = currentEpoch
        }
        return currentEpoch
    }

    /**
     * Reads already-resolved decorations from memory without disk or database I/O.
     * Safe to invoke synchronously during screen initialization to avoid main-thread stalls.
     */
    fun peekMemoryCached(templateIds: List<String>): Map<String, ResolvedDecoration> = synchronized(memoryLock) {
        ensureMemorySyncedLocked()
        buildMap {
            templateIds.asSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .forEach { templateId ->
                    memoryCache[templateId]?.let { put(templateId, it) }
                }
        }
    }

    /** Returns normalized template IDs that have not yet been refreshed successfully in this session. */
    fun needsSessionRefresh(templateIds: List<String>): List<String> = synchronized(memoryLock) {
        ensureMemorySyncedLocked()
        templateIds.asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .filterNot(refreshedInSession::contains)
            .toList()
    }

    /** Restores persisted decoration references without network access or byte-level reads. */
    fun restoreCached(templateIds: List<String>): Map<String, ResolvedDecoration> {
        val (startEpoch, startClearGeneration) = synchronized(memoryLock) {
            ensureMemorySyncedLocked() to manualClearGeneration
        }
        return buildMap {
            templateIds.asSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .forEach { templateId ->
                    if (!ID_PATTERN.matches(templateId)) {
                        // 与 refresh 一致：非法 ID 给出明确降级状态，而不是让槽位悄然消失。
                        put(templateId, unavailable(templateId))
                        return@forEach
                    }
                    val cached = cacheDao.load(templateId) ?: return@forEach
                    // 元数据可能引用已被普通缓存清理/prune 删除的文件，恢复前过滤悬挂引用。
                    val mainAsset = cached.mainAnimationAsset?.takeIf(assetStore::exists)
                    val baseAsset = cached.baseAsset?.takeIf(assetStore::exists)
                    val resolved = when {
                        mainAsset != null -> cached.resolved(
                            DecorationRenderMode.Animated,
                            mainAsset,
                            staticFallback = baseAsset,
                        )
                        baseAsset != null -> cached.resolved(DecorationRenderMode.Static, baseAsset)
                        else -> cached.resolved(DecorationRenderMode.Unavailable, null)
                    }
                    put(templateId, resolved)
                }
        }.also { restored ->
            if (restored.isNotEmpty()) {
                synchronized(memoryLock) {
                    val currentEpoch = ensureMemorySyncedLocked()
                    if (currentEpoch == startEpoch && manualClearGeneration == startClearGeneration) {
                        restored.forEach { (id, decoration) ->
                            memoryCache[id] = decoration
                        }
                    }
                }
            }
        }
    }

    suspend fun refresh(templateIds: List<String>): Map<String, ResolvedDecoration> {
        val (startEpoch, startClearGeneration) = synchronized(memoryLock) {
            ensureMemorySyncedLocked() to manualClearGeneration
        }
        return buildMap {
            templateIds.asSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
                .forEach { templateId ->
                    put(
                        templateId,
                        if (ID_PATTERN.matches(templateId)) {
                            resolveIndependently(templateId)
                        } else {
                            unavailable(templateId)
                        },
                    )
                }
        }.also { resolved ->
            if (resolved.isNotEmpty()) {
                synchronized(memoryLock) {
                    val currentEpoch = ensureMemorySyncedLocked()
                    if (currentEpoch == startEpoch && manualClearGeneration == startClearGeneration) {
                        resolved.forEach { (id, decoration) ->
                            memoryCache[id] = decoration
                            if (decoration.mode != DecorationRenderMode.Unavailable) {
                                refreshedInSession.add(id)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun resolveIndependently(templateId: String): ResolvedDecoration = try {
        resolve(templateId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        unavailable(templateId)
    }

    private suspend fun resolve(templateId: String): ResolvedDecoration {
        val cached = cacheDao.load(templateId)
        val remote = fetchRemote(templateId)
        val workingCache = remote?.toCache(templateId, cached) ?: cached
            ?: return unavailable(templateId)

        val mainAnimation = resolveMainAnimation(
            templateId = templateId,
            url = workingCache.mainAnimationUrl,
            cachedAsset = workingCache.mainAnimationAsset,
            knownFailedUrl = workingCache.failedMainAnimationUrl,
        )
        val mainAsset = mainAnimation.asset
        if (mainAsset != null) {
            saveIgnoringFailure(
                workingCache.copy(mainAnimationAsset = mainAsset, failedMainAnimationUrl = ""),
            )
            return workingCache.resolved(
                DecorationRenderMode.Animated,
                mainAsset,
                staticFallback = workingCache.baseAsset,
            )
        }

        val baseAsset = resolveBase(
            templateId = templateId,
            url = workingCache.baseUrl,
            cachedAsset = workingCache.baseAsset,
        )
        val updatedCache = workingCache.copy(
            mainAnimationAsset = null,
            baseAsset = baseAsset,
            failedMainAnimationUrl = mainAnimation.failedUrl
                .ifEmpty { workingCache.failedMainAnimationUrl }
                .takeIf { it == workingCache.mainAnimationUrl }
                .orEmpty(),
        )
        saveIgnoringFailure(updatedCache)
        return if (baseAsset != null) {
            updatedCache.resolved(DecorationRenderMode.Static, baseAsset)
        } else {
            updatedCache.resolved(DecorationRenderMode.Unavailable, null)
        }
    }

    private suspend fun fetchRemote(templateId: String): InventoryTemplateData? = try {
        source.getTemplate(templateId).also { template ->
            // 缺失/为空的响应 ID 同样不可信：截断或网关错误页不得覆盖有效缓存。
            require(template.id == templateId) {
                "Inventory template response ID does not match the request"
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private class MainAnimationResult(
        val asset: MeetupAssetRef?,
        /** 本次下载后解码失败的 URL；仅在确实下载并失败时非空。 */
        val failedUrl: String = "",
    )

    private suspend fun resolveMainAnimation(
        templateId: String,
        url: String,
        cachedAsset: MeetupAssetRef?,
        knownFailedUrl: String,
    ): MainAnimationResult {
        if (url.isBlank()) return MainAnimationResult(null)
        cachedAsset?.let { ref ->
            attempt {
                val bytes = assetStore.read(ref)
                require(bytes.isNotEmpty()) { "Cached animation is empty" }
                validateAnimation(bytes)
                ref
            }?.let { return MainAnimationResult(it) }
        }
        // 同一个 URL 上次下完就解不开，本平台的解码器不会突然学会；直接用 base 兜底。
        if (url == knownFailedUrl) return MainAnimationResult(null, failedUrl = url)

        var decodeFailed = false
        val asset = attempt {
            val bytes = remoteBytesLoader.load(url, MAX_DECORATION_BYTES)
            require(bytes.isNotEmpty()) { "Downloaded animation is empty" }
            try {
                validateAnimation(bytes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (decodeError: Exception) {
                // 只把"下得到但解不开"记为失败：网络出问题下次仍应重试。
                decodeFailed = true
                throw decodeError
            }
            assetStore.writeDecoration(templateId, DecorationAssetType.MainAnimation, bytes)
        }
        return MainAnimationResult(asset, failedUrl = if (decodeFailed) url else "")
    }

    private suspend fun resolveBase(
        templateId: String,
        url: String,
        cachedAsset: MeetupAssetRef?,
    ): MeetupAssetRef? {
        if (url.isBlank()) return null
        cachedAsset?.let { ref ->
            attempt {
                require(assetStore.read(ref).isNotEmpty()) { "Cached base is empty" }
                ref
            }?.let { return it }
        }
        return attempt {
            val bytes = remoteBytesLoader.load(url, MAX_DECORATION_BYTES)
            require(bytes.isNotEmpty()) { "Downloaded base is empty" }
            assetStore.writeDecoration(templateId, DecorationAssetType.Base, bytes)
        }
    }

    private fun validateAnimation(bytes: ByteArray) {
        animatedWebpDecoder.decode(bytes).close()
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun saveIgnoringFailure(cache: DecorationTemplateCache) {
        try {
            cacheDao.save(cache)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Unit
        }
    }

    private fun InventoryTemplateData.toCache(
        requestedTemplateId: String,
        cached: DecorationTemplateCache?,
    ): DecorationTemplateCache {
        val mainAnimationUrl = firstAssetUrl(MAIN_ANIMATION_TYPE)
        val baseUrl = firstAssetUrl(BASE_TYPE)
        return DecorationTemplateCache(
            templateId = requestedTemplateId,
            mainAnimationUrl = mainAnimationUrl,
            baseUrl = baseUrl,
            mainAnimationAsset = cached?.mainAnimationAsset
                ?.takeIf { cached.mainAnimationUrl == mainAnimationUrl },
            baseAsset = cached?.baseAsset?.takeIf { cached.baseUrl == baseUrl },
            // 失败记忆只对同一份素材有效：URL 一换就重新给它一次机会。
            failedMainAnimationUrl = cached?.failedMainAnimationUrl
                ?.takeIf { it == mainAnimationUrl }
                .orEmpty(),
            gradientStart = metadata.gradientStart.orEmpty(),
            gradientEnd = metadata.gradientEnd.orEmpty(),
        )
    }

    private fun InventoryTemplateData.firstAssetUrl(type: String): String = metadata.assets
        .asSequence()
        .filter { it.type == type }
        .map { it.url.trim() }
        .firstOrNull(String::isNotEmpty)
        .orEmpty()

    private fun DecorationTemplateCache.resolved(
        mode: DecorationRenderMode,
        asset: MeetupAssetRef?,
        staticFallback: MeetupAssetRef? = null,
    ) = ResolvedDecoration(
        templateId = templateId,
        mode = mode,
        asset = asset,
        gradientStart = gradientStart,
        gradientEnd = gradientEnd,
        staticFallback = staticFallback,
    )

    private fun unavailable(templateId: String) = ResolvedDecoration(
        templateId = templateId,
        mode = DecorationRenderMode.Unavailable,
        asset = null,
        gradientStart = "",
        gradientEnd = "",
    )

    private companion object {
        const val MAIN_ANIMATION_TYPE = "mainAnimation"
        const val BASE_TYPE = "base"
        const val MAX_DECORATION_BYTES = 20L * 1024L * 1024L
        val ID_PATTERN = Regex("[A-Za-z0-9_-]+")
    }
}

private const val ASSET_REQUEST_TIMEOUT_MILLIS = 120_000L
private const val ASSET_SOCKET_TIMEOUT_MILLIS = 30_000L
