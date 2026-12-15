package com.controlxia.windows.live

import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.FrameCodec
import com.controlxia.windows.screen.ShotMapping
import java.awt.Rectangle
import java.awt.image.BufferedImage

/** Un cuadro de la pantalla para mandar al modelo, con cómo pasar sus coordenadas a la pantalla. */
class Frame(val jpeg: ByteArray, val mapping: ShotMapping)

/**
 * El "video" del modo en vivo: cada vez que se le pide un cuadro, captura la pantalla activa y devuelve
 * null si no cambió desde el último que se mandó (no gasta ancho de banda ni tokens). Cada cuadro avisa su
 * [ShotMapping] a [onMapping], así `computer` y la pizarra usan las coordenadas de la última imagen que vio el modelo.
 */
class ScreenFeed(
    private val grab: (Rectangle) -> BufferedImage,
    private val bounds: () -> Rectangle,
    private val mode: () -> CoordinateMode,
    private val onMapping: (ShotMapping) -> Unit = {},
    private val maxWidth: Int = 1024,
) {
    private var lastSent: IntArray? = null

    /** El próximo cuadro, o null si la pantalla no cambió (salvo que [force]). */
    @Synchronized
    fun next(force: Boolean = false): Frame? {
        val area = bounds()
        val image = grab(area)
        val signature = FrameCodec.signature(image)
        val previous = lastSent
        if (!force && previous != null && !FrameCodec.changed(previous, signature)) return null
        val encoded = FrameCodec.encodeSized(FrameCodec.downscale(image, maxWidth))
        val mapping = ShotMapping(area, encoded.width, encoded.height, mode())
        lastSent = signature
        onMapping(mapping)
        return Frame(encoded.bytes, mapping)
    }
}
