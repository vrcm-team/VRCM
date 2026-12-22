package io.github.vrcmteam.vrcm.presentation.screens.world

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIconButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSegmentedControl
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSheet
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSheetValue
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSpacing
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTextField
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.rememberAppSheetState
import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.presentation.supports.rememberConsumeRemainingUpwardScrollConnection

private const val WorldNameMaxLength = 64
private const val WorldDescriptionMaxLength = 256

internal fun WorldMetadataEditNotice.localizedToast(locale: LocaleStrings): ToastText =
    when (this) {
        WorldMetadataEditNotice.InvalidName -> ToastText.Error(locale.worldEditInvalidName)
        WorldMetadataEditNotice.InvalidCapacity -> ToastText.Error(locale.worldEditInvalidCapacity)
        WorldMetadataEditNotice.InvalidRecommendedCapacity ->
            ToastText.Error(locale.worldEditInvalidRecommendedCapacity)
        WorldMetadataEditNotice.NoChanges -> ToastText.Info(locale.worldEditNoChanges)
        WorldMetadataEditNotice.Saved -> ToastText.Success(locale.worldEditSaved)
        is WorldMetadataEditNotice.SaveFailed -> ToastText.Error(
            message ?: locale.worldEditSaveFailed
        )
    }

@Composable
internal fun WorldMetadataEditSheet(
    world: WorldProfileVo,
    state: WorldMetadataEditState,
    onDismiss: () -> Unit,
    onSave: (WorldMetadataDraft) -> Unit,
) {
    val initial = remember(world) { world.metadataDraft() }
    var draft by remember(world.worldId, initial) { mutableStateOf(initial) }
    var section by remember(world.worldId) { mutableStateOf(WorldEditSection.Info) }
    val locale = strings
    val enabled = state.canEdit && !state.isSaving
    val sheetState = rememberAppSheetState(skipPartiallyExpanded = true) {
        it != AppSheetValue.Hidden || !state.isSaving
    }
    val formScroll = rememberConsumeRemainingUpwardScrollConnection()

    AppSheet(
        onDismissRequest = { if (!state.isSaving) onDismiss() },
        sheetState = sheetState,
        sheetGesturesEnabled = !state.isSaving,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(horizontal = AppSpacing.page),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
            ) {
                AppIconButton(onClick = onDismiss, enabled = enabled, style = AppButtonStyle.Gray) {
                    AppIcon(AppIcons.Close, locale.cancel, tint = AppTheme.colors.label)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppText(locale.worldEditTitle, style = AppTheme.type.headline, textAlign = TextAlign.Center)
                    AppText(
                        world.worldName,
                        style = AppTheme.type.footnote,
                        color = AppTheme.colors.secondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AppIconButton(
                    onClick = { onSave(draft) },
                    enabled = enabled,
                    style = AppButtonStyle.Prominent,
                ) {
                    if (state.isSaving) {
                        AppActivityIndicator(
                            modifier = Modifier.size(18.dp).semantics { contentDescription = locale.worldEditSaving },
                            color = AppTheme.colors.onTint,
                        )
                    } else {
                        AppIcon(AppIcons.Check, locale.worldEditSave)
                    }
                }
            }
            val sections = listOf(locale.worldEditInfo, locale.worldEditTags, locale.worldEditFeatures)
            AppSegmentedControl(
                count = sections.size,
                selectedIndex = section.ordinal,
                onSelect = { section = WorldEditSection.entries[it] },
                enabled = enabled,
            ) { index ->
                AppText(
                    text = sections[index],
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(AppTheme.type.caption2.fontSize, AppTheme.type.footnote.fontSize),
                )
            }
            key(section) {
                Column(
                    modifier = Modifier.weight(1f)
                        .nestedScroll(formScroll)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = AppSpacing.l),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.m),
                ) {
                    when (section) {
                        WorldEditSection.Info -> WorldInfoFields(draft, enabled) { draft = it }
                        WorldEditSection.Tags -> WorldTagFields(draft.tags, enabled) { draft = draft.copy(tags = it) }
                        WorldEditSection.Features -> WorldFeatureFields(draft.tags, enabled) { draft = draft.copy(tags = it) }
                    }
                }
            }
        }
    }
}

private enum class WorldEditSection { Info, Tags, Features }

@Composable
private fun WorldInfoFields(
    draft: WorldMetadataDraft,
    enabled: Boolean,
    onChange: (WorldMetadataDraft) -> Unit,
) {
    val locale = strings
    AppTextField(
        value = draft.name,
        onValueChange = { if (it.length <= WorldNameMaxLength) onChange(draft.copy(name = it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { AppText(locale.worldEditName) },
        supportingText = { AppText("${draft.name.length}/$WorldNameMaxLength") },
        singleLine = true,
        enabled = enabled,
    )
    AppTextField(
        value = draft.description,
        onValueChange = {
            if (it.length <= WorldDescriptionMaxLength) onChange(draft.copy(description = it))
        },
        modifier = Modifier.fillMaxWidth(),
        label = { AppText(locale.worldEditDescription) },
        supportingText = {
            AppText("${draft.description.length}/$WorldDescriptionMaxLength")
        },
        minLines = 3,
        maxLines = 6,
        enabled = enabled,
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val labelStyle = AppTheme.type.footnote
        val labelWidth = listOf(locale.worldEditCapacity, locale.worldEditRecommendedCapacity).maxOf { label ->
            measurer.measure(label, labelStyle).size.width
        }
        val gap = 12.dp
        // 输入框标签左右各留 4 dp。等宽两列放不下完整标签时改为单列。
        val fieldWidth = with(LocalDensity.current) { labelWidth.toDp() } + AppSpacing.xs * 2
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
            maxItemsInEachRow = if (fieldWidth * 2 + gap <= maxWidth) 2 else 1,
        ) {
            AppTextField(
                value = draft.capacity,
                onValueChange = { onChange(draft.copy(capacity = it.filter(Char::isDigit))) },
                modifier = Modifier.weight(1f),
                label = { AppText(locale.worldEditCapacity) },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            AppTextField(
                value = draft.recommendedCapacity,
                onValueChange = { onChange(draft.copy(recommendedCapacity = it.filter(Char::isDigit))) },
                modifier = Modifier.weight(1f),
                label = { AppText(locale.worldEditRecommendedCapacity) },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
    }
    AppText(
        text = locale.worldEditCapacityHint,
        style = AppTheme.type.caption1,
        color = AppTheme.colors.secondaryLabel,
    )
    AppTextField(
        value = draft.allowedDomains,
        onValueChange = { onChange(draft.copy(allowedDomains = it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { AppText(locale.worldEditAllowedDomains) },
        supportingText = { AppText(locale.worldEditAllowedDomainsHint) },
        minLines = 3,
        maxLines = 6,
        enabled = enabled,
    )
}
