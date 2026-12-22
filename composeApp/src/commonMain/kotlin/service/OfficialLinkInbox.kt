package io.github.vrcmteam.vrcm.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Attribution belongs to the pending request and survives controller recreation. */
internal class OfficialLinkRequest(
    val id: Long,
    val url: String,
    val entry: OfficialLinkEntry = OfficialLinkEntry.Link,
    wasOpened: Boolean? = false,
) {
    /** Null only for legacy Android state, where the saved prompt determines whether the link was opened. */
    var wasOpened = wasOpened
        private set

    fun markOpened(): Boolean {
        if (wasOpened == true) return false
        wasOpened = true
        return true
    }
}

/** Carries official links received by a platform entry point into the shared application UI. */
class OfficialLinkInbox internal constructor() {
    private val _pendingRequest = MutableStateFlow<OfficialLinkRequest?>(null)
    internal val pendingRequest: StateFlow<OfficialLinkRequest?> = _pendingRequest.asStateFlow()
    private var nextRequestId = 0L

    internal fun submit(url: String, entry: OfficialLinkEntry = OfficialLinkEntry.Link, wasOpened: Boolean? = false) {
        _pendingRequest.value = OfficialLinkRequest(++nextRequestId, url, entry, wasOpened)
    }

    internal fun consume(request: OfficialLinkRequest) {
        if (_pendingRequest.value?.id == request.id) {
            _pendingRequest.value = null
        }
    }
}
