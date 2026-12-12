package io.github.vrcmteam.vrcm.storage

import com.russhwolf.settings.Settings
import io.github.vrcmteam.vrcm.service.FriendPresenceFilter
import io.github.vrcmteam.vrcm.storage.data.SettingsData
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.Json

private val filterJson = Json { ignoreUnknownKeys = true }

class SettingsDao(
    private val settingsSettings: Settings
) {
    private val scopedIdLock = SynchronizedObject()

    var settings: SettingsData
        get() {
            return SettingsData(
                isDarkTheme = settingsSettings.getBooleanOrNull(DaoKeys.Settings.IS_DARK_THEME_KEY),
                themeColor = settingsSettings.getStringOrNull(DaoKeys.Settings.THEME_COLOR_KEY),
                languageTag = settingsSettings.getStringOrNull(DaoKeys.Settings.LANGUAGE_TAG_KEY),
                friendPresenceNotificationsEnabled = friendPresenceNotificationsEnabled,
                friendOfflineNotificationsEnabled = friendOfflineNotificationsEnabled,
                notificationCompatibilityModeEnabled = notificationCompatibilityModeEnabled,
                boopNotificationsEnabled = boopNotificationsEnabled,
                friendRequestNotificationsEnabled = friendRequestNotificationsEnabled,
                groupAnnouncementNotificationsEnabled = groupAnnouncementNotificationsEnabled,
                vrchatStatusNotificationsEnabled = vrchatStatusNotificationsEnabled,
                friendPresenceFilter = friendPresenceFilter,
                backgroundFriendMonitoringEnabled = backgroundFriendMonitoringEnabled,
                clipboardReadingEnabled = clipboardReadingEnabled,
                drawerProfileEffectEnabled = settingsSettings.getBoolean(DaoKeys.Settings.DRAWER_PROFILE_EFFECT_ENABLED_KEY, true),
                drawerIconFrameEnabled = settingsSettings.getBoolean(DaoKeys.Settings.DRAWER_ICON_FRAME_ENABLED_KEY, true),
                vrcmShareLinksEnabled = vrcmShareLinksEnabled,
                usageAnalyticsEnabled = settingsSettings.getBoolean(DaoKeys.Settings.USAGE_ANALYTICS_ENABLED_KEY, true),
                freeStoreItemNotificationsEnabled = freeStoreItemNotificationsEnabled,
                inventoryBundleNotificationsEnabled = inventoryBundleNotificationsEnabled,
            )
        }
        set(value) {
            value.isDarkTheme?.let {
                settingsSettings.putBoolean(DaoKeys.Settings.IS_DARK_THEME_KEY, it)
            } ?: settingsSettings.remove(DaoKeys.Settings.IS_DARK_THEME_KEY)

            value.themeColor?.let {
                settingsSettings.putString(DaoKeys.Settings.THEME_COLOR_KEY, it)
            }

            value.languageTag?.let {
                settingsSettings.putString(DaoKeys.Settings.LANGUAGE_TAG_KEY, it)
            }
            friendPresenceNotificationsEnabled = value.friendPresenceNotificationsEnabled
            friendOfflineNotificationsEnabled = value.friendOfflineNotificationsEnabled
            notificationCompatibilityModeEnabled = value.notificationCompatibilityModeEnabled
            boopNotificationsEnabled = value.boopNotificationsEnabled
            friendRequestNotificationsEnabled = value.friendRequestNotificationsEnabled
            groupAnnouncementNotificationsEnabled = value.groupAnnouncementNotificationsEnabled
            vrchatStatusNotificationsEnabled = value.vrchatStatusNotificationsEnabled
            friendPresenceFilter = value.friendPresenceFilter
            backgroundFriendMonitoringEnabled = value.backgroundFriendMonitoringEnabled
            clipboardReadingEnabled = value.clipboardReadingEnabled
            settingsSettings.putBoolean(DaoKeys.Settings.DRAWER_PROFILE_EFFECT_ENABLED_KEY, value.drawerProfileEffectEnabled)
            settingsSettings.putBoolean(DaoKeys.Settings.DRAWER_ICON_FRAME_ENABLED_KEY, value.drawerIconFrameEnabled)
            vrcmShareLinksEnabled = value.vrcmShareLinksEnabled
            settingsSettings.putBoolean(DaoKeys.Settings.USAGE_ANALYTICS_ENABLED_KEY, value.usageAnalyticsEnabled)
            freeStoreItemNotificationsEnabled = value.freeStoreItemNotificationsEnabled
            inventoryBundleNotificationsEnabled = value.inventoryBundleNotificationsEnabled
        }

    var rememberVersion: String?
        get() = settingsSettings.getStringOrNull(DaoKeys.Settings.REMEMBER_VERSION_KEY)
        set(value) = value.let {
            if (!it.isNullOrEmpty()) {
                settingsSettings.putString(DaoKeys.Settings.REMEMBER_VERSION_KEY, it)
            } else {
                settingsSettings.remove(DaoKeys.Settings.REMEMBER_VERSION_KEY)
            }
        }

    var friendPresenceNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.FRIEND_PRESENCE_NOTIFICATIONS_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.FRIEND_PRESENCE_NOTIFICATIONS_ENABLED_KEY, value)

    /** 下线提醒默认关闭：多数人只关心谁上线了。 */
    var friendOfflineNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.FRIEND_OFFLINE_NOTIFICATIONS_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.FRIEND_OFFLINE_NOTIFICATIONS_ENABLED_KEY, value)

    var notificationCompatibilityModeEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.NOTIFICATION_COMPATIBILITY_MODE_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.NOTIFICATION_COMPATIBILITY_MODE_ENABLED_KEY, value)

    var boopNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.BOOP_NOTIFICATIONS_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.BOOP_NOTIFICATIONS_ENABLED_KEY, value)

    var friendRequestNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.FRIEND_REQUEST_NOTIFICATIONS_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.FRIEND_REQUEST_NOTIFICATIONS_ENABLED_KEY, value)

    var groupAnnouncementNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.GROUP_ANNOUNCEMENT_NOTIFICATIONS_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.GROUP_ANNOUNCEMENT_NOTIFICATIONS_ENABLED_KEY, value)

    var vrchatStatusNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.VRCHAT_STATUS_NOTIFICATIONS_ENABLED_KEY, false)
        set(value) {
            settingsSettings.putBoolean(DaoKeys.Settings.VRCHAT_STATUS_NOTIFICATIONS_ENABLED_KEY, value)
            if (!value) lastVrchatStatusIndicator = null
        }

    var lastVrchatStatusIndicator: String?
        get() = settingsSettings.getStringOrNull(DaoKeys.Settings.LAST_VRCHAT_STATUS_INDICATOR_KEY)
        set(value) {
            value?.takeIf(String::isNotBlank)?.let {
                settingsSettings.putString(DaoKeys.Settings.LAST_VRCHAT_STATUS_INDICATOR_KEY, it)
            } ?: settingsSettings.remove(DaoKeys.Settings.LAST_VRCHAT_STATUS_INDICATOR_KEY)
        }

    /** 名单是结构化数据，Settings 只能存字符串，因此整体序列化；解析失败按默认值处理。 */
    var friendPresenceFilter: FriendPresenceFilter
        get() = settingsSettings.getStringOrNull(DaoKeys.Settings.PRESENCE_FILTER_KEY)
            ?.let { runCatching { filterJson.decodeFromString<FriendPresenceFilter>(it) }.getOrNull() }
            ?: FriendPresenceFilter.Default
        set(value) = settingsSettings.putString(
            DaoKeys.Settings.PRESENCE_FILTER_KEY,
            filterJson.encodeToString(value),
        )

    var backgroundFriendMonitoringEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.BACKGROUND_FRIEND_MONITORING_ENABLED_KEY, false)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.BACKGROUND_FRIEND_MONITORING_ENABLED_KEY, value)

    var clipboardReadingEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.CLIPBOARD_READING_ENABLED_KEY, true)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.CLIPBOARD_READING_ENABLED_KEY, value)

    /** 分享链接默认用 VRCM 自己的域名：对方装了 VRCM 能直接打开，没装会跳到 vrchat.com。 */
    var vrcmShareLinksEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.VRCM_SHARE_LINKS_ENABLED_KEY, true)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.VRCM_SHARE_LINKS_ENABLED_KEY, value)

    /** 上次真正读取剪贴板时的变化标记；重启 App 后剪贴板没变也不用再读一次。 */
    var lastClipboardChangeToken: Long?
        get() = settingsSettings.getLongOrNull(DaoKeys.Settings.LAST_CLIPBOARD_CHANGE_TOKEN_KEY)
        set(value) {
            value?.let {
                settingsSettings.putLong(DaoKeys.Settings.LAST_CLIPBOARD_CHANGE_TOKEN_KEY, it)
            } ?: settingsSettings.remove(DaoKeys.Settings.LAST_CLIPBOARD_CHANGE_TOKEN_KEY)
        }

    var freeStoreItemNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.FREE_STORE_ITEM_NOTIFICATIONS_ENABLED_KEY, true)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.FREE_STORE_ITEM_NOTIFICATIONS_ENABLED_KEY, value)

    var inventoryBundleNotificationsEnabled: Boolean
        get() = settingsSettings.getBoolean(DaoKeys.Settings.INVENTORY_BUNDLE_NOTIFICATIONS_ENABLED_KEY, true)
        set(value) = settingsSettings.putBoolean(DaoKeys.Settings.INVENTORY_BUNDLE_NOTIFICATIONS_ENABLED_KEY, value)

    /** 按账号记录服务端明确拒绝领取的免费商品 ID，避免每次重启重复弹出坏商品。 */
    fun failedFreeListingIds(userId: String): Set<String> = synchronized(scopedIdLock) {
        readScopedIdSetLocked(DaoKeys.Settings.FAILED_FREE_LISTING_IDS_PREFIX, userId)
    }

    fun addFailedFreeListingIds(userId: String, ids: Collection<String>) = synchronized(scopedIdLock) {
        addScopedIdSetLocked(DaoKeys.Settings.FAILED_FREE_LISTING_IDS_PREFIX, userId, ids)
    }

    /** 按账号记录服务端明确拒绝开启的礼包 ID，避免不可开启的礼包持续弹窗打扰。 */
    fun failedBundleIds(userId: String): Set<String> = synchronized(scopedIdLock) {
        readScopedIdSetLocked(DaoKeys.Settings.FAILED_BUNDLE_IDS_PREFIX, userId)
    }

    fun addFailedBundleIds(userId: String, ids: Collection<String>) = synchronized(scopedIdLock) {
        addScopedIdSetLocked(DaoKeys.Settings.FAILED_BUNDLE_IDS_PREFIX, userId, ids)
    }

    /** 清理全部账号记录的免费商品与礼包失败跳过名单（如用户手动清缓存时调用）。 */
    fun clearAllFailedClaimIds() = synchronized(scopedIdLock) {
        val prefixes = listOf(
            "${DaoKeys.Settings.FAILED_FREE_LISTING_IDS_PREFIX}.",
            "${DaoKeys.Settings.FAILED_BUNDLE_IDS_PREFIX}.",
        )
        settingsSettings.keys
            .filter { key -> prefixes.any { key.startsWith(it) } }
            .forEach { key -> settingsSettings.remove(key) }
    }

    private fun readScopedIdSetLocked(prefix: String, userId: String): Set<String> {
        val normalizedUserId = userId.trim().takeIf(String::isNotEmpty) ?: return emptySet()
        val key = "$prefix.$normalizedUserId"
        return settingsSettings.getStringOrNull(key)
            ?.let { runCatching { filterJson.decodeFromString<List<String>>(it) }.getOrNull() }
            ?.filterTo(linkedSetOf()) { it.isNotBlank() }
            ?: emptySet()
    }

    private fun addScopedIdSetLocked(prefix: String, userId: String, ids: Collection<String>) {
        val normalizedUserId = userId.trim().takeIf(String::isNotEmpty) ?: return
        val additions = ids.map(String::trim).filter(String::isNotEmpty)
        if (additions.isEmpty()) return
        val merged = LinkedHashSet<String>(readScopedIdSetLocked(prefix, normalizedUserId)).apply {
            addAll(additions)
        }
        val bounded = if (merged.size > MAX_STORED_FAILED_IDS) {
            merged.toList().takeLast(MAX_STORED_FAILED_IDS)
        } else {
            merged.toList()
        }
        settingsSettings.putString("$prefix.$normalizedUserId", filterJson.encodeToString(bounded))
    }

    private companion object {
        const val MAX_STORED_FAILED_IDS = 200
    }
}
