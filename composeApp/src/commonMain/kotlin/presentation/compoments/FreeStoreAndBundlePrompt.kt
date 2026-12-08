package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.presentation.designsystem.AppActivityIndicator
import io.github.vrcmteam.vrcm.presentation.designsystem.AppAlert
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButton
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonSize
import io.github.vrcmteam.vrcm.presentation.designsystem.AppButtonStyle
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCapsule
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCapsuleTone
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCard
import io.github.vrcmteam.vrcm.presentation.designsystem.AppCheckbox
import io.github.vrcmteam.vrcm.presentation.designsystem.AppIcon
import io.github.vrcmteam.vrcm.presentation.designsystem.AppShapes
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.designsystem.LocalContentColor
import io.github.vrcmteam.vrcm.presentation.designsystem.enabledAlpha
import io.github.vrcmteam.vrcm.presentation.navigation.AppNavigator
import io.github.vrcmteam.vrcm.presentation.screens.home.HomeScreen
import io.github.vrcmteam.vrcm.presentation.settings.LocalSettingsState
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.service.ClaimableInventoryBundle
import io.github.vrcmteam.vrcm.service.FreeStoreListing
import io.github.vrcmteam.vrcm.service.StoreAndBundleClaimService
import io.github.vrcmteam.vrcm.service.StoreAndBundleDialog
import io.github.vrcmteam.vrcm.service.StoreAndBundleEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.koin.compose.koinInject

/**
 * Global authenticated overlay that checks for free official VRChat store listings and unopened
 * VRC+/inventory bundles, showing queued one-click claim dialogs without overlapping prompts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun FreeStoreAndBundlePrompt(
    navigator: AppNavigator,
    suppressPrompt: Boolean = false,
) {
    val service: StoreAndBundleClaimService = koinInject()
    val settingsState = LocalSettingsState.current
    val settings = settingsState.value
    val session by SharedFlowCentre.currentSession.collectAsState()
    val promptState by service.state.collectAsState()
    val locale by rememberUpdatedState(strings)
    val scope = rememberCoroutineScope()
    val foregroundWakeups = remember { Channel<Unit>(Channel.CONFLATED) }
    val isAuthenticated = navigator.items.any { it is HomeScreen }

    DisposableEffect(foregroundWakeups) {
        onDispose { foregroundWakeups.close() }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        foregroundWakeups.trySend(Unit)
    }

    LaunchedEffect(
        service,
        settings.freeStoreItemNotificationsEnabled,
        settings.inventoryBundleNotificationsEnabled,
    ) {
        service.onPreferencesChanged(
            freeStoreEnabled = settings.freeStoreItemNotificationsEnabled,
            bundlesEnabled = settings.inventoryBundleNotificationsEnabled,
        )
    }

    LaunchedEffect(service) {
        service.scheduleWakeups.collect {
            foregroundWakeups.trySend(Unit)
        }
    }

    LaunchedEffect(service) {
        service.events.collect { event ->
            event.toToastText(locale)?.let { toast ->
                SharedFlowCentre.toastText.emit(toast)
            }
        }
    }

    // Session sync and periodic auto-check run in one coroutine so nextAutoCheckDelayMs never races syncSession,
    // and ON_RESUME only wakes an idle wait instead of cancelling an in-flight network check.
    LaunchedEffect(
        service,
        session?.token,
        isAuthenticated,
        settings.freeStoreItemNotificationsEnabled,
        settings.inventoryBundleNotificationsEnabled,
    ) {
        service.syncSession(session)
        val activeSession = session ?: return@LaunchedEffect
        val checkFree = settings.freeStoreItemNotificationsEnabled
        val checkBundles = settings.inventoryBundleNotificationsEnabled
        if (!isAuthenticated || (!checkFree && !checkBundles)) return@LaunchedEffect

        while (isActive) {
            val remainingMs = service.nextAutoCheckDelayMs(
                session = activeSession,
                checkFreeStore = checkFree,
                checkBundles = checkBundles,
            ) ?: break
            if (remainingMs > 0L) {
                val closed = select {
                    onTimeout(remainingMs) { false }
                    foregroundWakeups.onReceiveCatching { it.isClosed }
                }
                if (closed) break
                continue
            }
            service.checkIfDue(
                session = activeSession,
                checkFreeStore = checkFree,
                checkBundles = checkBundles,
            )
        }
    }

    if (!isAuthenticated || suppressPrompt) return

    when (val dialog = promptState.activeDialog) {
        null -> Unit
        is StoreAndBundleDialog.FreeStoreItems -> FreeStoreItemDialog(
            dialog = dialog,
            locale = locale,
            onClaimSelected = { selectedIds, disableAlerts ->
                scope.launch {
                    val closed = service.claimActiveFreeItems(
                        expectedDialogId = dialog.dialogId,
                        selectedListingIds = selectedIds,
                    )
                    if (closed && !dialog.isManual && disableAlerts &&
                        settingsState.value.freeStoreItemNotificationsEnabled
                    ) {
                        settingsState.value = settingsState.value.copy(
                            freeStoreItemNotificationsEnabled = false,
                        )
                    }
                }
            },
            onDismiss = { disableAlerts ->
                scope.launch {
                    val dismissed = service.dismissActiveDialog(expectedDialogId = dialog.dialogId)
                    if (dismissed && !dialog.isManual && disableAlerts &&
                        settingsState.value.freeStoreItemNotificationsEnabled
                    ) {
                        settingsState.value = settingsState.value.copy(
                            freeStoreItemNotificationsEnabled = false,
                        )
                    }
                }
            },
        )

        is StoreAndBundleDialog.InventoryBundles -> InventoryBundleDialog(
            dialog = dialog,
            locale = locale,
            onConsumeSelected = { selectedIds, disableAlerts ->
                scope.launch {
                    val closed = service.consumeActiveBundles(
                        expectedDialogId = dialog.dialogId,
                        selectedBundleIds = selectedIds,
                    )
                    if (closed && !dialog.isManual && disableAlerts &&
                        settingsState.value.inventoryBundleNotificationsEnabled
                    ) {
                        settingsState.value = settingsState.value.copy(
                            inventoryBundleNotificationsEnabled = false,
                        )
                    }
                }
            },
            onDismiss = { disableAlerts ->
                scope.launch {
                    val dismissed = service.dismissActiveDialog(expectedDialogId = dialog.dialogId)
                    if (dismissed && !dialog.isManual && disableAlerts &&
                        settingsState.value.inventoryBundleNotificationsEnabled
                    ) {
                        settingsState.value = settingsState.value.copy(
                            inventoryBundleNotificationsEnabled = false,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun FreeStoreItemDialog(
    dialog: StoreAndBundleDialog.FreeStoreItems,
    locale: LocaleStrings,
    onClaimSelected: (selectedIds: Set<String>, disableAlerts: Boolean) -> Unit,
    onDismiss: (disableAlerts: Boolean) -> Unit,
) {
    var dontShowAgain by remember(dialog.dialogId) { mutableStateOf(false) }
    var deselectedIds by remember(dialog.dialogId) { mutableStateOf(emptySet<String>()) }
    val selectedIds = remember(dialog.listings, deselectedIds) {
        dialog.listings.asSequence().map { it.id }.filterNot { it in deselectedIds }.toSet()
    }
    val allSelected = dialog.listings.isNotEmpty() && selectedIds.size == dialog.listings.size

    AppAlert(
        onDismissRequest = { if (!dialog.isSubmitting) onDismiss(dontShowAgain) },
        icon = { AppIcon(AppIcons.Redeem, contentDescription = null) },
        title = { AppText(locale.freeStoreDialogTitle) },
        text = {
            PromptDialogBody(
                description = {
                    AppText(
                        text = locale.freeStoreDialogDescription,
                        modifier = Modifier.fillMaxWidth(),
                        style = AppTheme.type.footnote,
                        color = AppTheme.colors.secondaryLabel,
                        textAlign = TextAlign.Center,
                    )
                },
                selectionSummary = if (dialog.listings.size > 1) {
                    {
                        SelectionSummaryRow(
                            selectedCount = selectedIds.size,
                            totalCount = dialog.listings.size,
                            allSelected = allSelected,
                            enabled = !dialog.isSubmitting,
                            locale = locale,
                            onToggleAll = {
                                deselectedIds = if (allSelected) {
                                    dialog.listings.mapTo(linkedSetOf()) { it.id }
                                } else {
                                    emptySet()
                                }
                            },
                        )
                    }
                } else {
                    null
                },
                error = if (dialog.error != null) {
                    {
                        AppText(
                            text = locale.freeStoreClaimFailed,
                            modifier = Modifier.fillMaxWidth(),
                            style = AppTheme.type.caption1,
                            color = AppTheme.colors.destructive,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    null
                },
                dontShowAgain = if (!dialog.isManual) {
                    {
                        DontShowAgainRow(
                            checked = dontShowAgain,
                            enabled = !dialog.isSubmitting,
                            label = locale.freeStoreDialogDontShowAgain,
                            onCheckedChange = { dontShowAgain = it },
                        )
                    }
                } else {
                    null
                },
            ) {
                items(
                    items = dialog.listings,
                    key = { "listing_${it.id}" },
                ) { listing ->
                    val selected = listing.id in selectedIds
                    FreeStoreListingCard(
                        listing = listing,
                        selected = selected,
                        enabled = !dialog.isSubmitting,
                        locale = locale,
                        onToggle = { checked ->
                            deselectedIds = if (checked) {
                                deselectedIds - listing.id
                            } else {
                                deselectedIds + listing.id
                            }
                        },
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = { onClaimSelected(selectedIds, dontShowAgain) },
                enabled = !dialog.isSubmitting && selectedIds.isNotEmpty(),
                style = AppButtonStyle.Prominent,
            ) {
                if (dialog.isSubmitting) {
                    AppActivityIndicator(
                        modifier = Modifier.size(16.dp),
                        color = LocalContentColor.current,
                    )
                }
                AppText(
                    when {
                        dialog.isSubmitting -> locale.freeStoreDialogClaiming
                        allSelected -> locale.freeStoreDialogClaimAll
                        else -> locale.freeStoreDialogClaimSelected.replace("%d", selectedIds.size.toString())
                    },
                )
            }
        },
        dismissButton = {
            AppButton(
                onClick = { onDismiss(dontShowAgain) },
                enabled = !dialog.isSubmitting,
                style = AppButtonStyle.Plain,
            ) {
                AppText(locale.close)
            }
        },
    )
}

@Composable
private fun InventoryBundleDialog(
    dialog: StoreAndBundleDialog.InventoryBundles,
    locale: LocaleStrings,
    onConsumeSelected: (selectedIds: Set<String>, disableAlerts: Boolean) -> Unit,
    onDismiss: (disableAlerts: Boolean) -> Unit,
) {
    var dontShowAgain by remember(dialog.dialogId) { mutableStateOf(false) }
    var deselectedIds by remember(dialog.dialogId) { mutableStateOf(emptySet<String>()) }
    val selectedIds = remember(dialog.bundles, deselectedIds) {
        dialog.bundles.asSequence().map { it.id }.filterNot { it in deselectedIds }.toSet()
    }
    val allSelected = dialog.bundles.isNotEmpty() && selectedIds.size == dialog.bundles.size

    AppAlert(
        onDismissRequest = { if (!dialog.isSubmitting) onDismiss(dontShowAgain) },
        icon = { AppIcon(AppIcons.Inventory, contentDescription = null) },
        title = { AppText(locale.inventoryBundleDialogTitle) },
        text = {
            PromptDialogBody(
                description = {
                    AppText(
                        text = locale.inventoryBundleDialogDescription,
                        modifier = Modifier.fillMaxWidth(),
                        style = AppTheme.type.footnote,
                        color = AppTheme.colors.secondaryLabel,
                        textAlign = TextAlign.Center,
                    )
                },
                selectionSummary = if (dialog.bundles.size > 1) {
                    {
                        SelectionSummaryRow(
                            selectedCount = selectedIds.size,
                            totalCount = dialog.bundles.size,
                            allSelected = allSelected,
                            enabled = !dialog.isSubmitting,
                            locale = locale,
                            onToggleAll = {
                                deselectedIds = if (allSelected) {
                                    dialog.bundles.mapTo(linkedSetOf()) { it.id }
                                } else {
                                    emptySet()
                                }
                            },
                        )
                    }
                } else {
                    null
                },
                error = if (dialog.error != null) {
                    {
                        AppText(
                            text = locale.inventoryBundleConsumeFailed,
                            modifier = Modifier.fillMaxWidth(),
                            style = AppTheme.type.caption1,
                            color = AppTheme.colors.destructive,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    null
                },
                dontShowAgain = if (!dialog.isManual) {
                    {
                        DontShowAgainRow(
                            checked = dontShowAgain,
                            enabled = !dialog.isSubmitting,
                            label = locale.freeStoreDialogDontShowAgain,
                            onCheckedChange = { dontShowAgain = it },
                        )
                    }
                } else {
                    null
                },
            ) {
                items(
                    items = dialog.bundles,
                    key = { "bundle_${it.id}" },
                ) { bundle ->
                    val selected = bundle.id in selectedIds
                    InventoryBundleCard(
                        bundle = bundle,
                        selected = selected,
                        enabled = !dialog.isSubmitting,
                        locale = locale,
                        onToggle = { checked ->
                            deselectedIds = if (checked) {
                                deselectedIds - bundle.id
                            } else {
                                deselectedIds + bundle.id
                            }
                        },
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = { onConsumeSelected(selectedIds, dontShowAgain) },
                enabled = !dialog.isSubmitting && selectedIds.isNotEmpty(),
                style = AppButtonStyle.Prominent,
            ) {
                if (dialog.isSubmitting) {
                    AppActivityIndicator(
                        modifier = Modifier.size(16.dp),
                        color = LocalContentColor.current,
                    )
                }
                AppText(
                    when {
                        dialog.isSubmitting -> locale.inventoryBundleDialogConsuming
                        allSelected -> locale.inventoryBundleDialogConsumeAll
                        else -> locale.inventoryBundleDialogConsumeSelected.replace("%d", selectedIds.size.toString())
                    },
                )
            }
        },
        dismissButton = {
            AppButton(
                onClick = { onDismiss(dontShowAgain) },
                enabled = !dialog.isSubmitting,
                style = AppButtonStyle.Plain,
            ) {
                AppText(locale.close)
            }
        },
    )
}

/**
 * Keeps the description, selection bar, error notice, and "don't show again" toggle pinned while
 * scrolling only the item list. Falls back to a single unified scroll container only when available
 * dialog height is too tight (e.g. compact landscape + large system font) so cards and footer remain
 * reachable.
 */
@Composable
private fun PromptDialogBody(
    description: @Composable () -> Unit,
    selectionSummary: (@Composable () -> Unit)?,
    error: (@Composable () -> Unit)?,
    dontShowAgain: (@Composable () -> Unit)?,
    listContent: LazyListScope.() -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val minPinnedHeight = (
        152.dp +
            (if (selectionSummary != null) 44.dp else 0.dp) +
            (if (error != null) 40.dp else 0.dp) +
            (if (dontShowAgain != null) 52.dp else 0.dp)
        ) * fontScale
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val usePinnedChrome = maxHeight >= minPinnedHeight
        if (usePinnedChrome) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                description()
                selectionSummary?.invoke()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = listContent,
                )
                error?.invoke()
                dontShowAgain?.invoke()
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "description") { description() }
                selectionSummary?.let { summary ->
                    item(key = "selection_summary") { summary() }
                }
                listContent()
                error?.let { err ->
                    item(key = "error") { err() }
                }
                dontShowAgain?.let { toggle ->
                    item(key = "dont_show_again") { toggle() }
                }
            }
        }
    }
}

@Composable
private fun SelectionSummaryRow(
    selectedCount: Int,
    totalCount: Int,
    allSelected: Boolean,
    enabled: Boolean,
    locale: LocaleStrings,
    onToggleAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(
            text = locale.freeStoreDialogSelectedCount
                .replace("%selected%", selectedCount.toString())
                .replace("%total%", totalCount.toString()),
            modifier = Modifier.weight(1f),
            style = AppTheme.type.caption1,
            color = AppTheme.colors.secondaryLabel,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        AppButton(
            onClick = onToggleAll,
            enabled = enabled,
            style = AppButtonStyle.Plain,
            size = AppButtonSize.Small,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            AppText(
                text = if (allSelected) locale.freeStoreDialogDeselectAll else locale.freeStoreDialogSelectAll,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FreeStoreListingCard(
    listing: FreeStoreListing,
    selected: Boolean,
    enabled: Boolean,
    locale: LocaleStrings,
    onToggle: (Boolean) -> Unit,
) {
    val contentAlpha = if (selected) 1f else 0.55f
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.m,
        color = AppTheme.colors.secondaryGroupedBackground,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = selected,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = onToggle,
                )
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.alpha(contentAlpha)) {
                PromptItemThumbnail(
                    imageUrl = listing.imageUrl,
                    fallbackIcon = AppIcons.Redeem,
                )
            }
            Column(
                modifier = Modifier.weight(1f).alpha(contentAlpha),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                AppText(
                    text = listing.displayName,
                    style = AppTheme.type.subheadlineEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (listing.isVrcPlusFree) {
                    AppCapsule(
                        text = locale.freeStoreDialogVrcPlusBadge,
                        tone = AppCapsuleTone.Tint,
                    )
                }
                listing.subtitle?.let { subtitle ->
                    AppText(
                        text = subtitle,
                        style = AppTheme.type.caption1,
                        color = AppTheme.colors.secondaryLabel,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AppCheckbox(
                checked = selected,
                onCheckedChange = null,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun InventoryBundleCard(
    bundle: ClaimableInventoryBundle,
    selected: Boolean,
    enabled: Boolean,
    locale: LocaleStrings,
    onToggle: (Boolean) -> Unit,
) {
    val title = bundle.name ?: locale.inventoryUnknownName
    val contentAlpha = if (selected) 1f else 0.55f
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = AppShapes.m,
        color = AppTheme.colors.secondaryGroupedBackground,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = selected,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = onToggle,
                )
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.alpha(contentAlpha)) {
                PromptItemThumbnail(
                    imageUrl = bundle.imageUrl,
                    fallbackIcon = AppIcons.Inventory,
                )
            }
            Column(
                modifier = Modifier.weight(1f).alpha(contentAlpha),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                AppText(
                    text = title,
                    style = AppTheme.type.subheadlineEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                bundle.description?.let { description ->
                    AppText(
                        text = description,
                        style = AppTheme.type.caption1,
                        color = AppTheme.colors.secondaryLabel,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AppCheckbox(
                checked = selected,
                onCheckedChange = null,
                enabled = enabled,
            )
        }
    }
}

/** Fixed 48 dp square decorative thumbnail keeps item rows aligned while text wraps freely beside it. */
@Composable
private fun PromptItemThumbnail(
    imageUrl: String?,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    if (!imageUrl.isNullOrBlank()) {
        AImage(
            imageData = imageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(48.dp).clip(AppShapes.s),
        )
    } else {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(AppShapes.s)
                .background(AppTheme.colors.fill),
            contentAlignment = Alignment.Center,
        ) {
            AppIcon(
                imageVector = fallbackIcon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = AppTheme.colors.secondaryLabel,
            )
        }
    }
}

@Composable
private fun DontShowAgainRow(
    checked: Boolean,
    enabled: Boolean,
    label: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.s)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppCheckbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
        AppText(
            text = label,
            modifier = Modifier
                .padding(end = 8.dp)
                .enabledAlpha(enabled),
            style = AppTheme.type.footnote,
            color = AppTheme.colors.secondaryLabel,
        )
    }
}

internal fun StoreAndBundleEvent.toToastText(locale: LocaleStrings): ToastText? = when (this) {
    is StoreAndBundleEvent.FreeItemsClaimed -> when {
        claimedCount > 0 && failedCount == 0 -> ToastText.Success(
            locale.freeStoreClaimSuccess.replace("%d", claimedCount.toString()),
        )
        claimedCount > 0 -> ToastText.Info(
            locale.freeStoreClaimPartialFailure
                .replace("%claimed%", claimedCount.toString())
                .replace("%failed%", failedCount.toString()),
        )
        failedCount > 0 -> ToastText.Error(locale.freeStoreClaimFailed)
        else -> null
    }

    is StoreAndBundleEvent.BundlesConsumed -> when {
        consumedCount > 0 && failedCount == 0 -> ToastText.Success(
            locale.inventoryBundleConsumeSuccess.replace("%d", consumedCount.toString()),
        )
        consumedCount > 0 -> ToastText.Info(
            locale.inventoryBundleConsumePartialFailure
                .replace("%consumed%", consumedCount.toString())
                .replace("%failed%", failedCount.toString()),
        )
        failedCount > 0 -> ToastText.Error(locale.inventoryBundleConsumeFailed)
        else -> null
    }

    StoreAndBundleEvent.ManualCheckUpToDate -> ToastText.Info(locale.settingsStoreBundlesUpToDate)
    StoreAndBundleEvent.ManualCheckFailed -> ToastText.Error(locale.settingsStoreBundlesCheckFailed)
    is StoreAndBundleEvent.InventoryChanged -> null
}
