package com.controlxia.windows.platform

import com.controlxia.windows.config.AppPaths
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions

/** Detalles de ventana que Windows 11 da con DWM: esquinas redondeadas y sombra en ventanas sin marco. */
object WindowChrome {

    @Suppress("FunctionName")
    private interface Dwm : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int

        companion object {
            val INSTANCE: Dwm = Native.load("dwmapi", Dwm::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    private const val DWMWCP_ROUND = 2

    /** Pide esquinas redondeadas. En Windows 10 o fuera de Windows no hace nada. */
    fun roundCorners(window: java.awt.Window) {
        if (!AppPaths.isWindows) return
        runCatching {
            val hwnd = Native.getWindowPointer(window) ?: return
            Dwm.INSTANCE.DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, IntByReference(DWMWCP_ROUND), 4)
        }
    }
}
