package io.github.vrcmteam.vrcm.presentation.screens.world

import io.github.vrcmteam.vrcm.core.shared.AccountSessionToken
import io.github.vrcmteam.vrcm.core.shared.AuthenticatedAccount
import io.github.vrcmteam.vrcm.network.api.worlds.data.WorldData
import io.github.vrcmteam.vrcm.network.api.worlds.data.WorldUpdateData
import io.github.vrcmteam.vrcm.presentation.screens.world.data.WorldProfileVo
import io.github.vrcmteam.vrcm.service.data.AccountDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WorldMetadataEditorTest {
    @Test
    fun clearingListsCreatesExplicitEmptyFieldsWithoutResendingUnchangedValues() {
        val current = ownedWorld(
            rawTags = listOf("author_tag_one"),
            allowedDomains = listOf("https://example.com"),
        )

        val change = worldMetadataChange(
            current = current,
            draft = current.metadataDraft().copy(
                tags = current.tagDraft().copy(authorTags = emptyList()),
                allowedDomains = "",
            ),
        )

        assertEquals(
            WorldMetadataChange.Update(
                WorldUpdateData(tags = emptyList(), urlList = emptyList())
            ),
            change,
        )
    }

    @Test
    fun pendingAuthorInputIsNormalizedWithoutOverwritingWarningsOrUnknownTags() {
        val otherTags = listOf("system_approved", "content_horror", "content_custom", "feature_future")
        val current = ownedWorld(rawTags = otherTags + "author_tag_cafe")
        val draft = current.metadataDraft()
        val edited = draft.tags.copy(input = " author_tag_cafe, night，音楽\nnight , ,author_tag_ ")

        val change = worldMetadataChange(current, draft.copy(tags = edited))

        assertEquals(
            WorldMetadataChange.Update(
                WorldUpdateData(tags = otherTags + listOf("author_tag_cafe", "author_tag_night", "author_tag_音楽"))
            ),
            change,
        )
    }

    @Test
    fun addingADuplicateOrRevertingFeatureChangesDoesNotResendTags() {
        val current = ownedWorld(rawTags = listOf("feature_props_disabled", "author_tag_cafe", "system_approved"))
        val draft = current.metadataDraft()
        val edited = draft.tags.copy(input = "cafe").addAuthorTags()
            .toggle(WorldTag.Props).toggle(WorldTag.Props)

        assertEquals(WorldMetadataChange.NoChanges, worldMetadataChange(current, draft.copy(tags = edited)))
        assertEquals(
            WorldMetadataChange.Update(WorldUpdateData(name = "After")),
            worldMetadataChange(current, draft.copy(name = "After", tags = edited)),
        )
    }

    @Test
    fun togglingFeaturesAndWarningsPreservesCustomTagsAndUnrelatedPropRestrictions() {
        val current = ownedWorld(
            rawTags = listOf("feature_emoji_disabled", "content_gore", "content_custom", "author_tag_chill"),
        ).copy(disabledPropAbilities = listOf("other", "player_movement"))
        val draft = current.metadataDraft()
        assertFalse(WorldTag.Emoji in draft.tags.selected)
        assertTrue(WorldTag.Drones in draft.tags.selected)
        assertFalse(draft.tags.propMovement)

        val edited = draft.tags.toggle(WorldTag.Emoji).toggle(WorldTag.Gore)
            .toggle(WorldTag.Debug).toggle(WorldTag.Drones).copy(propMovement = true)

        assertEquals(
            WorldMetadataChange.Update(
                WorldUpdateData(
                    tags = listOf("content_custom", "author_tag_chill", "debug_allowed", "feature_drones_disabled"),
                    disabledPropAbilities = listOf("other"),
                )
            ),
            worldMetadataChange(current, draft.copy(tags = edited)),
        )
    }

    @Test
    fun changingOnlyMovementSendsAnExplicitEmptyListToRemoveTheLastRestriction() {
        val current = ownedWorld().copy(disabledPropAbilities = listOf("player_movement"))
        val draft = current.metadataDraft()
        assertEquals(
            WorldMetadataChange.Update(WorldUpdateData(disabledPropAbilities = emptyList())),
            worldMetadataChange(current, draft.copy(tags = draft.tags.copy(propMovement = true))),
        )
    }

    @Test
    fun editingOnlyAiDetailsLeavesExistingCapacityAndUnrelatedMetadataAlone() {
        val current = ownedWorld(
            rawTags = listOf("ai_code", "author_tag_night"),
            allowedDomains = listOf("example.com", "example.com"),
        ).copy(capacity = 80, recommendedCapacity = 40, worldName = "Night ")
        val draft = current.metadataDraft()

        assertEquals(
            WorldMetadataChange.Update(WorldUpdateData(aiDisclosure = "Lighting scripts")),
            worldMetadataChange(current, draft.copy(tags = draft.tags.copy(aiDisclosure = "Lighting scripts"))),
        )
        assertEquals(WorldMetadataChange.InvalidCapacity, worldMetadataChange(current, draft.copy(capacity = "81")))
    }

    @Test
    fun noAiClearsUsageDetailsAndIsMutuallyExclusiveWithAllUsageTypes() {
        val current = ownedWorld(rawTags = listOf("ai_assets", "ai_code", "ai_other", "content_custom"))
            .copy(aiDisclosure = "Skybox")
        val draft = current.metadataDraft()
        val noAi = draft.tags.toggle(WorldTag.AiNone)
        assertEquals(
            WorldMetadataChange.Update(
                WorldUpdateData(tags = listOf("content_custom", "ai_none"), aiDisclosure = "")
            ),
            worldMetadataChange(current, draft.copy(tags = noAi)),
        )
        val withAi = noAi.toggle(WorldTag.AiCode).toggle(WorldTag.AiAssets)
        assertFalse(WorldTag.AiNone in withAi.selected)
        assertTrue(WorldTag.AiCode in withAi.selected && WorldTag.AiAssets in withAi.selected)
    }

    @Test
    fun accountSwitchCancelsPendingSaveAndRejectsItsLateResponse() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val world = MutableStateFlow<WorldProfileVo?>(ownedWorld())
        val ready = MutableStateFlow(true)
        val session = MutableStateFlow<AuthenticatedAccount?>(authenticated("usr_owner", 1))
        val editor = ControlledWorldEditor()
        val accepted = mutableListOf<WorldData>()
        val model = WorldMetadataEditStateModel(
            editor = editor,
            scope = backgroundScope,
            world = world,
            metadataReady = ready,
            session = session,
            onAcceptedUpdate = { _, updated -> accepted += updated },
            dispatcher = dispatcher,
        )
        advanceUntilIdle()

        model.save(requireNotNull(world.value).metadataDraft().copy(name = "After"))
        model.save(requireNotNull(world.value).metadataDraft().copy(name = "Duplicate"))
        advanceUntilIdle()

        assertEquals(1, editor.requests.size)

        session.value = authenticated("usr_other", 2)
        advanceUntilIdle()

        assertFalse(model.state.value.canEdit)
        assertFalse(model.state.value.isSaving)
        editor.complete(
            WorldMetadataUpdateResponse(
                result = Result.success(worldData(name = "After")),
                sessionToken = AccountSessionToken("usr_owner", 1),
            )
        )

        assertTrue(accepted.isEmpty())
    }

    @Test
    fun sameAccountReauthenticationAcceptsResponseBoundToRefreshedSession() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val world = MutableStateFlow<WorldProfileVo?>(ownedWorld())
        val ready = MutableStateFlow(true)
        val session = MutableStateFlow<AuthenticatedAccount?>(authenticated("usr_owner", 1))
        val editor = ControlledWorldEditor()
        val accepted = mutableListOf<WorldData>()
        val model = WorldMetadataEditStateModel(
            editor = editor,
            scope = backgroundScope,
            world = world,
            metadataReady = ready,
            session = session,
            onAcceptedUpdate = { _, updated -> accepted += updated },
            dispatcher = dispatcher,
        )
        advanceUntilIdle()

        model.save(requireNotNull(world.value).metadataDraft().copy(name = "After"))
        runCurrent()
        assertEquals(1, editor.requests.size)
        session.value = authenticated("usr_owner", 2)
        runCurrent()
        editor.complete(
            WorldMetadataUpdateResponse(
                result = Result.success(worldData(name = "After")),
                sessionToken = AccountSessionToken("usr_owner", 2),
            )
        )
        advanceUntilIdle()

        assertEquals(listOf("After"), accepted.map(WorldData::name))
    }

    @Test
    fun invalidRecommendedCapacityIsRejectedBeforeStartingARequest() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val current = ownedWorld()
        val editor = ControlledWorldEditor()
        val model = WorldMetadataEditStateModel(
            editor = editor,
            scope = backgroundScope,
            world = MutableStateFlow(current),
            metadataReady = MutableStateFlow(true),
            session = MutableStateFlow(authenticated("usr_owner", 1)),
            onAcceptedUpdate = { _, _ -> },
            dispatcher = dispatcher,
        )
        val notices = mutableListOf<WorldMetadataEditNotice>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            model.notices.collect(notices::add)
        }
        advanceUntilIdle()

        model.save(current.metadataDraft().copy(capacity = "10", recommendedCapacity = "11"))
        runCurrent()

        assertTrue(editor.requests.isEmpty())
        assertIs<WorldMetadataEditNotice.InvalidRecommendedCapacity>(notices.single())
    }

    private fun ownedWorld(
        rawTags: List<String> = listOf("author_tag_original"),
        allowedDomains: List<String> = listOf("https://original.example"),
    ) = WorldProfileVo(
        worldId = "wrld_owned",
        worldName = "Before",
        worldDescription = "Description",
        authorID = "usr_owner",
        capacity = 16,
        recommendedCapacity = 8,
        rawTags = rawTags,
        allowedDomains = allowedDomains,
    )

    private fun authenticated(userId: String, generation: Long) = AuthenticatedAccount(
        account = AccountDto(userId = userId),
        token = AccountSessionToken(userId, generation),
    )

    private fun worldData(name: String) = WorldData(
        authorId = "usr_owner",
        authorName = "Owner",
        capacity = 16,
        createdAt = null,
        description = "Description",
        favorites = 1,
        featured = false,
        heat = 0,
        id = "wrld_owned",
        imageUrl = "https://example.com/world.png",
        labsPublicationDate = "none",
        name = name,
        namespace = null,
        organization = "vrchat",
        popularity = 0,
        publicationDate = "none",
        recommendedCapacity = 8,
        releaseStatus = "private",
        tags = listOf("author_tag_original"),
        thumbnailImageUrl = null,
        udonProducts = emptyList(),
        unityPackages = emptyList(),
        updatedAt = null,
        version = 2,
        visits = 1,
        urlList = listOf("https://original.example"),
    )
}

private class ControlledWorldEditor : WorldEditor {
    data class Request(
        val sessionToken: AccountSessionToken,
        val worldId: String,
        val update: WorldUpdateData,
    )

    val requests = mutableListOf<Request>()
    private val result = CompletableDeferred<WorldMetadataUpdateResponse?>()

    override suspend fun updateMetadata(
        sessionToken: AccountSessionToken,
        worldId: String,
        update: WorldUpdateData,
    ): WorldMetadataUpdateResponse? {
        requests += Request(sessionToken, worldId, update)
        return result.await()
    }

    fun complete(response: WorldMetadataUpdateResponse?) {
        result.complete(response)
    }
}

internal data object TestNoOpWorldEditor : WorldEditor {
    override suspend fun updateMetadata(
        sessionToken: AccountSessionToken,
        worldId: String,
        update: WorldUpdateData,
    ): WorldMetadataUpdateResponse? = null
}
