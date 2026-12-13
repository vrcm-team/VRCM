package io.github.vrcmteam.vrcm.network.api.auth.data

import kotlinx.serialization.Serializable

/**
 * A device login code requested by a device that is not signed in yet.
 * An already signed-in device scans [verificationUrlComplete] (or the user enters [userCode] on
 * vrchat.com/home/device) and approves it. [expiresIn] and [interval] are in seconds.
 */
@Serializable
data class DeviceCodeData(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val verificationUrlComplete: String,
    val expiresIn: Int,
    val interval: Int,
)

/** Result of one poll of a device login code. */
enum class DeviceCodeStatus {
    /** Approved: the response set the auth cookie on the polling client. */
    Approved,

    /** Not approved yet; keep polling. */
    Pending,

    /** Polling too often; wait longer before the next poll. */
    SlowDown,

    /** The code expired before it was approved. */
    Expired,

    /** VRChat refused this poll for sending too many requests. */
    RateLimited,

    /** The login ended without a session (for example the approving user denied it). */
    Ended,
}
