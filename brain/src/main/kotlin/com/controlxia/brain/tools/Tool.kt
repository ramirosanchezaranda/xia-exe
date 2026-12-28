package com.controlxia.brain.tools

import com.controlxia.brain.llm.ImageData
import com.controlxia.brain.llm.ToolSpec
import kotlinx.serialization.json.JsonObject

/**
 * Una herramienta que el LLM puede invocar. Cada plataforma (Windows,
 * Android) registra las suyas; el agente solo conoce esta interfaz.
 */
interface Tool {
    val spec: ToolSpec

    /** Categoría de permiso: decide si se pide confirmación (RF-17/RF-18). */
    val category: ActionCategory

    /**
     * Categoría para esta llamada en particular: por ejemplo, tocar un botón
     * común es [category], pero tocar «Enviar» o «Comprar» es SENSITIVE.
     */
    fun categoryFor(args: JsonObject): ActionCategory = category

    /**
     * Si esta llamada cuenta para frenar repeticiones idénticas. Repetir una tecla
     * o un scroll es normal, así que las tools de mouse y teclado lo desactivan.
     */
    fun countsAsRepeat(args: JsonObject): Boolean = true

    /**
     * Si es true y es la única acción del pedido, su resultado se dice tal
     * cual sin volver a consultar al LLM (ahorra un viaje de ida y vuelta).
     */
    val speakDirectly: Boolean get() = false

    /** Pregunta de confirmación, ej. "¿Apago la computadora?". */
    fun confirmationQuestion(args: JsonObject): String =
        "¿Ejecuto ${spec.name}?"

    /** Texto de estado mientras corre, ej. "Abriendo Spotify…". */
    fun progressText(args: JsonObject): String = "Trabajando…"

    /** Ejecuta la acción. Las excepciones se reportan al LLM como error. */
    suspend fun run(args: JsonObject): ToolResult
}

/**
 * Una tool cuya categoría depende del estado de ese momento (ej. qué botón hay
 * bajo el cursor), que solo se puede leer suspendiendo. La puerta de permisos
 * usa estas dos en lugar de [Tool.categoryFor] y [Tool.confirmationQuestion].
 */
interface DynamicCategory : Tool {
    suspend fun categoryNow(args: JsonObject): ActionCategory
    suspend fun confirmationQuestionNow(args: JsonObject): String
}

/** Resultado de una tool: texto para el LLM (o para decir) y una imagen opcional. */
data class ToolResult(
    val text: String,
    val image: ImageData? = null,
    val isError: Boolean = false,
)

/**
 * Atajo para definir una tool en pocas líneas:
 * ```
 * tool("get_time", "Dice la hora actual.", ActionCategory.INFO) { ToolResult("Son las 10") }
 * ```
 */
fun tool(
    name: String,
    description: String,
    category: ActionCategory,
    parameters: JsonObject = schema { },
    speakDirectly: Boolean = false,
    confirm: (JsonObject) -> String = { "¿Ejecuto $name?" },
    progress: (JsonObject) -> String = { "Trabajando…" },
    /** Categoría según los argumentos (ej. «cerrar» pregunta aunque minimizar no); null = siempre [category]. */
    categoryOf: ((JsonObject) -> ActionCategory)? = null,
    run: suspend (JsonObject) -> ToolResult,
): Tool = object : Tool {
    override val spec = ToolSpec(name, description, parameters)
    override val category = category
    override fun categoryFor(args: JsonObject) = categoryOf?.invoke(args) ?: category
    override val speakDirectly = speakDirectly
    override fun confirmationQuestion(args: JsonObject) = confirm(args)
    override fun progressText(args: JsonObject) = progress(args)
    override suspend fun run(args: JsonObject) = run(args)
}
