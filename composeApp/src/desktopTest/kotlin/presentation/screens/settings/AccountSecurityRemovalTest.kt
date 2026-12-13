package io.github.vrcmteam.vrcm.presentation.screens.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.russhwolf.settings.MapSettings
import io.github.vrcmteam.vrcm.AppPlatform
import io.github.vrcmteam.vrcm.DesktopAppPlatform
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.di.supports.PersistentCookiesStorage
import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.presentation.adaptive.LocalAppContentSize
import io.github.vrcmteam.vrcm.presentation.compoments.SharedTransitionScreen
import io.github.vrcmteam.vrcm.presentation.designsystem.AppText
import io.github.vrcmteam.vrcm.presentation.designsystem.AppTheme
import io.github.vrcmteam.vrcm.presentation.navigation.AppNavigator
import io.github.vrcmteam.vrcm.presentation.navigation.AppRoute
import io.github.vrcmteam.vrcm.presentation.navigation.BackNavigationPolicy
import io.github.vrcmteam.vrcm.presentation.navigation.LocalBackNavigationPolicy
import io.github.vrcmteam.vrcm.presentation.navigation.LocalNavigator
import io.github.vrcmteam.vrcm.presentation.screens.auth.AccountLoginScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.AuthAnimeScreen
import io.github.vrcmteam.vrcm.presentation.screens.home.HomeScreen
import io.github.vrcmteam.vrcm.presentation.screens.search.GlobalSearchScreen
import io.github.vrcmteam.vrcm.presentation.settings.LocalSettingsState
import io.github.vrcmteam.vrcm.presentation.settings.data.SettingsVo
import io.github.vrcmteam.vrcm.presentation.settings.locale.LanguageTag
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStringsZhHans
import io.github.vrcmteam.vrcm.presentation.settings.theme.ThemeColor
import io.github.vrcmteam.vrcm.service.AuthService
import io.github.vrcmteam.vrcm.service.data.AccountDto
import io.github.vrcmteam.vrcm.storage.AccountCacheManager
import io.github.vrcmteam.vrcm.storage.AccountDao
import io.github.vrcmteam.vrcm.storage.InMemoryFriendListCacheStore
import io.github.vrcmteam.vrcm.storage.InMemorySecureStorage
import io.github.vrcmteam.vrcm.storage.InMemoryUserProfileCacheStore
import io.github.vrcmteam.vrcm.storage.NoOpFriendActivityCacheStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardAssetStore
import io.github.vrcmteam.vrcm.storage.meetup.MeetupCardConfigDao
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.koin.compose.KoinApplication
import org.koin.core.logger.EmptyLogger
import org.koin.dsl.module

@OptIn(ExperimentalTestApi::class)
class AccountSecurityRemovalTest {
    @Test
    fun invalidatingThePreviousSessionKeepsTheSelectedAccountLogin() = runDesktopComposeUiTest {
        val login = AccountLoginScreen("usr_next")
        val navigator = AppNavigator(mutableStateListOf<AppRoute>(login))
        setContent {
            CompositionLocalProvider(LocalBackNavigationPolicy provides BackNavigationPolicy()) {
                SharedTransitionScreen(navigator) { }
            }
        }
        waitForIdle()
        runBlocking { SharedFlowCentre.emitLogout() }
        runOnIdle { assertEquals(listOf<AppRoute>(login), navigator.items) }
    }

    @Test
    fun longPressRequiresConfirmationAndRemovingTheCurrentAccountNavigatesToSignIn() =
        checkAccountExit(searchOpen = false, remove = true)

    @Test
    fun logoutWithSearchOpenClearsBothPanes() =
        checkAccountExit(searchOpen = true, remove = false)

    @Test
    fun removeCurrentAccountWithSearchOpenClearsBothPanes() =
        checkAccountExit(searchOpen = true, remove = true)

    private fun checkAccountExit(searchOpen: Boolean, remove: Boolean) =
        runDesktopComposeUiTest(width = if (searchOpen) 1200 else 400, height = 800) {
            val current = AccountDto(userId = "usr_moon", username = "月见", password = "fixture")
            val other = AccountDto(userId = "usr_whale", username = "蓝鲸", password = "fixture")
            val dao = AccountDao(MapSettings(), InMemorySecureStorage()).apply {
                saveAccountInfo(other)
                saveAccountInfo(current)
            }
            val route = SettingsCategoryScreen(SettingsCategory.AccountSecurity)
            val navigator = AppNavigator(mutableStateListOf<AppRoute>(HomeScreen, SettingsScreen, route))
            val locale = LocaleStringsZhHans
            val client = HttpClient(MockEngine { error("Account exit should work offline") })
            val service = AuthService(
                authApi = AuthApi(client),
                accountDao = dao,
                cookiesStorage = PersistentCookiesStorage(EmptyLogger()),
                accountCacheManager = AccountCacheManager(
                    friendListCacheStore = InMemoryFriendListCacheStore(),
                    userProfileCacheStore = InMemoryUserProfileCacheStore(),
                    friendActivityStore = NoOpFriendActivityCacheStore,
                    meetupCardConfigDao = MeetupCardConfigDao(MapSettings()),
                    meetupCardAssetStore = MeetupCardAssetStore(FakeFileSystem(), "/assets".toPath()),
                ),
            )
            try {
                runBlocking { SharedFlowCentre.emitAuthenticated(current) }
                setContent {
                    KoinApplication(application = {
                        modules(module {
                            single { service }
                            single<AppPlatform> { DesktopAppPlatform() }
                        })
                    }) {
                        AppTheme(dark = false) {
                            CompositionLocalProvider(
                                LocalNavigator provides navigator,
                                LocalBackNavigationPolicy provides BackNavigationPolicy(),
                                LocalAppContentSize provides DpSize(if (searchOpen) 1200.dp else 400.dp, 800.dp),
                                LocalSettingsState provides mutableStateOf(
                                    SettingsVo(false, LanguageTag.ZH_HANS, ThemeColor.Default)
                                ),
                            ) {
                                SharedTransitionScreen(navigator) { screen ->
                                    when (screen) {
                                        route -> route.Content()
                                        GlobalSearchScreen -> AppText("Search")
                                        HomeScreen -> AppText("Home")
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
                if (searchOpen) {
                    runOnIdle { navigator.push(GlobalSearchScreen) }
                    onNodeWithText("Search").assertIsDisplayed()
                    onNodeWithText("Home").assertDoesNotExist()
                    onNodeWithText(current.username).assertIsDisplayed()
                } else {
                    onNodeWithText(other.username).performTouchInput { longClick() }
                    onNodeWithText(locale.settingsRemoveAccountMessage.replaceFirst("%s", other.username)).assertIsDisplayed()
                    onNodeWithText(locale.cancel).performClick()
                    onNodeWithText(other.username).assertIsDisplayed()
                    runOnIdle {
                        assertEquals(route, navigator.lastItem)
                        assertEquals(setOf(current.userId, other.userId), dao.accountDtoList().map { it.userId }.toSet())
                    }

                    onNodeWithText(other.username).performTouchInput { longClick() }
                    onNodeWithText(locale.remove).performClick()
                    onNodeWithText(other.username).assertDoesNotExist()
                    runOnIdle { assertEquals(route, navigator.lastItem) }
                }

                if (remove) {
                    onNodeWithText(current.username).performTouchInput { longClick() }
                    onNodeWithText(locale.settingsRemoveCurrentAccountMessage.replaceFirst("%s", current.username)).assertIsDisplayed()
                    onNodeWithText(locale.remove).performClick()
                } else {
                    onNodeWithText(locale.stettingLogout).performClick()
                    onNodeWithText(locale.confirm).performClick()
                }
                runOnIdle {
                    assertNull(SharedFlowCentre.currentSession.value)
                    assertEquals(listOf<AppRoute>(AuthAnimeScreen(false)), navigator.items)
                    assertFalse(navigator.pop())
                    if (!searchOpen) assertEquals(emptyList(), dao.accountDtoList())
                }
            } finally {
                runBlocking {
                    service.closeAndJoin()
                    SharedFlowCentre.emitLogout()
                }
                client.close()
            }
        }

}
