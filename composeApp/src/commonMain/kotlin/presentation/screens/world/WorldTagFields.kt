package io.github.vrcmteam.vrcm.presentation.screens.world

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonSize
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppDivider
import io.github.vrcmteam.vrcm.presentation.designsystem.AppFilterChip
import io.github.vrcmteam.vrcm.presentation.designsystem.AppGroup
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppRow
import io.github.vrcmteam.vrcm.presentation.designsystem.AppRowIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppRowIconColor
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSectionHeader
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSpacing
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTextField
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.AppToggle
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons

@Composable
internal fun WorldTagFields(
    draft: WorldTagDraft,
    enabled: Boolean,
    onChange: (WorldTagDraft) -> Unit,
) {
    val locale = strings
    TagGroup(locale.worldProfileAuthorTags, AppIcons.Tag, AppRowIconColor.Blue) {
        if (draft.authorTags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.s),
            ) {
                draft.authorTags.forEach { tag ->
                    AppButton(
                        onClick = { onChange(draft.copy(authorTags = draft.authorTags - tag)) },
                        style = AppButtonStyle.Tinted,
                        size = AppButtonSize.Small,
                        enabled = enabled,
                    ) {
                        AppText(tag, modifier = Modifier.weight(1f, fill = false).padding(vertical = AppSpacing.xs))
                        AppIcon(AppIcons.Close, locale.remove, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
        ) {
            AppTextField(
                value = draft.input,
                onValueChange = { onChange(draft.copy(input = it)) },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                placeholder = { AppText(locale.worldEditAddTag) },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onChange(draft.addAuthorTags()) }),
            )
            AppIconButton(
                onClick = { onChange(draft.addAuthorTags()) },
                enabled = enabled && draft.input.isNotBlank(),
                style = AppButtonStyle.Tinted,
            ) {
                AppIcon(AppIcons.Add, locale.worldEditAddTag)
            }
        }
        AppText(locale.worldEditTagsHint, style = AppTheme.type.footnote, color = AppTheme.colors.secondaryLabel)
    }
    TagGroup(locale.worldEditWarnings, AppIcons.Shield, AppRowIconColor.Orange) {
        TagChoices(
            listOf(
                WorldTag.Horror to locale.avatarEditContentHorror,
                WorldTag.Gore to locale.avatarEditContentGore,
                WorldTag.Violence to locale.avatarEditContentViolence,
                WorldTag.Adult to locale.avatarEditContentAdult,
                WorldTag.Sex to locale.avatarEditContentSex,
            ),
            draft, enabled, onChange,
        )
    }
    TagGroup(locale.worldEditAiUsage, AppIcons.Computer, AppRowIconColor.Purple) {
        TagChoices(locale.worldAiOptions(), draft, enabled, onChange)
        if (WorldTag.AiNone !in draft.selected) {
            AppTextField(
                value = draft.aiDisclosure,
                onValueChange = {
                    if (it.length <= WorldAiDisclosureMaxLength) onChange(draft.copy(aiDisclosure = it))
                },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { AppText(locale.worldEditAiDetails) },
                supportingText = { AppText("${draft.aiDisclosure.length}/$WorldAiDisclosureMaxLength") },
                minLines = 2,
                maxLines = 5,
            )
        }
    }
}

internal fun LocaleStrings.worldAiOptions() = listOf(
    WorldTag.AiAssets to worldEditAiAssets,
    WorldTag.AiCode to worldEditAiCode,
    WorldTag.AiOther to worldEditAiOther,
    WorldTag.AiNone to worldEditAiNone,
)

@Composable
private fun TagGroup(title: String, icon: ImageVector, color: Color, content: @Composable () -> Unit) {
    AppGroup {
        Column(Modifier.padding(AppSpacing.m), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppRowIcon(icon, color)
                AppText(title, style = AppTheme.type.headline)
            }
            content()
        }
    }
}

@Composable
private fun TagChoices(
    options: List<Pair<WorldTag, String>>,
    draft: WorldTagDraft,
    enabled: Boolean,
    onChange: (WorldTagDraft) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.s),
    ) {
        options.forEach { (tag, label) ->
            val selected = tag in draft.selected
            AppFilterChip(
                selected = selected,
                onClick = { onChange(draft.toggle(tag)) },
                enabled = enabled,
                label = { AppText(label) },
                leadingIcon = if (selected) ({ AppIcon(AppIcons.Check, null) }) else null,
            )
        }
    }
}

@Composable
internal fun WorldFeatureFields(
    draft: WorldTagDraft,
    enabled: Boolean,
    onChange: (WorldTagDraft) -> Unit,
) {
    val locale = strings
    val groups = listOf(
        locale.worldEditWorldOptions to listOf(
            WorldTag.AvatarScaling to locale.worldEditAvatarScaling,
            WorldTag.FocusView to locale.worldEditFocusView,
            WorldTag.Debug to locale.worldEditDebug,
        ),
        locale.worldEditDefaults to listOf(
            WorldTag.Emoji to locale.inventoryTypeEmoji,
            WorldTag.Stickers to locale.inventoryTypeSticker,
            WorldTag.Pedestals to locale.worldEditPedestals,
            WorldTag.Prints to locale.worldEditPrints,
            WorldTag.Drones to locale.worldEditDrones,
            WorldTag.ThirdPerson to locale.worldEditThirdPerson,
            WorldTag.Props to locale.inventoryTypeProp,
        ),
    )
    groups.forEach { (title, options) ->
        Column {
            AppSectionHeader(title)
            AppGroup {
                options.forEachIndexed { index, (tag, label) ->
                    if (index > 0) AppDivider(Modifier.padding(start = AppSpacing.row))
                    FeatureRow(label, tag in draft.selected, enabled) { onChange(draft.toggle(tag)) }
                    if (tag == WorldTag.Props) {
                        AppDivider(Modifier.padding(start = AppSpacing.row))
                        FeatureRow(locale.worldEditPropMovement, draft.propMovement, enabled) {
                            onChange(draft.copy(propMovement = it))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(title: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    AppRow(
        title = title,
        enabled = enabled,
        modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        trailing = { AppToggle(checked, onCheckedChange = null, enabled = enabled) },
    )
}
