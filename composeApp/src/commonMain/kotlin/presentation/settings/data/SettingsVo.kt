package io.github.vrcmteam.vrcm.presentation.settings.data

import io.github.vrcmteam.vrcm.presentation.settings.locale.LanguageTag
import io.github.vrcmteam.vrcm.presentation.settings.theme.ThemeColor
import io.github.vrcmteam.vrcm.service.FriendPresenceFilter

data class SettingsVo(
    val isDarkTheme: Boolean?,
    val languageTag: LanguageTag,
    val themeColor: ThemeColor,
    val friendPresenceNotificationsEnabled: Boolean = false,
    val friendOfflineNotificationsEnabled: Boolean = false,
    val notificationCompatibilityModeEnabled: Boolean = false,
    val boopNotificationsEnabled: Boolean = false,
    val friendRequestNotificationsEnabled: Boolean = false,
    val groupAnnouncementNotificationsEnabled: Boolean = false,
    val vrchatStatusNotificationsEnabled: Boolean = false,
    val friendPresenceFilter: FriendPresenceFilter = FriendPresenceFilter.Default,
    val backgroundFriendMonitoringEnabled: Boolean = false,
    val clipboardReadingEnabled: Boolean = true,
    val drawerProfileEffectEnabled: Boolean = true,
    val drawerIconFrameEnabled: Boolean = true,
    /** 分享链接用 VRCM 自己的域名（true）还是 vrchat.com（false）。 */
    val vrcmShareLinksEnabled: Boolean = true,
    /** 是否向 Firebase Analytics 发送使用统计；崩溃报告不受影响。 */
    val usageAnalyticsEnabled: Boolean = true,
    val freeStoreItemNotificationsEnabled: Boolean = true,
    val inventoryBundleNotificationsEnabled: Boolean = true,
)
