package com.controlxia.windows

import com.controlxia.windows.config.AppPaths
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppPathsTest {

    private fun tmp(): File = Files.createTempDirectory("paths").toFile()

    @Test
    fun `trae la configuracion de la carpeta con el nombre anterior`() {
        val base = tmp()
        File(base, "ControlXIA/models").mkdirs()
        File(base, "ControlXIA/settings.json").writeText("""{"agentName":"Xia"}""")

        val dir = AppPaths.resolveDataDir(base)

        assertEquals("eterControl", dir.name)
        assertEquals("""{"agentName":"Xia"}""", File(dir, "settings.json").readText())
        assertTrue(File(dir, "models").isDirectory)
        assertFalse(File(base, "ControlXIA").exists())
    }

    @Test
    fun `si ya existe la carpeta nueva no la pisa`() {
        val base = tmp()
        File(base, "eterControl").mkdirs()
        File(base, "eterControl/settings.json").writeText("nuevo")
        File(base, "ControlXIA").mkdirs()
        File(base, "ControlXIA/settings.json").writeText("viejo")

        val dir = AppPaths.resolveDataDir(base)

        assertEquals("nuevo", File(dir, "settings.json").readText())
    }

    @Test
    fun `sin datos anteriores crea la carpeta vacia`() {
        val dir = AppPaths.resolveDataDir(tmp())
        assertTrue(dir.isDirectory && dir.name == "eterControl")
    }
}
