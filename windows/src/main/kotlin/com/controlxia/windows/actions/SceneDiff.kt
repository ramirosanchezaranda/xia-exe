package com.controlxia.windows.actions

/** Cuenta, en una o dos frases, qué cambió en pantalla entre dos lecturas de la ventana activa. */
object SceneDiff {
    private const val MAX_APPEARED = 8
    private const val MAX_GONE = 5

    fun between(before: ScreenSnapshot?, after: ScreenSnapshot?): String {
        if (after == null) return ""
        if (before == null || before.process != after.process || before.title != after.title) {
            val process = if (after.process.isBlank()) "" else " (${after.process})"
            return "Ahora la ventana activa es «${after.title.ifBlank { after.process }}»$process."
        }
        val old = before.elements.map { key(it) }.toSet()
        val new = after.elements.map { key(it) }.toSet()
        val appeared = after.elements.filter { it.name.isNotBlank() && key(it) !in old }
        val gone = before.elements.filter { it.name.isNotBlank() && key(it) !in new }
        val parts = buildList {
            if (appeared.isNotEmpty()) {
                add("Apareció: " + appeared.take(MAX_APPEARED).joinToString(", ") { "«${it.name}» (${it.type} ${it.number})" } + ".")
            }
            if (gone.isNotEmpty()) {
                add("Ya no está: " + gone.take(MAX_GONE).joinToString(", ") { "«${it.name}»" } + ".")
            }
        }
        return if (parts.isEmpty()) "La pantalla no cambió." else parts.joinToString(" ")
    }

    private fun key(e: ScreenElement) = e.name to e.type
}
