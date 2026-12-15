package com.controlxia.windows.live

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.tool
import java.io.File

private const val MAX_CHARS = 6_000

/**
 * Lo que el agente aprendió de cada programa (dónde está algo, un atajo útil), en un archivo por programa.
 * Se muestra al agente cuando vuelve a usar el programa y se puede borrar todo desde la configuración.
 */
class AppNotesStore(private val dir: File) {

    private fun file(process: String): File {
        val safe = process.lowercase().replace(Regex("[^a-z0-9._-]"), "_").trim('.').ifEmpty { "app" }
        return File(dir, "$safe.md")
    }

    @Synchronized
    fun read(process: String): String = runCatching { file(process).takeIf { it.isFile }?.readText().orEmpty() }.getOrDefault("")

    @Synchronized
    fun append(process: String, note: String) {
        val line = note.replace(Regex("\\s+"), " ").trim()
        if (line.isEmpty()) return
        runCatching {
            dir.mkdirs()
            var text = file(process).takeIf { it.isFile }?.readText().orEmpty() + "- $line\n"
            if (text.length > MAX_CHARS) {
                // Se conservan las últimas, sin dejar una nota cortada a la mitad.
                text = text.takeLast(MAX_CHARS)
                if (!text.startsWith("- ")) text = text.substringAfter('\n', "")
            }
            file(process).writeText(text)
        }
    }

    @Synchronized
    fun clearAll() {
        dir.listFiles { f -> f.isFile && f.extension == "md" }?.forEach { runCatching { it.delete() } }
    }
}

/** `app_notes_read` y `app_notes_save`; sin `app` usan el programa que está en primer plano. */
fun appNotesTools(store: AppNotesStore, foreground: () -> String?): List<Tool> {
    fun target(app: String): String? = app.trim().ifEmpty { runCatching(foreground).getOrNull().orEmpty() }.ifEmpty { null }
    val noApp = ToolResult("No sé de qué programa se trata: indicá app.", isError = true)
    return listOf(
        tool(
            "app_notes_read",
            "Lee lo que ya aprendiste de un programa (dónde están las cosas, atajos). Usala antes de usar un programa que no conocés.",
            ActionCategory.INFO,
            schema { string("app", "Nombre del programa (por defecto, el que está en primer plano)") },
            progress = { "Mirando mis notas…" },
        ) { args ->
            val app = target(args.str("app")) ?: return@tool noApp
            val notes = store.read(app).trim()
            ToolResult(if (notes.isEmpty()) "No tengo notas sobre $app todavía." else "Notas sobre $app:\n$notes")
        },
        tool(
            "app_notes_save",
            "Guarda algo útil que aprendiste de un programa (dónde está una función, un atajo, un truco) para la próxima vez.",
            ActionCategory.INFO,
            schema {
                string("note", "Lo aprendido, en una frase", required = true)
                string("app", "Nombre del programa (por defecto, el que está en primer plano)")
            },
            progress = { "Anotando…" },
        ) { args ->
            val note = args.str("note").trim()
            if (note.isEmpty()) return@tool ToolResult("Indicá qué anotar (note).", isError = true)
            val app = target(args.str("app")) ?: return@tool noApp
            store.append(app, note)
            ToolResult("Anotado sobre $app.")
        },
    )
}
