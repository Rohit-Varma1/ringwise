package com.rohitvarma.ringwise.mobile.widget

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import com.rohitvarma.ringwise.mobile.R
import kotlin.math.pow
import kotlin.math.roundToInt

/** Decorative pixels only; clock, live countdown and occurrence controls remain native views. */
internal object WidgetAtmosphere {
    // Twenty Pixel-sized backdrops plus countdown tiles remain below the host bitmap limit.
    const val SCALE = 0.65f

    /** Signal Tiles' row of progress tiles, and how tall each is in dp. */
    private const val SIGNAL_TILES = 12
    private const val SIGNAL_TILE_DP = 7f

    fun supports(design: UpNextDesign): Boolean = when (design) {
        UpNextDesign.HALO_GLASS, UpNextDesign.COLOR_TIDE, UpNextDesign.SIGNAL_TILES,
        UpNextDesign.ECLIPSE, UpNextDesign.SILK_CURRENT -> true
        else -> false
    }

    private data class TextureKey(val resource: Int, val color: Int)
    private val textures = object : LruCache<TextureKey, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: TextureKey, value: Bitmap) = value.allocationByteCount
    }

    /** Grayscale masters supply material detail; the selected live urgency colour supplies hue.
     * Bright speculars approach white instead of being flattened by a solid colour filter.
     * Black becomes transparent, allowing the common smoked-glass surface to show through. */
    @Synchronized private fun texture(resources: Resources, resource: Int, color: Int): Bitmap {
        val key = TextureKey(resource, color)
        textures.get(key)?.let { return it }
        val source = requireNotNull(BitmapFactory.decodeResource(resources, resource,
            BitmapFactory.Options().apply { inScaled = false }))
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val ramp = IntArray(256) { value ->
            val luminance = value / 255f
            val highlight = ((luminance - 0.65f) / 0.35f).coerceIn(0f, 1f).pow(2f) * 0.88f
            alpha(WidgetArt.shade(color, highlight), luminance.pow(0.78f))
        }
        for (i in pixels.indices) pixels[i] = ramp[Color.red(pixels[i])]
        val result = Bitmap.createBitmap(pixels, source.width, source.height, Bitmap.Config.ARGB_8888)
        source.recycle()
        textures.put(key, result)
        return result
    }

    private fun alpha(c: Int, a: Float) = (c and 0xFFFFFF) or
        ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    fun render(
        resources: Resources, design: UpNextDesign, widthDp: Float, heightDp: Float,
        scale: Float, radiusDp: Float, color: Int, progress: Float, strength: Float,
        heroTop: Float, heroHeight: Float, countdownHeight: Float,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap((widthDp * scale).roundToInt().coerceAtLeast(1),
            (heightDp * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.clipPath(Path().apply {
            addRoundRect(RectF(0f, 0f, widthDp, heightDp), radiusDp, radiusDp, Path.Direction.CW)
        })
        val art = Painter(canvas, widthDp, heightDp, color, progress.coerceIn(0f, 1f),
            strength.coerceIn(0f, 1f))
        art.glass()
        val middle = heroTop + (heroHeight + countdownHeight) / 2f
        when (design) {
            UpNextDesign.HALO_GLASS -> {
                val r = minOf(widthDp * 0.44f, (heightDp - 76f) * 0.5f).coerceAtLeast(20f)
                art.halo(r, middle.coerceIn(32f + r, maxOf(32f + r, heightDp - 44f - r)))
            }
            UpNextDesign.COLOR_TIDE -> art.tide(texture(resources, R.drawable.widget_tide_luminance, color))
            UpNextDesign.SIGNAL_TILES -> art.signal(heroTop + heroHeight + countdownHeight / 2f, countdownHeight)
            UpNextDesign.ECLIPSE -> {
                val r = minOf(widthDp * 0.41f, (heightDp - 76f) * 0.5f).coerceAtLeast(20f)
                val cy = middle.coerceIn(32f + r, maxOf(32f + r, heightDp - 44f - r))
                art.eclipse(texture(resources, R.drawable.widget_eclipse_luminance, color), r, cy)
            }
            UpNextDesign.SILK_CURRENT -> art.silk(texture(resources, R.drawable.widget_silk_luminance, color), middle)
            else -> Unit
        }
        art.floor()
        art.rim(radiusDp, design == UpNextDesign.HALO_GLASS)
        return bitmap
    }

    fun signalTile(width: Int, height: Int, color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = height * 0.34f
        val bounds = RectF(0.5f, 0.5f, width - 0.5f, height - 0.5f)
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(WidgetArt.shade(color, 0.16f), color, WidgetArt.shade(color, -0.14f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(0xAAFFFFFF.toInt(), alpha(color, 0.1f)), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        return bitmap
    }

    private class Painter(
        val canvas: Canvas, val w: Float, val h: Float, val color: Int,
        val progress: Float, val strength: Float,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // Distance changes hue and shape, never turns the far-away design into a faint outline.
        val light = strength * (0.88f + 0.12f * progress)
        fun fill() { paint.style = Paint.Style.FILL; paint.shader = null; paint.color = Color.WHITE }
        fun glow(x: Float, y: Float, radius: Float, amount: Float, c: Int = color) {
            fill()
            paint.shader = RadialGradient(x, y, radius.coerceAtLeast(1f),
                intArrayOf(alpha(c, amount), alpha(c, amount * 0.5f), alpha(c, 0f)),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, radius, paint)
            paint.shader = null
        }
        fun glass() {
            fill()
            paint.shader = LinearGradient(0f, 0f, w, h,
                intArrayOf(0xED142028.toInt(), 0xF702070A.toInt(), 0xF2071017.toInt()),
                null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
            glow(w * 0.28f, -h * 0.2f, w * 0.95f, 0.07f, Color.WHITE)
        }
        fun floor() {
            fill()
            paint.shader = LinearGradient(0f, h - 52f, 0f, h,
                intArrayOf(0x00070D14, 0xD9070D14.toInt()), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, h - 52f, w, h, paint)
            paint.shader = null
        }
        fun rim(radius: Float, halo: Boolean) {
            val bounds = RectF(1.2f, 1.2f, w - 1.2f, h - 1.2f)
            paint.style = Paint.Style.STROKE
            for (i in 5 downTo 1) {
                paint.shader = null
                paint.strokeWidth = i * 1.5f
                paint.color = alpha(color, light * (if (halo) 0.065f else 0.027f))
                canvas.drawRoundRect(bounds, radius, radius, paint)
            }
            paint.color = Color.WHITE
            paint.strokeWidth = 0.75f
            paint.shader = LinearGradient(0f, 0f, w * 0.7f, h,
                intArrayOf(alpha(WidgetArt.shade(color, 0.85f), 0.95f), alpha(color, 0.14f),
                    alpha(WidgetArt.shade(color, 0.4f), 0.72f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(bounds, radius, radius, paint)
            fill()
        }
        /** Dark space behind the clock, so white digits read over the artwork. */
        fun shade(x: Float, y: Float, radius: Float, amount: Float) = glow(x, y, radius, amount, 0xFF05080C.toInt())
        fun halo(r: Float, cy: Float) {
            // Frosted colour in the glass, then the halo itself: a ring of light round the clock,
            // white at its core, with dark space inside it for the digits.
            glow(w * 0.06f, h * 0.39f, w * 0.75f, light * 0.5f)
            glow(w * 0.94f, h * 0.2f, w * 0.75f, light * 0.4f)
            val cx = w / 2f
            val reach = r * 1.3f
            fill()
            paint.shader = RadialGradient(cx, cy, reach, intArrayOf(0xE605080C.toInt(), 0xCC05080C.toInt(),
                alpha(color, light * 0.55f), alpha(WidgetArt.shade(color, 0.8f), light), alpha(color, light * 0.6f),
                alpha(color, light * 0.16f), alpha(color, 0f)),
                floatArrayOf(0f, 0.6f, 0.72f, 0.77f, 0.82f, 0.92f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, reach, paint)
            paint.shader = null
            // The ring is brightest along the arc the alarm has travelled.
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 2.2f
            paint.color = alpha(WidgetArt.shade(color, 0.9f), light)
            canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * (0.08f + 0.92f * progress), false, paint)
            fill()
        }
        fun tide(texture: Bitmap) {
            // The water stands higher as the alarm gets close, and has depth under its surface.
            val rise = h * (0.16f - 0.2f * progress)
            val bounds = RectF(0f, rise, w, h + rise)
            fill()
            paint.shader = LinearGradient(0f, bounds.top + h * 0.44f, 0f, h, intArrayOf(alpha(color, 0f),
                alpha(color, light * 0.3f), alpha(WidgetArt.shade(color, -0.45f), light * 0.55f)), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, bounds.top + h * 0.44f, w, h, paint)
            paint.shader = null
            drawTexture(texture, bounds, light * 1.2f)
        }
        fun signal(y: Float, countdownHeight: Float) {
            glow(w * 0.5f, y, w * 0.65f, light * 0.35f)
            glow(w * 0.82f, h * 0.15f, w * 0.5f, light * 0.12f)
            // A row of tiles under the countdown: one more lights up for each step toward the alarm.
            val top = y + countdownHeight / 2f + 9f
            if (top + SIGNAL_TILE_DP > h - 46f) return
            val gap = 3f
            val each = (w - 28f - gap * (SIGNAL_TILES - 1)) / SIGNAL_TILES
            val lit = (progress * SIGNAL_TILES).roundToInt().coerceIn(1, SIGNAL_TILES)
            for (index in 0 until SIGNAL_TILES) {
                val left = 14f + index * (each + gap)
                val tile = RectF(left, top, left + each, top + SIGNAL_TILE_DP)
                fill()
                if (index < lit) {
                    glow(tile.centerX(), tile.centerY(), each * 0.9f, light * 0.4f)
                    fill()
                    paint.shader = LinearGradient(0f, tile.top, 0f, tile.bottom, WidgetArt.shade(color, 0.45f),
                        color or (0xFF shl 24), Shader.TileMode.CLAMP)
                } else {
                    paint.color = 0x24FFFFFF
                }
                canvas.drawRoundRect(tile, 2.6f, 2.6f, paint)
                paint.shader = null
            }
        }
        fun drawTexture(texture: Bitmap, bounds: RectF, amount: Float = 1f) {
            fill()
            paint.alpha = (255 * amount.coerceIn(0f, 1f)).roundToInt()
            canvas.drawBitmap(texture, null, bounds, paint)
            paint.alpha = 255
        }
        fun eclipse(texture: Bitmap, r: Float, cy: Float) {
            glow(w / 2f, cy, r * 1.55f, light * 0.55f)
            fill()
            paint.color = 0xFF020609.toInt()
            canvas.drawCircle(w / 2f, cy, r, paint)
            val size = r * 2f / 0.65f
            drawTexture(texture, RectF((w - size) / 2f, cy - size / 2f,
                (w + size) / 2f, cy + size / 2f), (light * 1.2f).coerceAtMost(1f))
            // The corona reaches the name; a little shade keeps the name readable.
            fill()
            paint.shader = LinearGradient(0f, 0f, 0f, 38f, 0xB305080C.toInt(), 0x0005080C, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, 38f, paint)
            paint.shader = null
        }
        fun silk(texture: Bitmap, middle: Float) {
            glow(w * 0.1f, h * 0.35f, w * 0.55f, light * 0.3f)
            glow(w * 0.94f, h * 0.63f, w * 0.55f, light * 0.3f)
            drawTexture(texture, RectF(-5f, 22f, w + 5f, h - 29f), light * 1.15f)
            shade(w * 0.4f, middle, w * 0.56f, 0.78f)
        }
    }
}
