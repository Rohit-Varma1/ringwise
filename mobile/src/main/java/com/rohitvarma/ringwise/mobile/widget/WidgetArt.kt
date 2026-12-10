package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import kotlin.math.roundToInt

/**
 * The drawn parts of Up Next's art designs (Aurora, Tide, Ticket, Poster, Neon, Split-flap,
 * Cascade, Fuse, Block, Capsule, Chrome, Rim light;
 * [WidgetScenes] draws the ones with a scene). The page is
 * still the card in another layout (widget_upnext_art), so its
 * buttons and taps behave as everywhere else; this only paints what views can't.
 *
 * A widget sends every page's bitmaps in one update and Android caps their total size, so:
 *  - backdrops (glow, water, tint) are soft and drawn at [BACKDROP_SCALE] of the widget's size;
 *  - sharp ink (digits, tubes, flaps) is drawn only over the time's own box, as one-byte-a-pixel
 *    alpha masks the page then colours ([Ink]). Chrome and Rim light need more colours than
 *    two masks give, so their ink is one picture in full colour, drawn a little under full size.
 */
internal object WidgetArt {
    /** Ticket's tear-off stub, which holds the buttons, and the notch cut where it joins. */
    const val STUB_DP = 54f
    const val NOTCH_DP = 8f

    const val BACKDROP_SCALE = 0.34f

    /** A skipped alarm's art goes grey. */
    const val SKIPPED_ARGB = 0xFF8A909C.toInt()

    /**
     * Two alpha masks over the same box, [first] on top; the page tints each with its own colour.
     * The drawing sits at the bottom of the box and is [used] pixels tall: a time as wide as the
     * box may not need its whole height, so the page first asks at one pixel a dp how tall the
     * drawing comes out, then gives the box that height.
     */
    class Ink(val first: Bitmap, val second: Bitmap, val used: Float)

    /** 0 when the alarm is [hours] or more away, 1 when it is due. */
    fun progress(minutesUntil: Long, hours: Int): Float =
        (1f - minutesUntil / (hours.coerceIn(1, 12) * 60f)).coerceIn(0f, 1f)

    /** Cascade's rows fade by [strength]: the first to about two thirds, the second to a third. */
    fun cascadeAlpha(row: Int, strength: Float): Float =
        (1f - strength.coerceIn(0f, 1f) * (if (row == 0) 0.63f else 1.07f)).coerceIn(0.2f, 1f)

    private fun argb(width: Int, height: Int) =
        Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)

    private fun mask(width: Int, height: Int) =
        Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ALPHA_8)

    private fun withAlpha(color: Int, alpha: Float) =
        (color and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    private fun shiftHue(color: Int, degrees: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + degrees + 360f) % 360f
        return Color.HSVToColor(hsv)
    }

    /** [color] moved [amount] of the way to white (positive) or black (negative). */
    fun shade(color: Int, amount: Float): Int {
        val target = if (amount >= 0f) 255 else 0
        val share = kotlin.math.abs(amount).coerceIn(0f, 1f)
        fun channel(shift: Int) = (((color shr shift) and 255) * (1 - share) + target * share).roundToInt()
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /**
     * What [color] looks like at [alpha] over the widget's dark glass, for choosing text that
     * shows on it: a see-through amber is a dark brown there, and wants white text, not dark.
     */
    fun overGlass(color: Int, alpha: Float): Int {
        val share = alpha.coerceIn(0f, 1f)
        fun channel(shift: Int) = (((color shr shift) and 255) * share + ((GLASS_ARGB shr shift) and 255) * (1 - share))
            .roundToInt()
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** The smoked glass a see-through colour sits on, near enough for picking text. */
    private const val GLASS_ARGB = 0xFF10131A.toInt()

    private fun clipToGlass(canvas: Canvas, width: Int, height: Int, radius: Float) {
        canvas.clipPath(Path().apply {
            addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radius, radius, Path.Direction.CW)
        })
    }

    /**
     * Aurora: light rising from the bottom of the glass in [color], brighter and taller as
     * [progress] nears 1.
     */
    fun aurora(width: Int, height: Int, radius: Float, color: Int, strength: Float, progress: Float): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val intensity = strength.coerceIn(0f, 1f) * (0.5f + 0.5f * progress)
        val reach = 0.82f + 0.3f * progress
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun blob(cx: Float, cy: Float, r: Float, argb: Int, alpha: Float) {
            paint.shader = RadialGradient(cx, cy, r,
                intArrayOf(withAlpha(argb, alpha), withAlpha(argb, alpha * 0.55f), withAlpha(argb, 0f)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, paint)
        }
        val w = width.toFloat()
        val h = height.toFloat()
        blob(w * 0.26f, h * 1.04f, w * 0.64f * reach, color, intensity)
        blob(w * 0.8f, h * 1.1f, w * 0.6f * reach, shiftHue(color, -24f), 0.9f * intensity)
        blob(w * 0.55f, h * 0.98f, w * 0.3f * reach, shade(color, 0.5f), 0.5f * intensity)
        return bitmap
    }

    /** Tide: water in [color] filling the glass to [level] of its height, with a wave on top. */
    fun tide(width: Int, height: Int, radius: Float, color: Int, strength: Float, level: Float): Bitmap {
        val bitmap = argb(width, height)
        if (level <= 0.01f) return bitmap
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val w = width.toFloat()
        val h = height.toFloat()
        // A full tide still leaves the top of the glass clear.
        val top = h * (1f - level.coerceIn(0f, 1f) * 0.9f)
        val swell = h * 0.03f
        fun wave(y: Float, flip: Float) = Path().apply {
            moveTo(0f, y)
            cubicTo(w * 0.17f, y - swell * flip, w * 0.3f, y + swell * flip, w * 0.5f, y)
            cubicTo(w * 0.7f, y - swell * flip, w * 0.84f, y + swell * flip, w, y)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        val depth = strength.coerceIn(0f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = withAlpha(color, 0.3f * depth)
        canvas.drawPath(wave(top - swell * 1.6f, -1f), paint)
        paint.shader = LinearGradient(0f, top, 0f, h, withAlpha(color, depth),
            withAlpha(shade(color, -0.35f), depth * 0.9f), Shader.TileMode.CLAMP)
        canvas.drawPath(wave(top, 1f), paint)
        return bitmap
    }

    /** A flat wash of [color] over the glass, for Ticket's tint. */
    fun wash(width: Int, height: Int, radius: Float, color: Int, alpha: Float): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        canvas.drawColor(withAlpha(color, alpha))
        return bitmap
    }

    /**
     * Fuse: a cord from the left to a ring at the right, a spark [progress] of the way along it,
     * ash behind the spark and lit cord ahead of it. Without a [spark] (skipped, done) only the
     * cord shows.
     */
    fun fuse(width: Int, height: Int, density: Float, color: Int, progress: Float, spark: Boolean): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        val y = height / 2f
        // Room for the spark's glow at the start of the cord.
        val start = 12f * density
        val ringRadius = 4.4f * density
        val end = width - ringRadius * 2f - 3f * density
        val at = start + (end - start) * progress.coerceIn(0f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        if (at - start > 6f * density) {
            paint.color = 0x47FFFFFF
            paint.strokeWidth = 1.8f * density
            paint.pathEffect = DashPathEffect(floatArrayOf(0.1f, 5f * density), 0f)
            canvas.drawLine(start, y, at - 5f * density, y, paint)
            paint.pathEffect = null
        }
        paint.color = color or (0xFF shl 24)
        paint.strokeWidth = 2.2f * density
        val cordStart = if (spark) at + 4f * density else start
        if (end - cordStart > 0f) canvas.drawLine(cordStart, y, end, y, paint)
        paint.strokeWidth = 1.7f * density
        canvas.drawCircle(end + ringRadius + 1.5f * density, y, ringRadius, paint)
        if (!spark) return bitmap

        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        val glowRadius = minOf(height / 2f, 12f * density)
        val bright = shade(color, 0.45f)
        glow.shader = RadialGradient(at, y, glowRadius,
            intArrayOf(bright, withAlpha(color, 0.7f), withAlpha(color, 0f)), floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP)
        canvas.drawCircle(at, y, glowRadius, glow)
        glow.shader = null
        glow.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(at, y, 2.4f * density, glow)
        paint.color = bright
        paint.strokeWidth = 1.1f * density
        val d = density
        canvas.drawLine(at - 5f * d, y - 6f * d, at - 7.5f * d, y - 9.5f * d, paint)
        canvas.drawLine(at + 1f * d, y - 7.5f * d, at + 1.6f * d, y - 11f * d, paint)
        canvas.drawLine(at - 6f * d, y + 5f * d, at - 9.5f * d, y + 7.5f * d, paint)
        return bitmap
    }

    /** Ticket's perforation: a dashed line down the join between the ticket and its stub. */
    fun perforation(height: Int, density: Float): Bitmap {
        val width = (2f * density).roundToInt().coerceAtLeast(1)
        val bitmap = argb(width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
            color = 0x40FFFFFF
            pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
        }
        val inset = (NOTCH_DP + 4f) * density
        Canvas(bitmap).drawLine(width / 2f, inset, width / 2f, height - inset, paint)
        return bitmap
    }

    /** Whether this widget shows Ticket with its notches, and so needs them cut from its glass. */
    fun ticketNotched(config: WidgetConfiguration, layout: WidgetCollectionLayout?, fontScale: Float): Boolean =
        layout != null && layout.upNextPages && config.upNextDesign == UpNextDesign.TICKET &&
            config.navigationMode == WidgetNavigationMode.TAP_FLIP && config.artStyle().flag &&
            fits(layout.widthDp, layout.viewportHeightDp, fontScale)

    /**
     * The art designs need room for the time, its caption, the buttons and the delay grid. Only the
     * name and the caption grow with the text size; the time fits itself to what is left.
     */
    fun fits(widthDp: Float, viewportDp: Float, fontScale: Float): Boolean =
        widthDp >= MIN_WIDTH_DP && viewportDp >= FIXED_HEIGHT_DP + TEXT_HEIGHT_DP * fontScale.coerceIn(0.85f, 2.2f)

    private const val MIN_WIDTH_DP = 176f
    private const val FIXED_HEIGHT_DP = 136f
    private const val TEXT_HEIGHT_DP = 28f

    /** Cuts Ticket's two notches out of the widget's [glass], where the stub joins. */
    fun notch(glass: Bitmap, density: Float): Bitmap {
        val bitmap = if (glass.isMutable) glass else glass.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(bitmap)
        val x = bitmap.width - STUB_DP * density
        val radius = NOTCH_DP * density
        val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
            color = 0x33FFFFFF
        }
        for (y in floatArrayOf(0f, bitmap.height.toFloat())) {
            canvas.drawCircle(x, y, radius, cut)
            canvas.drawCircle(x, y, radius + density / 2f, edge)
        }
        // The edge's half outside the glass would float on the wallpaper.
        canvas.drawRect(x - radius * 2, -radius, x + radius * 2, 0f, cut)
        return bitmap
    }

    private fun weighted(face: Typeface?, weight: Int): Typeface = when {
        face == null -> Typeface.create(Typeface.DEFAULT, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> Typeface.create(face, weight, false)
        else -> face
    }

    /** The size at which [text]'s digits are [height] tall and no wider than [width]. */
    private fun fitText(paint: Paint, text: String, width: Float, height: Float): Float {
        paint.textSize = 100f
        val bounds = Rect()
        paint.getTextBounds("0", 0, 1, bounds)
        val byHeight = height / bounds.height().coerceAtLeast(1) * 100f
        val byWidth = width / paint.measureText(text).coerceAtLeast(1f) * 100f
        return minOf(byHeight, byWidth)
    }

    /** How tall [paint]'s digits are at its current size. */
    private fun digitHeight(paint: Paint): Float {
        val size = paint.textSize
        paint.textSize = 100f
        val bounds = Rect()
        paint.getTextBounds("0", 0, 1, bounds)
        paint.textSize = size
        return bounds.height() * size / 100f
    }

    private fun leftBearing(paint: Paint, text: String): Int =
        Rect().also { paint.getTextBounds(text, 0, 1, it) }.left

    /**
     * Poster: [time] as tall as the box allows, digits in the first mask and the colon in the
     * second, with [amPm] small beside it.
     */
    fun poster(width: Int, height: Int, density: Float, time: String, amPm: String?, condensed: Boolean,
        clockFace: Typeface?): Ink {
        val digits = mask(width, height)
        val colon = mask(width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = if (condensed) Typeface.create("sans-serif-condensed", Typeface.BOLD) else weighted(clockFace, 700)
            if (condensed) letterSpacing = -0.01f
            color = 0xFF000000.toInt()
        }
        val small = Paint(paint).apply { letterSpacing = 0.04f }
        small.textSize = (height * 0.17f).coerceIn(9f * density, 15f * density)
        val amPmWidth = if (amPm != null) small.measureText(amPm) + 4f * density else 0f
        paint.textSize = fitText(paint, time, width - amPmWidth, height - 2f * density)
        val baseline = height - density
        var x = -leftBearing(paint, time).toFloat()
        val digitCanvas = Canvas(digits)
        val colonCanvas = Canvas(colon)
        for (char in time) {
            val text = char.toString()
            (if (char.isDigit()) digitCanvas else colonCanvas).drawText(text, x, baseline, paint)
            x += paint.measureText(text)
        }
        if (amPm != null) digitCanvas.drawText(amPm, x + 4f * density, baseline, small)
        return Ink(digits, colon, digitHeight(paint) + 2f * density)
    }

    /**
     * Neon: [time] as the outline of a glass tube. The first mask is the tube, the second its glow
     * at [strength].
     */
    fun neon(width: Int, height: Int, density: Float, time: String, amPm: String?, strength: Float,
        clockFace: Typeface?): Ink {
        val tube = mask(width, height)
        val glow = mask(width, height)
        val pad = 8f * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = weighted(clockFace, 500)
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 1.7f * density
            color = 0xFF000000.toInt()
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = weighted(clockFace, 500)
            textSize = (height * 0.17f).coerceIn(9f * density, 14f * density)
            color = 0xFF000000.toInt()
        }
        val amPmWidth = if (amPm != null) small.measureText(amPm) + 5f * density else 0f
        paint.textSize = fitText(paint, time, width - pad * 2 - amPmWidth, height - pad * 2)
        val baseline = height - pad
        val x = pad - leftBearing(paint, time)
        Canvas(tube).apply {
            drawText(time, x, baseline, paint)
            if (amPm != null) drawText(amPm, x + paint.measureText(time) + 5f * density, baseline, small)
        }
        val amount = strength.coerceIn(0f, 1f)
        if (amount > 0f) Canvas(glow).apply {
            paint.strokeWidth = 3.4f * density
            paint.alpha = (255 * amount * 0.75f).roundToInt()
            paint.maskFilter = BlurMaskFilter(7f * density, BlurMaskFilter.Blur.NORMAL)
            drawText(time, x, baseline, paint)
            paint.strokeWidth = 2.6f * density
            paint.alpha = (255 * amount).roundToInt()
            paint.maskFilter = BlurMaskFilter(2.6f * density, BlurMaskFilter.Blur.NORMAL)
            drawText(time, x, baseline, paint)
        }
        return Ink(tube, glow, digitHeight(paint) + pad * 2)
    }

    /**
     * Split-flap: the digits of [time] in the first mask, a flap behind each in the second, and a
     * seam across the middle of both.
     */
    fun flap(width: Int, height: Int, density: Float, time: String, amPm: String?): Ink {
        val flaps = mask(width, height)
        val digits = mask(width, height)
        val gap = 4f * density
        fun total(tile: Float) = time.sumOf { ((if (it.isDigit()) tile * DIGIT_FLAP else tile * COLON_FLAP) + gap).toDouble() }
            .toFloat() - gap + if (amPm != null) gap + tile * AM_PM_FLAP else 0f
        var tile = height - 2f * density
        if (total(tile) > width) tile *= (width - gap * time.length) / (total(tile) - gap * time.length)
        val top = height - tile - density
        val mid = top + tile / 2f
        val flapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = tile * 0.74f
            color = 0xFF000000.toInt()
        }
        val flapCanvas = Canvas(flaps)
        val digitCanvas = Canvas(digits)
        val corner = 5f * density
        var x = 0f
        for (char in time) {
            if (char.isDigit()) {
                val w = tile * DIGIT_FLAP
                flapCanvas.drawRoundRect(RectF(x, top, x + w, top + tile), corner, corner, flapPaint)
                val metrics = textPaint.fontMetrics
                digitCanvas.drawText(char.toString(), x + w / 2f, mid - (metrics.ascent + metrics.descent) / 2f, textPaint)
                x += w + gap
            } else {
                val w = tile * COLON_FLAP
                val dot = tile * 0.055f
                digitCanvas.drawCircle(x + w / 2f, mid - tile * 0.17f, dot, textPaint)
                digitCanvas.drawCircle(x + w / 2f, mid + tile * 0.17f, dot, textPaint)
                x += w + gap
            }
        }
        val timeEnd = x - gap
        if (amPm != null) {
            val w = tile * AM_PM_FLAP
            val h = tile * 0.42f
            flapCanvas.drawRoundRect(RectF(x, top + tile - h, x + w, top + tile), corner * 0.8f, corner * 0.8f, flapPaint)
            textPaint.textSize = h * 0.56f
            val metrics = textPaint.fontMetrics
            digitCanvas.drawText(amPm, x + w / 2f, top + tile - h / 2f - (metrics.ascent + metrics.descent) / 2f, textPaint)
        }
        val seam = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            strokeWidth = (1.2f * density).coerceAtLeast(1f)
        }
        flapCanvas.drawLine(0f, mid, timeEnd, mid, seam)
        digitCanvas.drawLine(0f, mid, timeEnd, mid, seam)
        return Ink(digits, flaps, tile + 2f * density)
    }

    /** [time] laid out for a design that draws it itself: where it starts and its small AM/PM. */
    private class Laid(val paint: Paint, val small: Paint, val x: Float, val baseline: Float, val digits: Float)

    /**
     * Fits [time] in bold into the box less [pad] on every side (room for a glow), with [amPm]
     * small beside it; centred, or from the left edge.
     */
    private fun layTime(width: Int, height: Int, density: Float, pad: Float, time: String, amPm: String?,
        centred: Boolean, clockFace: Typeface?): Laid {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = weighted(clockFace, 700)
            letterSpacing = -0.03f
            color = 0xFF000000.toInt()
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = weighted(clockFace, 500)
            textSize = (height * 0.15f).coerceIn(9f * density, 14f * density)
            color = 0xFF000000.toInt()
        }
        val amPmWidth = if (amPm != null) small.measureText(amPm) + 4f * density else 0f
        paint.textSize = fitText(paint, time, width - pad * 2 - amPmWidth, height - pad * 2)
        val total = paint.measureText(time) + amPmWidth
        val start = if (centred) (width - total) / 2f else pad
        return Laid(paint, small, start - leftBearing(paint, time), height - pad, digitHeight(paint))
    }

    private fun Canvas.drawAmPm(laid: Laid, time: String, amPm: String?, density: Float) {
        if (amPm != null) drawText(amPm, laid.x + laid.paint.measureText(time) + 4f * density, laid.baseline, laid.small)
    }

    /**
     * Block: [time] cut in two at [edge] pixels from the box's left. The first mask is the part
     * over the colour, the second the part past it, so each can take the other side's colour.
     */
    fun block(width: Int, height: Int, density: Float, time: String, amPm: String?, edge: Float,
        clockFace: Typeface?): Ink {
        val over = mask(width, height)
        val past = mask(width, height)
        val laid = layTime(width, height, density, density, time, amPm, centred = false, clockFace)
        fun draw(bitmap: Bitmap, from: Float, to: Float) = Canvas(bitmap).apply {
            clipRect(from, 0f, to, height.toFloat())
            drawText(time, laid.x, laid.baseline, laid.paint)
            drawAmPm(laid, time, amPm, density)
        }
        val cut = edge.coerceIn(0f, width.toFloat())
        draw(over, 0f, cut)
        draw(past, cut, width.toFloat())
        return Ink(over, past, laid.digits + 2f * density)
    }

    /**
     * Block's colour: a slab of [color] over the glass up to [fraction] of its width, lit from the
     * top left, with a sheen across it, a bright edge where it ends and the shadow it throws on
     * the glass past that edge. [unit] is the pixels in a dp.
     */
    fun blockSlab(width: Int, height: Int, radius: Float, unit: Float, fraction: Float, color: Int): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val w = width.toFloat()
        val h = height.toFloat()
        val edge = w * fraction.coerceIn(0f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (edge < w - unit) {
            paint.shader = LinearGradient(edge, 0f, edge + 14f * unit, 0f, 0x8C000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
            canvas.drawRect(edge, 0f, edge + 14f * unit, h, paint)
        }
        paint.shader = LinearGradient(0f, 0f, edge * 0.8f, h, intArrayOf(shade(color, 0.24f), color or (0xFF shl 24),
            shade(color, -0.2f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, edge, h, paint)
        canvas.save()
        canvas.clipRect(0f, 0f, edge, h)
        // The sheen: a band of light leaning across the slab, soft at both sides.
        val lean = h * 0.45f
        val start = edge * 0.18f
        val span = edge * 0.34f
        paint.shader = LinearGradient(start, 0f, start + span, 0f, intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), null,
            Shader.TileMode.CLAMP)
        canvas.skew(-lean / h, 0f)
        canvas.drawRect(start, 0f, start + span + lean, h, paint)
        canvas.restore()
        paint.shader = LinearGradient(0f, 0f, 0f, 3f * unit, 0x59FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, edge, 3f * unit, paint)
        paint.shader = LinearGradient(0f, h - 16f * unit, 0f, h, 0x00000000, 0x33000000, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h - 16f * unit, edge, h, paint)
        if (edge < w - unit) {
            paint.shader = null
            paint.color = shade(color, 0.6f)
            canvas.drawRect(edge - 1.3f * unit, 0f, edge, h, paint)
        }
        return bitmap
    }

    /**
     * A soft oval of light on the glass, [rx] by [ry] of its size round ([cx], [cy]): Chrome's
     * floor glow.
     */
    fun halo(width: Int, height: Int, radius: Float, color: Int, cx: Float, cy: Float, rx: Float, ry: Float,
        alpha: Float): Bitmap {
        val bitmap = argb(width, height)
        if (alpha <= 0.01f) return bitmap
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val r = rx * width
        canvas.translate(cx * width, cy * height)
        canvas.scale(1f, (ry * height) / r.coerceAtLeast(1f))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(0f, 0f, r.coerceAtLeast(1f),
            intArrayOf(withAlpha(shade(color, 0.7f), alpha), withAlpha(color, alpha * 0.9f), withAlpha(color, alpha * 0.4f),
                withAlpha(color, 0f)), floatArrayOf(0f, 0.35f, 0.72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(0f, 0f, r, paint)
        return bitmap
    }

    /** Capsule: how far up its glass the liquid stands at [level], as a share of the height. */
    fun capsuleFill(level: Float): Float = 0.14f + 0.72f * level.coerceIn(0f, 1f)

    /**
     * Capsule's liquid in a capsule [width] by [height]: everything under a gently waved surface.
     * [unit] is the pixels in a dp, so the glass and the time over it draw the same wave.
     */
    fun capsuleLiquid(width: Float, height: Float, unit: Float, level: Float): Path {
        val surface = height * (1f - capsuleFill(level))
        return Path().apply {
            moveTo(0f, height)
            lineTo(0f, surface)
            var x = 0f
            while (x < width) {
                x = minOf(x + 3f * unit, width)
                lineTo(x, surface + 1.8f * unit * kotlin.math.sin(x / (unit * 9f)))
            }
            lineTo(width, height)
            close()
        }
    }

    /**
     * Capsule: [time] centred in the capsule the page draws round this box (it reaches
     * [CAPSULE_OVERHANG_DP] past each side). The first mask is the part under the liquid at
     * [level], the second the part above it, so each takes a colour that shows there.
     */
    fun capsule(width: Int, height: Int, density: Float, time: String, amPm: String?, level: Float,
        clockFace: Typeface?): Ink {
        val under = mask(width, height)
        val above = mask(width, height)
        val layout = CapsuleTime(width.toFloat(), height.toFloat(), density, time, amPm, clockFace)
        val overhang = CAPSULE_OVERHANG_DP * density
        val liquid = capsuleLiquid(width + overhang * 2, height.toFloat(), density, level).apply { offset(-overhang, 0f) }
        Canvas(under).apply {
            clipPath(liquid)
            layout.draw(this)
        }
        Canvas(above).apply {
            layout.draw(this)
            drawPath(liquid, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        }
        return Ink(under, above, layout.digits / CAPSULE_DIGITS)
    }

    /**
     * Where Capsule puts [time] and [amPm] in a [width] by [height] box ([density] pixels a dp):
     * centred, as tall as [CAPSULE_DIGITS] of the box, clear of the capsule's round ends.
     */
    private class CapsuleTime(width: Float, height: Float, private val density: Float, private val time: String,
        private val amPm: String?, clockFace: Typeface?) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = weighted(clockFace, 700)
            letterSpacing = -0.03f
            color = 0xFF000000.toInt()
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = weighted(clockFace, 500)
            textSize = (height * 0.15f).coerceIn(9f * density, 13f * density)
            color = 0xFF000000.toInt()
        }
        val digits: Float
        private val x: Float
        private val baseline: Float

        init {
            // The capsule's round ends take room at each side.
            val side = 20f * density
            val amPmWidth = if (amPm != null) small.measureText(amPm) + 4f * density else 0f
            paint.textSize = fitText(paint, time, width - side * 2 - amPmWidth, height * CAPSULE_DIGITS)
            digits = digitHeight(paint)
            x = (width - paint.measureText(time) - amPmWidth) / 2f - leftBearing(paint, time)
            baseline = (height + digits) / 2f
        }

        fun draw(canvas: Canvas) {
            canvas.drawText(time, x, baseline, paint)
            if (amPm != null) canvas.drawText(amPm, x + paint.measureText(time) + 4f * density, baseline, small)
        }
    }

    /**
     * A Capsule finish's soft shadow under the time ([CapsuleFinish.shadow]), on [canvas] in dp: the
     * time laid out as [capsule] lays it in the box at [box], blurred by [sigma] dp and [dy] dp lower.
     * The drafts' canvas shadow is the fill's opacity times the shadow's, so [color]'s opacity counts
     * twice. Their sharp copy of the time under the digits is left out: it hid under the digits there,
     * but a fraction of a pixel off it showed as a dark outline. Laid out at the digits' own [density].
     */
    fun capsuleShadow(canvas: Canvas, box: RectF, density: Float, time: String, amPm: String?, clockFace: Typeface?,
        color: Int, sigma: Float, dy: Float) {
        val layout = CapsuleTime((box.width() * density).roundToInt().toFloat(),
            (box.height() * density).roundToInt().toFloat(), density, time, amPm, clockFace)
        val alpha = (color ushr 24) / 255f
        val blurred = (color and 0xFFFFFF) or ((alpha * alpha * 255).roundToInt() shl 24)
        canvas.save()
        canvas.translate(box.left, box.top + dy)
        canvas.scale(1f / density, 1f / density)
        // In pixels now, so the blur's radius is too.
        val filter = BlurMaskFilter(((sigma * density - 0.5f) / 0.57735f).coerceAtLeast(0.1f), BlurMaskFilter.Blur.NORMAL)
        for (paint in listOf(layout.paint, layout.small)) {
            paint.color = blurred
            paint.maskFilter = filter
        }
        layout.draw(canvas)
        canvas.restore()
    }

    /** How far Capsule's glass reaches past each side of the time's box. */
    const val CAPSULE_OVERHANG_DP = 4f

    /** The digits' share of the capsule's height. */
    private const val CAPSULE_DIGITS = 0.54f

    /**
     * Fill column: a glass column at [rail] that fills from the bottom with [color] up to [level]
     * of its height, with ticks at [marks] (shares of the height from the top) where the
     * closeness colour changes.
     */
    fun fillColumn(width: Int, height: Int, radius: Float, unit: Float, rail: RectF, color: Int, level: Float,
        marks: List<Float>, strength: Float): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val corner = rail.width() / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0x0FFFFFFF
        canvas.drawRoundRect(rail, corner, corner, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * unit
        paint.color = 0x26FFFFFF
        canvas.drawRoundRect(rail, corner, corner, paint)
        paint.style = Paint.Style.FILL
        val inner = RectF(rail.left + 3f * unit, rail.top + 3f * unit, rail.right - 3f * unit, rail.bottom - 3f * unit)
        val innerCorner = inner.width() / 2f
        val top = inner.bottom - inner.height() * level.coerceIn(0.06f, 1f)
        val amount = strength.coerceIn(0.2f, 1f)
        paint.color = withAlpha(color, 0.55f * amount)
        paint.maskFilter = BlurMaskFilter(9f * unit, BlurMaskFilter.Blur.NORMAL)
        canvas.drawRect(inner.left, top, inner.right, inner.bottom, paint)
        paint.maskFilter = null
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(inner, innerCorner, innerCorner, Path.Direction.CW) })
        paint.shader = LinearGradient(0f, top, 0f, inner.bottom, intArrayOf(shade(color, 0.5f), color or (0xFF shl 24),
            shade(color, -0.35f)), floatArrayOf(0f, 0.2f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(inner.left, top, inner.right, inner.bottom, paint)
        paint.shader = null
        paint.color = 0x80FFFFFF.toInt()
        canvas.drawRect(inner.left, top, inner.right, top + 1.5f * unit, paint)
        paint.color = 0x40FFFFFF
        canvas.drawRect(inner.left + inner.width() * 0.22f, top + 6f * unit, inner.left + inner.width() * 0.22f + 3f * unit,
            (inner.bottom - 8f * unit).coerceAtLeast(top + 6f * unit), paint)
        canvas.restore()
        paint.color = 0x73FFFFFF
        for (mark in marks) {
            val y = inner.top + inner.height() * mark.coerceIn(0f, 1f)
            canvas.drawRect(rail.right + 3f * unit, y - 0.6f * unit, rail.right + 9f * unit, y + 0.6f * unit, paint)
        }
        return bitmap
    }

    /**
     * Colour tiles: the big tile at [big] in [color], and a smaller tile for each later alarm,
     * each in its own colour. [fillAlpha] is the see-through setting.
     */
    fun colourTiles(width: Int, height: Int, radius: Float, unit: Float, big: RectF, color: Int,
        tiles: List<Pair<RectF, Int>>, glow: Float, fillAlpha: Float): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val corner = 16f * unit
        if (glow > 0.01f) {
            paint.color = withAlpha(color, glow.coerceIn(0f, 1f) * fillAlpha)
            paint.maskFilter = BlurMaskFilter(10f * unit, BlurMaskFilter.Blur.NORMAL)
            canvas.drawRoundRect(big, corner, corner, paint)
            paint.maskFilter = null
        }
        paint.shader = LinearGradient(big.left, big.top, big.right, big.bottom,
            intArrayOf(shade(color, 0.3f), color or (0xFF shl 24), shade(color, -0.25f)), floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP)
        paint.alpha = (255 * fillAlpha).roundToInt()
        canvas.drawRoundRect(big, corner, corner, paint)
        paint.shader = null
        paint.color = withAlpha(0xFFFFFF, 0.2f * fillAlpha)
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(big, corner, corner, Path.Direction.CW) })
        canvas.drawRect(big.left, big.top, big.right, big.top + 1.6f * unit, paint)
        canvas.restore()
        val small = 11f * unit
        for ((rect, tint) in tiles) {
            paint.color = withAlpha(tint, 0.88f * fillAlpha)
            canvas.drawRoundRect(rect, small, small, paint)
            paint.color = withAlpha(0xFFFFFF, 0.16f * fillAlpha)
            canvas.drawRect(rect.left + small, rect.top, rect.right - small, rect.top + 1.2f * unit, paint)
        }
        return bitmap
    }

    /**
     * Battery: a battery at [body] with [cells] cells, of which [lit] glow in [color]: the time
     * left, draining as the alarm comes.
     */
    fun battery(width: Int, height: Int, radius: Float, unit: Float, body: RectF, color: Int, cells: Int, lit: Int,
        strength: Float): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val corner = 9f * unit
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f * unit
        paint.color = 0x66FFFFFF
        canvas.drawRoundRect(body, corner, corner, paint)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(RectF(body.right + 2f * unit, body.centerY() - body.height() * 0.18f, body.right + 6f * unit,
            body.centerY() + body.height() * 0.18f), 2f * unit, 2f * unit, paint)
        val gap = 2.2f * unit
        val pad = 4f * unit
        val count = cells.coerceAtLeast(1)
        val cellWidth = (body.width() - pad * 2 - gap * (count - 1)) / count
        val amount = strength.coerceIn(0.2f, 1f)
        for (i in 0 until count) {
            val left = body.left + pad + i * (cellWidth + gap)
            val cell = RectF(left, body.top + pad, left + cellWidth, body.bottom - pad)
            if (i < lit) {
                paint.color = withAlpha(color, 0.6f * amount)
                paint.maskFilter = BlurMaskFilter(4f * unit, BlurMaskFilter.Blur.NORMAL)
                canvas.drawRoundRect(cell, 3f * unit, 3f * unit, paint)
                paint.maskFilter = null
                paint.shader = LinearGradient(0f, cell.top, 0f, cell.bottom, shade(color, 0.35f), color or (0xFF shl 24),
                    Shader.TileMode.CLAMP)
                canvas.drawRoundRect(cell, 3f * unit, 3f * unit, paint)
                paint.shader = null
            } else {
                paint.color = 0x0FFFFFFF
                canvas.drawRoundRect(cell, 3f * unit, 3f * unit, paint)
            }
        }
        return bitmap
    }

    private fun mix(from: Int, to: Int, share: Float): Int {
        val t = share.coerceIn(0f, 1f)
        fun channel(shift: Int) = (((from shr shift) and 255) * (1 - t) + ((to shr shift) and 255) * t).roundToInt()
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Lines of digits a design paints itself: where each starts, and how tall the digits are. */
    private class Lines(val paint: Paint, val small: Paint, val xs: List<Float>, val baselines: List<Float>,
        val digits: Float, val used: Float)

    /** A four-pointed glint of [radius] at ([cx], [cy]). */
    private fun glint(cx: Float, cy: Float, radius: Float) = Path().apply {
        moveTo(cx - radius, cy)
        quadTo(cx, cy, cx, cy - radius)
        quadTo(cx, cy, cx + radius, cy)
        quadTo(cx, cy, cx, cy + radius)
        quadTo(cx, cy, cx - radius, cy)
        close()
    }

    /** A picture in full colour where a design's ink goes; the page shows it untinted. */
    private fun picture(bitmap: Bitmap, used: Float) = Ink(bitmap, mask(1, 1), used)

    /**
     * Chrome: [time] in polished metal over its reflection in the floor. The metal mirrors a
     * horizon: sky above it, [color] below. The horizon climbs the digits as [level] nears 1,
     * until they are nearly all colour.
     */
    fun chrome(width: Int, height: Int, density: Float, time: String, amPm: String?, color: Int, level: Float,
        clockFace: Typeface?): Ink {
        val bitmap = argb(width, height)
        // Room for the glow round the metal.
        val pad = 9f * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = weighted(clockFace, 700)
            letterSpacing = -0.01f
            this.color = 0xFF000000.toInt()
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = weighted(clockFace, 500)
            textSize = (height * 0.13f).coerceIn(9f * density, 14f * density)
        }
        small.color = shade(color, 0.7f)
        val amPmWidth = if (amPm != null) small.measureText(amPm) + 4f * density else 0f
        paint.textSize = fitText(paint, time, width - pad * 2 - amPmWidth, (height - pad * 2) / (1f + CHROME_FLOOR))
        val digits = digitHeight(paint)
        val floor = digits * CHROME_FLOOR
        val baseline = height - pad - floor
        val top = baseline - digits
        val timeWidth = paint.measureText(time)
        val x = (width - timeWidth - amPmWidth) / 2f - leftBearing(paint, time)
        val horizon = 0.56f - 0.4f * level.coerceIn(0f, 1f)
        val below = 1f - horizon
        val metal = LinearGradient(0f, top, 0f, baseline,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFAEB6E4.toInt(), 0xFF2B2F57.toInt(), 0xFF0A0B1A.toInt(), shade(color, -0.45f),
                color or (0xFF shl 24), shade(color, 0.8f), shade(color, 0.15f)),
            floatArrayOf(0f, horizon * 0.55f, horizon * 0.92f, horizon, horizon + below * 0.08f, horizon + below * 0.55f,
                horizon + below * 0.9f, 1f), Shader.TileMode.CLAMP)
        val canvas = Canvas(bitmap)

        // The floor: a line of the colour, and the digits mirrored in it, fading out.
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 1.5f * density
            shader = LinearGradient(0f, 0f, width.toFloat(), 0f, intArrayOf(withAlpha(color, 0f), withAlpha(shade(color, 0.4f), 0.95f),
                withAlpha(color, 0f)), null, Shader.TileMode.CLAMP)
        }
        canvas.drawLine(0f, baseline + density, width.toFloat(), baseline + density, line)
        val mirror = canvas.saveLayer(0f, baseline + density, width.toFloat(), height.toFloat(), null)
        canvas.save()
        canvas.scale(1f, -1f, 0f, baseline + density)
        paint.shader = metal
        canvas.drawText(time, x, baseline, paint)
        canvas.restore()
        canvas.drawRect(0f, baseline, width.toFloat(), height.toFloat(), Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(0f, baseline, 0f, baseline + floor, 0xB3000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        })
        canvas.restoreToCount(mirror)

        // What lifts the metal off the glass: the colour glowing round it, and a dark line at its edge.
        val lift = Paint(paint).apply {
            shader = null
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
        }
        lift.color = withAlpha(color, 0.75f)
        lift.strokeWidth = 3f * density
        lift.maskFilter = BlurMaskFilter(9f * density, BlurMaskFilter.Blur.NORMAL)
        canvas.drawText(time, x, baseline, lift)
        lift.color = withAlpha(shade(color, 0.5f), 0.7f)
        lift.strokeWidth = 1.5f * density
        lift.maskFilter = BlurMaskFilter(3f * density, BlurMaskFilter.Blur.NORMAL)
        canvas.drawText(time, x, baseline, lift)
        lift.color = 0xFF06070F.toInt()
        lift.strokeWidth = 1.9f * density
        lift.maskFilter = null
        canvas.drawText(time, x, baseline, lift)

        // The metal, with a light edge inside its top and a dark one inside its bottom.
        val body = canvas.saveLayer(null, null)
        canvas.drawText(time, x, baseline, paint)
        val bevel = Paint(paint).apply {
            shader = null
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        }
        fun edge(argb: Int, stroke: Float, soft: Float, dy: Float) {
            bevel.color = argb
            bevel.strokeWidth = stroke * density
            bevel.maskFilter = BlurMaskFilter(soft * density, BlurMaskFilter.Blur.NORMAL)
            canvas.save()
            canvas.translate(0f, dy * density)
            canvas.drawText(time, x, baseline, bevel)
            canvas.restore()
        }
        edge(0xFFFFFFFF.toInt(), 2.2f, 1f, 1.9f)
        edge(0xE6120E3A.toInt(), 3f, 1.6f, -2.4f)
        canvas.restoreToCount(body)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.1f * density
        paint.shader = LinearGradient(0f, top, 0f, baseline, 0xFFFFFFFF.toInt(), 0xE62A2560.toInt(), Shader.TileMode.CLAMP)
        canvas.drawText(time, x, baseline, paint)

        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xFFFFFFFF.toInt() }
        for ((gx, gy, size) in listOf(Triple(x + timeWidth * 0.05f, top + digits * 0.1f, 10f),
            Triple(x + timeWidth * 0.93f, top + digits * 0.24f, 6f))) {
            white.maskFilter = BlurMaskFilter(size * 0.5f * density, BlurMaskFilter.Blur.NORMAL)
            white.alpha = 150
            canvas.drawCircle(gx, gy, size * 0.55f * density, white)
            white.maskFilter = null
            white.alpha = 255
            canvas.drawPath(glint(gx, gy, size * density), white)
        }
        if (amPm != null) canvas.drawText(amPm, x + timeWidth + 4f * density, baseline, small)
        return picture(bitmap, digits + floor + pad * 2)
    }

    /** How much of the digits' height Chrome and Rim light show again in the floor. */
    private const val CHROME_FLOOR = 0.32f

    /**
     * Rim light: [time] as tall dark digits caught between two lights, [cool] from the left and
     * [warm] from the right, standing on a wet floor. The warm light grows and the cool one
     * fades as [level] nears 1.
     */
    fun rimLight(width: Int, height: Int, density: Float, time: String, amPm: String?, cool: Int, warm: Int,
        level: Float, strength: Float, clockFace: Typeface?): Ink {
        val bitmap = argb(width, height)
        // Room for the lights' wash, so it fades out before the picture's edge.
        val pad = 15f * density
        val side = 18f * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            color = 0xFF000000.toInt()
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = weighted(clockFace, 500)
            textSize = (height * 0.13f).coerceIn(9f * density, 14f * density)
            color = 0xB3FFFFFF.toInt()
        }
        val amPmWidth = if (amPm != null) small.measureText(amPm) + 4f * density else 0f
        paint.textSize = fitText(paint, time, width - side * 2 - amPmWidth, (height - pad * 2) / (1f + CHROME_FLOOR))
        val digits = digitHeight(paint)
        val floor = digits * CHROME_FLOOR
        val baseline = height - pad - floor
        val timeWidth = paint.measureText(time)
        val x = (width - timeWidth - amPmWidth) / 2f - leftBearing(paint, time)
        val amount = strength.coerceIn(0f, 1f)
        val near = level.coerceIn(0f, 1f)
        val coolLight = (amount * (1.15f - 0.4f * near)).coerceAtMost(1f)
        val warmLight = (amount * (0.7f + 0.5f * near)).coerceAtMost(1f)
        val dark = LinearGradient(0f, baseline - digits, 0f, baseline, 0xFF2E3050.toInt(), 0xFF040408.toInt(),
            Shader.TileMode.CLAMP)
        val canvas = Canvas(bitmap)
        fun lit() {
            fun light(argb: Int, alpha: Float, dx: Float, dy: Float, soft: Float) {
                paint.color = withAlpha(argb, alpha)
                paint.maskFilter = if (soft > 0f) BlurMaskFilter(soft * density, BlurMaskFilter.Blur.NORMAL) else null
                canvas.drawText(time, x + dx * density, baseline + dy * density, paint)
            }
            // Each light three times: a wide wash, a tight glow, then the lit edge itself.
            light(cool, coolLight * 0.7f, -6f, -2f, 7f)
            light(warm, warmLight * 0.7f, 6f, 2f, 7f)
            light(cool, coolLight, -4.5f, -1.6f, 4f)
            light(warm, warmLight, 4.5f, 1.6f, 4f)
            light(shade(cool, 0.35f), coolLight, -3.6f, -1.3f, 0f)
            light(shade(warm, 0.3f), warmLight, 3.6f, 1.3f, 0f)
            light(shade(cool, 0.85f), coolLight, -1.5f, -0.6f, 0f)
            light(shade(warm, 0.8f), warmLight, 1.5f, 0.6f, 0f)
            paint.color = 0xFF000000.toInt()
            paint.shader = dark
            canvas.drawText(time, x, baseline, paint)
            paint.shader = null
        }
        val mirror = canvas.saveLayer(0f, baseline + density, width.toFloat(), height.toFloat(), null)
        canvas.save()
        canvas.scale(1f, -1f, 0f, baseline + density)
        lit()
        canvas.restore()
        canvas.drawRect(0f, baseline, width.toFloat(), height.toFloat(), Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(0f, baseline, 0f, baseline + floor, 0xB3000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        })
        canvas.restoreToCount(mirror)
        lit()
        canvas.drawLine(0f, baseline + density, width.toFloat(), baseline + density, Paint().apply {
            strokeWidth = density
            color = 0x1FFFFFFF
        })
        if (amPm != null) canvas.drawText(amPm, x + timeWidth + 4f * density, baseline, small)
        return picture(bitmap, digits + floor + pad * 2)
    }

    /** Rim light's two lights on the glass, one at each side, level with ([cy]) the digits. */
    fun sideLights(width: Int, height: Int, radius: Float, left: Int, right: Int, cy: Float, leftAlpha: Float,
        rightAlpha: Float): Bitmap {
        val bitmap = argb(width, height)
        val canvas = Canvas(bitmap)
        clipToGlass(canvas, width, height, radius)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = width * 0.46f
        fun light(cx: Float, argb: Int, alpha: Float) {
            val a = alpha.coerceIn(0f, 1f) * 0.85f
            paint.shader = RadialGradient(cx, cy * height, r, intArrayOf(withAlpha(argb, a), withAlpha(argb, a * 0.45f),
                withAlpha(argb, 0f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy * height, r, paint)
        }
        light(width * 0.02f, left, leftAlpha)
        light(width * 0.98f, right, rightAlpha)
        return bitmap
    }

    private const val DIGIT_FLAP = 0.7f
    private const val COLON_FLAP = 0.24f
    private const val AM_PM_FLAP = 0.6f

    /**
     * Ticket: [time] in a typewriter face in the first mask; in the second, the route under it
     * from [from] (now) along a dotted line to [to] (the alarm).
     */
    fun ticket(width: Int, height: Int, density: Float, time: String, amPm: String?, from: String, to: String): Ink {
        val digits = mask(width, height)
        val route = mask(width, height)
        val routeHeight = 17f * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = -0.05f
            color = 0xFF000000.toInt()
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f * density
            color = 0xFF000000.toInt()
        }
        val amPmWidth = if (amPm != null) small.measureText(amPm) + 4f * density else 0f
        val digitsHeight = height - routeHeight - 2f * density
        paint.textSize = fitText(paint, time, width - amPmWidth, digitsHeight * 0.92f)
        val baseline = digitsHeight
        val x = -leftBearing(paint, time).toFloat()
        Canvas(digits).apply {
            drawText(time, x, baseline, paint)
            if (amPm != null) drawText(amPm, x + paint.measureText(time) + 4f * density, baseline, small)
        }
        Canvas(route).apply {
            val textBaseline = height - 3f * density
            drawText(from, 0f, textBaseline, small)
            val toWidth = small.measureText(to)
            drawText(to, width - toWidth, textBaseline, small)
            val lineStart = small.measureText(from) + 6f * density
            val lineEnd = width - toWidth - 6f * density
            if (lineEnd > lineStart) {
                val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = 1.5f * density
                    color = 0xFF000000.toInt()
                    pathEffect = DashPathEffect(floatArrayOf(0.1f, 4.5f * density), 0f)
                }
                val y = textBaseline - small.textSize * 0.34f
                drawLine(lineStart, y, lineEnd, y, line)
            }
        }
        return Ink(digits, route, digitHeight(paint) / 0.92f + routeHeight + 2f * density)
    }
}
