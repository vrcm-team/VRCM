package io.github.vrcmteam.vrcm.presentation.favorites

import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteGroupData
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings

/** 保留自定义名称，仅在 VRC+ 收藏夹还没有显示名时提供本地化名称。 */
internal fun FavoriteGroupData.label(strings: LocaleStrings): String {
    if (type != FavoriteType.VRC_PLUS_WORLD || displayName.isNotBlank()) return displayName
    val index = name.removePrefix("vrcPlusWorlds").toIntOrNull() ?: return name
    return strings.favoriteVrcPlusWorldGroup.replace("%d", index.toString())
}
