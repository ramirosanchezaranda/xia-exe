package com.controlxia.desktop.ui

import com.controlxia.windows.config.AppPaths
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.GraphicsEnvironment
import java.awt.Rectangle

/** Que los clics atraviesen la ventana y lleguen al programa de abajo. */
internal fun makeClickThrough(window: java.awt.Window) {
    if (!AppPaths.isWindows) return
    runCatching {
        val hwnd = WinDef.HWND(Native.getWindowPointer(window))
        val style = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
        User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, style or WS_EX_LAYERED or WS_EX_TRANSPARENT or WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE)
    }
}

/**
 * La unión de todas las pantallas y la escala de Windows. Las coordenadas de UI Automation
 * son píxeles reales; las ventanas de Java usan píxeles escalados.
 */
internal fun screenUnion(): Pair<Rectangle, Double> {
    val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val union = env.screenDevices.map { it.defaultConfiguration.bounds }.reduce { a, b -> a.union(b) }
    return union to env.defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
}

private const val WS_EX_LAYERED = 0x00080000
private const val WS_EX_TRANSPARENT = 0x00000020
private const val WS_EX_TOOLWINDOW = 0x00000080
private const val WS_EX_NOACTIVATE = 0x08000000
