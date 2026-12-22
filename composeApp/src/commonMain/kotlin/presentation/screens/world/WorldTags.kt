package io.github.vrcmteam.vrcm.presentation.screens.world

import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo

private const val AuthorPrefix = "author_tag_"
private const val PlayerMovement = "player_movement"
internal const val WorldAiDisclosureMaxLength = 512

/** 功能开关按「允许」展示，禁用型标签存在时对应开关应为关。 */
internal enum class WorldTag(val apiValue: String, val inverted: Boolean = false) {
    Horror("content_horror"),
    Gore("content_gore"),
    Violence("content_violence"),
    Adult("content_adult"),
    Sex("content_sex"),
    AiAssets("ai_assets"),
    AiCode("ai_code"),
    AiOther("ai_other"),
    AiNone("ai_none"),
    Debug("debug_allowed"),
    AvatarScaling("feature_avatar_scaling_disabled", inverted = true),
    FocusView("feature_focus_view_disabled", inverted = true),
    Emoji("feature_emoji_disabled", inverted = true),
    Stickers("feature_stickers_disabled", inverted = true),
    Pedestals("feature_pedestals_disabled", inverted = true),
    Prints("feature_prints_disabled", inverted = true),
    Drones("feature_drones_disabled", inverted = true),
    Props("feature_props_disabled", inverted = true),
    ThirdPerson("feature_third_person_view_disabled", inverted = true),
}

private val aiTypes = setOf(WorldTag.AiAssets, WorldTag.AiCode, WorldTag.AiOther)

/** 保留尚未按下添加按钮的输入，切换分区或直接保存时也不会遗漏。 */
internal data class WorldTagDraft(
    val authorTags: List<String>,
    val selected: Set<WorldTag>,
    val aiDisclosure: String,
    val propMovement: Boolean,
    val input: String = "",
) {
    fun addAuthorTags(): WorldTagDraft {
        val added = input.split(',', '，', '\n', '\r')
            .map { it.trim().removePrefix(AuthorPrefix).trim() }
            .filter(String::isNotEmpty)
        return copy(authorTags = (authorTags + added).distinct(), input = "")
    }

    fun toggle(tag: WorldTag): WorldTagDraft = when {
        tag in selected -> copy(selected = selected - tag)
        tag == WorldTag.AiNone -> copy(selected = selected - aiTypes + tag, aiDisclosure = "")
        tag in aiTypes -> copy(selected = selected - WorldTag.AiNone + tag)
        else -> copy(selected = selected + tag)
    }

    /** 仅替换改动过的标签，保留未知标签和其余标签的顺序。 */
    fun updatedTags(current: WorldProfileVo): List<String>? {
        val before = current.tagDraft()
        val authors = addAuthorTags().authorTags
        val authorsChanged = authors != before.authorTags
        if (!authorsChanged && selected == before.selected) return null

        val (added, removed) = WorldTag.entries
            .filter { (it in selected) != (it in before.selected) }
            .map { it.apiValue }
            .partition { it !in current.rawTags }
        return buildList {
            addAll(current.rawTags.filterNot {
                it in removed || (authorsChanged && it.startsWith(AuthorPrefix))
            })
            addAll(added)
            if (authorsChanged) authors.forEach { add(AuthorPrefix + it) }
        }
    }

    fun updatedDisabledAbilities(current: WorldProfileVo): List<String>? {
        val disabled = current.disabledPropAbilities
        if (propMovement == (PlayerMovement !in disabled)) return null
        return if (propMovement) disabled.filterNot { it == PlayerMovement } else disabled + PlayerMovement
    }
}

internal fun WorldProfileVo.tagDraft() = WorldTagDraft(
    authorTags = rawTags.filter { it.startsWith(AuthorPrefix) }
        .map { it.removePrefix(AuthorPrefix) }
        .filter(String::isNotBlank)
        .distinct(),
    selected = WorldTag.entries.filterTo(mutableSetOf()) { (it.apiValue in rawTags) != it.inverted },
    aiDisclosure = aiDisclosure,
    propMovement = PlayerMovement !in disabledPropAbilities,
)
