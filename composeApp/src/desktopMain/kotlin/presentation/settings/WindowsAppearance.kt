package io.github.vrcmteam.vrcm.presentation.settings

import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
private const val LIGHT_APPS = "AppsUseLightTheme"
private const val REG_NOTIFY_CHANGE_LAST_SET = 0x4

/** Interrupt the native wait on disposal before closing either event handle. */
internal suspend fun observeWindowsAppearance(update: (Boolean) -> Unit) {
    withEvent { stop ->
        coroutineScope {
            launch(Dispatchers.IO) {
                withEvent { changed -> watchPersonalization(stop, changed, update) }
            }
            try {
                awaitCancellation()
            } finally {
                Kernel32.INSTANCE.SetEvent(stop)
            }
        }
    }
}

private inline fun withEvent(block: (WinNT.HANDLE) -> Unit) {
    val kernel = Kernel32.INSTANCE
    val event = kernel.CreateEvent(null, false, false, null) ?: throw Win32Exception(kernel.GetLastError())
    try {
        block(event)
    } finally {
        kernel.CloseHandle(event)
    }
}

private fun watchPersonalization(stop: WinNT.HANDLE, changed: WinNT.HANDLE, update: (Boolean) -> Unit) {
    val key = Advapi32Util.registryGetKey(WinReg.HKEY_CURRENT_USER, PERSONALIZE, WinNT.KEY_READ).value
    val events = arrayOf(stop, changed)
    try {
        while (true) {
            // Arm before reading so a change during the read cannot be lost.
            val result = Advapi32.INSTANCE.RegNotifyChangeKeyValue(key, false, REG_NOTIFY_CHANGE_LAST_SET, changed, true)
            if (result != WinError.ERROR_SUCCESS) throw Win32Exception(result)
            update(readDarkMode(key))
            when (Kernel32.INSTANCE.WaitForMultipleObjects(events.size, events, false, WinBase.INFINITE)) {
                0 -> return
                1 -> continue
                else -> throw Win32Exception(Kernel32.INSTANCE.GetLastError())
            }
        }
    } finally {
        Advapi32Util.registryCloseKey(key)
    }
}

private fun readDarkMode(key: WinReg.HKEY): Boolean = try {
    Advapi32Util.registryGetIntValue(key, LIGHT_APPS) == 0
} catch (error: Win32Exception) {
    if (error.errorCode != WinError.ERROR_FILE_NOT_FOUND) throw error
    false
}
