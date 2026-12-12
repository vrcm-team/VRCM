package io.github.vrcmteam.vrcm.presentation.compoments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

@Composable
internal fun rememberWindowsWindowFrame(window: Window): WindowsWindowFrame? {
    if (!Platform.isWindows()) return null
    val frame = remember(window) { WindowsWindowFrame(window) }
    DisposableEffect(frame) {
        val listener = HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L) {
                if (window.isDisplayable) frame.install() else frame.uninstall()
            }
        }
        window.addHierarchyListener(listener)
        if (window.isDisplayable) frame.install()
        onDispose {
            window.removeHierarchyListener(listener)
            frame.uninstall()
        }
    }
    return frame
}

/** Adds Win32 hit testing to the Compose-drawn caption without drawing a system title bar. */
internal class WindowsWindowFrame(private val window: Window) {
    private val user32 = User32.INSTANCE
    private var hwnd: HWND? = null
    private var originalProcedure: Pointer? = null
    private var originalStyle = 0
    private var maximizePressed = false
    private val childProcedures = ConcurrentHashMap<HWND, Pointer>()

    @Volatile
    var maximizeBounds: Rect = Rect.Zero

    val maximizeHovered = mutableStateOf(false)

    private fun hitsMaximize(handle: HWND, coordinates: Int): Boolean {
        val point = POINT(coordinates.toShort().toInt(), (coordinates shr 16).toShort().toInt())
        val bounds = maximizeBounds
        return UserWindowApi.instance.ScreenToClient(handle, point) &&
            point.x >= bounds.left && point.x < bounds.right &&
            point.y >= bounds.top && point.y < bounds.bottom
    }

    private val childProcedure = WinUser.WindowProc { handle, message, wParam, lParam ->
        val parent = hwnd
        if (message == WM_NCHITTEST && parent != null && hitsMaximize(parent, lParam.toInt())) {
            // The heavyweight Skia surface covers the caption. Pass this hit to its parent HWND.
            return@WindowProc LRESULT(HTTRANSPARENT.toLong())
        }
        val previous = childProcedures[handle]
        if (previous != null) user32.CallWindowProc(previous, handle, message, wParam, lParam)
        else user32.DefWindowProc(handle, message, wParam, lParam)
    }

    fun updateMaximizeBounds(bounds: Rect) {
        maximizeBounds = bounds
        installChildHitTesting()
    }

    private fun installChildHitTesting() {
        val parent = hwnd ?: return
        val callback = CallbackReference.getFunctionPointer(childProcedure)
        user32.EnumChildWindows(parent, { child, _ ->
            if (child !in childProcedures.keys) {
                val previous = user32.SetWindowLongPtr(child, GWLP_WNDPROC, callback)
                if (previous != null) childProcedures[child] = previous
            }
            true
        }, null)
    }

    private val procedure = WinUser.WindowProc { handle, message, wParam, lParam ->
        val previous = originalProcedure
        if (message == WM_NCCALCSIZE && previous != null) {
            // Cover the top resize frame with Compose in restored windows. At maximum size
            // the frame extends outside the work area, so retain the inset there.
            val rect = Pointer(lParam.toLong())
            val top = rect.getInt(RECT_TOP)
            val bottom = rect.getInt(RECT_BOTTOM)
            val result = user32.CallWindowProc(previous, handle, message, wParam, lParam)
            val topInset = if (UserWindowApi.instance.IsZoomed(handle)) {
                bottom - rect.getInt(RECT_BOTTOM)
            } else {
                0
            }
            rect.setInt(RECT_TOP, top + topInset)
            return@WindowProc result
        }
        if (message == WM_NCHITTEST) {
            if (hitsMaximize(handle, lParam.toInt())) {
                return@WindowProc LRESULT(HTMAXBUTTON.toLong())
            }
            maximizeHovered.value = false
            maximizePressed = false
        }
        if (message == WM_NCLBUTTONDOWN && wParam.toInt() == HTMAXBUTTON) {
            maximizePressed = true
            return@WindowProc LRESULT(0)
        }
        if (message == WM_NCLBUTTONUP && wParam.toInt() == HTMAXBUTTON && maximizePressed) {
            maximizePressed = false
            val command = if (UserWindowApi.instance.IsZoomed(handle)) SC_RESTORE else SC_MAXIMIZE
            user32.PostMessage(handle, WM_SYSCOMMAND, WPARAM(command.toLong()), LPARAM(0))
            return@WindowProc LRESULT(0)
        }
        if (message == WM_NCMOUSEMOVE) {
            maximizeHovered.value = wParam.toInt() == HTMAXBUTTON
        }
        if (message == WM_NCMOUSELEAVE || message == WM_KILLFOCUS) {
            maximizeHovered.value = false
            maximizePressed = false
        }
        if (previous != null) user32.CallWindowProc(previous, handle, message, wParam, lParam)
        else user32.DefWindowProc(handle, message, wParam, lParam)
    }

    fun install() {
        if (hwnd != null) return
        val handle = HWND(Native.getWindowPointer(window))
        val previous = user32.SetWindowLongPtr(handle, GWLP_WNDPROC, CallbackReference.getFunctionPointer(procedure))
        if (previous == null) {
            logger.warning("Could not install Windows caption hit testing")
            return
        }
        originalProcedure = previous
        hwnd = handle
        originalStyle = user32.GetWindowLong(handle, WinUser.GWL_STYLE)
        user32.SetWindowLong(
            handle, WinUser.GWL_STYLE,
            (originalStyle and WinUser.WS_POPUP.inv()) or WinUser.WS_OVERLAPPEDWINDOW,
        )
        refreshFrame(handle)
        installChildHitTesting()
        Memory(Int.SIZE_BYTES.toLong()).use { value ->
            value.setInt(0, DWMWCP_ROUND)
            DwmFrameApi.instance.DwmSetWindowAttribute(handle, DWMWA_WINDOW_CORNER_PREFERENCE, value, Int.SIZE_BYTES)
        }
    }

    fun uninstall() {
        val handle = hwnd ?: return
        for ((child, previous) in childProcedures) {
            if (user32.IsWindow(child)) user32.SetWindowLongPtr(child, GWLP_WNDPROC, previous)
        }
        childProcedures.clear()
        if (window.isDisplayable && user32.IsWindow(handle)) {
            user32.SetWindowLongPtr(handle, GWLP_WNDPROC, originalProcedure)
            user32.SetWindowLong(handle, WinUser.GWL_STYLE, originalStyle)
            refreshFrame(handle)
        }
        hwnd = null
        originalProcedure = null
        maximizeHovered.value = false
    }

    private fun refreshFrame(handle: HWND) {
        user32.SetWindowPos(
            handle, null, 0, 0, 0, 0,
            WinUser.SWP_FRAMECHANGED or WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or
                WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE,
        )
    }
}

private interface UserWindowApi : StdCallLibrary {
    fun ScreenToClient(window: HWND, point: POINT): Boolean
    fun IsZoomed(window: HWND): Boolean

    companion object {
        val instance: UserWindowApi by lazy { Native.load("user32", UserWindowApi::class.java) }
    }
}

private interface DwmFrameApi : StdCallLibrary {
    fun DwmSetWindowAttribute(window: HWND, attribute: Int, value: Pointer, size: Int): Int

    companion object {
        val instance: DwmFrameApi by lazy { Native.load("dwmapi", DwmFrameApi::class.java) }
    }
}

private val logger = Logger.getLogger(WindowsWindowFrame::class.java.name)
private const val GWLP_WNDPROC = -4
private const val WM_NCHITTEST = 0x0084
private const val WM_NCCALCSIZE = 0x0083
private const val RECT_TOP = 4L
private const val RECT_BOTTOM = 12L
private const val WM_KILLFOCUS = 0x0008
private const val HTMAXBUTTON = 9
private const val HTTRANSPARENT = -1
private const val WM_NCMOUSEMOVE = 0x00A0
private const val WM_NCMOUSELEAVE = 0x02A2
private const val WM_NCLBUTTONDOWN = 0x00A1
private const val WM_NCLBUTTONUP = 0x00A2
private const val WM_SYSCOMMAND = 0x0112
private const val SC_MAXIMIZE = 0xF030
private const val SC_RESTORE = 0xF120
private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
private const val DWMWCP_ROUND = 2
