package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.awt.ComposeWindow
import com.sun.jna.Callback
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

/** Uses the AppKit unified toolbar so AppKit lays out the standard window buttons. */
@Composable
internal fun InstallMacUnifiedToolbar(window: ComposeWindow) {
    DisposableEffect(window) {
        val listener = object : WindowAdapter() {
            override fun windowOpened(event: WindowEvent) {
                MacUnifiedToolbar.install(window.windowHandle)
            }
        }
        if (window.isShowing) {
            MacUnifiedToolbar.install(window.windowHandle)
        } else {
            window.addWindowListener(listener)
        }
        onDispose { window.removeWindowListener(listener) }
    }
}

private object MacUnifiedToolbar {
    private val objc = NativeLibrary.getInstance("objc")
    private val dispatch = NativeLibrary.getInstance("System")
    private val send = objc.getFunction("objc_msgSend")
    private val registerSelector = objc.getFunction("sel_registerName")
    private val lookupClass = objc.getFunction("objc_getClass")
    private val mainQueue = dispatch.getGlobalVariableAddress("_dispatch_main_q")
    private val dispatchAsync = dispatch.getFunction("dispatch_async_f")
    private val toolbar = selector("toolbar")
    private val newObject = selector("new")
    private val setToolbarStyle = selector("setToolbarStyle:")
    private val setTitlebarSeparatorStyle = selector("setTitlebarSeparatorStyle:")
    private val setToolbar = selector("setToolbar:")
    private val retain = selector("retain")
    private val release = selector("release")

    private val installOnMain = MainQueueCallback { window ->
        try {
            if (send.invokePointer(arrayOf(window, toolbar)) == null) {
                val toolbarClass = lookupClass.invokePointer(arrayOf("NSToolbar"))
                val emptyToolbar = send.invokePointer(arrayOf(toolbarClass, newObject))
                try {
                    send.invokeVoid(arrayOf(window, setToolbarStyle, 3L)) // NSWindowToolbarStyleUnified
                    send.invokeVoid(arrayOf(window, setTitlebarSeparatorStyle, 1L)) // NSTitlebarSeparatorStyleNone
                    send.invokeVoid(arrayOf(window, setToolbar, emptyToolbar))
                } finally {
                    send.invokeVoid(arrayOf(emptyToolbar, release))
                }
            }
        } finally {
            send.invokeVoid(arrayOf(window, release))
        }
    }

    fun install(handle: Long) {
        if (handle == 0L) return
        val window = Pointer(handle)
        send.invokePointer(arrayOf(window, retain))
        dispatchAsync.invokeVoid(arrayOf(mainQueue, window, installOnMain))
    }

    private fun selector(name: String): Pointer = registerSelector.invokePointer(arrayOf(name))
}

internal fun interface MainQueueCallback : Callback {
    fun invoke(window: Pointer)
}
