package com.controlxia.windows.live

import com.controlxia.windows.config.AppPaths
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

/**
 * Cuánto se usó hoy el modo en vivo (el audio en vivo se cobra por minuto):
 * un archivo `{"date":"2026-12-15","seconds":123}` que arranca de cero cada día.
 */
class LiveUsage(
    private val file: File = File(AppPaths.dataDir, "live-usage.json"),
    private val today: () -> LocalDate = LocalDate::now,
) {
    @Serializable
    private data class Entry(val date: String, val seconds: Long)

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun add(seconds: Long) {
        if (seconds <= 0) return
        val total = usedTodaySeconds() + seconds
        runCatching { file.writeText(json.encodeToString(Entry.serializer(), Entry(today().toString(), total))) }
    }

    @Synchronized
    fun usedTodaySeconds(): Long {
        val entry = runCatching { json.decodeFromString(Entry.serializer(), file.readText()) }.getOrNull() ?: return 0
        return if (entry.date == today().toString()) entry.seconds.coerceAtLeast(0) else 0
    }

    /** Lo que queda del límite diario; con [limitMinutes] 0 o menos no hay límite. */
    fun remainingSeconds(limitMinutes: Int): Long =
        if (limitMinutes <= 0) Long.MAX_VALUE else (limitMinutes * 60L - usedTodaySeconds()).coerceAtLeast(0)
}
