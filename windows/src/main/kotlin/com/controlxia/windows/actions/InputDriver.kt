package com.controlxia.windows.actions

import com.controlxia.windows.config.AppPaths
import com.controlxia.windows.platform.Win32
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Robot
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

enum class MouseButton { LEFT, RIGHT, MIDDLE }

/**
 * Mouse y teclado de bajo nivel. Las coordenadas son las lógicas de AWT/Robot.
 * Se puede reemplazar en los tests para ver qué haría el agente.
 */
interface InputDriver {
    fun position(): Point
    fun move(p: Point)
    fun press(b: MouseButton)
    fun release(b: MouseButton)
    fun click(b: MouseButton, count: Int)

    /** Positivo = abajo (o derecha si [horizontal]); horizontal = Shift + rueda. */
    fun wheel(notches: Int, horizontal: Boolean)
    fun type(text: String)

    /** Aprieta en orden y suelta al revés (ej. ctrl, shift, s). */
    fun keys(codes: List<Int>)
    fun keyDown(code: Int)
    fun keyUp(code: Int)

    /** Suelta lo que haya quedado apretado (botones del mouse y teclas). Si cortan una acción a la mitad, no se queda trabado. */
    fun releaseAll() {}
}

/**
 * Se acuerda de qué botones y teclas apretó [delegate] sin soltar, para poder soltarlos si se
 * corta la tarea entre un «apretar» y un «soltar» (ej. un arrastre o una tecla de un juego).
 */
class HeldInputTracker(private val delegate: InputDriver) : InputDriver by delegate {
    private val buttons = linkedSetOf<MouseButton>()
    private val keys = linkedSetOf<Int>()

    override fun press(b: MouseButton) { synchronized(this) { buttons += b }; delegate.press(b) }
    override fun release(b: MouseButton) { synchronized(this) { buttons -= b }; delegate.release(b) }
    override fun keyDown(code: Int) { synchronized(this) { keys += code }; delegate.keyDown(code) }
    override fun keyUp(code: Int) { synchronized(this) { keys -= code }; delegate.keyUp(code) }

    override fun releaseAll() {
        val (b, k) = synchronized(this) { buttons.toList() to keys.toList().also { buttons.clear(); keys.clear() } }
        b.forEach { runCatching { delegate.release(it) } }
        k.forEach { runCatching { delegate.keyUp(it) } }
    }
}

/** [InputDriver] con `java.awt.Robot` (y SendInput de Win32 para escribir con acentos). */
class RobotInputDriver(private val robot: () -> Robot) : InputDriver {

    override fun position(): Point = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: Point(0, 0)

    override fun move(p: Point) = robot().mouseMove(p.x, p.y)

    override fun press(b: MouseButton) = robot().mousePress(mask(b))

    override fun release(b: MouseButton) = robot().mouseRelease(mask(b))

    override fun click(b: MouseButton, count: Int) {
        val r = robot()
        repeat(count.coerceAtLeast(1)) { i ->
            if (i > 0) r.delay(40)
            r.mousePress(mask(b))
            r.delay(15)
            r.mouseRelease(mask(b))
        }
    }

    override fun wheel(notches: Int, horizontal: Boolean) {
        val r = robot()
        if (horizontal) r.keyPress(KeyEvent.VK_SHIFT)
        try {
            r.mouseWheel(notches)
        } finally {
            if (horizontal) r.keyRelease(KeyEvent.VK_SHIFT)
        }
    }

    override fun type(text: String) = typeText(robot(), text)

    override fun keys(codes: List<Int>) {
        val r = robot()
        codes.forEach { r.keyPress(it); r.delay(10) }
        codes.reversed().forEach { r.keyRelease(it) }
    }

    override fun keyDown(code: Int) = robot().keyPress(code)

    override fun keyUp(code: Int) = robot().keyRelease(code)

    private fun mask(b: MouseButton) = when (b) {
        MouseButton.LEFT -> InputEvent.BUTTON1_DOWN_MASK
        MouseButton.MIDDLE -> InputEvent.BUTTON2_DOWN_MASK
        MouseButton.RIGHT -> InputEvent.BUTTON3_DOWN_MASK
    }
}

/** Escribe texto: en Windows con eventos Unicode (respeta acentos); en otros sistemas, pegando. */
internal fun typeText(robot: Robot, text: String) {
    if (AppPaths.isWindows) {
        Win32.typeUnicode(text)
    } else {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        robot.keyPress(KeyEvent.VK_CONTROL); robot.keyPress(KeyEvent.VK_V)
        robot.keyRelease(KeyEvent.VK_V); robot.keyRelease(KeyEvent.VK_CONTROL)
    }
}

/** "ctrl+shift+esc" → códigos de tecla de AWT en orden; null si alguna no se reconoce. */
fun parseKeys(combo: String): List<Int>? {
    val parts = combo.lowercase().split('+').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    return parts.map { keyCode(it) ?: return null }
}

private fun keyCode(key: String): Int? = when (key) {
    "ctrl", "control" -> KeyEvent.VK_CONTROL
    "alt" -> KeyEvent.VK_ALT
    "shift", "mayus", "mayús" -> KeyEvent.VK_SHIFT
    "win", "windows", "super", "meta", "cmd" -> KeyEvent.VK_WINDOWS
    "enter", "intro", "return" -> KeyEvent.VK_ENTER
    "esc", "escape" -> KeyEvent.VK_ESCAPE
    "tab" -> KeyEvent.VK_TAB
    "space", "espacio" -> KeyEvent.VK_SPACE
    "backspace", "borrar", "retroceso" -> KeyEvent.VK_BACK_SPACE
    "delete", "del", "supr", "suprimir" -> KeyEvent.VK_DELETE
    "insert", "ins" -> KeyEvent.VK_INSERT
    "up", "arriba", "arrowup" -> KeyEvent.VK_UP
    "down", "abajo", "arrowdown" -> KeyEvent.VK_DOWN
    "left", "izquierda", "arrowleft" -> KeyEvent.VK_LEFT
    "right", "derecha", "arrowright" -> KeyEvent.VK_RIGHT
    "home", "inicio" -> KeyEvent.VK_HOME
    "end", "fin" -> KeyEvent.VK_END
    "pageup", "repag" -> KeyEvent.VK_PAGE_UP
    "pagedown", "avpag" -> KeyEvent.VK_PAGE_DOWN
    "printscreen", "impr" -> KeyEvent.VK_PRINTSCREEN
    "plus", "mas", "más" -> KeyEvent.VK_ADD
    "minus", "menos" -> KeyEvent.VK_SUBTRACT
    "-" -> KeyEvent.VK_MINUS
    "=" -> KeyEvent.VK_EQUALS
    "," -> KeyEvent.VK_COMMA
    "." -> KeyEvent.VK_PERIOD
    "/" -> KeyEvent.VK_SLASH
    else -> when {
        key.length == 1 && key[0] in 'a'..'z' -> KeyEvent.VK_A + (key[0] - 'a')
        key.length == 1 && key[0] in '0'..'9' -> KeyEvent.VK_0 + (key[0] - '0')
        key.matches(Regex("f([1-9]|1[0-2])")) -> KeyEvent.VK_F1 + key.drop(1).toInt() - 1
        else -> null
    }
}
