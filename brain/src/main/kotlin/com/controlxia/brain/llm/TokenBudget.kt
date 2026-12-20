package com.controlxia.brain.llm

import kotlinx.coroutines.delay
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Quién quiere enterarse de las esperas por límite de uso (el asistente lo muestra en pantalla, el modo en vivo en
 * el indicador). Va en el contexto de la corrutina para no tener que pasarlo por cada proveedor.
 */
class LlmProgress(val report: (String) -> Unit) : AbstractCoroutineContextElement(Key) {
    @Volatile var lastReportAt = 0L
        private set

    fun say(text: String) {
        lastReportAt = System.currentTimeMillis()
        report(text)
    }

    companion object Key : CoroutineContext.Key<LlmProgress>
}

/**
 * Límite de tokens por minuto de cada proveedor y modelo (Groq gratis: 6.000 a 12.000 según el modelo). La primera
 * vez que el proveedor corta con 429 se aprende el límite de su mensaje («Limit 8000»); desde ahí, antes de cada
 * pedido se espera lo justo para no pasarlo, en vez de chocar, fallar y reintentar. El modo en vivo y las tareas
 * comparten la misma clave, así que comparten este presupuesto.
 */
object TokenBudget {
    private class Window {
        val used = ArrayDeque<Pair<Long, Int>>()
        var limit: Int? = null
        var blockedUntil = 0L
    }

    private val windows = HashMap<String, Window>()
    internal var clock: () -> Long = System::currentTimeMillis
    private const val WINDOW_MS = 60_000L
    /** Margen: el conteo es una estimación y el proveedor cuenta también la respuesta. */
    private const val SAFETY = 0.85
    private const val MAX_WAIT_MS = 65_000L

    fun key(url: String, model: String?): String = url.substringAfter("://").substringBefore('/') + "|" + model.orEmpty()

    /** Tokens aproximados de un pedido: el texto (≈ 3,5 caracteres por token) más lo que se reserva para la respuesta. */
    fun estimate(bodyChars: Int): Int = bodyChars * 2 / 7 + 400

    /** Espera, si hace falta, hasta que el pedido entre en el límite del último minuto, y lo anota. */
    suspend fun reserve(key: String, tokens: Int) {
        val startedAt = clock()
        var told = false
        while (true) {
            val wait = synchronized(windows) {
                val w = windows.getOrPut(key) { Window() }
                val now = clock()
                while (w.used.isNotEmpty() && now - w.used.first().first >= WINDOW_MS) w.used.removeFirst()
                val waitBlocked = w.blockedUntil - now
                val limit = w.limit
                val waitBudget = if (limit == null) 0L else {
                    val allowed = (limit * SAFETY).toInt()
                    var sum = w.used.sumOf { it.second } + tokens
                    var until = 0L
                    for ((at, n) in w.used) {
                        if (sum <= allowed) break
                        sum -= n
                        until = at + WINDOW_MS - now
                    }
                    until
                }
                val total = maxOf(waitBlocked, waitBudget)
                if (total <= 0 || now - startedAt >= MAX_WAIT_MS) {
                    w.used.addLast(now to tokens)
                    0L
                } else total
            }
            if (wait <= 0) return
            if (!told || wait > 3_000) {
                coroutineContext[LlmProgress]?.say("Espero ${(wait + 999) / 1000} s por el límite gratis del proveedor…")
                told = true
            }
            delay(minOf(wait, 1_000L))
        }
    }

    /** El proveedor cortó por límite: se aprende el límite y se frena hasta cuando dijo. */
    fun onRateLimited(key: String, body: String, retryAfterMs: Long?) {
        synchronized(windows) {
            val w = windows.getOrPut(key) { Window() }
            Regex("Limit (\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()?.let { w.limit = it }
            val now = clock()
            if (retryAfterMs != null) w.blockedUntil = maxOf(w.blockedUntil, now + retryAfterMs + 300)
        }
    }

    internal fun clear() = synchronized(windows) { windows.clear() }
}
