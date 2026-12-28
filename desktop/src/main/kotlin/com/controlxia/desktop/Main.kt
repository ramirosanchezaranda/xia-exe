package com.controlxia.desktop

import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import com.controlxia.desktop.ui.copyToClipboard
import com.controlxia.desktop.ui.AppContext
import com.controlxia.desktop.ui.BoardOverlay
import com.controlxia.desktop.ui.LiveOrb
import com.controlxia.desktop.ui.OnboardingWindow
import com.controlxia.desktop.ui.NumbersOverlay
import com.controlxia.desktop.ui.OverlayWindow
import com.controlxia.desktop.ui.SettingsWindow
import com.controlxia.desktop.ui.SplashWindow
import com.controlxia.desktop.ui.Texts
import com.controlxia.desktop.ui.TrayIcons
import com.controlxia.desktop.ui.phaseLabel
import com.controlxia.windows.assistant.AssistantController
import com.controlxia.windows.assistant.Log
import com.controlxia.windows.config.HistoryStore
import com.controlxia.windows.config.SecretStore
import com.controlxia.windows.config.SettingsRepository
import com.controlxia.windows.live.LiveState
import com.controlxia.windows.platform.SingleInstance
import javax.swing.JOptionPane

private const val BOARD_LINGER_MS = 8_000L

/**
 * Punto de entrada. `--tray` (lo usa el arranque con Windows) inicia
 * minimizado en la bandeja; sin argumentos abre la configuración.
 */
fun main(args: Array<String>) {
    // Vosk devuelve UTF-8; sin esto JNA lo lee como cp1252 y "podrías" llega como "podrÃ­as".
    // Tiene que fijarse antes de que se cargue cualquier clase de JNA.
    System.setProperty("jna.encoding", "UTF-8")
    if (!SingleInstance.acquire()) {
        JOptionPane.showMessageDialog(null, "eterControl ya está abierto: buscalo en la bandeja del sistema.")
        return
    }
    Thread.setDefaultUncaughtExceptionHandler { _, e -> Log.e("Error no controlado", e) }

    val settings = SettingsRepository()
    val secrets = SecretStore.create()
    val history = HistoryStore()
    val controller = AssistantController(settings, secrets, history)
    val app = AppContext(settings, secrets, history, controller)
    controller.start()
    Log.i("eterControl iniciado")

    val startInTray = "--tray" in args

    application {
        val ui by controller.ui.collectAsState()
        val live by controller.liveUi.collectAsState()
        val liveOn = live.state != LiveState.OFF
        val s by settings.state.collectAsState()
        var settingsOpen by remember { mutableStateOf(!startInTray || !s.onboardingDone) }
        // La presentación al abrir (no al arrancar con Windows, que entra directo a la bandeja).
        var splash by remember { mutableStateOf(!startInTray) }
        val trayState = rememberTrayState()
        // La ventana de la pizarra queda abierta mientras el agente trabaja y unos segundos después de la última marca,
        // para que los destellos de cada clic no tengan que crear una ventana nueva cada vez.
        val board by controller.board.state.collectAsState()
        var boardWindow by remember { mutableStateOf(false) }
        LaunchedEffect(board.items.isNotEmpty(), ui.taskRunning) {
            if (board.items.isNotEmpty() || ui.taskRunning) boardWindow = true else {
                delay(BOARD_LINGER_MS)
                boardWindow = false
            }
        }

        LaunchedEffect(Unit) {
            controller.notices.collect { trayState.sendNotification(Notification(it.title, it.message, Notification.Type.Info)) }
        }

        Tray(
            icon = TrayIcons.forPhase(ui.phase),
            state = trayState,
            tooltip = "${s.agentName} · ${phaseLabel(ui.phase)}",
            onAction = { settingsOpen = true },
            menu = {
                Item(Texts.TRAY_TALK.format(s.agentName), onClick = { controller.activate() })
                CheckboxItem(Texts.TRAY_LIVE, checked = liveOn, onCheckedChange = { controller.toggleLive() })
                CheckboxItem(Texts.TRAY_PAUSE, checked = s.listeningPaused, onCheckedChange = { controller.setPaused(it) })
                Item(Texts.TRAY_SETTINGS, onClick = { settingsOpen = true })
                Item(Texts.TRAY_FORGET, onClick = { controller.forgetConversation() })
                Item("Copiar informe de diagnóstico", onClick = {
                    Thread {
                        runCatching { copyToClipboard(controller.diagnosticReport()) }
                        controller.notify("Informe copiado", "Pegalo en el chat con Ctrl+V para ver qué pasó.")
                    }.start()
                })
                Separator()
                Item(Texts.TRAY_EXIT, onClick = {
                    controller.shutdown()
                    exitApplication()
                })
            },
        )

        // En vivo manda el indicador del modo en vivo: el chat del modo normal no se muestra.
        if (liveOn) LiveOrb(live, controller) else if (ui.overlayVisible) OverlayWindow(ui, controller)
        if (ui.numbers.isNotEmpty()) NumbersOverlay(ui.numbers)
        if (boardWindow) BoardOverlay(board, s.overlay)

        if (splash) SplashWindow(s.agentName, onDone = { splash = false })

        // Apariencia de las ventanas: la elegida o la de Windows (se relee al abrir Configuración).
        LaunchedEffect(s.appearance, settingsOpen) {
            com.controlxia.desktop.ui.Appearance.mode = s.appearance
            com.controlxia.desktop.ui.Appearance.systemDark =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.controlxia.windows.platform.SystemTheme.isDark() }
        }

        if (settingsOpen && !splash) {
            if (!s.onboardingDone) {
                OnboardingWindow(app, onDone = { settingsOpen = false }, onClose = { settingsOpen = false })
            } else {
                // Cerrar la ventana no cierra la app: sigue en la bandeja.
                SettingsWindow(app, onClose = { settingsOpen = false })
            }
        }
    }
}
