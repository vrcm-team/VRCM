package io.github.vrcmteam.vrcm.presentation.screens.user

import androidx.compose.animation.*
import androidx.compose.animation.SharedTransitionScope.ResizeMode
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.presentation.animations.NoClip
import io.github.vrcmteam.vrcm.presentation.designsystem.*
import io.github.vrcmteam.vrcm.presentation.navigation.AppDetailRoute
import org.koin.compose.viewmodel.koinViewModel
import io.github.vrcmteam.vrcm.presentation.navigation.LocalNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.currentOrThrow
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.getAppPlatform
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.users.data.PlayerInteractionOverride
import io.github.vrcmteam.vrcm.network.api.attributes.FriendRequestStatus.*
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.files.resolveOriginalImageUrl
import io.github.vrcmteam.vrcm.presentation.compoments.*
import io.github.vrcmteam.vrcm.presentation.compoments.isHiddenWorld
import io.github.vrcmteam.vrcm.presentation.compoments.ToastText
import io.github.vrcmteam.vrcm.presentation.extensions.currentNavigator
import io.github.vrcmteam.vrcm.presentation.extensions.enableIf
import io.github.vrcmteam.vrcm.presentation.extensions.openUrl
import io.github.vrcmteam.vrcm.presentation.screens.auth.AuthAnimeScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.GalleryScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.GalleryPickerScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.ImagePreviewDialog
import io.github.vrcmteam.vrcm.presentation.screens.home.data.FriendLocation
import io.github.vrcmteam.vrcm.presentation.screens.group.GroupProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.group.data.GroupProfileVo
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.presentation.screens.world.RecentWorldsScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.components.FavoriteGroupBottomSheet
import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons
import io.github.vrcmteam.vrcm.presentation.supports.LanguageIcons
import io.github.vrcmteam.vrcm.presentation.supports.WebIcons
import io.github.vrcmteam.vrcm.presentation.supports.rememberConsumeRemainingUpwardScrollConnection
import io.github.vrcmteam.vrcm.network.api.users.data.LimitedUserGroup
import io.github.vrcmteam.vrcm.network.api.worlds.data.WorldData
import io.github.vrcmteam.vrcm.presentation.extensions.getInsetPadding
import io.github.vrcmteam.vrcm.network.api.worlds.data.FavoritedWorld
import io.github.vrcmteam.vrcm.network.api.avatars.data.AvatarData
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.avatar.currentSessionDeletedAvatarIds
import io.github.vrcmteam.vrcm.presentation.screens.avatar.data.AvatarProfileVo
import io.github.vrcmteam.vrcm.service.BoopResult
import io.github.vrcmteam.vrcm.service.data.ContentReportType
import io.github.vrcmteam.vrcm.service.data.ReportTarget
import io.github.vrcmteam.vrcm.service.InviteMessageAction
import io.github.vrcmteam.vrcm.service.FriendActivityEvent
import io.github.vrcmteam.vrcm.service.FriendActivityEventType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.koin.core.parameter.parametersOf

internal class OneShotScrollRestorer(savedPosition: Int) {
    private var pendingPosition = savedPosition.takeIf { it > 0 }

    fun consume(maxValue: Int): Int? {
        val position = pendingPosition ?: return null
        if (maxValue == Int.MAX_VALUE || maxValue < position) return null
        pendingPosition = null
        return position
    }
}

internal class OneShotEntranceAnimationGate {
    private var pending = true

    fun consume(): Boolean = pending.also { pending = false }
}

@Serializable
data class UserProfileScreen(
    private val userProfileVO: UserProfileVo,
    private val sharedSuffixKey: String = "",
    private val openActionMenuOnEntry: Boolean = false,
) : AppDetailRoute {
    @Transient
    private val groupEntranceAnimationGate = OneShotEntranceAnimationGate()

    @Transient
    private val actionMenuEntranceGate = OneShotEntranceAnimationGate()

    // Keep dialog/shared-element state distinct for profiles with different IDs.
    override val key = "UserProfileScreen:${userProfileVO.id}"

        @ExperimentalSharedTransitionApi
    @Composable
    override fun Content() {
        val currentNavigator = currentNavigator
        val userProfileScreenModel: UserProfileScreenModel = koinViewModel { parametersOf(userProfileVO) }
        val animateGroupEntrance = remember { groupEntranceAnimationGate.consume() }
        val localeStrings = strings
        val interactionLoadFailedMessage = localeStrings.profileInteractionLoadFailed
        val interactionClosedSuccessMessage = localeStrings.profileInteractionClosedSuccess
        val interactionRestoredSuccessMessage = localeStrings.profileInteractionRestoredSuccess
        val interactionUpdateFailedMessage = localeStrings.profileInteractionUpdateFailed
        val deletedAvatarIds = currentSessionDeletedAvatarIds()
        val visibleCreatedAvatars = remember(userProfileScreenModel.createdAvatars, deletedAvatarIds) {
            userProfileScreenModel.createdAvatars.filterNot { it.id in deletedAvatarIds }
        }
        // 入场共享元素转场落定前仅挂载首屏（横幅/头像/身份/简介），待转场结束再触发远端刷新与屏外重列表，避免转场中途掉帧。
        val sharedTransitionScope = LocalSharedTransitionScreenScope.current
        var hasSettledAfterTransition by remember(userProfileVO.id) {
            mutableStateOf(sharedTransitionScope?.isTransitionActive != true)
        }
        LaunchedEffect(userProfileVO.id, sharedTransitionScope) {
            if (hasSettledAfterTransition) return@LaunchedEffect
            if (sharedTransitionScope != null) {
                snapshotFlow { sharedTransitionScope.isTransitionActive }.first { !it }
            }
            hasSettledAfterTransition = true
        }

        LaunchedEffect(userProfileVO.id, hasSettledAfterTransition) {
            userProfileScreenModel.setPlayerChatboxModerationTarget(userProfileVO.id)
            userProfileScreenModel.setPlayerVoiceModerationTarget(userProfileVO.id)
            if (!hasSettledAfterTransition) return@LaunchedEffect
            userProfileScreenModel.refreshUser(userProfileVO.id)
            userProfileScreenModel.refreshPlayerBlockStatus(localeStrings.profileBlockStatusLoadFailed)
            userProfileScreenModel.refreshPlayerInteractionStatus(interactionLoadFailedMessage)
        }

        LaunchedEffect(Unit) {
            SharedFlowCentre.logout.collect {
                currentNavigator replaceAll AuthAnimeScreen(false)
            }
        }

        val currentUser = userProfileScreenModel.userState
        val playerBlockState by userProfileScreenModel.playerBlockState.collectAsState()
        val userGroups = userProfileScreenModel.userGroups
        val mutualGroups = userProfileScreenModel.mutualGroups
        val playerChatboxModerationState by userProfileScreenModel.playerChatboxModerationState.collectAsState()
        val playerVoiceModerationState by userProfileScreenModel.playerVoiceModerationState.collectAsState()
        val playerInteractionState by userProfileScreenModel.playerInteractionState.collectAsState()
        var bottomSheetIsVisible by remember {
            mutableStateOf(openActionMenuOnEntry && actionMenuEntranceGate.consume())
        }
        val sheetState = rememberAppSheetState(skipPartiallyExpanded = true)
        var openAlertDialog by remember { mutableStateOf(false) }
        var openEditProfileDialog by remember { mutableStateOf(false) }
        var openEditNoteDialog by remember { mutableStateOf(false) }
        var openBoopDialog by remember { mutableStateOf(false) }
        var openUnfriendDialog by remember { mutableStateOf(false) }
        var friendActionRunning by remember { mutableStateOf(false) }
        var pendingPlayerBlockChange by remember { mutableStateOf<Boolean?>(null) }
        var openReportDialog by remember { mutableStateOf(false) }
        var boopSending by remember { mutableStateOf(false) }
        var pendingInteractionOverride by remember(userProfileVO.id) {
            mutableStateOf<PlayerInteractionOverride?>(null)
        }
        var interactionSubmitting by remember(userProfileVO.id) { mutableStateOf(false) }
        var pendingImageInviteSelection by rememberSaveable { mutableStateOf<String?>(null) }
        val imageInviteState by userProfileScreenModel.imageInviteState.collectAsState()
        val imageInviteSentMessage = strings.imageInviteSent
        val inviteMessageSelection by userProfileScreenModel.inviteMessageSelection.collectAsState()
        val actionScope = rememberCoroutineScope()
        // Control showing favorite group management for Friend type
        var showFriendFavoriteSheet by remember { mutableStateOf(false) }

        // 保存/恢复滚动位置
        val outerScrollState = rememberScrollState()
        val innerScrollState = rememberScrollState()
        val outerScrollRestorer = remember {
            OneShotScrollRestorer(userProfileScreenModel.savedOuterScrollPosition)
        }
        val innerScrollRestorer = remember {
            OneShotScrollRestorer(userProfileScreenModel.savedInnerScrollPosition)
        }
        DisposableEffect(Unit) {
            onDispose {
                userProfileScreenModel.savedOuterScrollPosition = outerScrollState.value
                userProfileScreenModel.savedInnerScrollPosition = innerScrollState.value
            }
        }
        LaunchedEffect(outerScrollState.maxValue) {
            outerScrollRestorer.consume(outerScrollState.maxValue)?.let {
                outerScrollState.scrollTo(it)
            }
        }
        LaunchedEffect(innerScrollState.maxValue) {
            innerScrollRestorer.consume(innerScrollState.maxValue)?.let {
                innerScrollState.scrollTo(it)
            }
        }

        // Compact navigation recreates this entry after Gallery returns; consume the result once.
        LaunchedEffect(pendingImageInviteSelection) {
            val sessionId = pendingImageInviteSelection ?: return@LaunchedEffect
            userProfileScreenModel.finishImageInviteSelection(sessionId)
            if (!userProfileScreenModel.isImageInviteSelectionPending(sessionId)) {
                pendingImageInviteSelection = null
            }
        }

        LaunchedEffect(imageInviteState) {
            if (imageInviteState is ImageInviteUiState.Sent) {
                SharedFlowCentre.toastText.emit(ToastText.Success(imageInviteSentMessage))
                userProfileScreenModel.dismissImageInvite()
            }
        }

        val openImageInvitePicker = {
            userProfileScreenModel.beginImageInvite(currentUser.id)?.let { sessionId ->
                pendingImageInviteSelection = sessionId
                currentNavigator.push(GalleryPickerScreen(sessionId))
            }
            Unit
        }

        val (_, setDialogContent) = LocationDialogContent.current
        val decorations by userProfileScreenModel.decorations.collectAsState()
        val bannerVisual = remember(
            currentUser.bannerType,
            currentUser.bannerUrl,
            currentUser.bannerCustomUrl,
            currentUser.bannerColor,
            currentUser.currentAvatarImageUrl,
        ) {
            resolveProfileBanner(currentUser)
        }
        val avatarDisplayUrl = remember(
            currentUser.iconUrl,
            currentUser.userIcon,
            currentUser.profilePicOverride,
            currentUser.currentAvatarThumbnailImageUrl,
            currentUser.currentAvatarImageUrl,
        ) {
            resolveProfileAvatarDisplayUrl(currentUser)
        }
        val avatarPreviewUrl = remember(
            currentUser.iconUrl,
            currentUser.userIcon,
            currentUser.profilePicOverride,
            currentUser.currentAvatarThumbnailImageUrl,
            currentUser.currentAvatarImageUrl,
        ) {
            resolveProfileAvatarPreviewUrl(currentUser)
        }
        val openImagePreview: (String, String) -> Unit = { imageUrl, suffix ->
            val trimmedUrl = imageUrl.trim()
            if (trimmedUrl.isNotEmpty()) {
                val fileId = FileApi.findFileId(trimmedUrl)
                val fileName = "${currentUser.displayName.ifBlank { currentUser.id }}_$suffix"
                val dialog = if (fileId.isNotBlank()) {
                    ImagePreviewDialog(
                        fileId = fileId,
                        fileName = fileName,
                        fileExtension = ".png",
                        fileVersion = FileApi.findFileVersion(trimmedUrl).toIntOrNull(),
                        isPrintLayout = false,
                    )
                } else {
                    ImagePreviewDialog(
                        fileId = "${currentUser.id}_$suffix",
                        fileName = fileName,
                        fileExtension = ".png",
                        directImageUrl = trimmedUrl,
                        isPrintLayout = false,
                    )
                }
                setDialogContent(dialog)
            }
        }

        val bannerCachedPlaceholderKey = (bannerVisual as? ProfileBannerVisual.Image)?.let {
            profileBannerMemoryCacheKey(currentUser.id, it.displayUrl)
        }
        val normalizedAvatarUrl = rememberVrcAvatarImageUrl(avatarDisplayUrl).takeIf(String::isNotBlank)

        CompositionLocalProvider(LocalSharedSuffixKey provides sharedSuffixKey) {
            UserProfileScaffold(
                bannerSharedModifier = Modifier.sharedBoundsBy(
                    key = "${userProfileVO.id}ProfileBanner",
                    resizeMode = ResizeMode.scaleToBounds(ContentScale.Crop, Alignment.Center),
                    zIndexInOverlay = 0f,
                ),
                bannerEffectSharedModifier = Modifier.sharedBoundsBy(
                    key = "${userProfileVO.id}ProfileEffect",
                    resizeMode = ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
                    zIndexInOverlay = 1f,
                ),
                avatarSharedModifier = Modifier.sharedBoundsBy(
                    key = "${userProfileVO.id}UserIcon",
                    resizeMode = ResizeMode.scaleToBounds(ContentScale.Crop, Alignment.Center),
                    zIndexInOverlay = 2f,
                ),
                iconFrameSharedModifier = Modifier.sharedBoundsBy(
                    key = "${userProfileVO.id}UserIconFrame",
                    resizeMode = ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.Center),
                    zIndexInOverlay = 3f,
                    clipInOverlayDuringTransition = NoClip,
                ),
                banner = bannerVisual,
                bannerCachedPlaceholderKey = bannerCachedPlaceholderKey,
                avatarUrl = normalizedAvatarUrl,
                avatarCachedPlaceholderKey = normalizedAvatarUrl,
                iconFrame = decorations.iconFrame,
                profileEffect = decorations.profileEffect,
                onReturn = { currentNavigator.pop() },
                onMenu = { bottomSheetIsVisible = true },
                onBannerClick = { previewUrl -> openImagePreview(previewUrl, "banner") },
                onAvatarClick = {
                    if (avatarPreviewUrl.isNotBlank()) {
                        openImagePreview(avatarPreviewUrl, "avatar")
                    }
                },
                outerScrollState = outerScrollState,
                innerScrollState = innerScrollState,
                topBarActions = {
                    OfficialUrlShareButton(
                        url = "https://vrchat.com/home/user/${currentUser.id}",
                    )
                },
            ) { _, contentMinHeight ->
                ProfileContent(
                    currentUser = currentUser,
                    sharedUserId = userProfileVO.id,
                    friendLocation = userProfileScreenModel.friendLocation,
                    userGroups = userGroups,
                    mutualGroups = mutualGroups,
                    createdWorlds = userProfileScreenModel.createdWorlds,
                    createdAvatars = visibleCreatedAvatars,
                    favoritedWorlds = userProfileScreenModel.favoritedWorlds,
                    friendActivitySummary = userProfileScreenModel.friendActivitySummary,
                    friendActivityEvents = userProfileScreenModel.friendActivityEvents,
                    contentMinHeight = contentMinHeight,
                    animateGroupEntrance = animateGroupEntrance,
                    mountHeavySections = hasSettledAfterTransition,
                    onLoadWorlds = { userProfileScreenModel.loadCreatedWorlds(userProfileVO.id) },
                    onLoadAvatars = { userProfileScreenModel.loadCreatedAvatars() },
                    onLoadFavoritedWorlds = { userProfileScreenModel.loadFavoritedWorlds(userProfileVO.id) },
                )
            }
        }
        ABottomSheet(
            isVisible = bottomSheetIsVisible,
            sheetState = sheetState,
            onDismissRequest = { bottomSheetIsVisible = false }
        ) {
            SheetItems(
                currentUser = currentUser,
                userProfileScreenModel = userProfileScreenModel,
                hideSheet = { sheetState.hide() },
                onHideCompletion = {
                    if (!sheetState.isVisible) bottomSheetIsVisible = false
                },
                friendActionEnabled = !friendActionRunning,
                confirmUnfriend = { openUnfriendDialog = true },
                runFriendAction = { action ->
                    if (!friendActionRunning) {
                        friendActionRunning = true
                        actionScope.launch {
                            try {
                                val dismissJob = launch {
                                    sheetState.hide()
                                    if (!sheetState.isVisible) bottomSheetIsVisible = false
                                }
                                val succeeded = action()
                                dismissJob.join()
                                if (!succeeded) {
                                    bottomSheetIsVisible = true
                                    sheetState.show()
                                }
                            } finally {
                                friendActionRunning = false
                            }
                        }
                    }
                },
                openAlertDialog = { openAlertDialog = true },
                openEditProfileDialog = { openEditProfileDialog = true },
                onManageFriendFavorite = { showFriendFavoriteSheet = true },
                openEditNoteDialog = { openEditNoteDialog = true },
                boopEnabled = userProfileScreenModel.isBoopAllowed,
                openBoopDialog = { openBoopDialog = true },
                playerChatboxModerationState = playerChatboxModerationState,
                playerVoiceModerationState = playerVoiceModerationState,
                playerInteractionState = playerInteractionState,
                requestPlayerInteractionOverride = { pendingInteractionOverride = it },
                retryPlayerInteractionLoad = {
                    userProfileScreenModel.refreshPlayerInteractionStatus(interactionLoadFailedMessage)
                },
                playerBlockState = playerBlockState,
                retryPlayerBlockStatus = {
                    userProfileScreenModel.refreshPlayerBlockStatus(localeStrings.profileBlockStatusLoadFailed)
                },
                confirmPlayerBlockChange = { pendingPlayerBlockChange = it },
                openReportDialog = { openReportDialog = true },
                openImageInvitePicker = openImageInvitePicker,
                openInviteMessageSelection = { action ->
                    userProfileScreenModel.openInviteMessageSelection(
                        action = action,
                        targetUserId = currentUser.id,
                        targetDisplayName = currentUser.displayName,
                    )
                },
            )
        }
        if (openUnfriendDialog) {
            AppAlert(
                onDismissRequest = { if (!friendActionRunning) openUnfriendDialog = false },
                title = { AppText(localeStrings.profileUnfriendConfirmTitle) },
                text = { AppText(localeStrings.profileUnfriendConfirmMessage.replace("%name%", currentUser.displayName)) },
                confirmButton = {
                    AppButton(
                        enabled = !friendActionRunning,
                        role = AppButtonRole.Destructive,
                        onClick = {
                            if (!friendActionRunning) {
                                friendActionRunning = true
                                actionScope.launch {
                                    try {
                                        if (userProfileScreenModel.unfriend(currentUser.id, localeStrings.profileUnfriended)) {
                                            openUnfriendDialog = false
                                        }
                                    } finally {
                                        friendActionRunning = false
                                    }
                                }
                            }
                        },
                    ) {
                        if (friendActionRunning) AppActivityIndicator(Modifier.size(18.dp))
                        else AppText(localeStrings.profileUnfriend)
                    }
                },
                dismissButton = {
                    AppButton(text = localeStrings.cancel, enabled = !friendActionRunning, onClick = { openUnfriendDialog = false })
                },
            )
        }
        // Friend FavoriteType group management bottom sheet
        FavoriteGroupBottomSheet(
            isVisible = showFriendFavoriteSheet,
            favoriteId = currentUser.id,
            favoriteType = FavoriteType.Friend,
            onDismiss = { showFriendFavoriteSheet = false }
        )
        JsonAlertDialog(
            openAlertDialog = openAlertDialog,
            onDismissRequest = { openAlertDialog = false }
        ) {
            AppText(text = userProfileScreenModel.userJson)
        }
        // 编辑资料底部弹窗
        val editSuccessMsg = strings.editProfileUpdateSuccess
        val editFailureMsg = strings.editProfileUpdateFailed
        val profileSaveFailureMsg = strings.editProfileSaveFailed
        val avatarCopyingEnabledMessage = strings.editProfileAvatarCopyingEnabled
        val avatarCopyingDisabledMessage = strings.editProfileAvatarCopyingDisabled
        val profileUpdateState by userProfileScreenModel.profileUpdateState.collectAsState()
        val editableProfileBadges by userProfileScreenModel.editableProfileBadges.collectAsState()
        val editableProfileCosmetics by userProfileScreenModel.editableProfileCosmetics.collectAsState()
        val boopPrivacyState by userProfileScreenModel.boopPrivacyState.collectAsState()
        val avatarCopyingPrivacyState by userProfileScreenModel
            .avatarCopyingPrivacyState
            .collectAsState()
        EditProfileSheet(
            isVisible = openEditProfileDialog,
            currentUser = currentUser,
            profileUpdateState = profileUpdateState,
            boopPrivacyState = boopPrivacyState,
            avatarCopyingPrivacyState = avatarCopyingPrivacyState,
            editableBadges = editableProfileBadges,
            editableCosmetics = editableProfileCosmetics,
            onDismiss = { openEditProfileDialog = false },
            onStatusSave = { status, statusDescription ->
                userProfileScreenModel.updateUserProfile(status = status, statusDescription = statusDescription, successMessage = editSuccessMsg, failureMessage = profileSaveFailureMsg)
            },
            onLanguageSave = { languages ->
                userProfileScreenModel.updateUserProfile(languages = languages, successMessage = editSuccessMsg, failureMessage = profileSaveFailureMsg)
            },
            onPronounsSave = { pronouns ->
                userProfileScreenModel.updateUserProfile(pronouns = pronouns, successMessage = editSuccessMsg, failureMessage = profileSaveFailureMsg)
            },
            onBioSave = { bio ->
                userProfileScreenModel.updateUserProfile(bio = bio, successMessage = editSuccessMsg, failureMessage = profileSaveFailureMsg)
            },
            onBioLinksSave = { bioLinks ->
                userProfileScreenModel.updateUserProfile(
                    bioLinks = bioLinks,
                    successMessage = editSuccessMsg,
                    failureMessage = profileSaveFailureMsg,
                )
            },
            onBadgesLoad = userProfileScreenModel::loadEditableProfileBadges,
            onBadgesSave = { selectedIds ->
                userProfileScreenModel.updateProfileBadges(
                    selectedIds = selectedIds,
                    successMessage = editSuccessMsg,
                    failureMessage = profileSaveFailureMsg,
                )
            },
            onCosmeticsLoad = userProfileScreenModel::loadEditableProfileCosmetics,
            onIconFrameSave = { templateId ->
                userProfileScreenModel.updateUserProfile(
                    iconFrame = templateId,
                    successMessage = editSuccessMsg,
                    failureMessage = profileSaveFailureMsg,
                )
            },
            onProfileEffectSave = { templateId ->
                userProfileScreenModel.updateUserProfile(
                    profileEffect = templateId,
                    successMessage = editSuccessMsg,
                    failureMessage = profileSaveFailureMsg,
                )
            },
            onNameplateEffectSave = { templateId ->
                userProfileScreenModel.updateUserProfile(
                    nameplateEffect = templateId,
                    successMessage = editSuccessMsg,
                    failureMessage = profileSaveFailureMsg,
                )
            },
            onBoopPrivacyChange = { isEnabled ->
                userProfileScreenModel.updateBoopPrivacy(
                    isEnabled = isEnabled,
                    successMessage = editSuccessMsg,
                    failureMessage = editFailureMsg,
                )
            },
            onAvatarCopyingChange = { isAllowed ->
                userProfileScreenModel.updateAvatarCopyingPrivacy(
                    isAllowed = isAllowed,
                    successMessage = if (isAllowed) {
                        avatarCopyingEnabledMessage
                    } else {
                        avatarCopyingDisabledMessage
                    },
                )
            },
            onAvatarCopyingRetry = userProfileScreenModel::retryAvatarCopyingPrivacyLoad,
        )
        // 编辑备注弹窗
        val noteSavedMsg = strings.userNoteSaved
        EditNoteDialog(
            isVisible = openEditNoteDialog,
            initialNote = currentUser.note,
            onDismiss = { openEditNoteDialog = false },
            onSave = { note ->
                userProfileScreenModel.saveUserNote(note, noteSavedMsg)
                openEditNoteDialog = false
            }
        )
        val boopSuccessMessage = strings.profileBoopSuccess
        val boopCooldownMessage = strings.profileBoopAlreadySent
        val boopDisabledMessage = strings.profileBoopDisabled
        BoopSelectorDialog(
            visible = openBoopDialog,
            targetName = currentUser.displayName,
            sending = boopSending,
            onDismiss = { openBoopDialog = false },
            onSend = { payload ->
                if (!boopSending) {
                    actionScope.launch {
                        boopSending = true
                        val result = userProfileScreenModel.boop(
                            userId = currentUser.id,
                            payload = payload,
                            successMessage = boopSuccessMessage,
                            cooldownMessage = boopCooldownMessage,
                            disabledMessage = boopDisabledMessage,
                        )
                        boopSending = false
                        if (result == BoopResult.Sent) openBoopDialog = false
                    }
                }
            },
        )
        PlayerInteractionOverrideDialog(
            requestedOverride = pendingInteractionOverride,
            targetName = currentUser.displayName,
            submitting = interactionSubmitting,
            onDismiss = { if (!interactionSubmitting) pendingInteractionOverride = null },
            onConfirm = { requestedOverride ->
                if (!interactionSubmitting) {
                    actionScope.launch {
                        interactionSubmitting = true
                        val closing = requestedOverride == PlayerInteractionOverride.InteractOff
                        userProfileScreenModel.setPlayerInteractionOverride(
                            override = requestedOverride,
                            successMessage = if (closing) {
                                interactionClosedSuccessMessage
                            } else {
                                interactionRestoredSuccessMessage
                            },
                            failureMessage = interactionUpdateFailedMessage,
                        )
                        interactionSubmitting = false
                        pendingInteractionOverride = null
                    }
                }
            },
        )
        PlayerBlockConfirmationDialog(
            desiredBlockedState = pendingPlayerBlockChange,
            currentState = playerBlockState,
            displayName = currentUser.displayName,
            onDismiss = { pendingPlayerBlockChange = null },
            onConfirm = { blocked ->
                actionScope.launch {
                    val succeeded = userProfileScreenModel.setPlayerBlocked(
                        blocked = blocked,
                        successMessage = if (blocked) {
                            localeStrings.profileBlockSuccess
                        } else {
                            localeStrings.profileUnblockSuccess
                        },
                        failureMessage = if (blocked) {
                            localeStrings.profileBlockFailed
                        } else {
                            localeStrings.profileUnblockFailed
                        },
                    )
                    if (succeeded) pendingPlayerBlockChange = null
                }
            },
        )
        if (openReportDialog) {
            ContentReportSheet(
                target = ReportTarget(
                    type = ContentReportType.User,
                    contentId = currentUser.id,
                    displayName = currentUser.displayName,
                ),
                onDismiss = { openReportDialog = false },
            )
        }
        ImageInviteDialog(
            state = imageInviteState,
            targetName = currentUser.displayName,
            onSend = userProfileScreenModel::sendImageInvite,
            onRetryPreparation = userProfileScreenModel::retryImageInvitePreparation,
            onChooseAnother = openImageInvitePicker,
            onDismiss = userProfileScreenModel::dismissImageInvite,
        )
        val inviteSentMessage = strings.profileInviteSent
        val requestInviteSentMessage = strings.profileRequestInviteSent
        val notInInstanceMessage = strings.profileInviteNotInInstance
        InviteMessageSelectorDialog(
            state = inviteMessageSelection,
            onDismiss = userProfileScreenModel::dismissInviteMessageSelection,
            onRetry = userProfileScreenModel::retryInviteMessageSelection,
            onSend = { slot ->
                userProfileScreenModel.sendInviteMessage(
                    slot = slot,
                    successMessage = if (inviteMessageSelection?.action == InviteMessageAction.RequestInvite) {
                        requestInviteSentMessage
                    } else {
                        inviteSentMessage
                    },
                    notInInstanceMessage = notInInstanceMessage,
                )
            },
        )
    }

}

@Composable
private fun ColumnScope.SheetItems(
    currentUser: UserProfileVo,
    userProfileScreenModel: UserProfileScreenModel,
    hideSheet: suspend () -> Unit,
    onHideCompletion: () -> Unit,
    friendActionEnabled: Boolean,
    confirmUnfriend: () -> Unit,
    runFriendAction: (suspend () -> Boolean) -> Unit,
    openAlertDialog: () -> Unit,
    openEditProfileDialog: () -> Unit,
    onManageFriendFavorite: () -> Unit,
    openEditNoteDialog: () -> Unit,
    boopEnabled: Boolean,
    openBoopDialog: () -> Unit,
    playerChatboxModerationState: PlayerChatboxModerationState,
    playerVoiceModerationState: PlayerVoiceModerationState,
    playerInteractionState: PlayerInteractionState,
    requestPlayerInteractionOverride: (PlayerInteractionOverride) -> Unit,
    retryPlayerInteractionLoad: () -> Unit,
    playerBlockState: PlayerBlockState,
    retryPlayerBlockStatus: () -> Unit,
    confirmPlayerBlockChange: (Boolean) -> Unit,
    openReportDialog: () -> Unit,
    openImageInvitePicker: () -> Unit,
    openInviteMessageSelection: (InviteMessageAction) -> Unit,
) {
    val navigator = LocalNavigator.currentOrThrow
    val localeStrings = strings
    val scope = rememberCoroutineScope()
    var page by remember(currentUser.id) { mutableStateOf(ProfileActionPage.Overview) }
    var closing by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val nestedScrollConnection = rememberConsumeRemainingUpwardScrollConnection()
    val performAction: (() -> Unit) -> Unit = { action ->
        if (!closing) {
            closing = true
            scope.launch {
                try {
                    // 目标弹窗或页面立即响应点击，抽屉同时退场。
                    action()
                    hideSheet()
                    onHideCompletion()
                } finally {
                    closing = false
                }
            }
        }
    }
    LaunchedEffect(page) { scrollState.scrollTo(0) }
    LocalAppOverlayBackHandler.current?.invoke(page != ProfileActionPage.Overview) { page = ProfileActionPage.Overview }

    Column(Modifier.fillMaxWidth()) {
        ProfileActionHeader(currentUser, page, onBack = { page = ProfileActionPage.Overview }, onClose = { performAction {} })
        Column(
            Modifier.weight(1f, fill = false)
                .nestedScroll(nestedScrollConnection)
                .verticalScroll(scrollState)
                .padding(horizontal = AppSpacing.page)
                .padding(top = AppSpacing.s, bottom = AppSpacing.l),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.l),
        ) {
            when (page) {
                ProfileActionPage.Overview -> {
                    if (currentUser.isFriend && !currentUser.isSelf) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
                        ) {
                            ProfileQuickAction(localeStrings.profileBoop, AppIcons.Tap, enabled = boopEnabled && !closing) { performAction(openBoopDialog) }
                            ProfileQuickAction(localeStrings.profileRequestInvite, AppIcons.Envelope, enabled = !closing) {
                                performAction { openInviteMessageSelection(InviteMessageAction.RequestInvite) }
                            }
                            ProfileQuickAction(localeStrings.profileActionInvite, AppIcons.Share, enabled = !closing) { page = ProfileActionPage.Invite }
                        }
                    }
                    ProfileActionSection(localeStrings.profileActionManage) {
                        if (currentUser.isSelf) {
                            ProfileActionRow(localeStrings.profileEditProfile, AppIcons.Edit, { performAction(openEditProfileDialog) })
                            ProfileActionRow(localeStrings.profileViewGallery, AppIcons.Gallery, { performAction { navigator.push(GalleryScreen) } }, divider = true)
                            ProfileActionRow(localeStrings.recentWorldsTitle, AppIcons.DateRange, { performAction { navigator.push(RecentWorldsScreen) } }, divider = true)
                        } else {
                            ProfileActionRow(localeStrings.selectFavoriteGroup, AppIcons.FavoriteBorder, { performAction(onManageFriendFavorite) })
                            ProfileActionRow(localeStrings.userNoteEditTitle, AppIcons.Edit, { performAction(openEditNoteDialog) }, divider = true)
                        }
                        ProfileActionRow(
                            text = if (currentUser.isSelf) localeStrings.profileViewFriendNetwork else localeStrings.profileViewMutualFriends,
                            icon = AppIcons.Group,
                            divider = true,
                            onClick = {
                                performAction {
                                    if (currentUser.isSelf) navigator.push(FriendNetworkScreen)
                                    else navigator.push(MutualFriendsScreen(currentUser.id, currentUser.displayName))
                                }
                            },
                        )
                        if (!currentUser.isSelf && !currentUser.isFriend) {
                            FriendRequestSheetItem(currentUser, userProfileScreenModel, friendActionEnabled && !closing, runFriendAction)
                        }
                    }
                    ProfileActionSection(localeStrings.profileActionPreferences) {
                        if (!currentUser.isSelf) {
                            ProfileActionRow(localeStrings.profileActionInteraction, AppIcons.Settings, { page = ProfileActionPage.Interaction })
                        }
                        ProfileActionRow(localeStrings.profileActionMore, AppIcons.More, { page = ProfileActionPage.More }, divider = !currentUser.isSelf)
                    }
                }
                ProfileActionPage.Interaction -> {
                    ProfileActionSection(localeStrings.profileActionInteraction) {
                        PlayerInteractionSheetItem(
                            targetUserId = currentUser.id,
                            state = playerInteractionState,
                            performAction = performAction,
                            requestOverride = requestPlayerInteractionOverride,
                            retryLoad = retryPlayerInteractionLoad,
                        )
                        if (playerChatboxModerationState != PlayerChatboxModerationState.Unavailable) {
                            ProfileActionDivider()
                            PlayerChatboxModerationSheetItem(playerChatboxModerationState, userProfileScreenModel)
                        }
                        if (playerVoiceModerationState != PlayerVoiceModerationState.Unavailable) {
                            ProfileActionDivider()
                            PlayerVoiceModerationSheetItem(playerVoiceModerationState, userProfileScreenModel)
                        }
                    }
                }
                ProfileActionPage.Invite -> {
                    ProfileActionSection(localeStrings.profileActionInvite) {
                        ProfileActionRow(localeStrings.profileInviteToMyInstance, AppIcons.Envelope, {
                            performAction { openInviteMessageSelection(InviteMessageAction.Invite) }
                        })
                        ProfileActionRow(localeStrings.profileImageInvite, AppIcons.AddPhoto, { performAction(openImageInvitePicker) }, divider = true)
                    }
                }
                ProfileActionPage.More -> {
                    if (!currentUser.isSelf) {
                        ProfileActionSection(localeStrings.profileActionRelationship) {
                            val blockActionText = when {
                                !playerBlockState.isSessionAvailable -> localeStrings.profileBlockStatusUnavailable
                                playerBlockState.isLoading -> localeStrings.profileBlockStatusChecking
                                playerBlockState.loadFailed -> localeStrings.profileBlockStatusRetry
                                playerBlockState.isBlocked == true -> localeStrings.profileUnblock
                                playerBlockState.isBlocked == false -> localeStrings.profileBlock
                                else -> localeStrings.profileBlockStatusChecking
                            }
                            val blockActionEnabled = playerBlockState.isSessionAvailable &&
                                !playerBlockState.isLoading && !playerBlockState.isUpdating &&
                                (playerBlockState.loadFailed || playerBlockState.isBlocked != null)
                            ProfileActionRow(
                                text = blockActionText,
                                icon = AppIcons.Block,
                                enabled = blockActionEnabled && !closing,
                                destructive = true,
                                onClick = {
                                    if (playerBlockState.loadFailed) retryPlayerBlockStatus()
                                    else playerBlockState.isBlocked?.let { blocked -> performAction { confirmPlayerBlockChange(!blocked) } }
                                },
                            )
                            if (currentUser.isFriend && currentUser.friendRequestStatus == Completed) {
                                ProfileActionRow(localeStrings.profileUnfriend, AppIcons.PersonRemove, { performAction(confirmUnfriend) },
                                    enabled = friendActionEnabled && !closing, destructive = true, divider = true)
                            }
                        }
                        ProfileActionSection(localeStrings.profileActionSafety) {
                            ProfileActionRow(localeStrings.report, AppIcons.Shield, { performAction(openReportDialog) }, destructive = true)
                        }
                    }
                    ProfileActionSection(localeStrings.profileActionAdvanced) {
                        ProfileActionRow(localeStrings.profileViewJsonData, AppIcons.Storage, { performAction(openAlertDialog) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.PlayerInteractionSheetItem(
    targetUserId: String,
    state: PlayerInteractionState,
    performAction: (() -> Unit) -> Unit,
    requestOverride: (PlayerInteractionOverride) -> Unit,
    retryLoad: () -> Unit,
) {
    val localeStrings = strings
    val stateTarget = when (state) {
        PlayerInteractionState.Unavailable -> null
        is PlayerInteractionState.Checking -> state.targetUserId
        is PlayerInteractionState.Ready -> state.targetUserId
        is PlayerInteractionState.Updating -> state.targetUserId
        is PlayerInteractionState.Failed -> state.targetUserId
    }
    if (stateTarget != null && stateTarget != targetUserId) {
        ProfileModerationRow(text = localeStrings.profileInteractionClose, status = localeStrings.profileInteractionChecking, loading = true)
        return
    }

    when (state) {
        PlayerInteractionState.Unavailable -> ProfileModerationRow(
            text = localeStrings.profileInteractionClose,
            status = localeStrings.profileInteractionUnavailable,
        )
        is PlayerInteractionState.Checking -> ProfileModerationRow(
            text = localeStrings.profileInteractionClose,
            status = localeStrings.profileInteractionChecking,
            loading = true,
        )
        is PlayerInteractionState.Ready -> {
            val requestedOverride =
                if (state.snapshot.effectiveOverride == PlayerInteractionOverride.InteractOff) {
                    PlayerInteractionOverride.InteractOn
                } else {
                    PlayerInteractionOverride.InteractOff
                }
            ProfileModerationRow(
                text = localeStrings.profileInteractionClose,
                checked = state.snapshot.effectiveOverride == PlayerInteractionOverride.InteractOff,
                enabled = true,
                onClick = {
                    performAction { requestOverride(requestedOverride) }
                },
            )
        }
        is PlayerInteractionState.Updating -> ProfileModerationRow(
            text = localeStrings.profileInteractionClose,
            status = if (state.requestedOverride == PlayerInteractionOverride.InteractOff) {
                localeStrings.profileInteractionClosing
            } else {
                localeStrings.profileInteractionRestoring
            },
            loading = true,
        )
        is PlayerInteractionState.Failed -> ProfileModerationRow(
            text = localeStrings.profileInteractionClose,
            status = localeStrings.profileInteractionRetry,
            enabled = true,
            onClick = {
                val retryOverride = state.retryOverride
                if (retryOverride == null) {
                    retryLoad()
                } else {
                    performAction { requestOverride(retryOverride) }
                }
            },
        )
    }
}

@Composable
private fun PlayerInteractionOverrideDialog(
    requestedOverride: PlayerInteractionOverride?,
    targetName: String,
    submitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (PlayerInteractionOverride) -> Unit,
) {
    val requested = requestedOverride ?: return
    val localeStrings = strings
    val closing = requested == PlayerInteractionOverride.InteractOff
    AppAlert(
        onDismissRequest = onDismiss,
        title = {
            AppText(
                if (closing) localeStrings.profileInteractionCloseConfirmTitle
                else localeStrings.profileInteractionRestoreConfirmTitle,
            )
        },
        text = {
            AppText(
                (if (closing) localeStrings.profileInteractionCloseConfirmMessage
                else localeStrings.profileInteractionRestoreConfirmMessage)
                    .replace("%s", targetName),
            )
        },
        confirmButton = {
            AppButton(
                enabled = !submitting,
                onClick = { onConfirm(requested) },
                style = AppButtonStyle.Plain,
            ) {
                AppText(
                    when {
                        submitting && closing -> localeStrings.profileInteractionClosing
                        submitting -> localeStrings.profileInteractionRestoring
                        else -> localeStrings.confirm
                    },
                )
            }
        },
        dismissButton = {
            AppButton(enabled = !submitting, onClick = onDismiss, style = AppButtonStyle.Plain) {
                AppText(localeStrings.cancel)
            }
        },
    )
}

@Composable
private fun ColumnScope.PlayerChatboxModerationSheetItem(
    state: PlayerChatboxModerationState,
    screenModel: UserProfileScreenModel,
) {
    val localeStrings = strings
    val text = when (state) {
        PlayerChatboxModerationState.Unavailable -> return
        PlayerChatboxModerationState.Checking -> localeStrings.profileChatboxModerationChecking
        is PlayerChatboxModerationState.Failed -> localeStrings.profileChatboxModerationRetry
        is PlayerChatboxModerationState.Ready -> if (state.isMuted) {
            localeStrings.profileChatboxModerationUnmute
        } else {
            localeStrings.profileChatboxModerationMute
        }
        is PlayerChatboxModerationState.Updating -> if (state.willMute) {
            localeStrings.profileChatboxModerationMuting
        } else {
            localeStrings.profileChatboxModerationUnmuting
        }
    }
    val enabled = state is PlayerChatboxModerationState.Ready ||
        state is PlayerChatboxModerationState.Failed

    ProfileModerationRow(
        text = localeStrings.profileChatboxModerationMute,
        checked = (state as? PlayerChatboxModerationState.Ready)?.isMuted,
        status = text.takeUnless { state is PlayerChatboxModerationState.Ready },
        enabled = enabled,
        loading = state is PlayerChatboxModerationState.Checking || state is PlayerChatboxModerationState.Updating,
        onClick = {
            when (state) {
                is PlayerChatboxModerationState.Failed ->
                    screenModel.retryPlayerChatboxModeration()
                is PlayerChatboxModerationState.Ready ->
                    screenModel.togglePlayerChatboxModeration(
                        mutedMessage = localeStrings.profileChatboxModerationMuted,
                        unmutedMessage = localeStrings.profileChatboxModerationUnmuted,
                        failureMessage = localeStrings.profileChatboxModerationUpdateFailed,
                    )
                else -> Unit
            }
        },
    )
}

@Composable
private fun ColumnScope.PlayerVoiceModerationSheetItem(
    state: PlayerVoiceModerationState,
    screenModel: UserProfileScreenModel,
) {
    val localeStrings = strings
    val text = when (state) {
        PlayerVoiceModerationState.Unavailable -> return
        is PlayerVoiceModerationState.Checking -> localeStrings.profileVoiceModerationChecking
        is PlayerVoiceModerationState.Failed -> localeStrings.profileVoiceModerationRetry
        is PlayerVoiceModerationState.Ready -> if (state.isMuted) {
            localeStrings.profileVoiceModerationUnmute
        } else {
            localeStrings.profileVoiceModerationMute
        }
        is PlayerVoiceModerationState.Updating -> if (state.willMute) {
            localeStrings.profileVoiceModerationMuting
        } else {
            localeStrings.profileVoiceModerationUnmuting
        }
    }
    val enabled = state is PlayerVoiceModerationState.Ready ||
        state is PlayerVoiceModerationState.Failed

    ProfileModerationRow(
        text = localeStrings.profileVoiceModerationMute,
        checked = (state as? PlayerVoiceModerationState.Ready)?.isMuted,
        status = text.takeUnless { state is PlayerVoiceModerationState.Ready },
        enabled = enabled,
        loading = state is PlayerVoiceModerationState.Checking || state is PlayerVoiceModerationState.Updating,
        onClick = {
            when (state) {
                is PlayerVoiceModerationState.Failed -> screenModel.retryPlayerVoiceModeration()
                is PlayerVoiceModerationState.Ready -> screenModel.togglePlayerVoiceModeration(
                    mutedMessage = localeStrings.profileVoiceModerationMuted,
                    unmutedMessage = localeStrings.profileVoiceModerationUnmuted,
                    failureMessage = localeStrings.profileVoiceModerationUpdateFailed,
                )
                else -> Unit
            }
        },
    )
}

@Composable
private fun PlayerBlockConfirmationDialog(
    desiredBlockedState: Boolean?,
    currentState: PlayerBlockState,
    displayName: String,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    val blocked = desiredBlockedState ?: return
    val localeStrings = strings
    val canSubmit = !currentState.isUpdating && currentState.isBlocked == !blocked
    AppAlert(
        onDismissRequest = { if (!currentState.isUpdating) onDismiss() },
        title = {
            AppText(
                if (blocked) {
                    localeStrings.profileBlockConfirmTitle
                } else {
                    localeStrings.profileUnblockConfirmTitle
                }
            )
        },
        text = {
            AppText(
                (if (blocked) {
                    localeStrings.profileBlockConfirmMessage
                } else {
                    localeStrings.profileUnblockConfirmMessage
                }).replace("%name%", displayName)
            )
        },
        confirmButton = {
            AppButton(
                enabled = canSubmit,
                onClick = { onConfirm(blocked) },
                style = AppButtonStyle.Prominent,
            ) {
                if (currentState.isUpdating) {
                    AppActivityIndicator(
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    AppText(if (blocked) localeStrings.profileBlock else localeStrings.profileUnblock)
                }
            }
        },
        dismissButton = {
            AppButton(
                enabled = !currentState.isUpdating,
                onClick = onDismiss,
                style = AppButtonStyle.Plain,
            ) {
                AppText(localeStrings.cancel)
            }
        },
    )
}

@Composable
private fun ColumnScope.FriendRequestSheetItem(
    currentUser: UserProfileVo,
    userProfileScreenModel: UserProfileScreenModel,
    enabled: Boolean,
    runAction: (suspend () -> Boolean) -> Unit,
) {
    val localeStrings = strings
    val action: Pair<String, suspend () -> Boolean>? = when {
        // 当前用户不是朋友且不是自己
        !currentUser.isFriend && !currentUser.isSelf -> {
            when (currentUser.friendRequestStatus) {
                // 状态为Null,则发送好友请求
                Null -> localeStrings.profileSendFriendRequest to {
                    userProfileScreenModel.sendFriendRequest(currentUser.id, localeStrings.profileFriendRequestSent)
                }
                // 状态为Outgoing,则取消发送好友请求
                Outgoing -> localeStrings.profileDeleteFriendRequest to {
                    userProfileScreenModel.deleteFriendRequest(
                        currentUser.id,
                        localeStrings.profileFriendRequestDeleted
                    )
                }

                // 状态为Incoming,则接受好友请求
                Incoming -> localeStrings.profileAcceptFriendRequest to {
                    userProfileScreenModel.acceptFriendRequest(
                        currentUser.id,
                        localeStrings.profileFriendRequestAccepted
                    )
                }

                else -> null
            }
        }
        else -> null
    }

    if (action == null) return

    ProfileActionRow(
        text = action.first,
        icon = AppIcons.Person,
        enabled = enabled,
        divider = true,
        onClick = { runAction(action.second) },
    )
}

@Composable
private fun JsonAlertDialog(
    openAlertDialog: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    if (openAlertDialog) {
        AppAlert(
            icon = {
                AppIcon(AppIcons.Person, contentDescription = "AlertDialogIcon")
            },
            text = {
                Box(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        content()
                    }
                }
            },
            onDismissRequest = onDismissRequest,
            confirmButton = {
                AppButton(
                    onClick = onDismissRequest,
                    style = AppButtonStyle.Plain,
                ) {
                    AppText("Back")
                }
            }
        )
    }
}

@Composable
private fun ColumnScope.ProfileContent(
    currentUser: UserProfileVo?,
    sharedUserId: String,
    friendLocation: FriendLocation?,
    userGroups: List<LimitedUserGroup>,
    mutualGroups: List<LimitedUserGroup>,
    createdWorlds: List<WorldData>,
    createdAvatars: List<AvatarData>,
    favoritedWorlds: List<Pair<String, List<FavoritedWorld>>>,
    friendActivitySummary: io.github.vrcmteam.vrcm.service.FriendActivitySummary?,
    friendActivityEvents: List<io.github.vrcmteam.vrcm.service.FriendActivityEvent>,
    contentMinHeight: Dp,
    animateGroupEntrance: Boolean,
    mountHeavySections: Boolean,
    onLoadWorlds: () -> Unit,
    onLoadAvatars: () -> Unit,
    onLoadFavoritedWorlds: () -> Unit,
) {
    if (currentUser == null) return
    val sharedSuffixKey = LocalSharedSuffixKey.current
    val navigator = currentNavigator
    val scope = rememberCoroutineScope()
    val localeStrings = strings

    // 加载创建的世界和模型（延后到入场共享转场落定后触发，避免转场中途并发网络/列表重组）
    LaunchedEffect(currentUser.id, currentUser.isSelf, mountHeavySections) {
        if (!mountHeavySections) return@LaunchedEffect
        onLoadWorlds()
        onLoadFavoritedWorlds()
        if (currentUser.isSelf) {
            onLoadAvatars()
        }
    }

    UserProfileIdentity(
        userProfileVO = currentUser,
        sharedUserId = sharedUserId,
    )

    var isSelected by remember { mutableStateOf(false) }
    // LocationCard: show the room of this user and friends in the same room
    friendLocation?.let { loc ->
        val navigator = currentNavigator
        val locationSharedSuffixKey = "UER:$sharedSuffixKey"
        // 创建临时的 WorldProfileVo
        val onClickWorldImage = { transitionSuffixKey: String ->
            val homeInstanceVo = friendLocation.instants.value
            val tempWorldProfileVo = WorldProfileVo(homeInstanceVo)
            navigator push WorldProfileScreen(
                worldProfileVO = tempWorldProfileVo,
                location = friendLocation.location,
                sharedSuffixKey = transitionSuffixKey,
                sharedImageCacheKey = homeInstanceVo.worldImageUrl,
            )
        }

        // 防止当前用户的共享元素冲突
        CompositionLocalProvider(LocalSharedSuffixKey provides locationSharedSuffixKey) {
            LocationCard(
                modifier = Modifier.fillMaxWidth(),
                location = loc,
                isSelected = isSelected,
                onClickWorldImage = onClickWorldImage,
                onClickLocationCard = { isSelected = !isSelected },
                travelingIds = loc.travelingIds.value,
                isCurrentUserLocation = currentUser.isSelf,
            ) { friends ->
                UserIconsRow(
                    modifier = Modifier.fillMaxWidth(),
                    instanceId = loc.location,
                    friends = friends,
                    onClickUserIcon = { user, transitionSuffixKey ->
                        navigator replace UserProfileScreen(
                            userProfileVO = UserProfileVo(user),
                            sharedSuffixKey = transitionSuffixKey,
                        )
                    }
                )
            }
        }
    }

    // 个人简介
    val latestBioChange = remember(friendActivityEvents) {
        friendActivityEvents
            .asSequence()
            .filter { it.type == FriendActivityEventType.BioChanged }
            .maxByOrNull { it.occurredAtMillis }
    }
    BottomCardTab(
        bioMinHeight = contentMinHeight,
        userProfileVO = currentUser,
        latestBioChange = latestBioChange,
    )

    // 简介以下均为首屏外重列表（群组/世界/模型/收藏），等 300ms 转场结束后再挂载，零视觉跳动且大幅降低转场布局压力。
    if (!mountHeavySections) return

    if (!currentUser.isSelf && friendActivitySummary != null) {
        FriendActivitySection(
            summary = friendActivitySummary,
            events = friendActivityEvents,
        )
    }

    if (!currentUser.isSelf) {
        UserGroupsSection(
            groups = mutualGroups,
            title = strings.userMutualGroups,
            animateEntrance = animateGroupEntrance,
            onGroupClick = { group ->
                navigator push GroupProfileScreen(
                    groupProfileVo = GroupProfileVo(group),
                    sharedSuffixKey = sharedSuffixKey
                )
            }
        )
    }

    UserGroupsSection(
        groups = userGroups,
        animateEntrance = animateGroupEntrance,
        onGroupClick = { group ->
            navigator push GroupProfileScreen(
                groupProfileVo = GroupProfileVo(group),
                sharedSuffixKey = sharedSuffixKey
            )
        }
    )

    // 创建的世界（在个人简介下方）
    UserCreatedWorldsSection(
        worlds = createdWorlds,
        sharedSuffixKey = sharedSuffixKey,
        onWorldClick = { world ->
            if (world.isHiddenWorld()) {
                scope.launch {
                    SharedFlowCentre.toastText.emit(ToastText.Info(localeStrings.hiddenWorldCannotView))
                }
            } else {
                navigator push WorldProfileScreen(
                    worldProfileVO = WorldProfileVo(world).copy(
                        worldImageUrl = resolveOriginalImageUrl(world.imageUrl, world.thumbnailImageUrl)
                    ),
                    sharedSuffixKey = sharedSuffixKey,
                    sharedKeyPrefix = "Created_",
                    sharedImageCacheKey = resolveOriginalImageUrl(
                        world.imageUrl,
                        world.thumbnailImageUrl,
                    ),
                )
            }
        }
    )

    // 创建的模型（仅自己可见，在个人简介下方）
    if (currentUser.isSelf) {
        UserCreatedAvatarsSection(
            avatars = createdAvatars,
            sharedSuffixKey = sharedSuffixKey,
        )
    }

    // 收藏的世界（在创建的模型下方）
    UserFavoritedWorldsSection(
        groupedWorlds = favoritedWorlds,
        sharedSuffixKey = sharedSuffixKey,
        onWorldClick = { world ->
            if (world.id == "???") {
                scope.launch {
                    SharedFlowCentre.toastText.emit(ToastText.Info(localeStrings.hiddenWorldCannotView))
                }
            } else {
                navigator push WorldProfileScreen(
                    worldProfileVO = WorldProfileVo(
                        worldId = world.id,
                        worldName = world.name,
                        worldImageUrl = resolveOriginalImageUrl(world.imageUrl, world.thumbnailImageUrl),
                        thumbnailImageUrl = world.thumbnailImageUrl?.ifBlank { null },
                        worldDescription = world.description.orEmpty(),
                        authorID = world.authorId,
                        authorName = world.authorName,
                        capacity = world.capacity ?: 0,
                        recommendedCapacity = world.recommendedCapacity ?: 0,
                        visits = world.visits ?: 0,
                        favorites = world.favorites ?: 0,
                        heat = world.heat ?: 0,
                        popularity = world.popularity ?: 0,
                        featured = world.featured,
                        tags = world.tags.filter { it.startsWith("author_tag_") }
                            .map { it.substringAfter("author_tag_") },
                        releaseStatus = world.releaseStatus,
                        version = world.version,
                        createdAt = world.createdAt,
                        updatedAt = world.updatedAt,
                        publicationDate = world.publicationDate,
                        labsPublicationDate = world.labsPublicationDate
                    ),
                    sharedSuffixKey = sharedSuffixKey,
                    sharedKeyPrefix = "Fav_",
                    sharedImageCacheKey = resolveOriginalImageUrl(
                        world.imageUrl,
                        world.thumbnailImageUrl,
                    ),
                )
            }
        }
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun UserGroupsSection(
    groups: List<LimitedUserGroup>,
    title: String = strings.groups,
    animateEntrance: Boolean = true,
    onGroupClick: (LimitedUserGroup) -> Unit,
) {
    if (groups.isEmpty()) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SectionHeader(title = title)
        val shownGroups = rememberStaggeredReveal(
            items = groups.distinctBy(LimitedUserGroup::groupId),
            animateEntrance = animateEntrance,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(shownGroups, key = { _, group -> group.groupId }) { index, group ->
                AppSurface(
                    modifier = Modifier
                        .animateItem(fadeInSpec = entranceFadeSpec(index))
                        .width(180.dp)
                        .height(88.dp)
                        .clip(AppShapes.l)
                        .clickable { onGroupClick(group) },
                    color = AppTheme.colors.secondaryGroupedBackground,
                    contentColor = AppTheme.colors.tint
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GroupIcon(
                                iconUrl = group.iconUrl,
                                size = 36.dp,
                                modifier = Modifier.sharedBoundsBy("${group.groupId}GroupIcon")
                            )
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    AppText(
                                        modifier = Modifier
                                            .weight(1f)
                                            .sharedBoundsBy(
                                                key = groupNameSharedKey(group.groupId),
                                                resizeMode = SharedTextBoundsResizeMode,
                                            ),
                                        text = group.name,
                                        style = AppTheme.type.subheadline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (group.isRepresenting) {
                                        ATooltipBox(
                                            tooltip = { AppText(strings.groupRepresentationEnabled) },
                                        ) {
                                            AppIcon(
                                                imageVector = AppIcons.CheckCircle,
                                                contentDescription = strings.groupRepresentationEnabled,
                                                modifier = Modifier.size(16.dp),
                                                tint = AppTheme.colors.secondaryTint,
                                            )
                                        }
                                    }
                                }
                                if (group.shortCode.isNotBlank()) {
                                    AppText(
                                        text = "#${group.shortCode}",
                                        style = AppTheme.type.caption2Emphasized,
                                        color = AppTheme.colors.secondaryLabel,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        AppText(
                            text = "${group.memberCount} ${strings.groupMembers}",
                            style = AppTheme.type.caption2Emphasized,
                            color = AppTheme.colors.secondaryLabel,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * 区域标题（标题 + 可选计数）
 */
@Composable
private fun SectionHeader(
    title: String,
    countText: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AppText(
            text = title,
            style = AppTheme.type.headline,
            color = AppTheme.colors.label
        )
        if (countText != null) {
            AppText(
                text = countText,
                style = AppTheme.type.caption2Emphasized,
                color = AppTheme.colors.secondaryLabel
            )
        }
    }
}

/**
 * 堆叠卡片列表：多卡片重叠效果，点击跳转新页面展开
 * @param detailTitle 新页面标题
 * @param onNavigateToDetail 点击堆叠卡片时跳转到详情页
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun <T> StackedLocationCardList(
    items: List<T>,
    key: (T) -> Any,
    imageUrl: (T) -> String?,
    title: (T) -> String,
    subtitle: (T) -> String,
    detailTitle: String,
    label: String? = null,
    imageModifier: @Composable (T, Modifier) -> Modifier = { _, m -> m },
    onClickItem: ((T) -> Unit)? = null,
    onNavigateToDetail: (List<T>) -> Unit,
) {
    if (items.isEmpty()) return
    val firstItem = items.first()

    // 非 lazy 作用域无法使用 animateItem，用等效的纯淡入入场
    val entranceAlpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entranceAlpha.animateTo(1f, entranceFadeSpec())
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(128.dp)
            .clip(AppShapes.l)
            .graphicsLayer { alpha = entranceAlpha.value }
            .clickable {
                if (items.size == 1) {
                    onClickItem?.invoke(firstItem)
                } else {
                    onNavigateToDetail(items)
                }
            }
    ) {
        // 后方堆叠卡片（与 StackedCards 一致的堆叠方式）
        val visibleCount = minOf(3, items.size)
        for (i in visibleCount - 1 downTo 1) {
            val baseOffset = 10.dp * i
            val baseScale = 1f - (0.1f * i)
            val baseAlpha = 1f - (0.25f * i)
            AppSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        translationY = -baseOffset.toPx()
                        scaleX = baseScale
                        scaleY = baseScale
                        alpha = baseAlpha
                    },
                shape = AppShapes.l,
                color = AppTheme.colors.fill
            ) {}
        }

        // 前方主卡片
        AppSurface(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .align(Alignment.BottomCenter),
            shape = AppShapes.l
        ) {
            Row(
                modifier = Modifier.padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AImage(
                    modifier = Modifier
                        .sharedBoundsBy("${detailTitle}_${key(firstItem)}_StackedImage")
                        .weight(0.5f)
                        .clip(
                            RoundedCornerShape(
                                topStart = 16.dp, topEnd = 8.dp,
                                bottomStart = 16.dp, bottomEnd = 8.dp
                            )
                        )
                        .let { modifier ->
                            if (shouldShareStackedCardWithItemDetail(items.size)) {
                                imageModifier(firstItem, modifier)
                            } else {
                                modifier
                            }
                        },
                    imageData = imageUrl(firstItem),
                    contentDescription = null
                )
                Column(
                    modifier = Modifier
                        .weight(0.5f)
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppText(
                        text = title(firstItem),
                        style = AppTheme.type.headline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AppTheme.colors.tint
                    )
                    AppText(
                        text = subtitle(firstItem),
                        style = AppTheme.type.caption1,
                        // 堆叠时右下角有"+N"角标，少排一行给它让位
                        maxLines = if (items.size > 1) 2 else 3,
                        overflow = TextOverflow.Ellipsis,
                        color = AppTheme.colors.secondaryLabel
                    )
                }
            }
        }

        // 标签气泡（左上角）
        if (label != null) {
            AppSurface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp),
                shape = AppShapes.s,
                color = AppTheme.colors.fill
            ) {
                AppText(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    text = label,
                    style = AppTheme.type.caption2Emphasized,
                    color = AppTheme.colors.label,
                    maxLines = 1
                )
            }
        }

        // 剩余数量指示器（底部右侧，与 StackedCards 一致）
        if (items.size > 1) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 12.dp, end = 16.dp)
                    .background(
                        color = AppTheme.colors.tint,
                        shape = AppShapes.capsule
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                AppText(
                    text = "+${items.size - 1}",
                    color = AppTheme.colors.onTint,
                    style = AppTheme.type.caption1Emphasized
                )
            }
        }
    }
}

/**
 * 详情页顶部栏：标题居中，配色与用户界面下拉状态一致
 */
@Composable
private fun DetailTopBar(
    title: String,
    sysTopPadding: Dp,
    onReturn: () -> Unit,
) {
    AppSurface(
        color = AppTheme.colors.secondaryGroupedBackground,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = sysTopPadding)
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconButton(onClick = onReturn) {
                AppIcon(
                    imageVector = AppIcons.ArrowBackIosNew,
                    contentDescription = "Back",
                    tint = AppTheme.colors.tint
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            AppText(
                text = title,
                style = AppTheme.type.headline,
                fontWeight = FontWeight.Bold,
                color = AppTheme.colors.tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Spacer(modifier = Modifier.weight(1f))
            // 占位，保持标题居中
            Spacer(modifier = Modifier.size(48.dp))
        }
    }
}

/**
 * 卡片列表项数据（可序列化，用于详情页）
 */
@Serializable
data class CardItemVo(
    val id: String,
    val listKey: String = id,
    val imageUrl: String?,
    val thumbnailUrl: String?,
    val title: String,
    val subtitle: String,
    val authorName: String = "",
    val avatarData: AvatarData? = null,
    val worldProfileVO: WorldProfileVo? = null,
)

/**
 * 卡片导航类型
 */
@Serializable
enum class CardScreenType {
    WORLD, AVATAR, FAVORITED_WORLD
}

internal fun worldImageSharedKey(sharedKeyPrefix: String, worldId: String): String? =
    if (worldId == "???") null else "${sharedKeyPrefix}${worldId}WorldImage"

internal fun shouldShareStackedCardWithItemDetail(itemCount: Int): Boolean = itemCount == 1

/**
 * 卡片列表详情页（非泛型，仅携带可序列化数据）
 */
@Serializable
class CardListDetailScreen(
    private val title: String,
    private val items: List<CardItemVo>,
    private val sectionKey: String,
    private val screenType: CardScreenType,
    private val sharedSuffixKey: String = "",
    private val sharedKeyPrefix: String = "",
) : AppDetailRoute {
    @Transient
    private val entranceAnimationGate = OneShotEntranceAnimationGate()

    @Composable
    override fun Content() {
        val navigator = currentNavigator
        val scope = rememberCoroutineScope()
        val animateListEntrance = remember { entranceAnimationGate.consume() }
        val deletedAvatarIds = currentSessionDeletedAvatarIds()
        val visibleItems = remember(items, screenType, deletedAvatarIds) {
            if (screenType == CardScreenType.AVATAR) {
                items.filterNot { it.id in deletedAvatarIds }
            } else {
                items
            }
        }
        val hiddenWorldCannotViewText = strings.hiddenWorldCannotView
        val sysTopPadding = getInsetPadding(WindowInsets::getTop)
        CompositionLocalProvider(LocalSharedSuffixKey provides sharedSuffixKey) {
            AppSurface(
                modifier = Modifier.fillMaxSize(),
                color = AppTheme.colors.secondaryGroupedBackground
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    DetailTopBar(
                        title = title,
                        sysTopPadding = sysTopPadding,
                        onReturn = { navigator.pop() }
                    )
                    CardListContent(
                        items = visibleItems,
                        key = { it.listKey },
                        imageUrl = { it.imageUrl ?: it.thumbnailUrl },
                        itemTitle = { it.title },
                        itemSubtitle = { it.subtitle },
                        sectionKey = sectionKey,
                        animateEntrance = animateListEntrance,
                        imageModifier = when (screenType) {
                            CardScreenType.WORLD, CardScreenType.FAVORITED_WORLD -> { item, modifier ->
                                worldImageSharedKey(sharedKeyPrefix, item.id)
                                    ?.let { modifier.sharedBoundsBy(it) }
                                    ?: modifier
                            }
                            CardScreenType.AVATAR -> { item, modifier ->
                                modifier.sharedBoundsBy("${item.id}AvatarImage")
                            }
                        },
                        onClickItem = { item ->
                            when (screenType) {
                                CardScreenType.WORLD, CardScreenType.FAVORITED_WORLD -> {
                                    if (item.id == "???") {
                                        scope.launch {
                                            SharedFlowCentre.toastText.emit(ToastText.Info(hiddenWorldCannotViewText))
                                        }
                                    } else {
                                        navigator push WorldProfileScreen(
                                            worldProfileVO = item.worldProfileVO ?: WorldProfileVo(
                                                worldId = item.id,
                                                worldName = item.title,
                                                worldImageUrl = item.imageUrl,
                                                thumbnailImageUrl = item.thumbnailUrl,
                                                authorName = item.authorName
                                            ),
                                            sharedSuffixKey = sharedSuffixKey,
                                            sharedKeyPrefix = sharedKeyPrefix,
                                            sharedImageCacheKey = item.imageUrl ?: item.thumbnailUrl,
                                        )
                                    }
                                }
                                CardScreenType.AVATAR -> {
                                    item.avatarData?.let { avatar ->
                                        navigator push AvatarProfileScreen(
                                            avatarProfileVo = AvatarProfileVo(avatar),
                                            sharedSuffixKey = sharedSuffixKey,
                                            sharedImageCacheKey = item.imageUrl ?: item.thumbnailUrl,
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * 卡片列表详情页通用内容
 */
@Composable
private fun <T> CardListContent(
    items: List<T>,
    key: (T) -> Any,
    imageUrl: (T) -> String?,
    itemTitle: (T) -> String,
    itemSubtitle: (T) -> String,
    sectionKey: String = "",
    animateEntrance: Boolean = true,
    imageModifier: @Composable (T, Modifier) -> Modifier = { _, m -> m },
    onClickItem: ((T) -> Unit)? = null,
) {
    val shownItems = rememberStaggeredReveal(items, animateEntrance)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = 8.dp, bottom = getInsetPadding(12, WindowInsets::getBottom) + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(shownItems, key = { _, item -> key(item) }) { index, item ->
            AppSurface(
                modifier = Modifier
                    .animateItem(fadeInSpec = entranceFadeSpec(index))
                    .fillMaxWidth()
                    .height(108.dp)
                    .clip(AppShapes.l)
                    .then(if (onClickItem != null) Modifier.clickable { onClickItem(item) } else Modifier),
                shape = AppShapes.l
            ) {
                Row(
                    modifier = Modifier.padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AImage(
                        modifier = imageModifier(
                            item,
                            Modifier
                                .sharedBoundsBy("${sectionKey}_${key(item)}_StackedImage")
                                .weight(0.4f)
                                .clip(
                                    RoundedCornerShape(
                                        topStart = 16.dp, topEnd = 8.dp,
                                        bottomStart = 16.dp, bottomEnd = 8.dp
                                    )
                                )
                        ),
                        imageData = imageUrl(item),
                        contentDescription = null
                    )
                    Column(
                        modifier = Modifier
                            .weight(0.6f)
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AppText(
                            text = itemTitle(item),
                            style = AppTheme.type.headline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = AppTheme.colors.tint
                        )
                        AppText(
                            text = itemSubtitle(item),
                            style = AppTheme.type.caption1,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = AppTheme.colors.secondaryLabel
                        )
                    }
                }
            }
        }
    }
}

/**
 * 用户创建的世界列表组件
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun UserCreatedWorldsSection(
    worlds: List<WorldData>,
    sharedSuffixKey: String = "",
    onWorldClick: (WorldData) -> Unit,
) {
    if (worlds.isEmpty()) return
    val navigator = currentNavigator
    val createdWorldsTitle = strings.userCreatedWorlds
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SectionHeader(title = createdWorldsTitle)
        StackedLocationCardList(
            items = worlds,
            key = { it.id },
            imageUrl = { resolveOriginalImageUrl(it.imageUrl, it.thumbnailImageUrl) },
            title = { it.name },
            subtitle = { it.description ?: "" },
            detailTitle = createdWorldsTitle,
            imageModifier = { item, modifier -> modifier.sharedBoundsBy("Created_${item.id}WorldImage") },
            onClickItem = onWorldClick,
            onNavigateToDetail = { list ->
                navigator push CardListDetailScreen(
                    title = createdWorldsTitle,
                    items = list.map { world ->
                        CardItemVo(
                            id = world.id,
                            imageUrl = resolveOriginalImageUrl(world.imageUrl, world.thumbnailImageUrl),
                            thumbnailUrl = null,
                            title = world.name,
                            subtitle = world.description ?: "",
                            authorName = world.authorName,
                            worldProfileVO = WorldProfileVo(world).copy(
                                worldImageUrl = resolveOriginalImageUrl(world.imageUrl, world.thumbnailImageUrl)
                            )
                        )
                    },
                    sectionKey = createdWorldsTitle,
                    screenType = CardScreenType.WORLD,
                    sharedSuffixKey = sharedSuffixKey,
                    sharedKeyPrefix = "Created_"
                )
            }
        )
    }
}

/**
 * 用户创建的模型列表组件
 */
@Composable
private fun UserCreatedAvatarsSection(
    avatars: List<AvatarData>,
    sharedSuffixKey: String = "",
) {
    if (avatars.isEmpty()) return
    val navigator = currentNavigator
    val createdAvatarsTitle = strings.userCreatedAvatars
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SectionHeader(title = createdAvatarsTitle)
        StackedLocationCardList(
            items = avatars,
            key = { it.id },
            imageUrl = { resolveOriginalImageUrl(it.imageUrl, it.thumbnailImageUrl) },
            title = { it.name },
            subtitle = { it.description ?: it.authorName },
            detailTitle = createdAvatarsTitle,
            imageModifier = { item, modifier -> modifier.sharedBoundsBy("${item.id}AvatarImage") },
            onClickItem = { avatar ->
                navigator push AvatarProfileScreen(
                    avatarProfileVo = AvatarProfileVo(
                        avatar.copy(
                            imageUrl = resolveOriginalImageUrl(
                                avatar.imageUrl,
                                avatar.thumbnailImageUrl,
                            ).orEmpty()
                        )
                    ),
                    sharedSuffixKey = sharedSuffixKey,
                    sharedImageCacheKey = resolveOriginalImageUrl(
                        avatar.imageUrl,
                        avatar.thumbnailImageUrl,
                    ),
                )
            },
            onNavigateToDetail = { list ->
                navigator push CardListDetailScreen(
                    title = createdAvatarsTitle,
                    items = list.map { CardItemVo(
                        id = it.id,
                        imageUrl = resolveOriginalImageUrl(it.imageUrl, it.thumbnailImageUrl),
                        thumbnailUrl = null,
                        title = it.name,
                        subtitle = it.description?.takeIf { d -> d.isNotBlank() } ?: it.authorName,
                        authorName = it.authorName,
                        avatarData = it.copy(
                            imageUrl = resolveOriginalImageUrl(it.imageUrl, it.thumbnailImageUrl).orEmpty()
                        )
                    ) },
                    sectionKey = createdAvatarsTitle,
                    screenType = CardScreenType.AVATAR,
                    sharedSuffixKey = sharedSuffixKey,
                )
            }
        )
    }
}

/**
 * 用户收藏的世界列表组件（按分组显示）
 */
@Composable
private fun UserFavoritedWorldsSection(
    groupedWorlds: List<Pair<String, List<FavoritedWorld>>>,
    sharedSuffixKey: String = "",
    onWorldClick: (FavoritedWorld) -> Unit,
) {
    if (groupedWorlds.isEmpty()) return
    val navigator = currentNavigator
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SectionHeader(title = strings.userFavoritedWorlds)
        for ((groupName, worlds) in groupedWorlds) {
            if (worlds.isEmpty()) continue
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StackedLocationCardList(
                    items = worlds,
                    key = { it.favoriteId },
                    imageUrl = { resolveOriginalImageUrl(it.imageUrl, it.thumbnailImageUrl) },
                    title = { if (it.id == "???") it.favoriteId ?: it.name else it.name },
                    subtitle = { it.description?.takeIf { d -> d.isNotBlank() } ?: "${it.occupants ?: 0} 👤" },
                    detailTitle = groupName,
                    label = groupName,
                    imageModifier = { item, modifier ->
                        worldImageSharedKey("Fav_", item.id)
                            ?.let { modifier.sharedBoundsBy(it) }
                            ?: modifier
                    },
                    onClickItem = onWorldClick,
                    onNavigateToDetail = { list ->
                        navigator push CardListDetailScreen(
                            title = groupName,
                            items = list.map { world ->
                                CardItemVo(
                                    id = world.id,
                                    listKey = world.favoriteId,
                                    imageUrl = resolveOriginalImageUrl(world.imageUrl, world.thumbnailImageUrl),
                                    thumbnailUrl = null,
                                    title = if (world.id == "???") world.favoriteId ?: world.name else world.name,
                                    subtitle = world.description?.takeIf { d -> d.isNotBlank() } ?: "${world.occupants ?: 0} 👤",
                                    authorName = world.authorName ?: "",
                                    worldProfileVO = WorldProfileVo(
                                        worldId = world.id,
                                        worldName = world.name,
                                        worldImageUrl = resolveOriginalImageUrl(
                                            world.imageUrl,
                                            world.thumbnailImageUrl,
                                        ),
                                        thumbnailImageUrl = world.thumbnailImageUrl?.ifBlank { null },
                                        worldDescription = world.description.orEmpty(),
                                        authorID = world.authorId,
                                        authorName = world.authorName,
                                        capacity = world.capacity ?: 0,
                                        recommendedCapacity = world.recommendedCapacity ?: 0,
                                        visits = world.visits ?: 0,
                                        favorites = world.favorites ?: 0,
                                        heat = world.heat ?: 0,
                                        popularity = world.popularity ?: 0,
                                        featured = world.featured,
                                        tags = world.tags.filter { it.startsWith("author_tag_") }
                                            .map { it.substringAfter("author_tag_") },
                                        releaseStatus = world.releaseStatus,
                                        version = world.version,
                                        createdAt = world.createdAt,
                                        updatedAt = world.updatedAt,
                                        publicationDate = world.publicationDate,
                                        labsPublicationDate = world.labsPublicationDate
                                    )
                                )
                            },
                            sectionKey = groupName,
                            screenType = CardScreenType.FAVORITED_WORLD,
                            sharedSuffixKey = sharedSuffixKey,
                            sharedKeyPrefix = "Fav_"
                        )
                    }
                )
            }
        }
    }
}


@Composable
private fun UserProfileIdentity(
    userProfileVO: UserProfileVo,
    sharedUserId: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        UserInfoRow(
            user = userProfileVO,
            canCopy = true,
            sharedUserId = sharedUserId,
            pronouns = userProfileVO.pronouns,
            leadingCompensation = 0.dp,
            enableDetailSharedElements = true,
        )
        UserStatusRow(
            canCopy = true,
            user = userProfileVO,
            sharedUserId = sharedUserId,
            enableDetailSharedElements = true,
        )
        ProfileDetailsRow(userProfileVO)
    }
}

@Composable
private fun BottomCardTab(
    bioMinHeight: Dp = 0.dp,
    userProfileVO: UserProfileVo,
    latestBioChange: FriendActivityEvent? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        var state by remember { mutableStateOf(0) }
        var showBioChange by remember(userProfileVO.id, latestBioChange?.id) { mutableStateOf(false) }
        AnimatedContent(targetState = state) {
            when (it) {
                0 -> {
                    AppSurface(
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = bioMinHeight),
                        color = AppTheme.colors.secondaryGroupedBackground,
                        shape = AppShapes.xl
                    ) {
                        Column {
                            Column(modifier = Modifier.padding(12.dp)) {
                                // TODO: UI 需要重写后恢复“查看最近更改”入口，相关逻辑暂时保留。
                                /*
                                if (latestBioChange != null) {
                                    AppButton(
                                        modifier = Modifier.align(Alignment.End),
                                        onClick = { showBioChange = !showBioChange },
                                        style = AppButtonStyle.Plain,
                                    ) {
                                        AppText(
                                            if (showBioChange) strings.friendActivityBioDiffHide
                                            else strings.friendActivityBioDiffShow,
                                        )
                                    }
                                }
                                */
                                SelectionContainer {
                                    if (showBioChange && latestBioChange != null) {
                                        val lines = remember(latestBioChange.id, latestBioChange.previousValue, latestBioChange.currentValue) {
                                            friendActivityBioDiff(
                                                previous = latestBioChange.previousValue,
                                                current = latestBioChange.currentValue,
                                                includeUnchanged = true,
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            lines.forEach { line ->
                                                AppText(
                                                    text = when {
                                                        line.unchanged -> "  ${line.text}"
                                                        line.added -> "+ ${line.text}"
                                                        else -> "- ${line.text}"
                                                    },
                                                    color = when {
                                                        line.unchanged -> AppTheme.colors.label
                                                        line.added -> AppTheme.colors.success
                                                        else -> AppTheme.colors.destructive
                                                    },
                                                )
                                            }
                                        }
                                    } else {
                                        AppText(text = userProfileVO.bio)
                                    }
                                }
                            }
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                else -> {
                    // TODO: 未来实现 Worlds/Groups 标签页
                }
            }
        }
    }
}

@Composable
private fun ProfileDetailsRow(userProfileVO: UserProfileVo) {
    val speakLanguages = userProfileVO.speakLanguages
    val bioLinks = userProfileVO.bioLinks
    val showcasedBadges = userProfileVO.showcasedBadges
    if (speakLanguages.isEmpty() && bioLinks.isEmpty() && showcasedBadges.isEmpty()) return

    val iconSize = 32.dp // 语言、链接和勋章共用同一图标高度。
    val groupSpacing = 8.dp

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(
            space = groupSpacing,
            alignment = Alignment.Start,
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (speakLanguages.isNotEmpty()) {
            LanguagesRow(speakLanguages, iconSize)
        }
        if (bioLinks.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(groupSpacing)) {
                if (speakLanguages.isNotEmpty()) ProfileDetailsDivider(iconSize)
                LinksRow(bioLinks, iconSize)
            }
        }
        showcasedBadges.forEachIndexed { index, badge ->
            key(badge.badgeId, badge.badgeImageUrl) {
                Row(horizontalArrangement = Arrangement.spacedBy(groupSpacing)) {
                    if (index == 0 && (speakLanguages.isNotEmpty() || bioLinks.isNotEmpty())) {
                        ProfileDetailsDivider(iconSize)
                    }
                    AppTooltipBox(tooltip = { AppText(text = badge.badgeName) }) {
                        AImage(
                            modifier = Modifier.size(iconSize),
                            imageData = badge.badgeImageUrl,
                            contentDescription = badge.badgeName,
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileDetailsDivider(height: Dp) {
    AppVerticalDivider(
        modifier = Modifier.height(height).padding(vertical = 6.dp),
        thickness = 1.dp,
    )
}

@Composable
internal fun LanguagesRow(
    speakLanguages: List<String>,
    width: Dp = 32.dp,
) {
    if (speakLanguages.isEmpty()) {
        return
    }
    Row(
        modifier = Modifier.height(width),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        speakLanguages.forEach { language ->
            val imageVector = LanguageIcons.getFlag(language)
            ATooltipBox(
                tooltip = { AppText(text = language) }
            ) {
                if (imageVector == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(width)
                            .padding(vertical = 3.dp)
                            .background(AppTheme.colors.tintSoft, AppShapes.xs)
                    ) {
                        AppIcon(
                            modifier = Modifier.align(Alignment.Center),
                            imageVector = AppIcons.QuestionMark,
                            tint = AppTheme.colors.onTintSoft,
                            contentDescription = "NotKnownLanguageIcon",
                        )
                    }
                } else {
                    Image(
                        imageVector = imageVector,
                        contentDescription = "LanguageIcon",
                        modifier = Modifier
                            .fillMaxHeight()
                            .align(Alignment.CenterVertically)
                            .clip(AppShapes.xs)
                            .width(width),
                        contentScale = ContentScale.FillWidth
                    )
                }
            }
        }
    }
}

@Composable
fun LinksRow(
    bioLinks: List<String>,
    width: Dp = 32.dp,
) {
    if (bioLinks.isEmpty()) {
        return
    }
    Row(
        modifier = Modifier.height(width),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val appPlatform = getAppPlatform()
        bioLinks.forEach { link ->
            val webIconVector = WebIcons.selectIcon(link)
            AppTooltipBox(
                tooltip = { AppText(text = link) },
            ) {
                AppIconButton(
                    modifier = Modifier.size(width),
                    onClick = { appPlatform.openUrl(link) },
                    style = AppButtonStyle.Prominent,
                ) {
                    AppIcon(
                        modifier = Modifier
                            .padding(6.dp)
                            .enableIf(webIconVector == null) { rotate(-45F) },
                        imageVector = webIconVector ?: AppIcons.Link,
                        contentDescription = "BioLinkIcon"
                    )
                }
            }
        }
    }
}

@Composable
private fun EditNoteDialog(
    isVisible: Boolean,
    initialNote: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    if (!isVisible) return
    val localeStrings = strings
    var noteText by remember { mutableStateOf(initialNote) }
    val maxLen = 256

    AppSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberAppSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            EditHeader(localeStrings.userNoteEditTitle, onDismiss)
            AppTextField(
                value = noteText,
                onValueChange = { if (it.length <= maxLen) noteText = it },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 8,
                placeholder = {
                    AppText(
                        localeStrings.userNoteEditTitle,
                        color = AppTheme.colors.secondaryLabel.copy(alpha = 0.5f)
                    )
                },
                supportingText = { AppText("${noteText.length}/$maxLen") },
            )
            Spacer(Modifier.height(16.dp))
            AppButton(
                onClick = { onSave(noteText) },
                modifier = Modifier.fillMaxWidth(),
                style = AppButtonStyle.Prominent,
            ) {
                AppText(localeStrings.editProfileSave)
            }
        }
    }
}
