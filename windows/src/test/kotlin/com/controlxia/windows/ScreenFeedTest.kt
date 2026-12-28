package com.controlxia.windows

import com.controlxia.windows.live.ScreenFeed
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.FrameCodec
import com.controlxia.windows.screen.ShotMapping
import java.awt.Color
import java.awt.Point
import java.awt.Rectangle
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScreenFeedTest {
    private val image = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
    private var mode = CoordinateMode.NORMALIZED_1000
    private val adopted = mutableListOf<ShotMapping>()
    private val feed = ScreenFeed({ image }, { Rectangle(-1920, 0, 1920, 1080) }, { mode }, { adopted += it })
    private fun paint(color: Color) = image.createGraphics().run { this.color = color; fillRect(100, 100, 600, 400); dispose() }

    @Test fun `unchanged screen sends nothing, a big change sends a frame`() {
        assertNotNull(feed.next()); assertNull(feed.next())
        image.setRGB(5, 5, 0xFFFFFF); assertNull(feed.next())
        paint(Color.WHITE); assertNotNull(feed.next()); assertNotNull(feed.next(force = true))
    }

    @Test fun `frame is downscaled and maps back to a negative-origin monitor`() {
        val f = feed.next()!!
        assertEquals(1024, ImageIO.read(f.jpeg.inputStream()).width)
        assertEquals(Point(-960, 540), f.mapping.toScreen(500, 500))
        assertEquals(listOf(f.mapping), adopted)
        mode = CoordinateMode.PIXELS
        assertEquals(Point(-960, 540), feed.next(force = true)!!.mapping.toScreen(512, 288))
    }

    @Test fun `slow drift is compared with the last frame that was sent`() {
        feed.next()
        // Cada paso cambia poco, pero juntos pasan el umbral: tiene que mandarse alguno.
        var sent = false
        for (level in 10..250 step 10) {
            image.createGraphics().run { color = Color(level, level, level); fillRect(0, 0, 1920, 1080); dispose() }
            if (feed.next() != null) { sent = true; break }
        }
        assertTrue(sent)
    }

    @Test fun `signature and change threshold`() {
        val a = FrameCodec.signature(image)
        assertEquals(32 * 18, a.size)
        assertFalse(FrameCodec.changed(a, a.copyOf()))
        assertTrue(FrameCodec.changed(a, IntArray(a.size) { 10 }))
        assertTrue(FrameCodec.changed(a, IntArray(3)))
    }
}
