package com.controlxia.windows.platform

import com.controlxia.windows.config.AppPaths
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** Si Windows está en modo oscuro para las apps (Configuración › Personalización › Colores). */
object SystemTheme {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"

    fun isDark(): Boolean {
        if (!AppPaths.isWindows) return true
        return runCatching {
            Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, KEY, "AppsUseLightTheme") == 0
        }.getOrDefault(false)
    }
}
