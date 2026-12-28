package com.controlxia.windows.screen

import com.controlxia.windows.actions.ScreenElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** En qué sistema da coordenadas el modelo. */
enum class CoordinateMode {
    /** 0–999 en cada eje, como el computer use de Gemini. */
    NORMALIZED_1000,

    /** Píxeles de la imagen que vio el modelo (Anthropic, OpenAI y el resto). */
    PIXELS,
}

/**
 * Cómo se pasa de una imagen a la pantalla. [bounds] está en coordenadas
 * lógicas de AWT/Robot; [width] y [height] son los de la imagen enviada.
 */
data class ShotMapping(val bounds: Rectangle, val width: Int, val height: Int, val mode: CoordinateMode) {

    /** Coordenadas del modelo → pantalla (lógicas). Lo que se pasa del borde se ajusta al borde. */
    fun toScreen(x: Int, y: Int): Point = when (mode) {
        CoordinateMode.NORMALIZED_1000 -> Point(
            bounds.x + (x.coerceIn(0, 999) * bounds.width / 1000.0).roundToInt(),
            bounds.y + (y.coerceIn(0, 999) * bounds.height / 1000.0).roundToInt(),
        )
        CoordinateMode.PIXELS -> Point(
            bounds.x + (x.coerceIn(0, width - 1) * bounds.width / width.toDouble()).roundToInt(),
            bounds.y + (y.coerceIn(0, height - 1) * bounds.height / height.toDouble()).roundToInt(),
        )
    }

    /** Pantalla (lógicas) → coordenadas del modelo. */
    fun fromScreen(p: Point): Point = when (mode) {
        CoordinateMode.NORMALIZED_1000 -> Point(
            ((p.x - bounds.x) * 1000.0 / bounds.width).roundToInt().coerceIn(0, 999),
            ((p.y - bounds.y) * 1000.0 / bounds.height).roundToInt().coerceIn(0, 999),
        )
        CoordinateMode.PIXELS -> toImage(p)
    }

    /** Pantalla (lógicas) → píxel de la imagen. */
    fun toImage(p: Point): Point = Point(
        ((p.x - bounds.x) * width / bounds.width.toDouble()).roundToInt().coerceIn(0, width - 1),
        ((p.y - bounds.y) * height / bounds.height.toDouble()).roundToInt().coerceIn(0, height - 1),
    )
}

/** Una captura enviada al modelo, con los elementos marcados con su número. */
class Shot(val jpeg: ByteArray, val mapping: ShotMapping, val marks: List<ScreenElement>)

/** Achicar y comprimir imágenes sin pasar el tope de tamaño. */
object FrameCodec {
    const val MAX_BYTES = 700_000

    class Encoded(val bytes: ByteArray, val width: Int, val height: Int)

    /** Copia RGB de [img] de como mucho [maxWidth] de ancho (nunca agranda). */
    fun downscale(img: BufferedImage, maxWidth: Int): BufferedImage {
        val w = min(img.width, maxWidth)
        val h = max(1, (img.height * w / img.width.toDouble()).roundToInt())
        return BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().run {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                drawImage(img, 0, 0, w, h, null)
                dispose()
            }
        }
    }

    fun jpeg(img: BufferedImage, quality: Float): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val params = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        ImageIO.createImageOutputStream(out).use { ios ->
            writer.output = ios
            writer.write(null, IIOImage(img, null, null), params)
        }
        writer.dispose()
        return out.toByteArray()
    }

    /** Calidad 0.6, después 0.4, después ancho 768 (y la mitad cada vez, si hiciera falta). */
    fun encodeSized(img: BufferedImage, maxBytes: Int = MAX_BYTES): Encoded {
        jpeg(img, 0.6f).let { if (it.size <= maxBytes) return Encoded(it, img.width, img.height) }
        jpeg(img, 0.4f).let { if (it.size <= maxBytes) return Encoded(it, img.width, img.height) }
        var width = min(img.width, 768)
        while (true) {
            val small = downscale(img, width)
            val bytes = jpeg(small, 0.4f)
            if (bytes.size <= maxBytes || width <= 256) return Encoded(bytes, small.width, small.height)
            width /= 2
        }
    }

    fun encodeWithinBudget(img: BufferedImage, maxBytes: Int = MAX_BYTES): ByteArray = encodeSized(img, maxBytes).bytes

    const val SIGNATURE_WIDTH = 32
    const val SIGNATURE_HEIGHT = 18
    private const val SAMPLES_PER_AXIS = 4
    private const val CHANGE_THRESHOLD = 2.0

    /** Una miniatura en grises de 32×18 para saber si la pantalla cambió, sin comparar toda la imagen. */
    fun signature(img: BufferedImage): IntArray {
        val out = IntArray(SIGNATURE_WIDTH * SIGNATURE_HEIGHT)
        val cellW = img.width / SIGNATURE_WIDTH.toDouble()
        val cellH = img.height / SIGNATURE_HEIGHT.toDouble()
        for (cy in 0 until SIGNATURE_HEIGHT) for (cx in 0 until SIGNATURE_WIDTH) {
            var sum = 0
            for (sy in 0 until SAMPLES_PER_AXIS) for (sx in 0 until SAMPLES_PER_AXIS) {
                val x = ((cx + (sx + 0.5) / SAMPLES_PER_AXIS) * cellW).toInt().coerceIn(0, img.width - 1)
                val y = ((cy + (sy + 0.5) / SAMPLES_PER_AXIS) * cellH).toInt().coerceIn(0, img.height - 1)
                val rgb = img.getRGB(x, y)
                sum += (((rgb shr 16) and 0xFF) * 299 + ((rgb shr 8) and 0xFF) * 587 + (rgb and 0xFF) * 114) / 1000
            }
            out[cy * SIGNATURE_WIDTH + cx] = sum / (SAMPLES_PER_AXIS * SAMPLES_PER_AXIS)
        }
        return out
    }

    /** True si la diferencia media entre dos firmas pasa de 2 (sobre 255): un cursor o un reloj no cuentan. */
    fun changed(a: IntArray, b: IntArray): Boolean {
        if (a.size != b.size) return true
        var total = 0L
        for (i in a.indices) total += kotlin.math.abs(a[i] - b[i])
        return total.toDouble() / a.size > CHANGE_THRESHOLD
    }
}

/** Las marcas numeradas que se dibujan sobre la captura (set-of-marks). */
object Marks {
    const val MAX_MARKS = 60
    private val ACCENT = Color(0x7C, 0x5C, 0xFF)

    /** Elige qué marcar: primero los que tienen nombre, sin los que tapan media imagen ni los que no se ven. */
    fun pick(elements: List<ScreenElement>, toImage: (ScreenElement) -> Rectangle, width: Int, height: Int): List<ScreenElement> {
        val image = Rectangle(0, 0, width, height)
        val half = width.toLong() * height / 2
        return elements
            .filter { e ->
                val r = toImage(e)
                r.width > 1 && r.height > 1 && r.intersects(image) && r.width.toLong() * r.height <= half
            }
            .sortedBy { if (it.name.isBlank()) 1 else 0 }
            .take(MAX_MARKS)
            .sortedBy { it.number }
    }

    fun draw(img: BufferedImage, marks: List<ScreenElement>, toImage: (ScreenElement) -> Rectangle) {
        if (marks.isEmpty()) return
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.stroke = BasicStroke(2f)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 12)
        val fm = g.fontMetrics
        for (e in marks) {
            val r = toImage(e)
            g.color = ACCENT
            g.drawRect(r.x, r.y, r.width, r.height)
            val label = e.number.toString()
            val w = fm.stringWidth(label) + 6
            val h = fm.height
            val lx = r.x.coerceIn(0, max(0, img.width - w))
            val ly = (r.y - h).let { if (it < 0) r.y else it }.coerceIn(0, max(0, img.height - h))
            g.fillRect(lx, ly, w, h)
            g.color = Color.WHITE
            g.drawString(label, lx + 3, ly + fm.ascent)
        }
        g.dispose()
    }
}

/**
 * Saca capturas del monitor de la ventana activa para que el modelo vea la
 * pantalla, con los elementos de UI Automation marcados con su número, y
 * recuerda cómo pasar las coordenadas de esa imagen a la pantalla.
 *
 * Las coordenadas de pantalla son las lógicas de AWT/Robot (físicas ÷ [dpiScale]).
 * Nada se guarda en disco: la última imagen queda solo en memoria para [zoom].
 */
class ScreenShooter(
    private val grab: (Rectangle) -> BufferedImage,
    private val bounds: () -> Rectangle,
    private val elements: suspend () -> List<ScreenElement>,
    private val dpiScale: () -> Double,
    private val maxWidth: Int = 1366,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    @Volatile var last: Shot? = null
        private set

    /** Última lista de elementos de UI Automation y cuándo se leyó (para no releerla en cada clic). */
    @Volatile private var cached: List<ScreenElement> = emptyList()
    @Volatile private var cachedAt = Long.MIN_VALUE / 2

    /** Captura sin achicar de [last], para hacer zoom. Null si [last] vino del modo en vivo. */
    @Volatile private var raw: BufferedImage? = null

    suspend fun shoot(mode: CoordinateMode, withMarks: Boolean): Shot {
        val area = bounds()
        val found = if (withMarks) readElements(fresh = true) else emptyList()
        return withContext(Dispatchers.IO) {
            val image = grab(area)
            val small = FrameCodec.downscale(image, maxWidth)
            val scale = dpiScale()
            val toImage = { e: ScreenElement -> imageRect(e, area, small.width, small.height, scale) }
            val marks = Marks.pick(found, toImage, small.width, small.height)
            Marks.draw(small, marks, toImage)
            val encoded = FrameCodec.encodeSized(small)
            raw = image
            Shot(encoded.bytes, ShotMapping(area, encoded.width, encoded.height, mode), marks).also { last = it }
        }
    }

    private suspend fun readElements(fresh: Boolean): List<ScreenElement> {
        val now = clockMs()
        if (!fresh && now - cachedAt in 0..ELEMENTS_TTL_MS) return cached
        val list = try {
            elements()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        cached = list
        cachedAt = clockMs()
        return list
    }

    /**
     * El elemento con nombre más chico que hay AHORA bajo ese punto (coordenadas del modelo),
     * leyendo UI Automation (con una caché corta). A diferencia de [markAt], no depende de
     * que la última captura tenga marcas: sirve en el modo en vivo.
     */
    suspend fun elementAt(x: Int, y: Int): ScreenElement? {
        val shot = last ?: return null
        val phys = physicalOf(shot.mapping.toScreen(x, y))
        return readElements(fresh = false)
            .filter { it.name.isNotBlank() && Rectangle(it.x, it.y, it.width, it.height).contains(phys) }
            .minByOrNull { it.width.toLong() * it.height }
    }

    /**
     * Si hay un botón, campo o enlace con nombre a menos de [radiusPx] píxeles físicos del punto (x,y) de la última
     * imagen. null si no se conoce ningún elemento (un juego, un lienzo): ahí no se puede juzgar.
     */
    suspend fun nearElement(x: Int, y: Int, radiusPx: Int): Boolean? {
        val shot = last ?: return null
        val phys = physicalOf(shot.mapping.toScreen(x, y))
        val named = readElements(fresh = false).filter { it.name.isNotBlank() }
        if (named.isEmpty()) return null
        return named.any { Rectangle(it.x - radiusPx, it.y - radiusPx, it.width + 2 * radiusPx, it.height + 2 * radiusPx).contains(phys) }
    }

    /** JPEG ampliado de una zona de la última captura (en sus coordenadas). No cambia [last]. */
    fun zoom(x1: Int, y1: Int, x2: Int, y2: Int): ByteArray {
        val shot = last ?: throw IllegalStateException("Primero sacá una captura")
        val image = raw ?: throw IllegalStateException("Primero sacá una captura")
        val m = shot.mapping
        val a = m.toScreen(min(x1, x2), min(y1, y2))
        val b = m.toScreen(max(x1, x2), max(y1, y2))
        fun px(v: Int, origin: Int, size: Int, imgSize: Int) = ((v - origin) * imgSize / size.toDouble()).roundToInt()
        val left = px(a.x, m.bounds.x, m.bounds.width, image.width).coerceIn(0, image.width - 1)
        val top = px(a.y, m.bounds.y, m.bounds.height, image.height).coerceIn(0, image.height - 1)
        val right = px(b.x, m.bounds.x, m.bounds.width, image.width).coerceIn(left + 1, image.width)
        val bottom = px(b.y, m.bounds.y, m.bounds.height, image.height).coerceIn(top + 1, image.height)
        val sub = image.getSubimage(left, top, max(8, right - left).coerceAtMost(image.width - left), max(8, bottom - top).coerceAtMost(image.height - top))
        return FrameCodec.encodeWithinBudget(FrameCodec.downscale(sub, maxWidth))
    }

    /** Usa el mapeo de un cuadro del modo en vivo (sin marcas ni zoom). */
    fun adopt(mapping: ShotMapping) {
        raw = null
        last = Shot(ByteArray(0), mapping, emptyList())
    }

    /** Coordenadas del modelo → pantalla (lógicas). */
    fun toScreen(x: Int, y: Int): Point = (last ?: throw IllegalStateException("Primero sacá una captura")).mapping.toScreen(x, y)

    /** Coordenadas del modelo → píxeles físicos (para la pizarra). Null si todavía no hubo captura. */
    fun toPhysical(x: Int, y: Int): Point? {
        val p = last?.mapping?.toScreen(x, y) ?: return null
        return physicalOf(p)
    }

    /** Pantalla (lógicas) → píxeles físicos. */
    fun physicalOf(p: Point): Point {
        val s = dpiScale()
        return Point((p.x * s).roundToInt(), (p.y * s).roundToInt())
    }

    /** Centro de un elemento de UI Automation, en coordenadas lógicas. */
    fun elementCenter(e: ScreenElement): Point {
        val s = dpiScale()
        return Point(((e.x + e.width / 2.0) / s).roundToInt(), ((e.y + e.height / 2.0) / s).roundToInt())
    }

    /** La marca de la última captura que contiene ese punto (en coordenadas del modelo), si hay. */
    fun markAt(x: Int, y: Int): ScreenElement? {
        val shot = last ?: return null
        val phys = physicalOf(shot.mapping.toScreen(x, y))
        return shot.marks.filter { Rectangle(it.x, it.y, it.width, it.height).contains(phys) }
            .minByOrNull { it.width.toLong() * it.height }
    }

    private companion object {
        const val ELEMENTS_TTL_MS = 1_500L
    }

    private fun imageRect(e: ScreenElement, area: Rectangle, width: Int, height: Int, scale: Double): Rectangle {
        val fx = width / area.width.toDouble()
        val fy = height / area.height.toDouble()
        val x = ((e.x / scale - area.x) * fx).roundToInt()
        val y = ((e.y / scale - area.y) * fy).roundToInt()
        return Rectangle(x, y, (e.width / scale * fx).roundToInt(), (e.height / scale * fy).roundToInt())
    }
}
