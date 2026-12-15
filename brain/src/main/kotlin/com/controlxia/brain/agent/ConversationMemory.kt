package com.controlxia.brain.agent

import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole

/**
 * Memoria conversacional corta (RF-09). Guarda los últimos [maxTurns] pedidos
 * completos (pedido del usuario + llamadas a tools + respuesta), así nunca se
 * corta un par llamada/resultado al medio. Las capturas de turnos viejos se
 * descartan para no reenviar imágenes pesadas en cada pedido.
 */
class ConversationMemory(private val maxTurns: Int = 8) {

    private val turns = ArrayDeque<MutableList<ChatMessage>>()

    @Synchronized
    fun startTurn(userText: String) {
        turns.addLast(mutableListOf(ChatMessage(ChatRole.USER, userText)))
        while (turns.size > maxTurns) turns.removeFirst()
        // Solo el turno actual conserva imágenes.
        for (i in 0 until turns.size - 1) {
            turns[i].replaceAll { msg ->
                if (msg.images.isEmpty()) msg
                else msg.copy(images = emptyList(), content = msg.content + " [captura omitida]")
            }
        }
    }

    @Synchronized
    fun add(message: ChatMessage) {
        if (turns.isEmpty()) turns.addLast(mutableListOf())
        turns.last().add(message)
    }

    /**
     * Todo el historial, con como mucho [maxImages] capturas (las más nuevas):
     * en una tarea larga cada acción trae una captura y el contexto se llenaría.
     */
    @Synchronized
    fun history(maxImages: Int = 3): List<ChatMessage> {
        var remaining = maxImages
        return turns.flatten().asReversed().map { msg ->
            if (msg.images.isEmpty()) return@map msg
            val keep = msg.images.takeLast(remaining.coerceAtLeast(0))
            remaining -= keep.size
            if (keep.size == msg.images.size) msg
            else msg.copy(images = keep, content = msg.content + " (captura anterior omitida)")
        }.asReversed()
    }

    @Synchronized
    fun clear() = turns.clear()
}
