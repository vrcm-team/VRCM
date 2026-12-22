package io.github.vrcmteam.vrcm.core.telemetry

/**
 * 功能事件的名字。只用有限的固定参数，参数里不放任何用户、世界、群组的 ID 或名字。
 * [LOGIN] 和 [SHARE] 用的是 Firebase 推荐的事件名，Analytics 报表里会单独展示。
 */
object TelemetryEvents {
    /** 登录成功；参数 `method`：`password`、`saved_account`、`qr`，或第三方登录的提供方名称（如 `steam`）。 */
    const val LOGIN = "login"

    /** 分享或复制内容链接；参数 `content_type`、`method`（`system_share` / `copy`）。 */
    const val SHARE = "share"

    /** 添加收藏；参数 `content_type`：`world`、`avatar`、`friend`。 */
    const val FAVORITE_ADD = "favorite_add"

    /** 移除收藏；参数同 [FAVORITE_ADD]。 */
    const val FAVORITE_REMOVE = "favorite_remove"

    /** 导出好友活动统计数据成功。 */
    const val STATS_EXPORT = "stats_export"

    /** 导入好友活动统计数据成功。 */
    const val STATS_IMPORT = "stats_import"
}

/** [Telemetry.setContext] 使用的上下文字段名。 */
object TelemetryContext {
    /** 分发渠道：`github`、`google_play`、`app_store`。 */
    const val DISTRIBUTION_CHANNEL = "distribution_channel"

    /** 应用界面语言：`en`、`ja`、`zh-Hans`、`zh-Hant`。 */
    const val APP_LANGUAGE = "app_language"

    /** 是否已登录：`true` / `false`。 */
    const val LOGGED_IN = "logged_in"

    /** Android 后台好友监测是否开启：`true` / `false`。 */
    const val BACKGROUND_MONITORING = "bg_monitoring"
}
