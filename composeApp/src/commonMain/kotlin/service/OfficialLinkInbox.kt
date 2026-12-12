package io.github.vrcmteam.vrcm.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class OfficialLinkRequest(
    val id: Long,
    val url: String,
    /** Only used for analytics; a request restored after process death falls back to [OfficialLinkEntry.Link]. */
    val entry: OfficialLinkEntry = OfficialLinkEntry.Link,
)

/** Carries official links received by a platform entry point into the shared application UI. */
class OfficialLinkInbox internal constructor() {
    private val _pendingRequest = MutableStateFlow<OfficialLinkRequest?>(null)
    internal val pendingRequest: StateFlow<OfficialLinkRequest?> = _pendingRequest.asStateFlow()
    private var nextRequestId = 0L

    internal fun submit(url: String, entry: OfficialLinkEntry = OfficialLinkEntry.Link) {
        _pendingRequest.value = OfficialLinkRequest(id = ++nextRequestId, url = url, entry = entry)
    }

    internal fun consume(request: OfficialLinkRequest) {
        if (_pendingRequest.value?.id == request.id) {
            _pendingRequest.value = null
        }
    }

    internal fun pendingUrl(): String? = _pendingRequest.value?.url
}
