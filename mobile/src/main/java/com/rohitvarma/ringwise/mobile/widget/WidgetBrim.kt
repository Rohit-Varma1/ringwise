package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.compose.remote.core.RcPlatformServices
import androidx.compose.remote.core.RemoteContext
import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression
import androidx.compose.remote.creation.RemoteComposeWriter
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Brim (2026-11-21): the time blown from clear glass, the alarm's colour a glowing liquid inside it whose level is
 * how close the alarm is. Rohit approved its draft on the condition that the widget moves exactly as the draft
 * does, so nothing here is a reworking of it:
 *
 * - the pictures are drawn by the draft's own program ([WidgetBrimShader]) on the phone's graphics chip, off
 *   screen, from the digits drawn and blurred as the draft page draws and blurs them;
 * - the motion is the draft's: one loop of [FRAMES] pictures a whole number of cycles apart, of the draft's
 *   lengths ([loopSeconds]), each blended into the next by its true share, which is how the draft page plays it;
 * - the launcher plays the loop itself from a remote drawing ([document]), nested under the page's words.
 *
 * Proven on Rohit's Pixel on 2026-11-21 before this was written: the draft's own 24 pictures, played by this
 * blend in his widget, matched the draft to within 5 of 255 on every pixel of six screenshots.
 */
@android.annotation.SuppressLint("RestrictedApi")   // the library's writer is not public yet; its use is all in [document]
internal object WidgetBrim {
    /** The draft's `loop`: 24 pictures. */
    const val FRAMES = 24

    const val TAU = 6.2831855f

    /** The size the digits' outlines are taken at: the font's own units to the em (Big Shoulders: 2000). */
    private const val FONT_UNITS = 2000f

    /** The draft's loop lengths by closeness (its `pace`): over 4 h, over 1 h, over 15 min, under. Each divides an hour. */
    fun loopSeconds(minutes: Long): Float = floatArrayOf(8f, 7.2f, 6f, 4.5f)[pace(minutes)]

    fun pace(minutes: Long): Int = when {
        minutes > 240 -> 0
        minutes > 60 -> 1
        minutes > 15 -> 2
        else -> 3
    }

    /**
     * The draft's `close`: 0 four hours or more away, 1 when due. In 48 steps, one every five minutes (under 2 dp
     * of level each): every step is a new loop to draw and pack, about a second of processor time. Measured on
     * Rohit's Pixel on 2026-11-21 with 96 steps, Ringwise used 2.3% of a core over ten minutes on the home screen,
     * and Android stops an app that passes 2% in the background (it stopped Ringwise twice on 2026-11-01).
     */
    fun closeness(minutes: Long): Float = ((1f - minutes / 240f).coerceIn(0f, 1f) * LEVELS).roundToInt() / LEVELS.toFloat()

    const val LEVELS = 48

    /**
     * The first Android whose widget player plays [document]: 17. Android 15 and 16 have a player, but it does not
     * know the off-screen picture the exact blend is made in ("Unknown operation encountered 190" on the Android 16
     * emulator, 2026-11-21, which fails the whole page), so there the card is the still. Proven on Android 17
     * only: Rohit's Pixel and the Android 17 emulator.
     */
    const val PLAYER_SDK = 37

    /**
     * The digits' masks, kept: a mask depends on the time and the card's size, not on the level or the colour, and
     * blurring one is a quarter of a second of processor time that every new level would otherwise pay again.
     */
    private val masks = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 6
    }

    private fun keptMask(scene: Scene): Bitmap {
        val key = "${scene.width}|${scene.height}|${scene.pxPerDp}|${scene.time}|${scene.face?.hashCode()}"
        return synchronized(masks) { masks[key] }?.takeIf { !it.isRecycled } ?: mask(scene).also { synchronized(masks) { masks[key] = it } }
    }

    /** See [Scene.deep]. */
    const val PICKED_DEEP = 0.9f

    /**
     * One card to draw: its size in pixels, pixels a dp, the alarm's colour, the draft's closeness and pace, the
     * time's text and the face its digits are set in (Big Shoulders Black, the draft's).
     */
    class Scene(val width: Int, val height: Int, val pxPerDp: Float, val accent: Int, val close: Float, val pace: Int,
        val time: String, val face: Typeface?,
        /** The draft's own dark card (0.5 on its page) and its rim (1): both 0 in the widget, whose glass is the card. */
        val see: Float = 0f, val rim: Float = 0f,
        /**
         * How much of the colour the deep liquid keeps at least: 0 as the draft (a dark colour's depths go near
         * black there), [PICKED_DEEP] for a dark colour Rohit picked himself, so the body of the liquid is that colour.
         */
        val deep: Float = 0f)

    /**
     * The digits as the draft page hands them to its program: red the digits as drawn, green blurred by 2.6 dp,
     * blue by 9 dp. The draft sets the time at 86 dp, stretched half again taller, no wider than 192 dp and
     * centred, standing on the line 152 dp down.
     */
    fun mask(scene: Scene): Bitmap {
        val w = scene.width
        val h = scene.height
        val u = scene.pxPerDp
        val alpha = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        Canvas(alpha).drawPath(outline(scene), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val stride = alpha.rowBytes
        val bytes = ByteArray(stride * h)
        alpha.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        alpha.recycle()
        val sharp = FloatArray(w * h) { i -> (bytes[(i / w) * stride + i % w].toInt() and 0xFF) / 255f }
        val near = gaussian(sharp, w, h, 2.6f * u)
        val far = gaussian(sharp, w, h, 9f * u)
        val pixels = IntArray(w * h) { i ->
            fun c(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255)
            // As the buffer wants it: red first, the cover full (the draft's texture is opaque).
            (0xFF shl 24) or (c(far[i]) shl 16) or (c(near[i]) shl 8) or c(sharp[i])
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(java.nio.IntBuffer.wrap(pixels)) }
    }

    /** The time's digits in plain white, where the graphics chip would not draw the glass: a card must never lose its time. */
    fun plainDigits(scene: Scene): Bitmap = Bitmap.createBitmap(scene.width, scene.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawPath(outline(scene), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() })
    }

    /** The digits' outline in the scene's pixels, placed as the draft places them. */
    private fun outline(scene: Scene): android.graphics.Path {
        val w = scene.width
        val u = scene.pxPerDp
        // The digits' outlines and spacing straight from the font, in its own units (a size where nothing is
        // rounded or fitted to pixels: at 86 Android measured "10:50" as 177 where the font, and the draft's
        // browser, make it 176.558, and the digits stood two pixels off the draft's), then placed as the draft
        // places them.
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = scene.face
            textSize = FONT_UNITS
            color = Color.WHITE
        }
        val toDp = 86f / FONT_UNITS
        val wide = paint.measureText(scene.time) * toDp
        val k = minOf(1.15f, 192f / wide)
        val outline = android.graphics.Path().also { paint.getTextPath(scene.time, 0, scene.time.length, 0f, 0f, it) }
        outline.transform(android.graphics.Matrix().apply {
            setScale(toDp * k, toDp * 1.5f)
            postTranslate((w / u - wide * k) / 2f, 152f)
            postScale(u, u)
        })
        return outline
    }

    /** [source] blurred by a true Gaussian of [sigma] pixels (the draft's CSS blur), across then down; nothing lies beyond the edge. */
    private fun gaussian(source: FloatArray, w: Int, h: Int, sigma: Float): FloatArray {
        val radius = ceil(sigma * 3f).toInt().coerceAtLeast(1)
        val kernel = FloatArray(radius * 2 + 1) { i -> val x = (i - radius) / sigma; exp(-0.5f * x * x) }
        val sum = kernel.sum()
        for (i in kernel.indices) kernel[i] /= sum
        val across = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var v = 0f
                val from = maxOf(0, x - radius)
                val to = minOf(w - 1, x + radius)
                for (i in from..to) v += source[row + i] * kernel[i - x + radius]
                across[row + x] = v
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val from = maxOf(0, y - radius)
            val to = minOf(h - 1, y + radius)
            for (x in 0 until w) {
                var v = 0f
                for (i in from..to) v += across[i * w + x] * kernel[i - y + radius]
                out[y * w + x] = v
            }
        }
        return out
    }

    /**
     * The card at each of [phases] (0 to 2π round the loop), drawn by the draft's program off screen. The pictures
     * are premultiplied, as wide and tall as the scene.
     *
     * The graphics chip's answer is checked before it is used ([whole]). On Rohit's Pixel at 17:08 on 2026-11-24 a
     * loop was made that was 581 KB where the loops around it were 3.5 to 4.7 MB, and his widget showed the glass for
     * about one second in seven until the next loop at 17:13; its pictures were not kept, so how many were empty, and
     * why, is not known. A loop that fails the check is drawn once more from a fresh start; if that fails too, this
     * throws, and the card is the still (or, failing that, plain digits), never a loop that was not checked.
     */
    fun pictures(scene: Scene, phases: List<Float>): List<Bitmap> {
        var last: IllegalStateException? = null
        repeat(2) { attempt ->
            val frames = drawPictures(scene, phases)
            damage?.invoke(attempt, frames)
            val mask = keptMask(scene)
            val problem = whole(frames.map { coverIn(it, mask) }, digitPixels(mask))
            if (problem == null) return frames
            frames.forEach { it.recycle() }
            android.util.Log.w("RingwiseWidget", "brim: the graphics chip's pictures were wrong (attempt ${attempt + 1}): $problem")
            last = IllegalStateException("Brim's pictures came back wrong: $problem")
        }
        throw last!!
    }

    /** Tests only: spoils the chip's pictures (attempt 0 or 1, the pictures) before they are checked. */
    @androidx.annotation.VisibleForTesting
    @Volatile var damage: ((Int, List<Bitmap>) -> Unit)? = null

    /** A picture's cover (alpha, 0 to 255 a pixel) inside the digits' outline, and in all of it. */
    class Cover(val inside: Long, val total: Long)

    /**
     * Why a loop's pictures are not to be shown, or null when they are fine. [covers] is each picture's [Cover],
     * [digitPixels] how many pixels lie inside the digits' outline (the mask's sharp channel at half or more).
     *
     * Inside the outline every picture is glass: the wall at least half covered, the hollow at least 0.16, the
     * liquid fully. Measured on the emulator, 2026-11-24 (`BrimPicturesCheckTest`, seven cards): 0.37 of full cover
     * inside the outline far off or not active, up to 0.87 near due, and the pictures of one loop within 1.8% of each
     * other, inside and in all. So a picture under a tenth of full cover inside the outline, or 15% away from the loop's
     * middle picture inside or in all, is wrong: an empty digit, a missing picture, or paint where none belongs.
     */
    fun whole(covers: List<Cover>, digitPixels: Long): String? {
        if (covers.isEmpty()) return "no pictures"
        if (digitPixels <= 0L) return "the digits' mask is empty"
        val inside = covers.map { it.inside }.sorted()[covers.size / 2]
        val total = covers.map { it.total }.sorted()[covers.size / 2]
        covers.forEachIndexed { i, c ->
            if (c.inside * 10 < digitPixels * 255) return "picture $i covers ${c.inside} inside the digits, under a tenth of ${digitPixels * 255}"
            if (kotlin.math.abs(c.inside - inside) * 100 > inside * 15) return "picture $i covers ${c.inside} inside the digits where the loop's middle is $inside"
            if (kotlin.math.abs(c.total - total) * 100 > total * 15) return "picture $i covers ${c.total} in all where the loop's middle is $total"
        }
        return null
    }

    /** [bitmap]'s [Cover] against the digits' outline in [mask] (its red, as [mask] stores the sharp cover). */
    fun coverIn(bitmap: Bitmap, mask: Bitmap): Cover {
        val w = bitmap.width
        val row = IntArray(w)
        val edge = IntArray(w)
        var inside = 0L
        var total = 0L
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            mask.getPixels(edge, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val a = (row[x] ushr 24).toLong()
                total += a
                if ((edge[x] shr 16) and 0xFF >= 128) inside += a
            }
        }
        return Cover(inside, total)
    }

    /** How many of [mask]'s pixels lie inside the digits' outline. */
    fun digitPixels(mask: Bitmap): Long {
        val w = mask.width
        val row = IntArray(w)
        var n = 0L
        for (y in 0 until mask.height) {
            mask.getPixels(row, 0, w, 0, y, w, 1)
            for (p in row) if ((p shr 16) and 0xFF >= 128) n++
        }
        return n
    }

    private fun drawPictures(scene: Scene, phases: List<Float>): List<Bitmap> = synchronized(this) {
        val mask = keptMask(scene)
        val gl = OffScreen(scene.width, scene.height)
        try {
            val program = gl.program(WidgetBrimShader.VERTEX, WidgetBrimShader.HEAD + WidgetBrimShader.BODY + WidgetBrimShader.TAIL)
            GLES20.glUseProgram(program)
            val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
                .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).apply { position(0) }
            val at = GLES20.glGetAttribLocation(program, "a")
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, quad)
            val texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            for (name in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_LINEAR)
            }
            for (name in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, GLES20.GL_CLAMP_TO_EDGE)
            }
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, mask, 0)
            fun at(name: String) = GLES20.glGetUniformLocation(program, name)
            GLES20.glUniform2f(at("iRes"), scene.width.toFloat(), scene.height.toFloat())
            GLES20.glUniform1f(at("uDp"), scene.pxPerDp)
            GLES20.glUniform3f(at("uCol"), Color.red(scene.accent) / 255f, Color.green(scene.accent) / 255f, Color.blue(scene.accent) / 255f)
            GLES20.glUniform1f(at("uClose"), scene.close)
            GLES20.glUniform1f(at("uDeep"), scene.deep)
            GLES20.glUniform1f(at("uPace"), scene.pace.toFloat())
            GLES20.glUniform1i(at("uMask"), 0)
            GLES20.glUniform4fv(at("uB"), 14, WidgetBrimShader.BUBBLES, 0)
            GLES20.glUniform1f(at("uSee"), scene.see)
            GLES20.glUniform1f(at("uRim"), scene.rim)
            GLES20.glViewport(0, 0, scene.width, scene.height)
            val read = ByteBuffer.allocateDirect(scene.width * scene.height * 4).order(ByteOrder.nativeOrder())
            val row = ByteArray(scene.width * 4)
            val flipped = ByteBuffer.allocate(scene.width * scene.height * 4)
            phases.map { phase ->
                GLES20.glUniform1f(at("uPh"), phase)
                GLES20.glUniform1f(at("iTime"), 0f)
                GLES20.glClearColor(0f, 0f, 0f, 0f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                read.position(0)
                GLES20.glReadPixels(0, 0, scene.width, scene.height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, read)
                // The chip's rows run bottom to top; a picture's run top to bottom.
                flipped.position(0)
                for (y in scene.height - 1 downTo 0) {
                    read.position(y * scene.width * 4)
                    read.get(row)
                    flipped.put(row)
                }
                flipped.position(0)
                Bitmap.createBitmap(scene.width, scene.height, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(flipped) }
            }
        } finally {
            gl.close()
        }
    }

    /** A small off-screen drawing surface on the graphics chip, for this thread, until [close]. */
    private class OffScreen(width: Int, height: Int) {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val surface: EGLSurface

        init {
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "no graphics display" }
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE), 0, configs, 0, 1, count, 0)
            check(count[0] > 0) { "no off-screen graphics configuration" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "off-screen graphics would not start" }
        }

        fun program(vertex: String, fragment: String): Int {
            fun shader(type: Int, source: String): Int = GLES20.glCreateShader(type).also { id ->
                GLES20.glShaderSource(id, source)
                GLES20.glCompileShader(id)
                val ok = IntArray(1)
                GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { "Brim's drawing did not compile: ${GLES20.glGetShaderInfoLog(id)}" }
            }
            return GLES20.glCreateProgram().also { id ->
                GLES20.glAttachShader(id, shader(GLES20.GL_VERTEX_SHADER, vertex))
                GLES20.glAttachShader(id, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
                GLES20.glLinkProgram(id)
                val ok = IntArray(1)
                GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
                check(ok[0] != 0) { "Brim's drawing did not link: ${GLES20.glGetProgramInfoLog(id)}" }
            }
        }

        fun close() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }

    /**
     * [bitmap] as a PNG, packed quickly rather than small. Android's own packer squeezes as hard as it can, and for
     * a loop's 24 pictures that was 1.2 of the 1.75 s of processor time each new level cost on Rohit's Pixel
     * (2026-11-21); this one is several times quicker for a file about twice the size, which only travels inside the
     * phone. The pictures come out the same: a PNG keeps every pixel.
     */
    internal fun png(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        // Each row: a filter byte (1: every value less the one to its left, which packs gradients well), then RGBA.
        val rows = ByteArray(h * (1 + w * 4))
        var o = 0
        var i = 0
        for (y in 0 until h) {
            rows[o++] = 1
            var pr = 0; var pg = 0; var pb = 0; var pa = 0
            for (x in 0 until w) {
                val c = pixels[i++]
                val a = c ushr 24; val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                rows[o++] = (r - pr).toByte(); rows[o++] = (g - pg).toByte(); rows[o++] = (b - pb).toByte(); rows[o++] = (a - pa).toByte()
                pr = r; pg = g; pb = b; pa = a
            }
        }
        val packer = java.util.zip.Deflater(java.util.zip.Deflater.BEST_SPEED)
        packer.setInput(rows)
        packer.finish()
        val packed = ByteArrayOutputStream(rows.size / 4)
        val buffer = ByteArray(64 * 1024)
        while (!packer.finished()) packed.write(buffer, 0, packer.deflate(buffer))
        packer.end()
        val out = ByteArrayOutputStream(packed.size() + 64)
        fun chunk(type: String, data: ByteArray) {
            val head = ByteBuffer.allocate(8).putInt(data.size).put(type.toByteArray(Charsets.US_ASCII)).array()
            out.write(head)
            out.write(data)
            val crc = java.util.zip.CRC32().apply { update(head, 4, 4); update(data) }
            out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
        }
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        // 8 bits a channel, colour with alpha, the only packing and filtering PNG has, not interlaced.
        chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(6).put(0).put(0).put(0).array())
        chunk("IDAT", packed.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private object Services : RcPlatformServices by RcPlatformServices.None {
        override fun imageToByteArray(image: Any): ByteArray = png(image as Bitmap)
        override fun getImageWidth(image: Any) = (image as Bitmap).width
        override fun getImageHeight(image: Any) = (image as Bitmap).height
        override fun isAlpha8Image(image: Any) = false
    }

    /** What the launcher's player takes: a drawing whose pictures pass this, unpacked, is refused with a red warning. */
    const val PLAYER_PICTURE_BYTES = 20 * 1024 * 1024

    /** The player's number for the additive blend, and for the ordinary one. */
    private const val PLUS = 12
    private const val OVER = 3

    /** The document format the platform's player has read since Android 16 QPR1, and the set of drawings it needs. */
    private const val API_LEVEL = 7
    private const val PROFILE_ANDROIDX = 0x200

    /** The part of the card that differs between any of [frames], or null when nothing does. */
    fun movingBox(frames: List<Bitmap>): android.graphics.Rect? {
        val w = frames[0].width
        val h = frames[0].height
        val first = IntArray(w * h).also { frames[0].getPixels(it, 0, w, 0, 0, w, h) }
        val other = IntArray(w * h)
        val box = android.graphics.Rect(w, h, -1, -1)
        for (frame in frames.drop(1)) {
            frame.getPixels(other, 0, w, 0, 0, w, h)
            for (y in 0 until h) {
                val row = y * w
                var left = 0
                while (left < w && other[row + left] == first[row + left]) left++
                if (left == w) continue
                var right = w - 1
                while (other[row + right] == first[row + right]) right--
                if (y < box.top) box.top = y
                if (y > box.bottom) box.bottom = y
                if (left < box.left) box.left = left
                if (right > box.right) box.right = right
            }
        }
        if (box.bottom < 0) return null
        // One past the last, as a rectangle is.
        box.right++; box.bottom++
        return box
    }

    /**
     * The remote drawing for [frames], a loop of [seconds], drawn pixel for pixel from the top left. What never
     * changes is drawn once from the first picture. The part that changes is blended exactly as the draft
     * blends them: each picture's share (1 falling to 0 while it is the current one, 0 rising to 1 while it is
     * next) is added into a blank picture, which is then laid on the card. Drawing the next picture fading in
     * straight over the current one is NOT that blend for see-through glass (it was off by up to 57 of 255 on the
     * test emulator) and must not be used.
     *
     * Null when the pictures would pass what the player takes ([PLAYER_PICTURE_BYTES]); one picture is a still.
     */
    fun document(frames: List<Bitmap>, seconds: Float): ByteArray? {
        val n = frames.size
        val w = frames[0].width
        val h = frames[0].height
        val box = if (n > 1) movingBox(frames) else null
        val rc = RemoteComposeWriter(w, h, "", API_LEVEL, PROFILE_ANDROIDX, Services)
        if (box == null) {
            if (w.toLong() * h * 4 > PLAYER_PICTURE_BYTES) return null
            rc.drawBitmap(rc.addBitmap(frames[0]), 0f, 0f, w.toFloat(), h.toFloat(), null)
            return rc.encodeToByteArray()
        }
        val bw = box.width()
        val bh = box.height()
        if (w.toLong() * h * 4 + (n + 1L) * bw * bh * 4 > PLAYER_PICTURE_BYTES) return null
        val still = frames[0].copy(Bitmap.Config.ARGB_8888, true).also {
            Canvas(it).drawRect(box, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        }
        rc.drawBitmap(rc.addBitmap(still), 0f, 0f, w.toFloat(), h.toFloat(), null)
        val step = seconds / n
        // Which picture, as a number from 0 to n that climbs by one every [step] seconds of the clock.
        val at = rc.floatExpression(RemoteContext.FLOAT_CONTINUOUS_SEC, seconds, AnimatedFloatExpression.MOD,
            step, AnimatedFloatExpression.DIV)
        val blank = rc.createBitmap(bw, bh)
        // Each cut is packed as it is added, so it is let go at once: 24 of them held together are 15 MB.
        val ids = frames.map { frame ->
            val cut = Bitmap.createBitmap(frame, box.left, box.top, bw, bh)
            rc.addBitmap(cut).also { if (cut !== frame) cut.recycle() }
        }
        rc.drawOnBitmap(blank, 0, 0)
        ids.forEachIndexed { i, id ->
            // How long this picture has been the current one, in pictures; its share from that.
            val since = rc.floatExpression(at, i.toFloat(), AnimatedFloatExpression.SUB, n.toFloat(), AnimatedFloatExpression.ADD,
                n.toFloat(), AnimatedFloatExpression.MOD)
            val share = rc.floatExpression(
                1f, since, AnimatedFloatExpression.SUB, 0f, AnimatedFloatExpression.MAX,
                since, (n - 1).toFloat(), AnimatedFloatExpression.SUB, 0f, AnimatedFloatExpression.MAX,
                AnimatedFloatExpression.ADD)
            rc.rcPaint.setBlendMode(PLUS).setAlpha(share).commit()
            rc.drawBitmap(id, 0f, 0f, bw.toFloat(), bh.toFloat(), null)
        }
        rc.drawOnBitmap(0, 0, 0)
        rc.rcPaint.setBlendMode(OVER).setAlpha(1f).commit()
        rc.drawBitmap(blank, box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat(), null)
        still.recycle()
        return rc.encodeToByteArray()
    }
}
