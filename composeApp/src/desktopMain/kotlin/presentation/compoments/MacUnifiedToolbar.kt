package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.awt.ComposeWindow
import com.sun.jna.Callback
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import io.github.vrcmteam.vrcm.core.shared.AppConst.APP_NAME
import io.github.vrcmteam.vrcm.presentation.settings.locale.LocaleStrings
import io.github.vrcmteam.vrcm.presentation.settings.locale.strings
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.atomic.AtomicReference

@Composable
internal fun LocalizeMacApplicationMenu() {
    val labels = strings
    LaunchedEffect(labels) {
        MacUnifiedToolbar.localizeApplicationMenu(labels)
    }
}

/** Lets AppKit lay out the window buttons and removes the toolbar before full-screen animation. */
@Composable
internal fun InstallMacUnifiedToolbar(window: ComposeWindow) {
    DisposableEffect(window) {
        var handle = 0L
        fun install() {
            handle = window.windowHandle
            MacUnifiedToolbar.observe(handle)
        }
        val listener = object : WindowAdapter() {
            override fun windowOpened(event: WindowEvent) {
                install()
            }
        }
        if (window.isShowing) {
            install()
        } else {
            window.addWindowListener(listener)
        }
        onDispose {
            window.removeWindowListener(listener)
            MacUnifiedToolbar.stopObserving(handle)
        }
    }
}

private object MacUnifiedToolbar {
    private val objc = NativeLibrary.getInstance("objc")
    private val appKit = NativeLibrary.getInstance("AppKit")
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
    private val menuLabels = AtomicReference<LocaleStrings>()
    private val localizeMenuOnMain = MenuQueueCallback {
        val labels = menuLabels.get()
        val application = appKit.getGlobalVariableAddress("NSApp").getPointer(0)
        val mainMenu = send.invokePointer(arrayOf(application, selector("mainMenu")))
        val applicationItem = send.invokePointer(arrayOf(mainMenu, selector("itemAtIndex:"), 0L))
        val submenu = selector("submenu")
        val menu = send.invokePointer(arrayOf(applicationItem, submenu))
        val services = send.invokePointer(arrayOf(application, selector("servicesMenu")))
        val aboutTitle = labels.macMenuAbout.replace("%s", APP_NAME)
        val labelsByAction = mapOf(
            selector("orderFrontStandardAboutPanel:") to aboutTitle,
            selector("_aboutMenuHandler") to aboutTitle,
            selector("hide:") to labels.macMenuHide.replace("%s", APP_NAME),
            selector("hideOtherApplications:") to labels.macMenuHideOthers,
            selector("unhideAllApplications:") to labels.macMenuShowAll,
            selector("terminate:") to labels.macMenuQuit.replace("%s", APP_NAME),
        )
        val itemCount = send.invokeLong(arrayOf(menu, selector("numberOfItems")))
        val itemAtIndex = selector("itemAtIndex:")
        val action = selector("action")
        val stringClass = lookupClass.invokePointer(arrayOf("NSString"))
        val stringWithUtf8 = selector("stringWithUTF8String:")
        val setTitle = selector("setTitle:")
        for (index in 0L until itemCount) {
            val item = send.invokePointer(arrayOf(menu, itemAtIndex, index))
            val title = if (services != null && send.invokePointer(arrayOf(item, submenu)) == services) {
                labels.macMenuServices
            } else {
                labelsByAction[send.invokePointer(arrayOf(item, action))]
            } ?: continue
            val nativeTitle = send.invokePointer(arrayOf(stringClass, stringWithUtf8, title.encodeToByteArray() + 0.toByte()))
            send.invokeVoid(arrayOf(item, setTitle, nativeTitle))
        }
    }

    fun localizeApplicationMenu(labels: LocaleStrings) {
        menuLabels.set(labels)
        dispatchAsync.invokeVoid(arrayOf(mainQueue, null, localizeMenuOnMain))
    }
    private val notificationObject = selector("object")
    private val addObserver = selector("addObserver:selector:name:object:")
    private val removeObserver = selector("removeObserver:name:object:")
    private val styleMask = selector("styleMask")
    private const val fullScreenStyleMask = 1L shl 14
    private val willEnterName = appKit.getGlobalVariableAddress("NSWindowWillEnterFullScreenNotification").getPointer(0)
    private val didExitName = appKit.getGlobalVariableAddress("NSWindowDidExitFullScreenNotification").getPointer(0)
    private val willEnter = selector("vrcmWindowWillEnterFullScreen:")
    private val didExit = selector("vrcmWindowDidExitFullScreen:")

    private val hideToolbar = WindowNotificationCallback { _, _, notification ->
        val window = send.invokePointer(arrayOf(notification, notificationObject))
        send.invokeVoid(arrayOf(window, setToolbar, null))
    }
    private val restoreToolbar = WindowNotificationCallback { _, _, notification ->
        val window = send.invokePointer(arrayOf(notification, notificationObject))
        installToolbar(window)
    }

    private val notificationCenter by lazy {
        val centerClass = lookupClass.invokePointer(arrayOf("NSNotificationCenter"))
        send.invokePointer(arrayOf(centerClass, selector("defaultCenter")))
    }

    private val observer by lazy {
        val baseClass = lookupClass.invokePointer(arrayOf("NSObject"))
        val observerClass = objc.getFunction("objc_allocateClassPair")
            .invokePointer(arrayOf(baseClass, "VRCMFullScreenToolbarObserver", 0L))
        val addMethod = objc.getFunction("class_addMethod")
        check(addMethod.invokeInt(arrayOf(observerClass, willEnter, hideToolbar, "v@:@")) != 0)
        check(addMethod.invokeInt(arrayOf(observerClass, didExit, restoreToolbar, "v@:@")) != 0)
        objc.getFunction("objc_registerClassPair").invokeVoid(arrayOf(observerClass))
        send.invokePointer(arrayOf(observerClass, newObject))
    }

    private val observeOnMain = MainQueueCallback { window ->
        send.invokeVoid(arrayOf(notificationCenter, addObserver, observer, willEnter, willEnterName, window))
        send.invokeVoid(arrayOf(notificationCenter, addObserver, observer, didExit, didExitName, window))
        if (send.invokeLong(arrayOf(window, styleMask)) and fullScreenStyleMask == 0L) {
            installToolbar(window)
        }
    }

    private val stopObservingOnMain = MainQueueCallback { window ->
        try {
            send.invokeVoid(arrayOf(notificationCenter, removeObserver, observer, null, window))
        } finally {
            send.invokeVoid(arrayOf(window, release))
        }
    }

    private fun installToolbar(window: Pointer) {
        if (send.invokePointer(arrayOf(window, toolbar)) != null) return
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

    fun observe(handle: Long) {
        if (handle == 0L) return
        val window = Pointer(handle)
        send.invokePointer(arrayOf(window, retain))
        dispatchAsync.invokeVoid(arrayOf(mainQueue, window, observeOnMain))
    }

    fun stopObserving(handle: Long) {
        if (handle == 0L) return
        dispatchAsync.invokeVoid(arrayOf(mainQueue, Pointer(handle), stopObservingOnMain))
    }

    private fun selector(name: String): Pointer = registerSelector.invokePointer(arrayOf(name))
}

internal fun interface MainQueueCallback : Callback {
    fun invoke(window: Pointer)
}

internal fun interface MenuQueueCallback : Callback {
    fun invoke(context: Pointer?)
}

internal fun interface WindowNotificationCallback : Callback {
    fun invoke(observer: Pointer, selector: Pointer, notification: Pointer)
}
