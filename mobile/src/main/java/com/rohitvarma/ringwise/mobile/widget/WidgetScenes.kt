package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The pictures of Up Next's scene designs: Bokeh's lights, Metro's line, Pillars' columns, Stained
 * glass's panes and Capsule's glass. Each shows the alarm on the page with the ones after it.
 *
 * Sizes come in dp with a [scale] in pixels per dp, so a picture can be drawn smaller than the
 * screen to stay inside Android's cap on a widget update's bitmaps. Each picture also says, in
 * dp, where the page should put the times of the later alarms ([Spot]); those are real text, so
 * they stay sharp and can be tapped.
 */
internal object WidgetScenes {
    /** Where a later alarm's time goes: the centre of its label, in dp from the picture's corner. */
    class Spot(val x: Float, val y: Float)

    class Scene(val bitmap: Bitmap, val spots: List<Spot>)

    /** Sharp pictures are drawn at this share of the screen's density. */
    const val SCALE = 0.75f

    private fun bitmap(widthDp: Float, heightDp: Float, scale: Float): Bitmap = Bitmap.createBitmap(
        (widthDp * scale).roundToInt().coerceAtLeast(1), (heightDp * scale).roundToInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888)

    private fun withAlpha(color: Int, alpha: Float) =
        (color and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    /** Pillars: how tall an alarm [minutesUntil] away stands, from a stub (12 hours off) to full (due). */
    fun pillarLevel(minutesUntil: Long): Float =
        0.22f + 0.78f * (1f - sqrt((minutesUntil.coerceIn(0, 720) / 720f)))

    /**
     * Pillars: a column of light per alarm in [colors], each [levels] of the picture's height. The
     * first is the alarm on the page and glows at [strength]. Every column gets a spot above it.
     */
    fun pillars(widthDp: Float, heightDp: Float, scale: Float, colors: List<Int>, levels: List<Float>,
        strength: Float): Scene {
        val bitmap = bitmap(widthDp, heightDp, scale)
        val canvas = Canvas(bitmap).apply { scale(scale, scale) }
        val slot = widthDp / PILLAR_SLOTS
        val bar = (slot - 12f).coerceIn(14f, 42f)
        val floor = heightDp - 1.5f
        val tallest = (heightDp - PILLAR_LABEL_DP - 2f).coerceAtLeast(8f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val spots = colors.take(PILLAR_SLOTS).mapIndexed { index, color ->
            val height = (tallest * levels[index].coerceIn(0f, 1f)).coerceAtLeast(8f)
            val left = slot * index + (slot - bar) / 2f
            val rect = RectF(left, floor - height, left + bar, floor)
            val corner = minOf(9f, bar / 2f, height / 2f)
            if (index == 0 && strength > 0.01f) {
                paint.color = withAlpha(color, 0.55f * strength)
                paint.maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
                canvas.drawRoundRect(rect, corner, corner, paint)
                paint.maskFilter = null
            }
            // Later columns stand further back.
            val presence = (1f - index * 0.14f).coerceAtLeast(0.5f)
            paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
                intArrayOf(withAlpha(WidgetArt.shade(color, 0.75f), presence), withAlpha(color, presence),
                    withAlpha(color, 0.28f * presence)), floatArrayOf(0f, 0.14f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, corner, corner, paint)
            paint.shader = null
            Spot(left + bar / 2f, (rect.top - PILLAR_LABEL_DP / 2f).coerceAtLeast(PILLAR_LABEL_DP / 2f))
        }
        paint.color = 0x2EFFFFFF
        canvas.drawRect(0f, floor, widthDp, floor + 1f, paint)
        return Scene(bitmap, spots)
    }

    /**
     * Metro: a line from the left to the stop of the alarm on the page, then up a step and on
     * through a stop for each of [later] (their colours). The train is [progress] of the way to
     * the first stop. Each later stop gets a spot above it.
     */
    fun metro(widthDp: Float, heightDp: Float, scale: Float, line: Int, later: List<Int>, progress: Float,
        moving: Boolean): Scene {
        val bitmap = bitmap(widthDp, heightDp, scale)
        val canvas = Canvas(bitmap).apply { scale(scale, scale) }
        val low = heightDp - 11f
        // A short step up, so the later stops keep most of the line's length.
        val high = (low - METRO_STEP_DP).coerceAtLeast(METRO_LABEL_DP + 7f).coerceAtMost(low - 8f)
        val nextX = widthDp * 0.28f
        val stepEnd = nextX + (low - high)
        val stops = later.take(METRO_LATER)
        // Later stops share what is left of the line; the last one keeps clear of the edge.
        val span = (widthDp - METRO_LABEL_WIDTH_DP / 2f) - (stepEnd + 14f)
        val xs = stops.indices.map { stepEnd + 14f + if (stops.size == 1) span * 0.45f else span * it / (stops.size - 1) }
        val end = xs.lastOrNull() ?: (stepEnd + 10f)
        fun track(to: Float) = Path().apply {
            moveTo(-8f, low)
            lineTo(nextX, low)
            lineTo(stepEnd, high)
            lineTo(to, high)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        paint.color = 0xFF1D2436.toInt()
        paint.strokeWidth = 11f
        canvas.drawPath(track(widthDp + 8f), paint)
        paint.color = line or (0xFF shl 24)
        paint.strokeWidth = 6.5f
        canvas.drawPath(track(end), paint)
        // Past the last stop the line carries on into tomorrow.
        paint.pathEffect = DashPathEffect(floatArrayOf(0.1f, 9f), 0f)
        canvas.drawLine(end + 9f, high, widthDp + 8f, high, paint)
        paint.pathEffect = null

        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fun stop(x: Float, y: Float, radius: Float, ring: Int, width: Float) {
            fill.color = 0xFF0B0E17.toInt()
            canvas.drawCircle(x, y, radius, fill)
            paint.color = ring or (0xFF shl 24)
            paint.strokeWidth = width
            canvas.drawCircle(x, y, radius, paint)
        }
        stop(nextX, low, 7.5f, 0xFFFFFFFF.toInt(), 3.2f)
        xs.forEachIndexed { index, x -> stop(x, high, 5f, stops[index], 2.8f) }

        if (moving) {
            // The train: a white car with two windows, stopping short of the stop's ring.
            val from = 13f
            val to = (nextX - 22f).coerceAtLeast(from)
            val x = from + (to - from) * progress.coerceIn(0f, 1f)
            fill.color = 0xFFFFFFFF.toInt()
            canvas.drawRoundRect(RectF(x - 11f, low - 7f, x + 11f, low + 7f), 5f, 5f, fill)
            fill.color = 0xFF0B0E17.toInt()
            canvas.drawRoundRect(RectF(x - 7.5f, low - 3.8f, x - 1.5f, low + 0.8f), 1.3f, 1.3f, fill)
            canvas.drawRoundRect(RectF(x + 1.5f, low - 3.8f, x + 7.5f, low + 0.8f), 1.3f, 1.3f, fill)
        }
        return Scene(bitmap, xs.map { Spot(it, high - 5f - METRO_LABEL_DP / 2f) })
    }

    /** One of Bokeh's lights: where it is and how big, in dp. */
    class Light(val x: Float, val y: Float, val radius: Float, val color: Int)

    /**
     * Bokeh: the [front] light sharp-edged with a glow at [strength], and the lights of the later
     * alarms in [back], each softer and fainter than the one before. Its lights are all blur, so
     * this is drawn at the backdrop's low [scale]; the page puts the times on them.
     */
    fun bokeh(widthDp: Float, heightDp: Float, scale: Float, radiusDp: Float, front: Light, back: List<Light>,
        strength: Float): Bitmap {
        val bitmap = bitmap(widthDp, heightDp, scale)
        val canvas = Canvas(bitmap).apply { scale(scale, scale) }
        canvas.clipPath(Path().apply {
            addRoundRect(RectF(0f, 0f, widthDp, heightDp), radiusDp, radiusDp, Path.Direction.CW)
        })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        back.forEachIndexed { index, light ->
            // Further back means out of focus: a wider, fainter edge.
            val solid = (0.62f - index * 0.15f).coerceAtLeast(0.2f)
            val presence = (0.9f - index * 0.1f).coerceAtLeast(0.6f)
            val reach = light.radius * (1.15f + index * 0.12f)
            paint.shader = RadialGradient(light.x, light.y, reach, intArrayOf(withAlpha(light.color, presence),
                withAlpha(light.color, presence * 0.9f), withAlpha(light.color, 0f)), floatArrayOf(0f, solid, 1f),
                Shader.TileMode.CLAMP)
            canvas.drawCircle(light.x, light.y, reach, paint)
        }
        if (strength > 0.01f) {
            val reach = front.radius * 1.5f
            paint.shader = RadialGradient(front.x, front.y, reach, intArrayOf(withAlpha(front.color, 0.5f * strength),
                withAlpha(front.color, 0.42f * strength), withAlpha(front.color, 0f)), floatArrayOf(0f, 0.66f, 1f),
                Shader.TileMode.CLAMP)
            canvas.drawCircle(front.x, front.y, reach, paint)
        }
        // Lit from the upper left, like a lens catching the light.
        paint.shader = RadialGradient(front.x - front.radius * 0.28f, front.y - front.radius * 0.36f, front.radius * 1.5f,
            intArrayOf(WidgetArt.shade(front.color, 0.6f), front.color or (0xFF shl 24), WidgetArt.shade(front.color, -0.3f)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(front.x, front.y, front.radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f / scale.coerceAtLeast(0.1f)
        paint.color = 0x66FFFFFF
        canvas.drawCircle(front.x, front.y, front.radius - paint.strokeWidth / 2f, paint)
        return bitmap
    }

    private fun clipToGlass(canvas: Canvas, widthDp: Float, heightDp: Float, radiusDp: Float) {
        canvas.clipPath(Path().apply {
            addRoundRect(RectF(0f, 0f, widthDp, heightDp), radiusDp, radiusDp, Path.Direction.CW)
        })
    }

    /** How big the facet cut across a corner of Stained glass's big pane is. */
    private fun facet(top: Float, bottom: Float) = ((bottom - top) * 0.2f).coerceIn(10f, 24f)

    /**
     * Stained glass: the glass as a leaded window. A smoked band across the top for the name, the
     * big pane of the alarm on the page in [color] down to [bottom], and a pane for each of
     * [later] down the side from [split]. The band at the bottom, with the buttons, stays clear.
     *
     * Each pane is hand-rolled glass: lit from behind, mottled, streaked, and bevelled where it
     * meets the lead. The panes are drawn at [alpha] (see-through, and how brightly the window is
     * lit); the lead between them is solid, and left out when not [leaded] (the delay grid).
     */
    fun stainedGlass(widthDp: Float, heightDp: Float, scale: Float, radiusDp: Float, top: Float, bottom: Float,
        split: Float, color: Int, later: List<Int>, alpha: Float, leaded: Boolean): Bitmap {
        val bitmap = bitmap(widthDp, heightDp, scale)
        val canvas = Canvas(bitmap).apply { scale(scale, scale) }
        clipToGlass(canvas, widthDp, heightDp, radiusDp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val share = alpha.coerceIn(0f, 1f)
        // Dark enough for a white name whatever the colour is.
        val band = 0.4f + 0.56f * share
        paint.shader = LinearGradient(0f, 0f, 0f, top, withAlpha(WidgetArt.shade(color, -0.6f), band),
            withAlpha(WidgetArt.shade(color, -0.8f), band), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, widthDp, top, paint)
        paint.shader = null
        val inset = STAINED_LEAD_DP / 2f + 0.9f
        fun pane(rect: RectF, argb: Int, seed: Int) {
            canvas.save()
            canvas.clipRect(rect)
            // A shader is drawn at the paint's own opacity.
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(rect.left + rect.width() * 0.42f, rect.top + rect.height() * 0.36f,
                maxOf(rect.width(), rect.height()) * 0.85f, intArrayOf(withAlpha(WidgetArt.shade(argb, 0.55f), share),
                    withAlpha(argb, share), withAlpha(WidgetArt.shade(argb, -0.3f), share)), floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP)
            canvas.drawRect(rect, paint)
            // The same pane always gets the same glass.
            val random = java.util.Random(seed * 7919L)
            val size = maxOf(rect.width(), rect.height())
            repeat(10) {
                val cx = rect.left + random.nextFloat() * rect.width()
                val cy = rect.top + random.nextFloat() * rect.height()
                val tone = if (random.nextBoolean()) 0xFFFFFFFF.toInt() else WidgetArt.shade(argb, -0.7f)
                val amount = (0.07f + 0.09f * random.nextFloat()) * share
                val r = size * (0.12f + 0.2f * random.nextFloat())
                paint.shader = RadialGradient(cx, cy, r, withAlpha(tone, amount), withAlpha(tone, 0f), Shader.TileMode.CLAMP)
                canvas.drawCircle(cx, cy, r, paint)
            }
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            repeat(4) {
                val x = rect.left + random.nextFloat() * rect.width() * 1.2f
                paint.strokeWidth = 0.8f + 2.2f * random.nextFloat()
                paint.color = withAlpha(0xFFFFFF, (0.05f + 0.07f * random.nextFloat()) * share)
                canvas.drawLine(x, rect.top, x - rect.height() * 0.35f, rect.bottom, paint)
            }
            // Bevelled where it sits in the lead: light along the top and left, shade opposite.
            paint.strokeWidth = 1.1f
            paint.color = withAlpha(0xFFFFFF, 0.5f * share)
            canvas.drawLine(rect.left + inset, rect.top + inset, rect.right - inset, rect.top + inset, paint)
            canvas.drawLine(rect.left + inset, rect.top + inset, rect.left + inset, rect.bottom - inset, paint)
            paint.color = withAlpha(0x000000, 0.3f * share)
            canvas.drawLine(rect.left + inset, rect.bottom - inset, rect.right - inset, rect.bottom - inset, paint)
            canvas.drawLine(rect.right - inset, rect.top + inset, rect.right - inset, rect.bottom - inset, paint)
            paint.style = Paint.Style.FILL
            canvas.restore()
        }
        pane(RectF(0f, top, split, bottom), color, 1)
        val cut = facet(top, bottom)
        paint.color = withAlpha(WidgetArt.shade(color, -0.34f), share)
        canvas.drawPath(Path().apply {
            moveTo(split - cut, top); lineTo(split, top); lineTo(split, top + cut); close()
            moveTo(split - cut, bottom); lineTo(split, bottom); lineTo(split, bottom - cut); close()
        }, paint)
        val each = (bottom - top) / later.size.coerceAtLeast(1)
        later.forEachIndexed { index, argb ->
            pane(RectF(split, top + each * index, widthDp, top + each * (index + 1)), argb, index + 2)
        }
        if (!leaded) return bitmap

        // The lead: dark came with a line of light along it, and a drop of solder at each joint.
        val lines = ArrayList<FloatArray>()
        val joints = ArrayList<Spot>()
        lines += floatArrayOf(0f, top, widthDp, top)
        lines += floatArrayOf(0f, bottom, widthDp, bottom)
        lines += floatArrayOf(split - cut, top, split, top + cut)
        lines += floatArrayOf(split - cut, bottom, split, bottom - cut)
        joints += listOf(Spot(split - cut, top), Spot(split, top + cut), Spot(split - cut, bottom), Spot(split, bottom - cut))
        if (later.isNotEmpty()) {
            lines += floatArrayOf(split, top, split, bottom)
            joints += listOf(Spot(split, top), Spot(split, bottom))
            for (index in 1 until later.size) {
                lines += floatArrayOf(split, top + each * index, widthDp, top + each * index)
                joints += Spot(split, top + each * index)
            }
        }
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = STAINED_LEAD_DP
        paint.color = 0xFF07080C.toInt()
        for (line in lines) canvas.drawLine(line[0], line[1], line[2], line[3], paint)
        paint.strokeWidth = 0.9f
        paint.color = 0x70B4BAC8
        for (line in lines) canvas.drawLine(line[0] - 0.8f, line[1] - 0.8f, line[2] - 0.8f, line[3] - 0.8f, paint)
        paint.style = Paint.Style.FILL
        for (joint in joints) {
            paint.shader = RadialGradient(joint.x - 0.9f, joint.y - 0.9f, STAINED_SOLDER_DP, 0xFF8E95A6.toInt(),
                0xFF14161C.toInt(), Shader.TileMode.CLAMP)
            canvas.drawCircle(joint.x, joint.y, STAINED_SOLDER_DP, paint)
        }
        paint.shader = null
        return bitmap
    }

    /** Where the time on each of Stained glass's [panes] side panes goes: its middle. */
    fun stainedSpots(widthDp: Float, top: Float, bottom: Float, split: Float, panes: Int): List<Spot> {
        val each = (bottom - top) / panes.coerceAtLeast(1)
        return List(panes) { Spot((split + widthDp) / 2f, top + each * (it + 0.5f)) }
    }

    /**
     * One of Capsule's small capsules, for an alarm after the one on the page: its middle, in dp.
     * The finishes fill it to [level], how close that alarm is.
     */
    class Pill(val x: Float, val y: Float, val color: Int, val level: Float = 0f)

    /**
     * Capsule: a glass capsule filling [shell] (dp on the glass), with liquid in [color] to
     * [level] and a glow under it at [strength]. Each of [pills] is a small capsule in a later
     * alarm's colour; the page puts its time on it.
     */
    fun capsule(widthDp: Float, heightDp: Float, scale: Float, radiusDp: Float, shell: RectF, level: Float, color: Int,
        strength: Float, pills: List<Pill>): Bitmap {
        val bitmap = bitmap(widthDp, heightDp, scale)
        val canvas = Canvas(bitmap).apply { scale(scale, scale) }
        clipToGlass(canvas, widthDp, heightDp, radiusDp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val round = shell.height() / 2f
        val surface = shell.top + shell.height() * (1f - WidgetArt.capsuleFill(level))
        if (strength > 0.01f) {
            paint.color = withAlpha(color, 0.5f * strength)
            paint.maskFilter = BlurMaskFilter(11f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawRoundRect(RectF(shell.left + 12f, surface, shell.right - 12f, shell.bottom - 2f), round, round, paint)
            paint.maskFilter = null
        }
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(shell, round, round, Path.Direction.CW) })
        canvas.drawColor(0x14FFFFFF)
        paint.alpha = 255
        paint.shader = LinearGradient(0f, surface - 2f, 0f, shell.bottom, intArrayOf(WidgetArt.shade(color, 0.6f),
            color or (0xFF shl 24), WidgetArt.shade(color, -0.3f)), floatArrayOf(0f, 0.28f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(WidgetArt.capsuleLiquid(shell.width(), shell.height(), 1f, level).apply {
            offset(shell.left, shell.top)
        }, paint)
        paint.shader = null
        canvas.restore()
        // The glass: a rim that catches the light at the top, and a streak along its shoulder.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.3f
        paint.alpha = 255
        paint.shader = LinearGradient(0f, shell.top, 0f, shell.bottom, 0xB3FFFFFF.toInt(), 0x30FFFFFF, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(shell, round, round, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x2EFFFFFF
        val streak = shell.left + round * 0.75f
        canvas.drawRoundRect(RectF(streak, shell.top + 5f, streak + shell.width() * 0.36f, shell.top + 9f), 2f, 2f, paint)
        for (pill in pills) {
            val rect = RectF(pill.x - PILL_WIDTH_DP / 2f, pill.y - PILL_HEIGHT_DP / 2f, pill.x + PILL_WIDTH_DP / 2f,
                pill.y + PILL_HEIGHT_DP / 2f)
            paint.style = Paint.Style.FILL
            paint.color = withAlpha(pill.color, 0.3f)
            canvas.drawRoundRect(rect, PILL_HEIGHT_DP / 2f, PILL_HEIGHT_DP / 2f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f
            paint.color = pill.color or (0xFF shl 24)
            canvas.drawRoundRect(rect, PILL_HEIGHT_DP / 2f, PILL_HEIGHT_DP / 2f, paint)
        }
        return bitmap
    }

    /**
     * One of Capsule's finishes ([CapsuleFinish]), as the 2026-10-25 drafts draw it: the glass and
     * liquid in [shell] (dp on the glass) filled to [level] in [color], the small capsules [pills],
     * and the time's soft shadow ([shadow], drawn last) under the digits the page lays on top.
     * [strength] is the glow setting; its default, 0.8, is the drafts' glow.
     */
    fun capsuleFinish(widthDp: Float, heightDp: Float, scale: Float, radiusDp: Float, shell: RectF, level: Float,
        color: Int, strength: Float, pills: List<Pill>, finish: CapsuleFinish, shadow: ((Canvas) -> Unit)?): Bitmap {
        val bitmap = bitmap(widthDp, heightDp, scale)
        val canvas = Canvas(bitmap).apply { scale(scale, scale) }
        clipToGlass(canvas, widthDp, heightDp, radiusDp)
        val ramp = CapsuleRamp(color)
        val fill = WidgetArt.capsuleFill(level)
        val glow = (strength / 0.8f).coerceIn(0f, 1.25f)
        when (finish) {
            CapsuleFinish.NOIR -> noirGlass(canvas, shell, fill, ramp, glow)
            CapsuleFinish.CHAMPAGNE -> champagneGlass(canvas, shell, fill, ramp, glow)
            CapsuleFinish.FROST -> frostGlass(canvas, shell, fill, ramp, glow)
        }
        for (pill in pills) miniCapsule(canvas, pill, finish)
        shadow?.invoke(canvas)
        return bitmap
    }

    /** A colour from a [CapsuleRamp] shade at [alpha]. */
    private fun shade(rgb: FloatArray, alpha: Float = 1f) = CapsuleRamp.argb(rgb, alpha)

    private fun white(alpha: Float) = shade(CapsuleRamp.WHITE, alpha)

    private fun black(alpha: Float) = shade(CapsuleRamp.BLACK, alpha)

    private fun shellPath(r: RectF) = Path().apply {
        addRoundRect(r, r.height() / 2f, r.height() / 2f, Path.Direction.CW)
    }

    /** Everything under the waved surface of [shell] filled to [fill], as the drafts draw it. */
    private fun liquidIn(s: RectF, fill: Float): Path {
        val surface = s.top + s.height() * (1f - fill)
        return Path().apply {
            moveTo(s.left, s.bottom)
            lineTo(s.left, surface)
            var t = 0f
            while (t <= s.width()) {
                lineTo(s.left + t, surface + 1.8f * kotlin.math.sin(t / 9f))
                t += 1.5f
            }
            lineTo(s.right, surface + 1.8f * kotlin.math.sin(s.width() / 9f))
            lineTo(s.right, s.bottom)
            close()
        }
    }

    /** The waved surface line of [liquidIn], [dy] lower. */
    private fun surfaceIn(s: RectF, fill: Float, dy: Float = 0f): Path {
        val surface = s.top + s.height() * (1f - fill) + dy
        return Path().apply {
            moveTo(s.left, surface)
            var t = 0f
            while (t <= s.width()) {
                lineTo(s.left + t, surface + 1.8f * kotlin.math.sin(t / 9f))
                t += 1.5f
            }
        }
    }

    /** A Gaussian blur of [sigma] dp (Android takes a radius; the canvas is in dp). */
    private fun blur(sigma: Float) = BlurMaskFilter(((sigma - 0.5f) / 0.57735f).coerceAtLeast(0.1f), BlurMaskFilter.Blur.NORMAL)

    /** [path] blurred by [sigma] in [color]: filled, or stroked [stroke] wide. */
    private fun soft(canvas: Canvas, path: Path, color: Int, sigma: Float, stroke: Float = 0f) {
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            maskFilter = blur(sigma)
            if (stroke > 0f) {
                style = Paint.Style.STROKE
                strokeWidth = stroke
            }
        })
    }

    private fun linear(x0: Float, y0: Float, x1: Float, y1: Float, vararg stops: Pair<Float, Int>) =
        LinearGradient(x0, y0, x1, y1, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(),
            Shader.TileMode.CLAMP)

    private fun shaded(shader: Shader) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }

    private fun stroked(width: Float, color: Int = 0, shader: Shader? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        if (shader != null) this.shader = shader else this.color = color
    }

    private fun filled(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float) = Path().apply { moveTo(x0, y0); lineTo(x1, y1) }

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float) =
        Path().apply { addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW) }

    /** The drafts' seeded random numbers, so the bubbles and grain fall in the same places. */
    private class Seeded(seed: Long) {
        private var state = seed and 0xFFFFFFFFL
        fun next(): Double {
            state = (state * 1664525L + 1013904223L) and 0xFFFFFFFFL
            return state / 4294967296.0
        }
    }

    private val GOLD = intArrayOf(0xFF7D5E33.toInt(), 0xFFF5E2B2.toInt(), 0xFFB28A52.toInt(), 0xFFFFF3D2.toInt(),
        0xFF9A7443.toInt(), 0xFFEAD098.toInt())

    private fun gold(r: RectF) = LinearGradient(r.left, r.top, r.right, r.bottom, GOLD,
        FloatArray(GOLD.size) { it / (GOLD.size - 1f) }, Shader.TileMode.CLAMP)

    /** Noir: smoked glass, a dense liquid lit from within, colour along the bottom rim. */
    private fun noirGlass(canvas: Canvas, s: RectF, fill: Float, rp: CapsuleRamp, glow: Float) {
        val surface = s.top + s.height() * (1f - fill)
        val cap = shellPath(s)
        soft(canvas, ellipse(s.centerX(), s.bottom, s.width() * 0.44f, 6f), shade(rp.mid, 0.42f * glow), 6f)
        canvas.save()
        canvas.clipPath(cap)
        canvas.drawRect(s, filled(0x8C040308.toInt()))
        canvas.drawRect(s, shaded(linear(0f, s.top, 0f, surface, 0f to white(0.07f), 1f to white(0f))))
        val liquid = liquidIn(s, fill)
        canvas.drawPath(liquid, shaded(linear(0f, surface - 2f, 0f, s.bottom, 0f to shade(rp.bright), 0.07f to shade(rp.mid),
            0.4f to shade(rp.deep), 0.8f to shade(rp.abyss), 1f to shade(rp.night))))
        canvas.save()
        canvas.clipPath(liquid)
        val coreY = surface + (s.bottom - surface) * 0.62f
        canvas.drawRect(s, shaded(RadialGradient(s.centerX(), coreY, s.width() * 0.5f,
            intArrayOf(shade(CapsuleRamp.mix(rp.deep, rp.mid, 0.45f), 0.8f), shade(rp.deep, 0f)), floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP)))
        canvas.drawRect(s, shaded(linear(s.left, 0f, s.right, 0f, 0f to black(0.55f), 0.22f to black(0f),
            0.78f to black(0f), 1f to black(0.55f))))
        soft(canvas, surfaceIn(s, fill, 3f), shade(rp.mid, 0.55f), 2.4f, 2f)
        canvas.restore()
        soft(canvas, surfaceIn(s, fill), shade(rp.bright, 0.9f), 2f, 1.5f)
        canvas.drawPath(surfaceIn(s, fill), stroked(1f, shader = linear(s.left, 0f, s.right, 0f,
            0f to shade(rp.bright, 0f), 0.15f to shade(rp.bright, 0.95f), 0.5f to shade(rp.glint),
            0.85f to shade(rp.bright, 0.95f), 1f to shade(rp.bright, 0f))))
        soft(canvas, cap, black(0.7f), 2.6f, 5f)
        canvas.restore()
        canvas.drawPath(cap, stroked(1.3f, shader = linear(0f, s.top, 0f, s.bottom, 0f to white(0.55f),
            0.5f to white(0.08f), 0.8f to shade(rp.mid, 0.6f), 1f to shade(rp.bright))))
        soft(canvas, line(s.left + s.height() * 0.45f, s.bottom, s.right - s.height() * 0.45f, s.bottom),
            shade(rp.mid, 0.9f), 2.2f, 1.6f)
        canvas.drawPath(line(s.left + s.height() * 0.55f, s.top + 2.6f, s.right - s.height() * 0.55f, s.top + 2.6f),
            stroked(0.9f, shader = linear(s.left, 0f, s.right, 0f, 0f to white(0f), 0.3f to white(0.32f),
                0.7f to white(0.12f), 1f to white(0f))))
    }

    /** Champagne: a gold frame round a lighter, fizzing liquid. */
    private fun champagneGlass(canvas: Canvas, s: RectF, fill: Float, rp: CapsuleRamp, glow: Float) {
        val surface = s.top + s.height() * (1f - fill)
        val cap = shellPath(s)
        soft(canvas, ellipse(s.centerX(), s.bottom + 1f, s.width() * 0.38f, 6f),
            CapsuleRamp.argb(floatArrayOf(232 / 255f, 200 / 255f, 140 / 255f), 0.22f * glow), 7f)
        canvas.save()
        canvas.clipPath(cap)
        canvas.drawRect(s, filled(0x0DFFF0D7))
        val liquid = liquidIn(s, fill)
        canvas.drawPath(liquid, shaded(linear(0f, surface - 2f, 0f, s.bottom, 0f to shade(rp.glint), 0.12f to shade(rp.bright),
            0.55f to shade(CapsuleRamp.mix(rp.bright, rp.mid, 0.6f)), 1f to shade(rp.mid))))
        canvas.save()
        canvas.clipPath(liquid)
        canvas.drawRect(s, shaded(linear(s.left, 0f, s.right, 0f, 0f to shade(rp.abyss, 0.5f), 0.2f to shade(rp.abyss, 0f),
            0.8f to shade(rp.abyss, 0f), 1f to shade(rp.abyss, 0.5f))))
        // Fine bubbles through the liquid, more of them just under the surface.
        val random = Seeded(11)
        val depth = s.bottom - surface
        repeat(34) {
            val t = Math.pow(random.next(), 1.8)
            val y = (surface + 3f + t * (depth - 6f)).toFloat()
            val x = (s.left + 8f + random.next() * (s.width() - 16f)).toFloat()
            val r = (0.5 + random.next() * 1.1 * (1 - t * 0.5)).toFloat()
            if (y > s.bottom - 3f) return@repeat
            val colors = intArrayOf(white(0.95f), white(0.25f), white(0.55f))
            val stops = floatArrayOf(0f, 0.45f, 1f)
            val shader = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                RadialGradient(x - r * 0.35f, y - r * 0.35f, 0f, x, y, r,
                    LongArray(colors.size) { android.graphics.Color.pack(colors[it]) }, stops, Shader.TileMode.CLAMP)
            } else RadialGradient(x - r * 0.35f, y - r * 0.35f, r * 1.35f, colors, stops, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r, shaded(shader))
        }
        canvas.restore()
        canvas.drawPath(surfaceIn(s, fill), stroked(1f, 0xF2FFF8E6.toInt()))
        soft(canvas, cap, 0x731E1204, 2f, 4f)
        canvas.restore()
        // The frame: a dark keyline each side of a polished gold band.
        canvas.drawPath(cap, stroked(3.4f, black(0.55f)))
        canvas.drawPath(cap, stroked(2.2f, shader = gold(s)))
        canvas.drawPath(shellPath(RectF(s.left - 0.5f, s.top - 0.5f, s.right + 0.5f, s.bottom + 0.5f)),
            stroked(0.5f, 0x8CFFFAEB.toInt()))
        canvas.drawPath(line(s.left + s.height() * 0.6f, s.top + 4.4f, s.left + s.width() * 0.55f, s.top + 4.4f),
            stroked(1.6f, shader = linear(s.left, 0f, s.left + s.width() * 0.55f, 0f, 0f to white(0f),
                0.25f to CapsuleRamp.argb(floatArrayOf(1f, 250 / 255f, 235 / 255f), 0.4f), 1f to white(0f))).apply {
                strokeCap = Paint.Cap.ROUND
            })
    }

    /** Frost: satin glass with the liquid's colour glowing softly through it. */
    private fun frostGlass(canvas: Canvas, s: RectF, fill: Float, rp: CapsuleRamp, glow: Float) {
        val surface = s.top + s.height() * (1f - fill)
        val cap = shellPath(s)
        soft(canvas, shellPath(RectF(s.left + 8f, s.top + s.height() * 0.35f, s.right - 8f, s.top + s.height() * 1.05f)),
            shade(rp.mid, 0.3f * glow), 9f)
        canvas.save()
        canvas.clipPath(cap)
        canvas.drawRect(s, filled(white(0.11f)))
        canvas.drawPath(liquidIn(s, fill), shaded(linear(0f, surface, 0f, s.bottom, 0f to shade(rp.bright),
            0.22f to shade(rp.mid), 1f to shade(rp.deep))).apply { maskFilter = blur(1.8f) })
        canvas.drawRect(s, shaded(linear(0f, s.top, 0f, s.bottom, 0f to white(0.2f), 0.45f to white(0.06f),
            1f to white(0.1f))))
        val random = Seeded(21)
        val light = filled(white(0.07f))
        val dark = filled(black(0.06f))
        repeat(900) {
            val paint = if (random.next() > 0.5) light else dark
            val x = (s.left + random.next() * s.width()).toFloat()
            val y = (s.top + random.next() * s.height()).toFloat()
            canvas.drawRect(x, y, x + 0.7f, y + 0.7f, paint)
        }
        soft(canvas, cap, white(0.28f), 1.8f, 3f)
        canvas.restore()
        canvas.drawPath(cap, stroked(0.9f, shader = linear(0f, s.top, 0f, s.bottom, 0f to white(0.6f), 1f to white(0.14f))))
    }

    /** A small capsule for a later alarm in [finish]: its own colour, filled to its own [Pill.level]. */
    private fun miniCapsule(canvas: Canvas, pill: Pill, finish: CapsuleFinish) {
        val rp = CapsuleRamp(pill.color)
        val r = RectF(pill.x - PILL_WIDTH_DP / 2f, pill.y - PILL_HEIGHT_DP / 2f, pill.x + PILL_WIDTH_DP / 2f,
            pill.y + PILL_HEIGHT_DP / 2f)
        val surface = r.top + r.height() * (1f - WidgetArt.capsuleFill(pill.level))
        val cap = shellPath(r)
        if (finish == CapsuleFinish.FROST) {
            soft(canvas, shellPath(RectF(r.left + 4f, r.top + 6f, r.right - 4f, r.bottom)), shade(rp.mid, 0.35f), 3.5f)
        }
        canvas.save()
        canvas.clipPath(cap)
        canvas.drawRect(r, filled(when (finish) {
            CapsuleFinish.NOIR -> black(0.5f)
            CapsuleFinish.FROST -> white(0.12f)
            CapsuleFinish.CHAMPAGNE -> white(0.05f)
        }))
        if (finish == CapsuleFinish.NOIR) {
            canvas.drawRect(r, shaded(linear(0f, r.top, 0f, r.bottom, 0f to shade(rp.deep, 0f), 0.55f to shade(rp.deep, 0.18f),
                1f to shade(rp.mid, 0.55f))))
        } else {
            val liquid = RectF(r.left, surface, r.right, r.bottom)
            if (finish == CapsuleFinish.FROST) {
                canvas.drawRect(liquid, shaded(linear(0f, surface, 0f, r.bottom, 0f to shade(rp.mid, 0.85f),
                    1f to shade(rp.deep, 0.9f))).apply { maskFilter = blur(1.2f) })
            } else {
                canvas.drawRect(liquid, shaded(linear(0f, surface, 0f, r.bottom, 0f to shade(rp.deep), 1f to shade(rp.abyss))))
                canvas.drawPath(line(r.left, surface, r.right, surface), stroked(0.8f, shade(rp.bright, 0.95f)))
            }
        }
        canvas.restore()
        when (finish) {
            CapsuleFinish.CHAMPAGNE -> canvas.drawPath(cap, stroked(1.2f, shader = gold(r)))
            CapsuleFinish.NOIR -> {
                canvas.drawPath(cap, stroked(0.7f, white(0.12f)))
                val bottom = line(r.left + 7f, r.bottom - 0.4f, r.right - 7f, r.bottom - 0.4f)
                soft(canvas, bottom, shade(rp.mid, 0.9f), 1.4f, 1.2f)
                canvas.drawPath(bottom, stroked(0.8f, shade(rp.bright)))
            }
            CapsuleFinish.FROST -> canvas.drawPath(cap, stroked(0.8f, shader = linear(0f, r.top, 0f, r.bottom,
                0f to white(0.45f), 1f to white(0.12f))))
        }
    }

    const val STAINED_LEAD_DP = 3.8f
    const val STAINED_SOLDER_DP = 3.1f
    const val PILL_WIDTH_DP = 44f
    const val PILL_HEIGHT_DP = 17f
    const val PILLAR_SLOTS = 4
    const val PILLAR_LABEL_DP = 18f
    const val METRO_LATER = 3
    const val METRO_LABEL_DP = 18f
    const val METRO_LABEL_WIDTH_DP = 48f
    const val METRO_STEP_DP = 22f
}
