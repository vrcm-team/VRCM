package io.github.vrcmteam.vrcm.network.api.auth

import io.github.vrcmteam.vrcm.network.api.attributes.AUTH_API_PREFIX
import io.github.vrcmteam.vrcm.network.api.attributes.CONFIG_API_PREFIX
import io.github.vrcmteam.vrcm.network.api.attributes.AuthState
import io.github.vrcmteam.vrcm.network.api.attributes.AuthType
import io.github.vrcmteam.vrcm.network.api.attributes.USER_API_PREFIX
import io.github.vrcmteam.vrcm.network.api.auth.data.AuthData
import io.github.vrcmteam.vrcm.network.api.auth.data.CurrentUserData
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceAuthInfoData
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceCodeData
import io.github.vrcmteam.vrcm.network.api.auth.data.DeviceCodeStatus
import io.github.vrcmteam.vrcm.network.extensions.checkSuccess
import io.github.vrcmteam.vrcm.network.extensions.checkSuccessResult
import io.github.vrcmteam.vrcm.network.extensions.urlEncode
import io.github.vrcmteam.vrcm.network.supports.VRCApiException
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AuthApi(
    private val client: HttpClient,
) {

    /** Uses the existing engine and client configuration with a separate Cookie store. */
    internal fun withCookies(storage: CookiesStorage): AuthApi = AuthApi(client.config {
        install(HttpCookies) { this.storage = storage }
    })

    internal fun close() = client.close()

    /** Loads the origin of a pending login before the user explicitly approves it. */
    suspend fun deviceAuthInfo(userCode: String): DeviceAuthInfoData =
        client.get("$AUTH_API_PREFIX/device/info") {
            parameter("userCode", userCode)
        }.checkSuccess()

    /** Approves a scanned login code using the current authenticated cookie. */
    suspend fun approveDevice(userCode: String) {
        val response = client.post("$AUTH_API_PREFIX/device/approve") {
            contentType(ContentType.Application.Json)
            setBody(ApproveDeviceRequest(userCode))
        }.checkSuccess<ApproveDeviceResponse>()
        check(response.success) { "Device approval was not accepted" }
    }

    /** Starts a device login that another, signed-in device approves. Needs no session. */
    suspend fun requestDeviceCode(): DeviceCodeData =
        client.post("$AUTH_API_PREFIX/device/code").checkSuccess()

    /**
     * Polls a device login. The approved response sets the auth cookie on this client.
     * VRChat answers a pending code with `{"status":"pending"}`; some clients see OAuth-style errors
     * (`authorization_pending`, `slow_down`, `expired_token`) instead, so both forms are read.
     */
    suspend fun deviceCodeStatus(deviceCode: String): DeviceCodeStatus {
        val response = client.post("$AUTH_API_PREFIX/device/status") {
            contentType(ContentType.Application.Json)
            setBody(DeviceCodeStatusRequest(deviceCode))
        }
        if (response.status == HttpStatusCode.TooManyRequests) return DeviceCodeStatus.RateLimited
        val body = runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
        if (response.status == HttpStatusCode.OK && body?.containsKey("user") == true) return DeviceCodeStatus.Approved
        val reason = body?.text("status")
            ?: (body?.get("error") as? JsonObject)?.text("message")
            ?: body?.text("error")
        return when (reason) {
            "pending", "authorization_pending" -> DeviceCodeStatus.Pending
            "slow_down" -> DeviceCodeStatus.SlowDown
            "expired", "expired_token" -> DeviceCodeStatus.Expired
            else -> if (response.status == HttpStatusCode.OK && reason == null) DeviceCodeStatus.Pending else DeviceCodeStatus.Ended
        }
    }

    /** Google OAuth client of the VRChat game client; it accepts loopback redirect URIs. */
    suspend fun googleClientId(): String? =
        client.get(CONFIG_API_PREFIX).checkSuccess<GoogleClientConfig>().googleApiUnityClientId

    /**
     * Third-party login endpoints. VRChat exchanges Google and Discord authorization codes itself,
     * verifies Steam OpenID assertions, and accepts Apple and Meta tokens from its desktop relay pages.
     * The final exchange sets the auth cookie on this client.
     */
    suspend fun googleCallback(code: String, state: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/google/v3/callback") { parameter("code", code); parameter("state", state) }

    suspend fun loginWithGoogle(idToken: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/google/v3", buildJsonObject { put("idToken", idToken) })

    suspend fun discordCallback(code: String, state: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/discord/v2/callback") { parameter("code", code); parameter("state", state) }

    suspend fun loginWithDiscord(provisionalId: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/discord/v2", buildJsonObject { put("provisionalId", provisionalId) })

    suspend fun steamCallback(openIdParameters: Map<String, String>): JsonObject =
        externalAuth("$AUTH_API_PREFIX/steam/callback", JsonObject(openIdParameters.mapValues { JsonPrimitive(it.value) }))

    suspend fun loginWithSteam(provisionalId: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/steam/openid", buildJsonObject { put("provisionalId", provisionalId) })

    suspend fun loginWithApple(identityToken: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/apple", buildJsonObject {
            put("identityToken", identityToken)
            put("authType", "web")
        })

    suspend fun loginWithMeta(oauthPayload: String): JsonObject =
        externalAuth("$AUTH_API_PREFIX/oculus/web", buildJsonObject { put("oauthPayload", oauthPayload) })

    /** GET when [body] is null, otherwise POST it as JSON. Non-2xx responses throw [VRCApiException]. */
    private suspend fun externalAuth(
        path: String,
        body: JsonObject? = null,
        block: HttpRequestBuilder.() -> Unit = {},
    ): JsonObject {
        val response = client.request(path) {
            method = if (body == null) HttpMethod.Get else HttpMethod.Post
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            block()
        }
        return response.checkSuccess()
    }

    suspend fun currentUser(): CurrentUserData = userRes().checkSuccess()


    suspend fun userRes(username: String? = null, password: String? = null) =
        client.get {
            url { path(AUTH_API_PREFIX, USER_API_PREFIX) }
            if (username != null && password != null) {
                basicAuth(username.urlEncode(), password.urlEncode())
            }
        }

    suspend fun login(username: String, password: String): AuthState = userRes(username, password).toAuthState()

    /** State of the session held by this client's cookies, without sending credentials. */
    suspend fun sessionState(): AuthState = userRes().toAuthState()

    private suspend fun HttpResponse.toAuthState(): AuthState {
        val response = this
        return when (response.status) {
            HttpStatusCode.OK -> {
                val requiresTwoFactorAuth = response.body<AuthData>().requiresTwoFactorAuth
                if (requiresTwoFactorAuth == null) {
                    AuthState.Authed
                } else {
                    when {
                        requiresTwoFactorAuth.contains(AuthType.Email.typeName) ->
                            AuthState.NeedEmailCode

                        requiresTwoFactorAuth.contains(AuthType.TTFA.typeName) ->
                            AuthState.NeedTTFA

                        requiresTwoFactorAuth.contains(AuthType.TFA.typeName) ->
                            AuthState.NeedTFA

                        else -> error("Unknown auth type: $requiresTwoFactorAuth")
                    }
                }
            }

            HttpStatusCode.Unauthorized -> AuthState.Unauthorized(response.bodyAsText())

            else -> throw VRCApiException(
                description = response.status.description,
                code = response.status.value,
                bodyText = response.bodyAsText(),
            )

        }
    }

    /**
     * 请求验证验证码
     */
    suspend fun verify(code: String, authType: AuthType): Result<Unit> {
        // emailOtp -> emailotp
        val authTypePath = authType.typeName.lowercase()
        return client.post("$AUTH_API_PREFIX/twofactorauth/$authTypePath/verify") {
            setBody(TextContent("""{"code":"$code"}""", ContentType.Application.Json))
        }.checkSuccessResult()
    }

    /**
     * 判断是否已经登录
     */
    suspend fun isAuthed(): Boolean {
        val response = client.get(AUTH_API_PREFIX) {
            url { path(AUTH_API_PREFIX) }
        }
        return response.status == HttpStatusCode.OK && response.body<AuthData>().ok == true
    }

}

@Serializable
private data class ApproveDeviceRequest(val userCode: String)

@Serializable
private data class DeviceCodeStatusRequest(val deviceCode: String)

private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

@Serializable
private data class GoogleClientConfig(val googleApiUnityClientId: String? = null)

@Serializable
private data class ApproveDeviceResponse(val success: Boolean)



