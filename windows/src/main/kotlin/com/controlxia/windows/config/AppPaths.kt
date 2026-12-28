package com.controlxia.windows.config

import java.io.File

/** Carpetas de datos de la app: %APPDATA%\\eterControl en Windows. */
object AppPaths {

    /** Nombre visible de la app. */
    const val APP_NAME = "eterControl"

    /** Nombre anterior: de ahí se traen la configuración, las claves y el arranque automático. */
    const val LEGACY_NAME = "ControlXIA"

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

    val dataDir: File by lazy {
        val base = System.getenv("APPDATA")?.takeIf { isWindows }
            ?: (System.getProperty("user.home") + File.separator + ".config")
        resolveDataDir(File(base))
    }

    /**
     * La carpeta de datos dentro de [base]. Si solo existe la del nombre
     * anterior, la mueve (o la copia, si Windows no deja moverla) para no
     * perder configuración, historial, rutinas ni modelos de voz.
     */
    fun resolveDataDir(base: File): File {
        val dir = File(base, APP_NAME)
        val legacy = File(base, LEGACY_NAME)
        if (!dir.exists() && legacy.isDirectory) {
            if (!legacy.renameTo(dir)) runCatching { legacy.copyRecursively(dir, overwrite = false) }
        }
        return dir.apply { mkdirs() }
    }

    val settingsFile: File get() = File(dataDir, "settings.json")
    val historyFile: File get() = File(dataDir, "history.jsonl")
    val timersFile: File get() = File(dataDir, "timers.json")
    val modelsDir: File get() = File(dataDir, "models").apply { mkdirs() }
    val logFile: File get() = File(dataDir, "etercontrol.log")
}
