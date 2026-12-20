package com.controlxia.windows.actions

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Escribir y apretar teclas en la ventana activa, sin coordenadas: sirven con
 * cualquier modelo. Los clics, arrastres y el scroll están en `computer`.
 */
class InputTools(private val input: InputDriver) {

    fun all(): List<Tool> = listOf(
        tool(
            "type_text",
            "Escribe texto en la ventana activa, como si se tipeara.",
            ActionCategory.INPUT_CONTROL,
            schema { string("text", "Texto a escribir", required = true) },
            confirm = { "¿Te dejo que maneje el mouse y el teclado para esto?" },
            progress = { "Escribiendo…" },
        ) { args ->
            val text = args.str("text")
            withContext(Dispatchers.IO) { input.type(text) }
            delay(SETTLE_MS)
            ToolResult("Escribí ${text.length} caracteres")
        },
        tool(
            "press_keys",
            "Presiona una tecla o combinación, ej: enter, esc, ctrl+s, alt+tab, win+d, ctrl+shift+esc.",
            ActionCategory.INPUT_CONTROL,
            schema { string("keys", "Combinación separada por +", required = true) },
            confirm = { if (Shortcuts.isClosing(it.str("keys"))) "¿Aprieto ${it.str("keys")}? Cierra la ventana o la pestaña." else "¿Te dejo que maneje el mouse y el teclado para esto?" },
            categoryOf = { if (Shortcuts.isClosing(it.str("keys"))) ActionCategory.CLOSE_APPS else ActionCategory.INPUT_CONTROL },
        ) { args ->
            val codes = parseKeys(args.str("keys"))
                ?: return@tool ToolResult("No reconozco la combinación ${args.str("keys")}", isError = true)
            withContext(Dispatchers.IO) { input.keys(codes) }
            delay(SETTLE_MS)
            ToolResult("Presioné ${args.str("keys")}")
        },
    )

    private companion object {
        const val SETTLE_MS = 400L
    }
}
