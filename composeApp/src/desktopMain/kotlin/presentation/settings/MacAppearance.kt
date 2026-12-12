package io.github.vrcmteam.vrcm.presentation.settings

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import kotlinx.coroutines.channels.Channel
import java.lang.ref.Reference

private fun interface AppearanceCallback : Callback {
    fun invoke(center: Pointer, observer: Pointer, name: Pointer, sender: Pointer?, info: Pointer?)
}

private interface AppearancePreferences : Library {
    fun CFNotificationCenterGetDistributedCenter(): Pointer
    fun CFNotificationCenterAddObserver(
        center: Pointer, observer: Pointer, callback: AppearanceCallback, name: CFStringRef,
        sender: Pointer?, suspensionBehavior: Long,
    )
    fun CFNotificationCenterRemoveObserver(center: Pointer, observer: Pointer, name: CFStringRef, sender: Pointer?)
    fun CFPreferencesAppSynchronize(application: Pointer): Byte
    fun CFPreferencesCopyAppValue(key: CFStringRef, application: Pointer): CFStringRef?
}

/** Read the global appearance again when macOS broadcasts a change, including automatic switches. */
internal suspend fun observeMacAppearance(update: (Boolean) -> Unit) {
    val api = Native.load("CoreFoundation", AppearancePreferences::class.java)
    val application = NativeLibrary.getInstance("CoreFoundation")
        .getGlobalVariableAddress("kCFPreferencesCurrentApplication").getPointer(0)
    val center = api.CFNotificationCenterGetDistributedCenter()
    val name = CFStringRef.createCFString("AppleInterfaceThemeChangedNotification")
    val key = CFStringRef.createCFString("AppleInterfaceStyle")
    fun refresh() {
        api.CFPreferencesAppSynchronize(application)
        val style = api.CFPreferencesCopyAppValue(key, application)
        try {
            update(style?.stringValue() == "Dark")
        } finally {
            style?.release()
        }
    }
    // Only the owning coroutine accesses the CF objects, even if a callback races disposal.
    val changes = Channel<Unit>(Channel.CONFLATED)
    val callback = AppearanceCallback { _, _, _, _, _ -> changes.trySend(Unit) }
    try {
        // Deliver immediately even while the application is inactive.
        api.CFNotificationCenterAddObserver(center, name.pointer, callback, name, null, 4L)
        try {
            refresh()
            for (change in changes) refresh()
        } finally {
            api.CFNotificationCenterRemoveObserver(center, name.pointer, name, null)
            changes.cancel()
            Reference.reachabilityFence(callback)
        }
    } finally {
        key.release()
        name.release()
    }
}
