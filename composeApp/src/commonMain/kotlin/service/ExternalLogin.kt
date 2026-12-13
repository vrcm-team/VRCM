package io.github.vrcmteam.vrcm.service

import io.github.vrcmteam.vrcm.network.api.auth.AuthApi
import io.github.vrcmteam.vrcm.network.supports.CallbackDecision
import io.github.vrcmteam.vrcm.network.supports.LoopbackCallbackServer
import io.ktor.http.URLBuilder
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Sign-in methods VRChat offers besides username and password. */
enum class ExternalLoginProvider { Steam, Meta, Google, Apple, Discord }

/** Why a third-party login ended without a session. */
enum class ExternalLoginFailure {
    /** The user cancelled on the provider's page. */
    Cancelled,

    /** The provider returned an error instead of an authorization. */
    Rejected,

    /** VRChat wants the account finished on its website first (new account, linking, or a moderation step). */
    WebsiteRequired,

    /** VRChat answered with a shape this flow does not know. */
    UnexpectedResponse,
}

class ExternalLoginException(val failure: ExternalLoginFailure) : Exception("Third-party login failed: $failure")

/**
 * What the browser shows when it returns to the loopback server.
 * With [returnUrl] (an address the app handles) it is redirected back into the app instead,
 * which lets the in-app browser close itself; [completed] and [cancelled] are shown otherwise.
 */
data class ExternalLoginPages(val completed: String, val cancelled: String, val returnUrl: String? = null)

/**
 * One third-party login, following the flow VRChat's own clients use with a loopback redirect:
 * the provider (or VRChat's desktop relay page for Apple and Meta) redirects the browser to
 * `http://127.0.0.1:<port>`, and VRChat's API exchanges what arrives there for a session.
 * The session cookie lands in [api]'s cookie jar; the caller decides whether to commit it.
 */
internal class ExternalLoginSession private constructor(
    private val provider: ExternalLoginProvider,
    private val api: AuthApi,
    private val server: LoopbackCallbackServer,
    private val pages: ExternalLoginPages,
    private val secrets: Secrets,
    private val googleClientId: String?,
) : AutoCloseable {

    /** Random values bound to this login: the callback path or state, and Google's ID token nonce. */
    private class Secrets(val csrf: String, val identityNonce: String)

    private val callbackPath = when (provider) {
        ExternalLoginProvider.Google -> "/"
        ExternalLoginProvider.Discord -> "/callback"
        else -> "/${secrets.csrf}"
    }
    private val redirectUri = "http://${server.authority}$callbackPath"

    /** VRChat reads the redirect URI from this state when it exchanges a Google or Discord code. */
    private val exchangeState = buildJsonObject {
        put("redirectUri", redirectUri)
        put("csrf", secrets.csrf)
    }.toString().encodeUtf8().base64()

    /** The state the provider echoes back; Google gets the exchange state directly. */
    private val requestState = if (provider == ExternalLoginProvider.Google) exchangeState else secrets.csrf

    /** Page to open in the in-app browser. */
    val browserUrl: String = when (provider) {
        ExternalLoginProvider.Google -> URLBuilder("https://accounts.google.com/o/oauth2/v2/auth").apply {
            parameters.append("client_id", checkNotNull(googleClientId))
            parameters.append("redirect_uri", redirectUri)
            parameters.append("response_type", "code")
            parameters.append("scope", "openid email profile")
            parameters.append("state", requestState)
            parameters.append("nonce", secrets.identityNonce)
        }.buildString()

        ExternalLoginProvider.Discord -> URLBuilder("https://discord.com/oauth2/authorize").apply {
            parameters.append("client_id", DISCORD_CLIENT_ID)
            parameters.append("redirect_uri", redirectUri)
            parameters.append("response_type", "code")
            parameters.append("scope", "openid sdk.social_layer_presence identify email")
            parameters.append("state", requestState)
        }.buildString()

        ExternalLoginProvider.Steam -> URLBuilder(STEAM_OPENID_ENDPOINT).apply {
            parameters.append("openid.ns", OPENID_NS)
            parameters.append("openid.mode", "checkid_setup")
            parameters.append("openid.return_to", redirectUri)
            parameters.append("openid.realm", "http://${server.authority}/")
            parameters.append("openid.identity", OPENID_IDENTIFIER_SELECT)
            parameters.append("openid.claimed_id", OPENID_IDENTIFIER_SELECT)
        }.buildString()

        ExternalLoginProvider.Apple, ExternalLoginProvider.Meta ->
            "https://vrchat.com/home/${provider.name.lowercase()}/auth/desktop?returnUrl=" +
                redirectUri.encodeURLParameter()
    }

    /**
     * True once the provider's answer has reached the loopback server. After that the browser returning
     * to the app is the expected redirect, not the user closing it.
     */
    @Volatile
    var callbackReceived: Boolean = false
        private set

    /**
     * Waits for the browser to come back, then asks VRChat for a session in [api]'s cookie jar.
     * [onCallback] runs once the provider's answer has arrived, before the exchange with VRChat.
     */
    suspend fun awaitSession(onCallback: () -> Unit = {}) {
        val callback = server.receive(callbackPath, pages.returnUrl) { query ->
            decide(query).also {
                if (it !is CallbackDecision.Ignore) {
                    callbackReceived = true
                    onCallback()
                }
            }
        }
        exchange(callback)
    }

    private fun decide(query: Map<String, String>): CallbackDecision<Map<String, String>> = when (provider) {
        ExternalLoginProvider.Google, ExternalLoginProvider.Discord -> when {
            query["state"] != requestState -> CallbackDecision.Ignore
            query.containsKey("error") -> CallbackDecision.Reject(
                ExternalLoginException(
                    if (query["error"] == "access_denied") ExternalLoginFailure.Cancelled else ExternalLoginFailure.Rejected
                ),
                pages.cancelled,
            )
            query["code"].isNullOrEmpty() || query.getValue("code").length > MAX_VALUE_LENGTH -> CallbackDecision.Ignore
            else -> CallbackDecision.Accept(query, pages.completed)
        }

        ExternalLoginProvider.Steam -> when {
            query["openid.mode"] == "cancel" ->
                CallbackDecision.Reject(ExternalLoginException(ExternalLoginFailure.Cancelled), pages.cancelled)
            isSteamAssertion(query) -> CallbackDecision.Accept(query, pages.completed)
            else -> CallbackDecision.Ignore
        }

        ExternalLoginProvider.Apple, ExternalLoginProvider.Meta -> {
            val token = query[relayTokenKey()]
            if (token == null || token.length !in MIN_TOKEN_LENGTH..MAX_VALUE_LENGTH) CallbackDecision.Ignore
            else CallbackDecision.Accept(query, pages.completed)
        }
    }

    private fun relayTokenKey() = if (provider == ExternalLoginProvider.Apple) "identityToken" else "oauthPayload"

    /** Steam signs the assertion; VRChat verifies the signature. This only checks it answers this login. */
    private fun isSteamAssertion(query: Map<String, String>): Boolean {
        val claimedId = query["openid.claimed_id"] ?: return false
        val signed = query["openid.signed"].orEmpty().split(',')
        return query["openid.mode"] == "id_res" &&
            query["openid.ns"] == OPENID_NS &&
            query["openid.return_to"] == redirectUri &&
            query["openid.op_endpoint"] == STEAM_OPENID_ENDPOINT &&
            STEAM_CLAIMED_ID.matches(claimedId) &&
            query["openid.identity"] == claimedId &&
            !query["openid.sig"].isNullOrEmpty() &&
            STEAM_SIGNED_FIELDS.all { it in signed && !query["openid.$it"].isNullOrEmpty() }
    }

    private suspend fun exchange(query: Map<String, String>) {
        val session = when (provider) {
            ExternalLoginProvider.Google -> {
                val callback = api.googleCallback(query.getValue("code"), exchangeState).requireNoWebsiteStep()
                val idToken = callback.text("idToken") ?: callback.text("id_token")
                when {
                    // Some accounts are logged in by the callback itself.
                    idToken == null && callback.hasUser() -> callback
                    idToken == null || !isGoogleTokenForThisLogin(idToken) ->
                        throw ExternalLoginException(ExternalLoginFailure.UnexpectedResponse)
                    else -> api.loginWithGoogle(idToken)
                }
            }

            ExternalLoginProvider.Discord -> {
                val callback = api.discordCallback(query.getValue("code"), exchangeState).requireNoWebsiteStep()
                if (callback.text("provisionalId") == null && callback.hasUser()) callback
                else api.loginWithDiscord(callback.provisionalId())
            }

            ExternalLoginProvider.Steam -> {
                val openId = query.filterKeys { it.startsWith("openid.") }
                api.loginWithSteam(api.steamCallback(openId).requireNoWebsiteStep().provisionalId())
            }

            ExternalLoginProvider.Apple -> api.loginWithApple(query.getValue(relayTokenKey()))
            ExternalLoginProvider.Meta -> api.loginWithMeta(query.getValue(relayTokenKey()))
        }
        // requiresTwoFactorAuth is left to the caller, which continues with the regular verification pages.
        if (session.containsKey("continueToken")) throw ExternalLoginException(ExternalLoginFailure.WebsiteRequired)
    }

    /**
     * VRChat checks the signature when it logs in with the token. Checking the nonce and audience here
     * ties the token to this authorization request and to the client ID it was issued for.
     */
    private fun isGoogleTokenForThisLogin(idToken: String): Boolean {
        val payload = idToken.split('.').takeIf { it.size == 3 }?.get(1)?.decodeBase64() ?: return false
        val claims = runCatching { Json.parseToJsonElement(payload.utf8()).jsonObject }.getOrNull() ?: return false
        return claims.text("nonce") == secrets.identityNonce && claims.text("aud") == googleClientId
    }

    override fun close() = server.close()

    companion object {
        private const val DISCORD_CLIENT_ID = "1366854478250381462"
        private const val STEAM_OPENID_ENDPOINT = "https://steamcommunity.com/openid/login"
        private const val OPENID_NS = "http://specs.openid.net/auth/2.0"
        private const val OPENID_IDENTIFIER_SELECT = "http://specs.openid.net/auth/2.0/identifier_select"
        private val STEAM_CLAIMED_ID = Regex("^https?://steamcommunity\\.com/openid/id/[0-9]{17}$")
        private val STEAM_SIGNED_FIELDS = listOf("op_endpoint", "claimed_id", "identity", "return_to", "response_nonce", "assoc_handle")
        private val GOOGLE_CLIENT_ID = Regex("^[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com$")
        private const val MIN_TOKEN_LENGTH = 8
        private const val MAX_VALUE_LENGTH = 12_000

        /** Opens the loopback server and, for Google, loads VRChat's client ID before the browser is shown. */
        @OptIn(ExperimentalUuidApi::class)
        suspend fun start(provider: ExternalLoginProvider, api: AuthApi, pages: ExternalLoginPages): ExternalLoginSession {
            val googleClientId = if (provider == ExternalLoginProvider.Google) {
                api.googleClientId()?.takeIf(GOOGLE_CLIENT_ID::matches)
                    ?: throw ExternalLoginException(ExternalLoginFailure.UnexpectedResponse)
            } else {
                null
            }
            // Uuid.random() uses a cryptographically secure source on every platform.
            val secrets = Secrets(
                csrf = Uuid.random().toHexString() + Uuid.random().toHexString(),
                identityNonce = Uuid.random().toHexString() + Uuid.random().toHexString(),
            )
            val server = LoopbackCallbackServer.start()
            return ExternalLoginSession(provider, api, server, pages, secrets, googleClientId)
        }
    }
}

private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.hasUser(): Boolean =
    text("id")?.startsWith("usr_") == true || (get("user") as? JsonObject)?.text("id")?.startsWith("usr_") == true

private fun JsonObject.provisionalId(): String =
    text("provisionalId")?.takeIf(String::isNotEmpty) ?: throw ExternalLoginException(ExternalLoginFailure.UnexpectedResponse)

/** A continueToken means VRChat needs the user on its website (for example to create or link the account). */
private fun JsonObject.requireNoWebsiteStep(): JsonObject = also {
    if (containsKey("continueToken")) throw ExternalLoginException(ExternalLoginFailure.WebsiteRequired)
}
