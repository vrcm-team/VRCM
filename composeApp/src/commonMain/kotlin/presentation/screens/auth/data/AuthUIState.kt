package io.github.vrcmteam.vrcm.presentation.screens.auth.data

import io.github.vrcmteam.vrcm.service.ExternalLoginProvider

data class AuthUIState(
    val userId: String = "",
    val iconUrl: String? = null,
    val username: String = "",
    val password: String = "",
    val verifyCode: String = "",
    val btnIsLoading: Boolean = false,
    val cardState: AuthCardPage = AuthCardPage.Loading,
    /** Set while a third-party login is waiting for the browser; the login card shows its provider as loading. */
    val browserLogin: BrowserLoginState? = null,
    /** State of the QR code card; set while [cardState] is [AuthCardPage.QrLogin]. */
    val qrLogin: QrLoginState? = null,
)

/** What the QR code card shows. */
sealed interface QrLoginState {
    /** Asking VRChat for a login code. */
    data object Requesting : QrLoginState

    /** Showing [url] as a QR code and [userCode] as text, waiting for another device to approve it. */
    data class Waiting(val url: String, val userCode: String) : QrLoginState

    /** The code expired or the login ended; the card offers a new code. */
    data class Ended(val expired: Boolean) : QrLoginState
}

/** Brand name shown on the button and in the waiting card; not translated. */
val ExternalLoginProvider.displayName: String
    get() = name

/** The provider the user chose, and the page to open once the loopback server is ready. */
data class BrowserLoginState(
    val provider: ExternalLoginProvider,
    val browserUrl: String? = null,
)
