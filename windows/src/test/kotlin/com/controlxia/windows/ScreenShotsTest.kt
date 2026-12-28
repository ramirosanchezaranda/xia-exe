package com.controlxia.windows

import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.FrameCodec
import com.controlxia.windows.screen.ScreenShooter
import com.controlxia.windows.screen.ShotMapping
import kotlinx.coroutines.test.runTest
import java.awt.Point
import java.awt.Rectangle
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScreenShotsTest {
    private val blank = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    private val save = ScreenElement(7, "Guardar", "botón", 300, 300, 60, 30)
    private fun shooter(elements: List<ScreenElement> = listOf(save), scale: Double = 1.0, bounds: Rectangle = Rectangle(0, 0, 1920, 1080)) =
        ScreenShooter({ blank }, { bounds }, { elements }, { scale })

    @Test fun `normalized coordinates map to a negative-origin monitor and clamp`() {
        val m = ShotMapping(Rectangle(-1920, 0, 1920, 1080), 1366, 768, CoordinateMode.NORMALIZED_1000)
        assertEquals(Point(-960, 540), m.toScreen(500, 500))
        assertEquals(Point(-2, 0), m.toScreen(1_200, -5))
    }
    @Test fun `pixel coordinates scale from the image size`() {
        val m = ShotMapping(Rectangle(0, 0, 1920, 1080), 1366, 768, CoordinateMode.PIXELS)
        assertEquals(Point(960, 540), m.toScreen(683, 384))
        val back = m.fromScreen(Point(960, 540)); assertTrue(abs(back.x - 683) <= 2 && abs(back.y - 384) <= 2)
    }
    @Test fun `shot draws numbered marks and caps them`() = runTest {
        val shot = shooter().shoot(CoordinateMode.PIXELS, withMarks = true)   // en PIXELS, fromScreen da píxeles de la imagen
        assertEquals(listOf(7), shot.marks.map { it.number })
        val img = ImageIO.read(shot.jpeg.inputStream())
        val edge = shot.mapping.fromScreen(Point(300, 300))
        assertNotEquals(0, img.getRGB(edge.x + 1, edge.y + 1) and 0xFFFFFF)       // hay dibujo sobre el negro
        val many = (1..100).map { ScreenElement(it, "b$it", "botón", it * 10, 10, 8, 8) }
        assertEquals(60, shooter(many).shoot(CoordinateMode.PIXELS, true).marks.size)
    }
    @Test fun `element center honours dpi scale`() {
        assertEquals(Point(220, 210), shooter(scale = 1.5).elementCenter(ScreenElement(1, "x", "botón", 300, 300, 60, 30)))
    }
    @Test fun `zoom keeps the full-shot mapping`() = runTest {
        val s = shooter(); assertFailsWith<IllegalStateException> { s.zoom(0, 0, 10, 10) }
        val shot = s.shoot(CoordinateMode.NORMALIZED_1000, false)
        assertTrue(s.zoom(0, 0, 499, 499).isNotEmpty()); assertSame(shot, s.last)
    }
    @Test fun `marks under a point and physical coordinates`() = runTest {
        val s = shooter(scale = 1.5)
        assertEquals(null, s.toPhysical(10, 10))
        s.shoot(CoordinateMode.NORMALIZED_1000, true)
        assertEquals(Point(1440, 810), s.toPhysical(500, 500))
    }
    @Test fun `noisy 4K screen stays under the size limit`() {
        val r = Random(1)
        val noisy = BufferedImage(3840, 2160, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until width) for (y in 0 until height) setRGB(x, y, r.nextInt()) }
        assertTrue(FrameCodec.encodeWithinBudget(FrameCodec.downscale(noisy, 1366)).size <= 700_000)
    }
}
