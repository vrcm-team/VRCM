package io.github.vrcmteam.vrcm.presentation.screens.user

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.network.api.attributes.UserStatus
import io.github.vrcmteam.vrcm.network.api.users.data.UserBadge
import io.github.vrcmteam.vrcm.presentation.compoments.AImage
import io.github.vrcmteam.vrcm.presentation.designsystem.*
import io.github.vrcmteam.vrcm.presentation.screens.user.data.UserProfileVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import io.github.vrcmteam.vrcm.presentation.supports.AppIcons

private val LANGUAGE_OPTIONS = listOf(
    "eng" to "English", "kor" to "Korean", "rus" to "Russian",
    "spa" to "Spanish", "por" to "Portuguese", "zho" to "Chinese",
    "deu" to "German", "jpn" to "Japanese", "fra" to "French",
    "swe" to "Swedish", "ita" to "Italian", "hun" to "Hungarian",
    "ron" to "Romanian", "ara" to "Arabic", "tha" to "Thai",
    "vie" to "Vietnamese", "ind" to "Indonesian", "msa" to "Malay",
    "tur" to "Turkish", "pol" to "Polish", "nld" to "Dutch",
    "ukr" to "Ukrainian", "nor" to "Norwegian", "fin" to "Finnish",
    "dan" to "Danish", "ces" to "Czech", "ell" to "Greek",
    "heb" to "Hebrew", "hin" to "Hindi",
)

private fun extractLanguages(tags: List<String>): List<String> =
    tags.filter { it.startsWith("language_") }.map { it.removePrefix("language_") }

private fun UserStatus?.safeStatus(): UserStatus =
    if (this == null || this == UserStatus.Offline) UserStatus.Active else this

private enum class EditField {
    Status,
    Language,
    Pronouns,
    Bio,
    SocialLinks,
    Badges,
    IconFrame,
    ProfileEffect,
    NameplateEffect,
}

private val STATUS_OPTIONS = listOf(
    UserStatus.JoinMe, UserStatus.Active, UserStatus.AskMe, UserStatus.Busy,
)

@Composable
private fun UserStatus.toLocalizedString(): String = when (this) {
    UserStatus.Active -> strings.editProfileStatusOnline
    UserStatus.JoinMe -> strings.editProfileStatusJoinMe
    UserStatus.AskMe -> strings.editProfileStatusAskMe
    UserStatus.Busy -> strings.editProfileStatusBusy
    else -> value
}

@Composable
fun EditProfileSheet(
    isVisible: Boolean,
    currentUser: UserProfileVo,
    profileUpdateState: ProfileUpdateState,
    boopPrivacyState: BoopPrivacyUiState,
    avatarCopyingPrivacyState: AvatarCopyingPrivacyState,
    editableBadges: Result<List<UserBadge>>?,
    editableCosmetics: Result<EditableProfileCosmetics>?,
    onDismiss: () -> Unit,
    onStatusSave: (status: UserStatus, statusDescription: String) -> Unit,
    onLanguageSave: (languages: List<String>) -> Unit,
    onPronounsSave: (pronouns: String) -> Unit,
    onBioSave: (bio: String) -> Unit,
    onBioLinksSave: (bioLinks: List<String>) -> Unit,
    onBadgesLoad: () -> Unit,
    onBadgesSave: (selectedIds: Set<String>) -> Unit,
    onCosmeticsLoad: (forceReload: Boolean) -> Unit,
    onIconFrameSave: (templateId: String) -> Unit,
    onProfileEffectSave: (templateId: String) -> Unit,
    onNameplateEffectSave: (templateId: String) -> Unit,
    onBoopPrivacyChange: (isEnabled: Boolean) -> Unit,
    onAvatarCopyingChange: (isAllowed: Boolean) -> Unit,
    onAvatarCopyingRetry: () -> Unit,
) {
    if (!isVisible) return

    var editingField by remember { mutableStateOf<EditField?>(null) }
    var status by remember { mutableStateOf(currentUser.status.safeStatus()) }
    var statusDescription by remember { mutableStateOf(currentUser.statusDescription) }
    var pronouns by remember { mutableStateOf(currentUser.pronouns) }
    var bio by remember { mutableStateOf(currentUser.bio) }
    var bioLinks by remember {
        mutableStateOf(currentUser.bioLinks.take(MAX_PROFILE_BIO_LINKS))
    }
    var languages by remember { mutableStateOf(extractLanguages(currentUser.tags)) }
    var iconFrame by remember { mutableStateOf(currentUser.iconFrame.orEmpty()) }
    var profileEffect by remember { mutableStateOf(currentUser.profileEffect.orEmpty()) }
    var nameplateEffect by remember { mutableStateOf(currentUser.nameplateEffect.orEmpty()) }
    var editStatus by remember { mutableStateOf(status) }
    var editStatusDesc by remember { mutableStateOf(statusDescription) }
    var editPronouns by remember { mutableStateOf(pronouns) }
    var editBio by remember { mutableStateOf(bio) }
    var editBioLinks by remember { mutableStateOf(bioLinks) }
    var editLanguages by remember { mutableStateOf(languages) }
    var editBadgeSelection by remember { mutableStateOf<Set<String>?>(null) }
    var editCosmeticSelection by remember { mutableStateOf<String?>(null) }
    var handledProfileRequestId by remember {
        mutableLongStateOf(profileUpdateState.completedRequestId)
    }
    val latestProfileSaving = rememberUpdatedState(profileUpdateState.isSaving)
    val profileSheetState = rememberAppSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            targetValue != AppSheetValue.Hidden || !latestProfileSaving.value
        },
    )

    LaunchedEffect(Unit) {
        onCosmeticsLoad(false)
    }

    LaunchedEffect(currentUser.iconFrame, currentUser.profileEffect, currentUser.nameplateEffect) {
        if (editingField == null) {
            iconFrame = currentUser.iconFrame.orEmpty()
            profileEffect = currentUser.profileEffect.orEmpty()
            nameplateEffect = currentUser.nameplateEffect.orEmpty()
        }
    }

    LaunchedEffect(profileUpdateState.completedRequestId) {
        if (profileUpdateState.completedRequestId == handledProfileRequestId) return@LaunchedEffect
        handledProfileRequestId = profileUpdateState.completedRequestId
        profileUpdateState.savedProfile?.let { saved ->
            status = saved.status.safeStatus()
            statusDescription = saved.statusDescription
            pronouns = saved.pronouns
            bio = saved.bio
            bioLinks = saved.bioLinks.take(MAX_PROFILE_BIO_LINKS)
            languages = extractLanguages(saved.tags)
            iconFrame = saved.iconFrame.orEmpty()
            profileEffect = saved.profileEffect.orEmpty()
            nameplateEffect = saved.nameplateEffect.orEmpty()
            editingField = null
        }
    }

    AppSheet(
        onDismissRequest = { if (!profileUpdateState.isSaving) onDismiss() },
        sheetState = profileSheetState,
        sheetGesturesEnabled = !profileUpdateState.isSaving,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .then(
                    if (editingField == null || editingField == EditField.SocialLinks) {
                        Modifier.verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    }
                ),
        ) {
            if (editingField == null) {
                val loadedCosmetics = editableCosmetics?.getOrNull()
                AppText(
                    text = strings.editProfileTitle,
                    style = AppTheme.type.title2,
                    color = AppTheme.colors.tint,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
                ProfileFieldRow(strings.editProfileStatus, "${status.toLocalizedString()} $statusDescription".trim()) {
                    editStatus = status; editStatusDesc = statusDescription; editingField = EditField.Status
                }
                ProfileFieldRow(strings.editProfileLanguage, languages.mapNotNull { c -> LANGUAGE_OPTIONS.find { it.first == c }?.second }.ifEmpty { listOf("—") }.joinToString(", ")) {
                    editLanguages = languages; editingField = EditField.Language
                }
                ProfileFieldRow(strings.editProfilePronouns, pronouns.ifBlank { "—" }) {
                    editPronouns = pronouns; editingField = EditField.Pronouns
                }
                ProfileFieldRow(strings.editProfileBio, bio.ifBlank { "—" }.let { if (it.length > 60) it.take(60) + "…" else it }) {
                    editBio = bio; editingField = EditField.Bio
                }
                AvatarCopyingPrivacyRow(
                    state = avatarCopyingPrivacyState,
                    onCheckedChange = onAvatarCopyingChange,
                    onRetry = onAvatarCopyingRetry,
                )
                ProfileFieldRow(strings.editProfileSocialLinks, bioLinks.filter(String::isNotBlank).joinToString().ifBlank { "—" }) {
                    editBioLinks = bioLinks; editingField = EditField.SocialLinks
                }
                ProfileFieldRow(
                    strings.editProfileBadges,
                    currentUser.showcasedBadges.joinToString { it.badgeName }.ifBlank { "—" },
                ) {
                    editBadgeSelection = null
                    editingField = EditField.Badges
                    onBadgesLoad()
                }
                ProfileFieldRow(
                    strings.editProfileIconFrame,
                    cosmeticSummaryLabel(loadedCosmetics, ProfileCosmeticCategory.IconFrame, iconFrame),
                ) {
                    editCosmeticSelection = iconFrame
                    editingField = EditField.IconFrame
                    onCosmeticsLoad(false)
                }
                ProfileFieldRow(
                    strings.editProfileProfileEffect,
                    cosmeticSummaryLabel(loadedCosmetics, ProfileCosmeticCategory.ProfileEffect, profileEffect),
                ) {
                    editCosmeticSelection = profileEffect
                    editingField = EditField.ProfileEffect
                    onCosmeticsLoad(false)
                }
                ProfileFieldRow(
                    strings.editProfileNameplateEffect,
                    cosmeticSummaryLabel(loadedCosmetics, ProfileCosmeticCategory.NameplateEffect, nameplateEffect),
                ) {
                    editCosmeticSelection = nameplateEffect
                    editingField = EditField.NameplateEffect
                    onCosmeticsLoad(false)
                }
                BoopPrivacyRow(
                    state = boopPrivacyState,
                    onCheckedChange = onBoopPrivacyChange,
                )
            } else {
                when (editingField) {
                    EditField.Status -> EditStatusField(
                        status = editStatus,
                        statusDescription = editStatusDesc,
                        onStatusChange = { editStatus = it },
                        onStatusDescChange = { editStatusDesc = it },
                        isSaving = profileUpdateState.isSaving,
                        onSave = { onStatusSave(editStatus, editStatusDesc) },
                        onBack = { editingField = null },
                    )
                    EditField.Language -> EditLanguageField(
                        languages = editLanguages,
                        onLanguagesChange = { editLanguages = it },
                        isSaving = profileUpdateState.isSaving,
                        onSave = { onLanguageSave(editLanguages) },
                        onBack = { editingField = null },
                    )
                    EditField.Pronouns -> EditContentField(
                        strings.editProfilePronouns, editPronouns, { editPronouns = it }, 32, 2,
                        isSaving = profileUpdateState.isSaving,
                        onSave = { onPronounsSave(editPronouns) },
                        onBack = { editingField = null },
                    )
                    EditField.Bio -> EditContentField(
                        strings.editProfileBio, editBio, { editBio = it }, 512, 8,
                        isSaving = profileUpdateState.isSaving,
                        onSave = { onBioSave(editBio) },
                        onBack = { editingField = null },
                    )
                    EditField.SocialLinks -> EditSocialLinksField(
                        bioLinks = editBioLinks,
                        isSaving = profileUpdateState.isSaving,
                        onBioLinksChange = {
                            editBioLinks = it.take(MAX_PROFILE_BIO_LINKS)
                        },
                        onSave = { onBioLinksSave(editBioLinks) },
                        onBack = { editingField = null },
                    )
                    EditField.Badges -> EditBadgesField(
                        result = editableBadges,
                        draft = editBadgeSelection,
                        isSaving = profileUpdateState.isSaving,
                        onSelectionChange = { editBadgeSelection = it },
                        onRetry = onBadgesLoad,
                        onSave = onBadgesSave,
                        onBack = { editingField = null },
                    )
                    EditField.IconFrame -> EditCosmeticField(
                        title = strings.editProfileIconFrame,
                        category = ProfileCosmeticCategory.IconFrame,
                        result = editableCosmetics,
                        initialTemplateId = iconFrame,
                        draft = editCosmeticSelection,
                        isSaving = profileUpdateState.isSaving,
                        onSelectionChange = { editCosmeticSelection = it },
                        onRetry = { onCosmeticsLoad(true) },
                        onSave = onIconFrameSave,
                        onBack = { editingField = null },
                    )
                    EditField.ProfileEffect -> EditCosmeticField(
                        title = strings.editProfileProfileEffect,
                        category = ProfileCosmeticCategory.ProfileEffect,
                        result = editableCosmetics,
                        initialTemplateId = profileEffect,
                        draft = editCosmeticSelection,
                        isSaving = profileUpdateState.isSaving,
                        onSelectionChange = { editCosmeticSelection = it },
                        onRetry = { onCosmeticsLoad(true) },
                        onSave = onProfileEffectSave,
                        onBack = { editingField = null },
                    )
                    EditField.NameplateEffect -> EditCosmeticField(
                        title = strings.editProfileNameplateEffect,
                        category = ProfileCosmeticCategory.NameplateEffect,
                        result = editableCosmetics,
                        initialTemplateId = nameplateEffect,
                        draft = editCosmeticSelection,
                        isSaving = profileUpdateState.isSaving,
                        onSelectionChange = { editCosmeticSelection = it },
                        onRetry = { onCosmeticsLoad(true) },
                        onSave = onNameplateEffectSave,
                        onBack = { editingField = null },
                    )
                    null -> {}
                }
            }
        }
    }
}

private fun cosmeticSummaryLabel(
    cosmetics: EditableProfileCosmetics?,
    category: ProfileCosmeticCategory,
    currentTemplateId: String,
): String {
    val trimmed = currentTemplateId.trim()
    if (trimmed.isEmpty()) return "—"
    return cosmetics?.labelFor(category, trimmed) ?: if (cosmetics == null) "…" else trimmed
}

@Composable
private fun ColumnScope.EditCosmeticField(
    title: String,
    category: ProfileCosmeticCategory,
    result: Result<EditableProfileCosmetics>?,
    initialTemplateId: String,
    draft: String?,
    isSaving: Boolean,
    onSelectionChange: (String) -> Unit,
    onRetry: () -> Unit,
    onSave: (String) -> Unit,
    onBack: () -> Unit,
) {
    EditHeader(title, onBack, enabled = !isSaving)
    val cosmetics = result?.getOrNull()
    val normalizedInitial = initialTemplateId.trim()
    val selectedId = (draft ?: normalizedInitial).trim()
    when {
        result == null -> Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            AppActivityIndicator()
        }
        cosmetics == null -> {
            AppText(strings.editProfileCosmeticLoadFailed)
            AppButton(onClick = onRetry, style = AppButtonStyle.Plain) { AppText(strings.retry) }
        }
        else -> {
            val options = cosmetics.optionsFor(category)
            if (options.isEmpty() && normalizedInitial.isEmpty()) {
                AppText(strings.editProfileCosmeticEmpty)
            } else {
                val noneSelected = selectedId.isEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.m)
                        .clickable(enabled = !isSaving) { onSelectionChange("") }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppRadioButton(
                        selected = noneSelected,
                        onClick = { onSelectionChange("") },
                        enabled = !isSaving,
                    )
                    AppText(
                        text = strings.editProfileCosmeticNone,
                        style = AppTheme.type.body,
                        color = AppTheme.colors.label,
                    )
                }
                AppDivider(color = AppTheme.colors.fill)
                if (options.isNotEmpty()) {
                    Spacer(Modifier.height(AppSpacing.s))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.s),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.s),
                        contentPadding = PaddingValues(vertical = AppSpacing.xs),
                    ) {
                        items(options, key = ProfileCosmeticOption::templateId) { option ->
                            val selected = selectedId == option.templateId
                            CosmeticOptionCard(
                                option = option,
                                selected = selected,
                                enabled = !isSaving,
                                onClick = { onSelectionChange(option.templateId) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                ProfileSaveButton(
                    isSaving = isSaving,
                    onSave = { onSave(selectedId) },
                    enabled = selectedId != normalizedInitial,
                )
            }
        }
    }
}

@Composable
private fun CosmeticOptionCard(
    option: ProfileCosmeticOption,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) AppTheme.colors.tint else AppTheme.colors.separator
    val borderWidth = if (selected) 2.dp else 1.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.m)
            .background(AppTheme.colors.secondaryGroupedBackground)
            .border(borderWidth, borderColor, AppShapes.m)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        // 1:1 比例固定装扮预览缩略图，避免不同尺寸原图造成网格参差不齐；下方标题高度随系统字体自然扩展。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(AppTheme.colors.secondaryFill),
        ) {
            AImage(
                modifier = Modifier.fillMaxSize(),
                imageData = option.imageUrl,
                contentScale = ContentScale.Crop,
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(AppSpacing.s)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(AppTheme.colors.tint),
                    contentAlignment = Alignment.Center,
                ) {
                    AppIcon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = AppTheme.colors.onTint,
                    )
                }
            }
        }
        AppText(
            text = option.name,
            style = AppTheme.type.footnoteEmphasized,
            color = AppTheme.colors.label,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppSpacing.s, vertical = AppSpacing.s),
        )
    }
}

@Composable
private fun ColumnScope.EditBadgesField(
    result: Result<List<UserBadge>>?,
    draft: Set<String>?,
    isSaving: Boolean,
    onSelectionChange: (Set<String>) -> Unit,
    onRetry: () -> Unit,
    onSave: (Set<String>) -> Unit,
    onBack: () -> Unit,
) {
    EditHeader(strings.editProfileBadges, onBack, enabled = !isSaving)
    val badges = result?.getOrNull()
    when {
        result == null -> Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            AppActivityIndicator()
        }
        badges == null -> {
            AppText(strings.editProfileBadgesLoadFailed)
            AppButton(onClick = onRetry, style = AppButtonStyle.Plain) { AppText(strings.retry) }
        }
        badges.isEmpty() -> AppText(strings.editProfileBadgesEmpty)
        else -> {
            val initialSelection = badges.filter(UserBadge::isShowcased).map(UserBadge::badgeId).toSet()
            val selectedIds = draft ?: initialSelection
            AppText(
                text = strings.editProfileBadgesHint,
                style = AppTheme.type.caption1,
                color = AppTheme.colors.secondaryLabel,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(badges, key = UserBadge::badgeId) { badge ->
                    val selected = badge.badgeId in selectedIds
                    Row(
                        modifier = Modifier.fillMaxWidth().toggleable(
                            value = selected,
                            enabled = !isSaving,
                            role = Role.Checkbox,
                            onValueChange = { checked ->
                                onSelectionChange(if (checked) selectedIds + badge.badgeId else selectedIds - badge.badgeId)
                            },
                        ).padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AImage(
                            modifier = Modifier.size(32.dp),
                            imageData = badge.badgeImageUrl,
                            contentScale = ContentScale.Fit,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            AppText(badge.badgeName.ifBlank { badge.badgeId })
                            if (badge.hidden) {
                                AppText(
                                    text = strings.editProfileBadgeHidden,
                                    style = AppTheme.type.caption1,
                                    color = AppTheme.colors.secondaryLabel,
                                )
                            }
                        }
                        AppCheckbox(checked = selected, onCheckedChange = null, enabled = !isSaving)
                    }
                    AppDivider(color = AppTheme.colors.fill)
                }
            }
            Spacer(Modifier.height(16.dp))
            ProfileSaveButton(
                isSaving = isSaving,
                onSave = { onSave(selectedIds) },
                enabled = selectedIds != initialSelection,
            )
        }
    }
}

@Composable
private fun BoopPrivacyRow(
    state: BoopPrivacyUiState,
    onCheckedChange: (Boolean) -> Unit,
) {
    val enabled = !state.isLoading && !state.isUpdating
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = state.isEnabled,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(
            text = strings.editProfileBoopPrivacy,
            style = AppTheme.type.body,
            color = AppTheme.colors.label,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .width(52.dp)
                .heightIn(min = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (state.isLoading || state.isUpdating) {
                AppActivityIndicator(
                    modifier = Modifier.size(24.dp),
                )
            } else {
                AppToggle(
                    checked = state.isEnabled,
                    onCheckedChange = null,
                )
            }
        }
    }
    AppDivider(color = AppTheme.colors.fill)
}

@Composable
private fun AvatarCopyingPrivacyRow(
    state: AvatarCopyingPrivacyState,
    onCheckedChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            AppText(
                text = strings.editProfileAvatarCopying,
                style = AppTheme.type.body,
                color = AppTheme.colors.label,
            )
            AppText(
                text = strings.editProfileAvatarCopyingDescription,
                style = AppTheme.type.caption1,
                color = AppTheme.colors.secondaryLabel,
            )
            if (state.loadFailed || state.updateFailed) {
                AppText(
                    text = if (state.loadFailed) {
                        strings.editProfileAvatarCopyingLoadFailed
                    } else {
                        strings.editProfileAvatarCopyingUpdateFailed
                    },
                    style = AppTheme.type.caption1,
                    color = AppTheme.colors.destructive,
                )
            }
        }
        Box(
            modifier = Modifier
                .width(96.dp)
                .heightIn(min = 48.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            when {
                state.isAllowed != null -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.isSaving) {
                            AppActivityIndicator(
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        AppToggle(
                            checked = state.isAllowed,
                            onCheckedChange = onCheckedChange,
                            enabled = !state.isSaving,
                        )
                    }
                }
                state.loadFailed -> AppButton(onClick = onRetry, style = AppButtonStyle.Plain) {
                    AppText(strings.retry)
                }
                else -> AppActivityIndicator(
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
    AppDivider(color = AppTheme.colors.fill)
}

@Composable
private fun EditSocialLinksField(
    bioLinks: List<String>,
    isSaving: Boolean,
    onBioLinksChange: (List<String>) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    EditHeader(strings.editProfileSocialLinks, onBack, enabled = !isSaving)
    bioLinks.forEachIndexed { index, link ->
        AppTextField(
            value = link,
            onValueChange = { value ->
                onBioLinksChange(bioLinks.toMutableList().also { it[index] = value })
            },
            label = {
                AppText(strings.editProfileSocialLink.replace("%s", (index + 1).toString()))
            },
            leadingIcon = { AppIcon(AppIcons.Link, contentDescription = null) },
            trailingIcon = {
                AppIconButton(
                    onClick = {
                        onBioLinksChange(bioLinks.filterIndexed { itemIndex, _ -> itemIndex != index })
                    },
                    enabled = !isSaving,
                ) {
                    AppIcon(AppIcons.Close, contentDescription = strings.editProfileRemoveSocialLink)
                }
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !isSaving,
        )
        Spacer(Modifier.height(8.dp))
    }
    AppButton(
        onClick = { onBioLinksChange(bioLinks + "") },
        modifier = Modifier.fillMaxWidth(),
        enabled = !isSaving && bioLinks.size < MAX_PROFILE_BIO_LINKS,
        style = AppButtonStyle.Gray,
    ) {
        AppIcon(AppIcons.Add, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        AppText(strings.editProfileAddSocialLink)
    }
    Spacer(Modifier.height(8.dp))
    AppText(
        strings.editProfileSocialLinksHint,
        style = AppTheme.type.caption1,
        color = AppTheme.colors.secondaryLabel,
    )
    Spacer(Modifier.height(16.dp))
    ProfileSaveButton(isSaving, onSave)
}

@Composable
private fun ProfileFieldRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            AppText(label, style = AppTheme.type.body, color = AppTheme.colors.label)
            AppText(value, style = AppTheme.type.subheadline, color = AppTheme.colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AppIcon(AppIcons.ExpandMore, null, tint = AppTheme.colors.secondaryLabel, modifier = Modifier.rotate(-90f))
    }
    AppDivider(color = AppTheme.colors.fill)
}

@Composable
internal fun EditHeader(title: String, onBack: () -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        AppIconButton(onClick = onBack, enabled = enabled) {
            AppIcon(AppIcons.ExpandMore, "back", modifier = Modifier.rotate(90f))
        }
        AppText(title, style = AppTheme.type.headline, color = AppTheme.colors.label)
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun EditStatusField(
    status: UserStatus, statusDescription: String,
    onStatusChange: (UserStatus) -> Unit, onStatusDescChange: (String) -> Unit,
    isSaving: Boolean, onSave: () -> Unit, onBack: () -> Unit,
) {
    EditHeader(strings.editProfileStatus, onBack, enabled = !isSaving)
    AppTextField(
        value = statusDescription, onValueChange = { if (it.length <= 32) onStatusDescChange(it) },
        label = { AppText(strings.editProfileStatusDescription) },
        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !isSaving,
        supportingText = { AppText("${statusDescription.length}/32") },
    )
    Spacer(Modifier.height(10.dp))
    STATUS_OPTIONS.forEach { option ->
        Row(Modifier.fillMaxWidth().clickable(enabled = !isSaving) { onStatusChange(option) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppRadioButton(selected = status == option, onClick = { onStatusChange(option) }, enabled = !isSaving)
            AppText(option.toLocalizedString(), style = AppTheme.type.subheadline)
        }
    }
    Spacer(Modifier.height(16.dp))
    ProfileSaveButton(isSaving, onSave)
}

@Composable
private fun EditLanguageField(
    languages: List<String>, onLanguagesChange: (List<String>) -> Unit,
    isSaving: Boolean, onSave: () -> Unit, onBack: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    EditHeader(strings.editProfileLanguage, onBack, enabled = !isSaving)
    if (languages.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            languages.forEach { code ->
                val name = LANGUAGE_OPTIONS.find { it.first == code }?.second ?: code
                AppFilterChip(selected = false, enabled = !isSaving, onClick = { onLanguagesChange(languages - code) }, label = { AppText(name) },
                    trailingIcon = { AppIcon(AppIcons.Close, "remove", modifier = Modifier.size(16.dp)) })
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (languages.size < 3) {
        Box {
            AppButton(onClick = { expanded = true }, enabled = !isSaving, modifier = Modifier.fillMaxWidth(), style = AppButtonStyle.Gray) { AppText(strings.editProfileAddLanguage) }
            AppMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                LANGUAGE_OPTIONS.filter { it.first !in languages }.forEach { (code, name) ->
                    AppMenuItem(text = { AppText("$name (${code.uppercase()})") }, onClick = { onLanguagesChange(languages + code); expanded = false })
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    AppText(strings.editProfileLanguageHint, style = AppTheme.type.caption1, color = AppTheme.colors.secondaryLabel)
    Spacer(Modifier.height(16.dp))
    ProfileSaveButton(isSaving, onSave)
}

@Composable
private fun EditContentField(
    title: String, value: String, onValueChange: (String) -> Unit,
    maxLength: Int, maxLines: Int, isSaving: Boolean, onSave: () -> Unit, onBack: () -> Unit,
) {
    EditHeader(title, onBack, enabled = !isSaving)
    AppTextField(
        value = value, onValueChange = { if (it.length <= maxLength) onValueChange(it) },
        modifier = Modifier.fillMaxWidth(), maxLines = maxLines, enabled = !isSaving,
        supportingText = { AppText("${value.length}/$maxLength") },
    )
    Spacer(Modifier.height(16.dp))
    ProfileSaveButton(isSaving, onSave)
}

@Composable
private fun ProfileSaveButton(isSaving: Boolean, onSave: () -> Unit, enabled: Boolean = true) {
    AppButton(
        onClick = onSave,
        enabled = enabled && !isSaving,
        modifier = Modifier.fillMaxWidth(),
        style = AppButtonStyle.Prominent,
    ) {
        if (isSaving) {
            AppActivityIndicator(modifier = Modifier.size(18.dp), color = LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
        }
        AppText(strings.editProfileSave)
    }
}
