package io.github.vrcmteam.vrcm.network.api.attributes

enum class FavoriteType(val value: String) {
    World("world"),
    Avatar("avatar"),
    Friend("friend");

    companion object {
        const val VRC_PLUS_WORLD = "vrcPlusWorld"

        /** 两种世界收藏共用一个页面和缓存，写入时仍需使用分组的原始类型。 */
        fun fromApiValue(value: String): FavoriteType? =
            if (value == VRC_PLUS_WORLD) World else entries.firstOrNull { it.value == value }
    }
}
