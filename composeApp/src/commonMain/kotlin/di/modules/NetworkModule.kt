package io.github.vrcmteam.vrcm.di.modules

import io.github.vrcmteam.vrcm.core.telemetry.Telemetry
import io.github.vrcmteam.vrcm.network.api.appstore.AppStoreApi
import io.github.vrcmteam.vrcm.network.api.avatars.AvatarModerationApi
import io.github.vrcmteam.vrcm.network.api.avatars.AvatarsApi
import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.network.api.economy.EconomyApi
import io.github.vrcmteam.vrcm.network.api.favorite.FavoriteApi
import io.github.vrcmteam.vrcm.network.api.feedback.FeedbackApi
import io.github.vrcmteam.vrcm.network.api.files.FileApi
import io.github.vrcmteam.vrcm.network.api.friends.FriendsApi
import io.github.vrcmteam.vrcm.network.api.github.GitHubApi
import io.github.vrcmteam.vrcm.network.api.groups.GroupsApi
import io.github.vrcmteam.vrcm.network.api.instances.InstancesApi
import io.github.vrcmteam.vrcm.network.api.inventory.InventoryApi
import io.github.vrcmteam.vrcm.network.api.invite.InviteApi
import io.github.vrcmteam.vrcm.network.api.notification.NotificationApi
import io.github.vrcmteam.vrcm.network.api.playermoderation.PlayerChatboxModerationApi
import io.github.vrcmteam.vrcm.network.api.playermoderation.PlayerModerationApi
import io.github.vrcmteam.vrcm.network.api.prints.PrintsApi
import io.github.vrcmteam.vrcm.network.api.profile.ProfileAppearanceApi
import io.github.vrcmteam.vrcm.network.api.status.VrchatStatusApi
import io.github.vrcmteam.vrcm.network.api.users.UsersApi
import io.github.vrcmteam.vrcm.network.api.worlds.WorldsApi
import io.github.vrcmteam.vrcm.network.supports.ApiNoticeCenter
import io.github.vrcmteam.vrcm.network.supports.configureApiClient
import io.github.vrcmteam.vrcm.network.websocket.WebSocketApi
import io.ktor.client.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.cookies.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.Json
import org.koin.core.definition.Definition
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.onClose
import org.koin.dsl.module

internal val networkModule = module(true) {
    singleOf(::AuthApi)
    singleOf(::AvatarsApi)
    singleOf(::AvatarModerationApi)
    singleOf(::FileApi)
    singleOf(::FriendsApi)
    singleOf(::InstancesApi)
    singleOf(::UsersApi)
    singleOf(::NotificationApi)
    singleOf(::PlayerChatboxModerationApi)
    singleOf(::PlayerModerationApi)
    singleOf(::InviteApi)
    singleOf(::WorldsApi)
    singleOf(::FavoriteApi)
    singleOf(::FeedbackApi)
    singleOf(::WebSocketApi) {
        onClose { it?.close() }
    }
    singleOf(::GitHubApi)
    singleOf(::AppStoreApi)
    singleOf(::GroupsApi)
    singleOf(::PrintsApi)
    singleOf(::ProfileAppearanceApi)
    singleOf(::VrchatStatusApi)
    singleOf(::InventoryApi)
    singleOf(::EconomyApi)
    singleOf(::ApiNoticeCenter)
    single<HttpClient> { apiClientDefinition(it) }
    single { createNetworkJson() }
}

internal fun createNetworkJson() = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
    explicitNulls = false
    prettyPrint = true
    isLenient = true
}

private val apiClientDefinition: Definition<HttpClient> = {
    val telemetry = get<Telemetry>()
    HttpClient {
        configureApiClient(
            apiNoticeCenter = get(),
            webSocketJson = get(),
            onResponseParseError = telemetry::recordException,
        )
        // api的json序列化器
        install(ContentNegotiation) {
            json(get())
        }
        install(HttpCookies) {
            this.storage = get()
        }
//        install(HttpCallValidator){
//            handleResponseExceptionWithRequest{ cause, request ->
//                SharedFlowCentre.toastText.emit(ToastText.Error(cause.message?: "Unknown error occurred in ${request.url}"))
//            }
//        }
    }
}
