package io.github.vrcmteam.vrcm.presentation.navigation

import io.github.vrcmteam.vrcm.presentation.screens.scan.QrScannerScreen
import io.github.vrcmteam.vrcm.presentation.screens.scan.MyQrCodeScreen
import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import io.github.vrcmteam.vrcm.presentation.screens.auth.AuthAnimeScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.AuthScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.AccountLoginScreen
import io.github.vrcmteam.vrcm.presentation.screens.auth.StartupAnimeScreen
import io.github.vrcmteam.vrcm.presentation.screens.activity.FriendActivityTimelineScreen
import io.github.vrcmteam.vrcm.presentation.screens.avatar.AvatarProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.GalleryPickerScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.GalleryScreen
import io.github.vrcmteam.vrcm.presentation.screens.favorites.FavoritesScreen
import io.github.vrcmteam.vrcm.presentation.screens.favorites.MyGroupsScreen
import io.github.vrcmteam.vrcm.presentation.screens.gallery.editor.PrintImageEditorScreen
import io.github.vrcmteam.vrcm.presentation.screens.group.GroupProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.home.HomeScreen
import io.github.vrcmteam.vrcm.presentation.screens.inventory.InventoryScreen
import io.github.vrcmteam.vrcm.presentation.screens.meetup.MeetupCardDisplayRoute
import io.github.vrcmteam.vrcm.presentation.screens.meetup.MeetupCardEditorRoute
import io.github.vrcmteam.vrcm.presentation.screens.notification.NotificationScreen
import io.github.vrcmteam.vrcm.presentation.screens.search.GlobalSearchScreen
import io.github.vrcmteam.vrcm.presentation.screens.settings.SettingsScreen
import io.github.vrcmteam.vrcm.presentation.screens.settings.SettingsCategoryScreen
import io.github.vrcmteam.vrcm.presentation.screens.settings.RewardCodeScreen
import io.github.vrcmteam.vrcm.presentation.screens.settings.InviteMessageSlotsScreen
import io.github.vrcmteam.vrcm.presentation.screens.settings.PlayerModerationListScreen
import io.github.vrcmteam.vrcm.presentation.screens.settings.PlayerModerationCleanupScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.CardListDetailScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.FriendNetworkScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.MutualFriendsScreen
import io.github.vrcmteam.vrcm.presentation.screens.user.UserProfileScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.RecentWorldsScreen
import io.github.vrcmteam.vrcm.presentation.screens.world.WorldProfileScreen
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

/**
 * 上报页面访问时用的页面名，例如 `UserProfileScreen`。
 *
 * 取序列化注册名而不是 `this::class.simpleName`：Android release 构建会被 R8 改掉类名，
 * 而序列化注册名是编译期写进代码的字符串，不受混淆影响。
 */
@OptIn(ExperimentalSerializationApi::class)
internal val AppRoute.telemetryScreenName: String
    get() = appSavedStateConfiguration.serializersModule
        .getPolymorphic(NavKey::class, this)
        ?.descriptor
        ?.serialName
        ?.substringAfterLast('.')
        ?: "UnregisteredRoute"

internal val appSavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(StartupAnimeScreen::class, StartupAnimeScreen.serializer())
            subclass(AuthScreen::class, AuthScreen.serializer())
            subclass(AccountLoginScreen::class, AccountLoginScreen.serializer())
            subclass(AuthAnimeScreen::class, AuthAnimeScreen.serializer())
            subclass(HomeScreen::class, HomeScreen.serializer())
            subclass(InventoryScreen::class, InventoryScreen.serializer())
            subclass(FriendActivityTimelineScreen::class, FriendActivityTimelineScreen.serializer())
            subclass(GalleryScreen::class, GalleryScreen.serializer())
            subclass(FavoritesScreen::class, FavoritesScreen.serializer())
            subclass(MyGroupsScreen::class, MyGroupsScreen.serializer())
            subclass(GlobalSearchScreen::class, GlobalSearchScreen.serializer())
            subclass(QrScannerScreen::class, QrScannerScreen.serializer())
            subclass(MyQrCodeScreen::class, MyQrCodeScreen.serializer())
            subclass(GalleryPickerScreen::class, GalleryPickerScreen.serializer())
            subclass(PrintImageEditorScreen::class, PrintImageEditorScreen.serializer())
            subclass(FriendNetworkScreen::class, FriendNetworkScreen.serializer())
            subclass(UserProfileScreen::class, UserProfileScreen.serializer())
            subclass(MutualFriendsScreen::class, MutualFriendsScreen.serializer())
            subclass(AvatarProfileScreen::class, AvatarProfileScreen.serializer())
            subclass(GroupProfileScreen::class, GroupProfileScreen.serializer())
            subclass(WorldProfileScreen::class, WorldProfileScreen.serializer())
            subclass(RecentWorldsScreen::class, RecentWorldsScreen.serializer())
            subclass(CardListDetailScreen::class, CardListDetailScreen.serializer())
            subclass(MeetupCardDisplayRoute::class, MeetupCardDisplayRoute.serializer())
            subclass(MeetupCardEditorRoute::class, MeetupCardEditorRoute.serializer())
            subclass(SettingsScreen::class, SettingsScreen.serializer())
            subclass(SettingsCategoryScreen::class, SettingsCategoryScreen.serializer())
            subclass(RewardCodeScreen::class, RewardCodeScreen.serializer())
            subclass(InviteMessageSlotsScreen::class, InviteMessageSlotsScreen.serializer())
            subclass(PlayerModerationListScreen::class, PlayerModerationListScreen.serializer())
            subclass(PlayerModerationCleanupScreen::class, PlayerModerationCleanupScreen.serializer())
            subclass(NotificationScreen::class, NotificationScreen.serializer())
        }
    }
}
