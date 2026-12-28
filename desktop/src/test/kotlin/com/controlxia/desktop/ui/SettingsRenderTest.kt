package com.controlxia.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.controlxia.windows.assistant.AssistantController
import com.controlxia.windows.config.FileSecretStore
import com.controlxia.windows.config.HistoryStore
import com.controlxia.windows.config.SettingsRepository
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Dibuja Configuración en claro y en oscuro, sin abrir ventanas. Con la
 * variable RENDER_OUT=carpeta guarda las capturas para mirarlas.
 */
class SettingsRenderTest {

    private fun app(): AppContext {
        val tmp = Files.createTempDirectory("render").toFile()
        val settings = SettingsRepository(File(tmp, "settings.json")).apply { update { it.copy(onboardingDone = true) } }
        val secrets = FileSecretStore(File(tmp, "k.properties"))
        val history = HistoryStore(File(tmp, "history.jsonl"))
        return AppContext(settings, secrets, history, AssistantController(settings, secrets, history))
    }

    // Todo en un mismo hilo: si una demora vuelve desde otro, Compose se traba al dibujar.
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private fun render(name: String, dark: Boolean, content: @Composable () -> Unit): ByteArray = runBlocking(thread) {
        val scene = ImageComposeScene(900, 680, Density(1f), coroutineContext = thread) { XiaTheme(dark = dark, content = content) }
        // Unos cuadros para que terminen las animaciones de entrada.
        var image = scene.render(0)
        for (t in 1..40) { image = scene.render(t * 50_000_000L); yield() }
        scene.close()
        val bytes = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
        System.getenv("RENDER_OUT")?.let { File(it).apply { mkdirs() }.resolve("$name.png").writeBytes(bytes) }
        bytes
    }

    @Test
    fun `configuracion se dibuja en claro y en oscuro`() {
        val app = app()
        listOf(Section.ASSISTANT, Section.LLM, Section.PROGRAMS).forEach { section ->
            for (dark in listOf(false, true)) {
                val png = render("${section.name.lowercase()}-${if (dark) "oscuro" else "claro"}", dark) {
                    Box(Modifier.fillMaxSize()) {
                        SettingsContent(app, section) {}
                        WindowControls(false, {}, {}, {}, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 14.dp))
                    }
                }
                assertTrue(png.size > 10_000)
            }
        }
    }

    @Test
    fun `la presentacion se dibuja`() {
        assertTrue(render("presentacion", dark = true) { SplashContent("Xia", onDone = {}) }.size > 5_000)
    }
}
