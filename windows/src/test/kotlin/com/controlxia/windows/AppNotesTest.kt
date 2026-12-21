package com.controlxia.windows

import com.controlxia.brain.live.LiveEvent
import com.controlxia.windows.actions.WebPageReader
import com.controlxia.windows.live.AppNotesStore
import com.controlxia.windows.live.appNotesTools
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppNotesTest {
    private fun tempDir() = Files.createTempDirectory("cxia-notes").toFile()

    @Test fun `notes append, cap and clear`() {
        val s = AppNotesStore(tempDir())
        s.append("Illustrator.exe", "El reloj se dibuja con la Elipse (L)")
        assertTrue(s.read("illustrator.exe").contains("Elipse (L)"))
        repeat(500) { s.append("x", "nota larga número $it ".repeat(3)) }
        assertTrue(s.read("x").length <= 6_000)
        assertTrue(s.read("x").startsWith("- "))          // no queda cortada a la mitad
        s.clearAll()
        assertEquals("", s.read("illustrator.exe"))
    }

    @Test fun `process names cannot escape the notes folder`() {
        val dir = tempDir()
        val s = AppNotesStore(dir)
        s.append("../../etc/passwd", "nota")
        assertTrue(dir.listFiles()!!.all { it.parentFile == dir })
        assertTrue(s.read("../../etc/passwd").contains("nota"))
    }

    @Test fun `save without app uses the foreground program`() = runTest {
        val s = AppNotesStore(tempDir())
        appNotesTools(s) { "photoshop" }.first { it.spec.name == "app_notes_save" }
            .run(buildJsonObject { put("note", "Máscara: icono abajo en Capas") })
        assertTrue(s.read("photoshop").contains("Máscara"))
        val read = appNotesTools(s) { "photoshop" }.first { it.spec.name == "app_notes_read" }.run(JsonObject(emptyMap()))
        assertTrue(read.text.contains("Máscara"))
    }

    @Test fun `html to text`() {
        assertEquals(
            "Hola & chau <ok>",
            WebPageReader.htmlToText("<html><script>x()</script><nav>menú</nav><p>Hola &amp; chau</p> <b>&lt;ok&gt;</b></html>"),
        )
    }

    @Test fun `reads pages, cuts long ones and refuses private hosts`() = runTest {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<p>" + "a".repeat(7_000) + "</p>"))
            enqueue(MockResponse().setHeader("Content-Type", "application/pdf").setBody("%PDF"))
            start()
        }
        val reader = WebPageReader(OkHttpClient(), allowPrivate = true)
        val r = reader.tool().run(buildJsonObject { put("url", server.url("/").toString()) })
        assertTrue(r.text.endsWith(" (recortado)"))
        assertEquals("No puedo leer este tipo de archivo (application/pdf).", reader.tool().run(buildJsonObject { put("url", server.url("/x").toString()) }).text)
        val strict = WebPageReader(OkHttpClient())
        assertTrue(strict.tool().run(buildJsonObject { put("url", "http://127.0.0.1/") }).isError)
        assertTrue(strict.tool().run(buildJsonObject { put("url", "http://localhost:8080/") }).isError)
        assertTrue(strict.tool().run(buildJsonObject { put("url", "http://192.168.1.10/") }).isError)
        assertTrue(strict.tool().run(buildJsonObject { put("url", "http://[::1]/") }).isError)
        assertTrue(strict.tool().run(buildJsonObject { put("url", "file:///C:/x") }).isError)
        server.shutdown()
    }

    @Test fun `internal address ranges are recognised`() {
        fun priv(ip: String) = WebPageReader.isPrivate(java.net.InetAddress.getByName(ip))
        listOf("127.0.0.1", "10.1.2.3", "192.168.0.9", "172.16.5.5", "169.254.1.1", "100.64.0.1", "100.127.255.1", "0.0.0.0", "0.1.2.3",
            "198.18.0.1", "::1", "fe80::1", "fc00::1", "fd12:3456::1", "::ffff:192.168.1.1", "64:ff9b::c0a8:101")
            .forEach { assertTrue(priv(it), it) }
        listOf("8.8.8.8", "93.184.216.34", "100.128.0.1", "2606:4700:4700::1111", "64:ff9b::808:808").forEach { assertFalse(priv(it), it) }
    }

    @Test fun `unclosed or hostile html stays linear`() {
        val hostile = "<script>".repeat(50_000) + "<p>nunca</p>"
        val started = System.nanoTime()
        assertEquals("", WebPageReader.htmlToText(hostile))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
        assertEquals("antes despues", WebPageReader.htmlToText("antes<!-- a --><style>x{}</style>despues"))
        assertEquals("a < b", WebPageReader.htmlToText("a < b"))   // un "<" suelto es texto
        assertEquals("a", WebPageReader.htmlToText("<p>a</p><footer>x"))
    }

    @Test fun `cancelling the coroutine stops waiting for the server`() = kotlinx.coroutines.runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            start()
        }
        val reader = WebPageReader(OkHttpClient.Builder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build(), allowPrivate = true)
        val job = kotlinx.coroutines.GlobalScope.launch { reader.tool().run(buildJsonObject { put("url", server.url("/").toString()) }) }
        kotlinx.coroutines.delay(300)
        val started = System.nanoTime()
        kotlinx.coroutines.withTimeout(5_000) { job.cancelAndJoin() }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
        server.shutdown()
    }

    @Test fun `a redirect to a private host is refused`() = runTest {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://192.168.0.5/secreto"))
            start()
        }
        // El primer salto es el propio servidor de prueba (local): se permite solo ese; el redirect a otro host privado, no.
        val reader = WebPageReader(OkHttpClient(), allowPrivate = false, allowHosts = setOf(server.hostName))
        val r = reader.tool().run(buildJsonObject { put("url", server.url("/").toString()) })
        assertTrue(r.isError, r.text)
        server.shutdown()
    }

    @Test fun `notes are attached when the program changes`() = runTest {
        var fg = "explorer"
        val h = harness(notes = { if (it == "illustrator") "- Elipse (L)" else "" }, foreground = { fg })
        h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap()))); settle()
        assertFalse(h.session.results["c1"]!!.text.contains("Notas guardadas"))
        fg = "illustrator"
        h.session.emit(LiveEvent.ToolCall("c2", "fake_tap", buildJsonObject { put("n", 2) })); settle()
        assertTrue(h.session.results["c2"]!!.text.contains("Notas guardadas sobre illustrator:\n- Elipse (L)"))
        h.session.emit(LiveEvent.ToolCall("c3", "fake_tap", buildJsonObject { put("n", 3) })); settle()
        assertFalse(h.session.results["c3"]!!.text.contains("Notas guardadas"))   // solo cuando cambia
    }
}
