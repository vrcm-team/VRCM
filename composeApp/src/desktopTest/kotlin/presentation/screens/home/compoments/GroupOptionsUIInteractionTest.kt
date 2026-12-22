package io.github.vrcmteam.vrcm.presentation.screens.home.compoments

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.vrcmteam.vrcm.network.api.attributes.FavoriteType
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteData
import io.github.vrcmteam.vrcm.network.api.favorite.data.FavoriteGroupData
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.screens.home.pager.FriendGroupOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class GroupOptionsUIInteractionTest {

    private fun testGroup(
        name: String,
        displayName: String = name,
        ownerId: String = "usr_self",
        type: String = FavoriteType.Friend.value,
    ) = FavoriteGroupData(
        id = "fgrp_$name",
        ownerId = ownerId,
        type = type,
        visibility = "private",
        displayName = displayName,
        name = name,
        ownerDisplayName = "Tester",
        tags = emptyList(),
    )

    private fun testFavorite(id: String) = FavoriteData(
        favoriteId = "usr_$id",
        id = "fvrt_$id",
        tags = emptyList(),
        type = FavoriteType.Friend.value,
    )

    @Test
    fun longPressOnUnselectedCloudGroupTargetsThatGroupWithoutChangingSelection() = runComposeUiTest {
        val group0 = testGroup("group_0", "Close Friends")
        val group1 = testGroup("group_1", "Game Buddies")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = null))
        var editedGroup: FavoriteGroupData? = null
        var clearedGroup: FavoriteGroupData? = null

        val groups = linkedMapOf(
            group0 to listOf(testFavorite("1")),
            group1 to listOf(testFavorite("2"), testFavorite("3")),
        )

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 3,
                    defaultText = "All Friends",
                    onOptionsChanged = { options = it },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = { clearedGroup = it },
                    canClearGroup = { groups[it].orEmpty().isNotEmpty() },
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = { editedGroup = it },
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        // Long-pressing an unselected cloud group opens its action menu without changing selection.
        onNodeWithText("Game Buddies").performTouchInput { longClick() }
        onNodeWithText("Edit group").performClick()

        assertNull(options.selectedGroup)
        assertEquals(group1, editedGroup)
        assertNull(clearedGroup)

        // Long-pressing again and choosing Clear targets the long-pressed group as well.
        onNodeWithText("Game Buddies").performTouchInput { longClick() }
        onNodeWithText("Clear group").performClick()

        assertNull(options.selectedGroup)
        assertEquals(group1, clearedGroup)
    }

    @Test
    fun clickSelectsGroupAndSecondClickOpensActionsMenu() = runComposeUiTest {
        val group0 = testGroup("group_0", "Close Friends")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = null))
        var editedGroup: FavoriteGroupData? = null

        val groups = linkedMapOf(group0 to listOf(testFavorite("1")))

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 1,
                    defaultText = "All Friends",
                    onOptionsChanged = { options = it },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = {},
                    canClearGroup = { true },
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = { editedGroup = it },
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        // First click selects the group without opening the menu.
        onNodeWithText("Close Friends").performClick()
        assertEquals(group0, options.selectedGroup)
        onNodeWithText("Edit group").assertDoesNotExist()

        // Second click on the already selected cloud group opens the menu.
        onNodeWithText("Close Friends").performClick()
        onNodeWithText("Edit group").performClick()
        assertEquals(group0, editedGroup)
    }

    @Test
    fun allAndLocalChipsNeverOpenActionsMenu() = runComposeUiTest {
        val localGroup = testGroup("local_friend", "local", ownerId = "local")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = null))
        var editCalls = 0
        var clearCalls = 0

        val groups = linkedMapOf(localGroup to listOf(testFavorite("1")))

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 1,
                    defaultText = "All Friends",
                    onOptionsChanged = { options = it },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = { clearCalls++ },
                    canClearGroup = { true },
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = { editCalls++ },
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        onNodeWithText("All Friends").performTouchInput { longClick() }
        onNodeWithText("Edit group").assertDoesNotExist()
        onNodeWithText("Clear group").assertDoesNotExist()

        onNodeWithText("local").performClick()
        assertEquals(localGroup, options.selectedGroup)
        onNodeWithText("local").performClick()
        onNodeWithText("local").performTouchInput { longClick() }
        onNodeWithText("Edit group").assertDoesNotExist()
        onNodeWithText("Clear group").assertDoesNotExist()
        assertEquals(0, editCalls)
        assertEquals(0, clearCalls)
    }

    @Test
    fun emptyGroupDisablesClearActionWhileKeepingEditEnabled() = runComposeUiTest {
        val emptyGroup = testGroup("group_0", "Empty Group")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = emptyGroup))
        var editCalls = 0
        var clearCalls = 0

        val groups = linkedMapOf(emptyGroup to emptyList<FavoriteData>())

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 0,
                    defaultText = "All Friends",
                    onOptionsChanged = { options = it },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = { clearCalls++ },
                    canClearGroup = { groups[it].orEmpty().isNotEmpty() },
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = { editCalls++ },
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        onNodeWithText("Empty Group").performTouchInput { longClick() }
        onNodeWithText("Clear group").assertIsNotEnabled()
        onNodeWithText("Edit group").performClick()

        assertEquals(1, editCalls)
        assertEquals(0, clearCalls)
    }

    @Test
    fun secondaryClickOpensActionsMenuForCloudGroupOnly() = runComposeUiTest {
        val cloudGroup = testGroup("group_1", "Raid Team")
        val localGroup = testGroup("local_friend", "local", ownerId = "local")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = null))
        var editedGroup: FavoriteGroupData? = null

        val groups = linkedMapOf(
            cloudGroup to listOf(testFavorite("1")),
            localGroup to listOf(testFavorite("2")),
        )

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 2,
                    defaultText = "All Friends",
                    onOptionsChanged = { options = it },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = {},
                    canClearGroup = { true },
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = { editedGroup = it },
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        onNodeWithText("All Friends").performMouseInput { rightClick() }
        onNodeWithText("Edit group").assertDoesNotExist()

        onNodeWithText("local").performMouseInput { rightClick() }
        onNodeWithText("Edit group").assertDoesNotExist()

        onNodeWithText("Raid Team").performMouseInput { rightClick() }
        onNodeWithText("Edit group").performClick()

        assertNull(options.selectedGroup)
        assertEquals(cloudGroup, editedGroup)
    }

    @Test
    fun clearInProgressDisablesClearActionWhileKeepingEditEnabled() = runComposeUiTest {
        val group0 = testGroup("group_0", "Close Friends")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = null))
        var editCalls = 0
        var clearCalls = 0

        val groups = linkedMapOf(group0 to listOf(testFavorite("1")))

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 1,
                    defaultText = "All Friends",
                    onOptionsChanged = { options = it },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = { clearCalls++ },
                    canClearGroup = { true },
                    clearingGroup = group0,
                    clearGroupInProgress = true,
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = { editCalls++ },
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        onNodeWithText("Close Friends").performTouchInput { longClick() }
        onNodeWithText("Clear group").assertIsNotEnabled()
        onNodeWithText("Edit group").performClick()

        assertEquals(1, editCalls)
        assertEquals(0, clearCalls)
    }

    @Test
    fun clickingAlreadySelectedAllOrLocalDoesNotReemitOptionsChanged() = runComposeUiTest {
        val localGroup = testGroup("local_friend", "local", ownerId = "local")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = null))
        var optionChangeCalls = 0
        val groups = linkedMapOf(localGroup to listOf(testFavorite("1")))

        setContent {
            AppTheme(dark = false) {
                GroupOptionsUI(
                    currentOptions = options,
                    favoriteType = FavoriteType.Friend,
                    favoriteGroups = groups,
                    total = 1,
                    defaultText = "All Friends",
                    onOptionsChanged = {
                        optionChangeCalls++
                        options = it
                    },
                    getSelectedGroup = FriendGroupOptions::selectedGroup,
                    updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                    onClearGroup = {},
                    canClearGroup = { true },
                    clearGroupContentDescription = "Clear group",
                    onEditGroup = {},
                    editGroupContentDescription = "Edit group",
                    maxFavoritesPerGroup = { 150 },
                )
            }
        }

        // Clicking the already selected "All" chip should be a no-op.
        onNodeWithText("All Friends").performClick()
        assertEquals(0, optionChangeCalls)

        // Switching to "local" emits once; clicking it again should be a no-op.
        onNodeWithText("local").performClick()
        assertEquals(1, optionChangeCalls)
        onNodeWithText("local").performClick()
        assertEquals(1, optionChangeCalls)
    }

    @Test
    fun createdContentCanBeSelectedAfterFavoriteGroupsAndReturnsToAll() = runComposeUiTest {
        val favoriteType = FavoriteType.World
        val group = testGroup("worlds1", "Favorite Worlds", type = favoriteType.value)
        var options by mutableStateOf<FavoriteGroupData?>(null)
        var showCreated by mutableStateOf(false)
        var createdSelections = 0

        setContent {
            AppTheme(dark = false) {
                Box(Modifier.width(220.dp)) {
                    GroupOptionsUI(
                        currentOptions = options,
                        favoriteType = favoriteType,
                        favoriteGroups = mapOf(group to emptyList()),
                        defaultText = "All Worlds",
                        onOptionsChanged = {
                            options = it
                            showCreated = false
                        },
                        getSelectedGroup = { it },
                        updateOptions = { _, selected -> selected },
                        onEditGroup = {},
                        editGroupContentDescription = "Edit group",
                        maxFavoritesPerGroup = { 100 },
                        createdContent = CreatedContentOption("Created Worlds", 2, showCreated) {
                            options = null
                            showCreated = true
                            createdSelections++
                        },
                    )
                }
            }
        }

        onNodeWithText("All Worlds").assertIsSelected()
        val chipRow = onNode(hasScrollToIndexAction())
        chipRow.performScrollToIndex(2)
        val created = onNodeWithText("Created Worlds")
        created.assertIsDisplayed().performClick().assertIsSelected()
        created.performClick().performTouchInput { longClick() }
        onNodeWithText("Edit group").assertDoesNotExist()
        assertEquals(1, createdSelections)

        chipRow.performScrollToIndex(0)
        onNodeWithText("All Worlds").performClick().assertIsSelected()
        assertEquals(false, showCreated)
    }

    @Test
    fun selectedOffscreenGroupScrollsIntoViewWhenGroupsLoadAsynchronously() = runComposeUiTest {
        val group0 = testGroup("group_0", "Close Friends")
        val group1 = testGroup("group_1", "Game Buddies")
        val group2 = testGroup("group_2", "Event Hosts")
        val group3 = testGroup("group_3", "Late Night Crew")
        var options by mutableStateOf(FriendGroupOptions(selectedGroup = group3))
        var favoriteGroups by mutableStateOf<Map<FavoriteGroupData, List<FavoriteData>>>(emptyMap())

        setContent {
            AppTheme(dark = false) {
                Box(modifier = Modifier.width(220.dp)) {
                    GroupOptionsUI(
                        currentOptions = options,
                        favoriteType = FavoriteType.Friend,
                        favoriteGroups = favoriteGroups,
                        total = 4,
                        defaultText = "All Friends",
                        onOptionsChanged = { options = it },
                        getSelectedGroup = FriendGroupOptions::selectedGroup,
                        updateOptions = { current, selected -> current.copy(selectedGroup = selected) },
                        onClearGroup = {},
                        canClearGroup = { true },
                        clearGroupContentDescription = "Clear group",
                        onEditGroup = {},
                        editGroupContentDescription = "Edit group",
                        maxFavoritesPerGroup = { 150 },
                    )
                }
            }
        }

        waitForIdle()
        favoriteGroups = linkedMapOf(
            group0 to listOf(testFavorite("1")),
            group1 to listOf(testFavorite("2")),
            group2 to listOf(testFavorite("3")),
            group3 to listOf(testFavorite("4")),
        )
        waitForIdle()

        onNodeWithText("Late Night Crew").assertIsDisplayed()
    }
}
