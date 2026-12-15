package com.controlxia.windows.actions

import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolGroup
import com.controlxia.windows.platform.PowerShellHost
import com.controlxia.windows.platform.Win32
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.ScreenShooter
import kotlinx.coroutines.CoroutineScope
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot

/**
 * Todas las acciones de Windows, agrupadas: en cada pedido el cerebro manda
 * al modelo solo los grupos que corresponden a lo que se dijo.
 */
class WindowsToolset(
    shell: PowerShellHost,
    scope: CoroutineScope,
    val timers: TimerService,
    mouseSpeed: () -> MouseSpeed = { MouseSpeed.FAST },
    coordinateMode: () -> CoordinateMode = { CoordinateMode.PIXELS },
    /** Punto físico justo antes de que el agente toque algo (para el aviso de primera vez y la pizarra). */
    onAct: (x: Int, y: Int) -> Unit = { _, _ -> },
) {

    /** Sin demora automática: el mouse animado necesita pasos cortos. */
    private val robot by lazy { Robot().apply { autoDelay = 0 } }

    val apps = AppTools(shell)
    val control = ScreenControl(shell, onAct)
    val volume = VolumeTools(shell)
    val power = PowerTools(shell, scope)

    val input: InputDriver = HeldInputTracker(RobotInputDriver { robot })
    val animator = CursorAnimator(input::move, input::position, mouseSpeed)
    /** Captura de pantalla y el monitor que se mira (el de la ventana activa); también las usa el modo en vivo. */
    val screenGrab: (Rectangle) -> java.awt.image.BufferedImage = { robot.createScreenCapture(it) }
    val screenBounds: () -> Rectangle = { Win32.foregroundMonitorBounds() ?: primaryBounds() }
    val shooter = ScreenShooter(
        grab = screenGrab,
        bounds = screenBounds,
        elements = { control.read().elements },
        dpiScale = { primaryScale() },
    )
    val computer = ComputerTool(shooter, input, animator, coordinateMode, onAct = onAct)
    private val typing = InputTools(input)

    val all: List<Tool> by lazy { groups(vision = true).flatMap { it.tools } }

    /** Grupos de herramientas. Sin [vision], no se ofrece `computer` (capturas y mouse por coordenadas). */
    fun groups(
        vision: Boolean,
        extra: List<ToolGroup> = emptyList(),
        steps: Tool? = null,
        /** Notas por programa: van con las herramientas de manejar programas. */
        programTools: List<Tool> = emptyList(),
        /** Herramientas de uso general que se suman al grupo básico (leer páginas web). */
        basicTools: List<Tool> = emptyList(),
    ): List<ToolGroup> {
        val byName = (InfoTools.all() + apps.all() + WebTools.all() + volume.all() + timers.tools() + power.all() +
            listOf(computer) + typing.all() + control.tools() + WindowManager.tools() + Shortcuts.tools()).associateBy { it.spec.name }
        fun pick(vararg names: String) = names.mapNotNull { byName[it] }
            .filter { vision || it.spec.name !in VISION_TOOLS }
        return listOf(
            ToolGroup(
                "basico", "hora, abrir programas, carpetas y páginas, volumen, música y temporizador", emptyList(),
                pick("get_time", "get_date", "open_app", "open_folder", "open_url", "web_search", "volume", "media_control", "set_timer", "switch_to_window") + basicTools,
                alwaysOn = true,
            ),
            ToolGroup(
                "ventanas", "minimizar, maximizar, cerrar y acomodar ventanas o programas",
                listOf("ventana", "ventanas", "minimiza", "maximiza", "restaura", "cerra", "cierra", "escritorio", "pantalla completa", "izquierda", "derecha", "costado", "acomoda"),
                pick("window_action", "show_desktop", "list_windows", "close_app"),
            ),
            ToolGroup(
                "programa", "tocar botones, escribir en campos y usar comandos (pestañas, guardar, copiar) en el programa activo",
                listOf("toca", "toque", "clic", "click", "boton", "campo", "escribi", "escribe", "pestana", "guarda", "copia", "pega", "corta", "deshace",
                    "rehace", "selecciona", "negrita", "cursiva", "subraya", "recarga", "atras", "adelante", "zoom", "menu", "numero", "completa", "busca en", "marca"),
                pick("screen_read", "screen_tap", "screen_type", "app_command") + listOfNotNull(steps) + programTools,
            ),
            ToolGroup(
                "pantalla", "ver la pantalla y usar mouse y teclado como una persona: clics, arrastrar, dibujar, atajos y juegos",
                listOf("pantalla", "mira", "ves", "mouse", "raton", "clic", "arrastra", "dibuja", "pinta", "juga", "flecha",
                    "tecla", "teclado", "atajo", "scroll"),
                pick(ComputerTool.NAME, "type_text", "press_keys") + listOfNotNull(steps) + programTools,
                needsVision = true,
            ),
            ToolGroup(
                "recordatorios", "recordatorios y temporizadores pendientes",
                listOf("recorda", "recordatorio", "temporizador", "temporizadores", "alarma", "avisame", "cancela"),
                pick("set_reminder", "list_timers", "cancel_timer"),
            ),
            ToolGroup(
                "energia", "bloquear, apagar la pantalla, suspender, reiniciar y apagar la PC",
                listOf("bloquea", "apaga", "reinicia", "suspende", "computadora", "compu", "pc"),
                pick("lock_pc", "screen_off", "sleep_pc", "restart_pc", "shutdown_pc", "cancel_shutdown"),
            ),
        ).filter { it.tools.isNotEmpty() } + extra
    }

    companion object {
        val VISION_TOOLS = setOf(ComputerTool.NAME)

        private fun primaryBounds(): Rectangle =
            GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds

        /** Escala de Windows del monitor principal: la que usa Robot para todo el escritorio. */
        private fun primaryScale(): Double = runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
        }.getOrDefault(1.0)
    }
}
