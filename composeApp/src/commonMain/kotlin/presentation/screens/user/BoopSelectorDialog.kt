package io.github.vrcmteam.vrcm.presentation.screens.user

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.presentation.compoments.AImage
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppAlert
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSegmentedControl
import io.github.vrcmteam.vrcm.presentation.designsystem.AppShapes
import io.github.vrcmteam.vrcm.presentation.designsystem.AppSurface
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.BoopCatalogSectionState
import io.github.vrcmteam.vrcm.service.BoopEmojiCatalogService
import io.github.vrcmteam.vrcm.service.BoopPayload
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private data class BoopOption(
    val emojiId: String?,
    val label: String,
    val icon: ImageVector,
)

private enum class BoopSelectorTab {
    Default,
    Inventory,
    Custom,
}

@Composable
internal fun BoopSelectorDialog(
    visible: Boolean,
    targetName: String,
    sending: Boolean,
    onDismiss: () -> Unit,
    onSend: (BoopPayload) -> Unit,
) {
    if (!visible) return
    val catalogService = koinInject<BoopEmojiCatalogService>()
    val catalogState by catalogService.state.collectAsState()
    val currentSession by SharedFlowCentre.currentSession.collectAsState()
    val activeUserId = currentSession?.token?.userId
    val scope = rememberCoroutineScope()

    var selectedTab by remember(activeUserId) { mutableStateOf(BoopSelectorTab.Default) }
    var selectedPayload by remember(activeUserId) { mutableStateOf(BoopPayload.Default) }

    LaunchedEffect(activeUserId) {
        catalogService.ensureLoaded()
    }

    val isCurrentAccountCatalog = activeUserId != null && catalogState.userId == activeUserId
    val inventorySection = if (isCurrentAccountCatalog) {
        catalogState.inventory
    } else {
        BoopCatalogSectionState.Idle
    }
    val customSection = if (isCurrentAccountCatalog) {
        catalogState.custom
    } else {
        BoopCatalogSectionState.Idle
    }

    val defaultOptions = listOf(
        BoopOption(null, strings.boopEmojiDefault, AppIcons.Tap),
        BoopOption("default_heart", strings.boopEmojiHeart, AppIcons.FavoriteBorder),
        BoopOption("default_hand_wave", strings.boopEmojiWave, AppIcons.Wave),
        BoopOption("default_laugh", strings.boopEmojiLaugh, AppIcons.FaceLaugh),
        BoopOption("default_thumbs_up", strings.boopEmojiLike, AppIcons.ThumbUp),
        BoopOption("default_thinking", strings.boopEmojiThink, AppIcons.FaceThinking),
        BoopOption("default_wow", strings.boopEmojiSurprise, AppIcons.FaceSurprised),
        BoopOption("default_angry", strings.boopEmojiAngry, AppIcons.FaceAngry),
    )

    val tabs = BoopSelectorTab.entries
    val tabLabels = listOf(
        strings.boopTabDefault,
        strings.boopTabInventory,
        strings.boopTabCustom,
    )

    AppAlert(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { AppText(strings.boopSelectorTitle.replace("%name%", targetName)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppSegmentedControl(
                    count = tabLabels.size,
                    selectedIndex = tabs.indexOf(selectedTab),
                    onSelect = { index -> selectedTab = tabs[index] },
                    enabled = !sending,
                ) { index ->
                    AppText(
                        text = tabLabels[index],
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // 保持三个标签页一致的最小/最大内容区高度，切换分类时弹窗不会剧烈跳动。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 260.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (selectedTab) {
                        BoopSelectorTab.Default -> DefaultBoopGrid(
                            options = defaultOptions,
                            selectedPayload = selectedPayload,
                            enabled = !sending,
                            onSelect = { selectedPayload = BoopPayload(emojiId = it) },
                        )

                        BoopSelectorTab.Inventory -> BoopCatalogImageGrid(
                            section = inventorySection,
                            hasActiveSession = activeUserId != null,
                            emptyMessage = strings.boopInventoryEmpty,
                            fallbackDescription = strings.boopTabInventory,
                            enabled = !sending,
                            itemKey = { it.inventoryItemId },
                            itemImageUrl = { it.imageUrl },
                            itemName = { it.name },
                            itemSpriteGridSize = { it.spriteGridSize },
                            itemSpriteSpec = { it.spriteSpec },
                            isSelected = { selectedPayload.inventoryItemId == it.inventoryItemId },
                            onSelect = { item ->
                                selectedPayload = BoopPayload(inventoryItemId = item.inventoryItemId)
                            },
                            onRetry = { scope.launch { catalogService.retryInventory() } },
                        )

                        BoopSelectorTab.Custom -> BoopCatalogImageGrid(
                            section = customSection,
                            hasActiveSession = activeUserId != null,
                            emptyMessage = strings.boopCustomEmpty,
                            fallbackDescription = strings.boopTabCustom,
                            enabled = !sending,
                            itemKey = { "${it.fileId}:${it.version}" },
                            itemImageUrl = { it.imageUrl },
                            itemName = { it.name },
                            itemSpriteGridSize = { it.spriteGridSize },
                            itemSpriteSpec = { it.spriteSpec },
                            isSelected = {
                                selectedPayload.inventoryItemId == null && selectedPayload.emojiId == it.fileId
                            },
                            onSelect = { item ->
                                selectedPayload = BoopPayload(
                                    emojiId = item.fileId,
                                    emojiVersion = item.version,
                                )
                            },
                            onRetry = { scope.launch { catalogService.retryCustom() } },
                        )
                    }
                }
            }
        },
        confirmButton = {
            AppButton(
                enabled = !sending,
                onClick = { onSend(selectedPayload) },
                style = AppButtonStyle.Prominent,
            ) {
                if (sending) {
                    AppActivityIndicator(
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                }
                AppText(strings.boopSend)
            }
        },
        dismissButton = {
            AppButton(enabled = !sending, onClick = onDismiss, style = AppButtonStyle.Plain) {
                AppText(strings.cancel)
            }
        },
    )
}

@Composable
private fun DefaultBoopGrid(
    options: List<BoopOption>,
    selectedPayload: BoopPayload,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(options, key = { it.emojiId ?: "default" }) { option ->
            val selected = selectedPayload.inventoryItemId == null &&
                selectedPayload.emojiId == option.emojiId
            BoopOptionTile(
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                selected = selected,
                enabled = enabled,
                onClick = { onSelect(option.emojiId) },
            ) {
                Column(
                    modifier = Modifier.padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    AppIcon(option.icon, contentDescription = null)
                    AppText(
                        text = option.label,
                        style = AppTheme.type.caption2Emphasized,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> BoopCatalogImageGrid(
    section: BoopCatalogSectionState<T>,
    hasActiveSession: Boolean,
    emptyMessage: String,
    fallbackDescription: String,
    enabled: Boolean,
    itemKey: (T) -> Any,
    itemImageUrl: (T) -> String,
    itemName: (T) -> String,
    itemSpriteGridSize: (T) -> Int,
    itemSpriteSpec: (T) -> io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec?,
    isSelected: (T) -> Boolean,
    onSelect: (T) -> Unit,
    onRetry: () -> Unit,
) {
    when (section) {
        BoopCatalogSectionState.Loading -> AppActivityIndicator(Modifier.size(24.dp))

        BoopCatalogSectionState.Idle -> {
            if (hasActiveSession) {
                AppActivityIndicator(Modifier.size(24.dp))
            } else {
                BoopCatalogMessage(message = emptyMessage)
            }
        }

        BoopCatalogSectionState.Error -> BoopCatalogMessage(
            message = strings.boopCatalogLoadFailed,
            retryLabel = strings.retry,
            enabled = enabled,
            onRetry = onRetry,
        )

        is BoopCatalogSectionState.Loaded -> {
            if (section.items.isEmpty()) {
                BoopCatalogMessage(message = emptyMessage)
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(section.items, key = itemKey) { item ->
                        BoopImageOptionTile(
                            imageUrl = itemImageUrl(item),
                            contentDescription = itemName(item).ifBlank { fallbackDescription },
                            spriteGridSize = itemSpriteGridSize(item),
                            spriteSpec = itemSpriteSpec(item),
                            selected = isSelected(item),
                            enabled = enabled,
                            onClick = { onSelect(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoopImageOptionTile(
    imageUrl: String,
    contentDescription: String,
    spriteGridSize: Int,
    spriteSpec: io.github.vrcmteam.vrcm.network.api.files.data.EmojiSpriteSpec?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    BoopOptionTile(
        // 1:1 缩略图比例契约，使图片型表情在 4 列网格内均匀对齐。
        modifier = Modifier.aspectRatio(1f),
        selected = selected,
        enabled = enabled,
        onClick = onClick,
    ) {
        if (imageUrl.isBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppIcon(
                    imageVector = AppIcons.Gallery,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(20.dp),
                    tint = AppTheme.colors.tertiaryLabel,
                )
            }
        } else {
            AImage(
                modifier = Modifier.fillMaxSize().padding(6.dp).clip(AppShapes.s),
                imageData = imageUrl,
                color = AppTheme.colors.fill,
                contentDescription = contentDescription,
                placeholder = null,
                contentScale = ContentScale.Fit,
                spriteGridSize = spriteGridSize,
                spriteSpec = spriteSpec,
            )
        }
    }
}

@Composable
private fun BoopOptionTile(
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AppSurface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = AppShapes.m,
        color = if (selected) {
            AppTheme.colors.fill
        } else {
            AppTheme.colors.tertiaryGroupedBackground
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) AppTheme.colors.tint else AppTheme.colors.separator,
        ),
        content = content,
    )
}

@Composable
private fun BoopCatalogMessage(
    message: String,
    retryLabel: String? = null,
    enabled: Boolean = true,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AppText(
            text = message,
            style = AppTheme.type.footnote,
            color = AppTheme.colors.secondaryLabel,
            textAlign = TextAlign.Center,
        )
        if (retryLabel != null && onRetry != null) {
            AppButton(
                onClick = onRetry,
                enabled = enabled,
                style = AppButtonStyle.Plain,
            ) {
                AppText(retryLabel)
            }
        }
    }
}
