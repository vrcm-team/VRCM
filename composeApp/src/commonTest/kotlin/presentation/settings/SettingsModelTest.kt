package io.github.vrcmteam.vrcm.presentation.settings

import com.russhwolf.settings.MapSettings
import io.github.vrcmteam.vrcm.presentation.settings.theme.ThemeColor
import io.github.vrcmteam.vrcm.storage.SettingsDao
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsModelTest {
    @Test
    fun drawerDecorationsAreEnabledByDefaultAndPersistIndependently() {
        val backing = MapSettings()
        val model = SettingsModel(SettingsDao(backing), listOf(ThemeColor.Default))

        assertTrue(model.settingsVo.drawerProfileEffectEnabled)
        assertTrue(model.settingsVo.drawerIconFrameEnabled)

        model.saveSettings(model.settingsVo.copy(drawerProfileEffectEnabled = false))
        val restored = SettingsModel(SettingsDao(backing), listOf(ThemeColor.Default))
        assertFalse(restored.settingsVo.drawerProfileEffectEnabled)
        assertTrue(restored.settingsVo.drawerIconFrameEnabled)

        restored.saveSettings(restored.settingsVo.copy(drawerProfileEffectEnabled = true, drawerIconFrameEnabled = false))
        assertTrue(model.settingsVo.drawerProfileEffectEnabled)
        assertFalse(model.settingsVo.drawerIconFrameEnabled)
    }

    @Test
    fun clipboardReadingIsEnabledByDefaultAndOptOutPersistsAcrossModelInstances() {
        val settings = MapSettings()
        val firstModel = SettingsModel(SettingsDao(settings), listOf(ThemeColor.Default))

        assertTrue(firstModel.settingsVo.clipboardReadingEnabled)
        firstModel.saveSettings(firstModel.settingsVo.copy(clipboardReadingEnabled = false))

        val restoredModel = SettingsModel(SettingsDao(settings), listOf(ThemeColor.Default))
        assertFalse(restoredModel.settingsVo.clipboardReadingEnabled)
    }

    @Test
    fun storeAndBundleAlertsDefaultEnabledAndFailedIdsAreScopedPerAccount() {
        val settings = MapSettings()
        val dao = SettingsDao(settings)
        val firstModel = SettingsModel(dao, listOf(ThemeColor.Default))

        assertTrue(firstModel.settingsVo.freeStoreItemNotificationsEnabled)
        assertTrue(firstModel.settingsVo.inventoryBundleNotificationsEnabled)

        firstModel.saveSettings(
            firstModel.settingsVo.copy(
                freeStoreItemNotificationsEnabled = false,
                inventoryBundleNotificationsEnabled = false,
            ),
        )
        dao.addFailedFreeListingIds("usr_a", listOf("prod_1", "prod_2"))
        dao.addFailedBundleIds("usr_b", listOf("inv_1"))

        val restoredDao = SettingsDao(settings)
        val restoredModel = SettingsModel(restoredDao, listOf(ThemeColor.Default))
        assertFalse(restoredModel.settingsVo.freeStoreItemNotificationsEnabled)
        assertFalse(restoredModel.settingsVo.inventoryBundleNotificationsEnabled)
        assertEquals(setOf("prod_1", "prod_2"), restoredDao.failedFreeListingIds("usr_a"))
        assertEquals(emptySet(), restoredDao.failedFreeListingIds("usr_b"))
        assertEquals(setOf("inv_1"), restoredDao.failedBundleIds("usr_b"))

        restoredDao.clearAllFailedClaimIds()
        assertEquals(emptySet(), restoredDao.failedFreeListingIds("usr_a"))
        assertEquals(emptySet(), restoredDao.failedBundleIds("usr_b"))
    }
}
