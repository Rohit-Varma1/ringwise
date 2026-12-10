package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.rohitvarma.ringwise.mobile.R
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The colour designs, drawn from the drafts Rohit picked (Round 20 of docs/widget-pairing-polish.md).
 * Each draws its shapes into one bitmap and lists every word it shows with the draft's font, size,
 * colour and baseline. Coordinates are the drafts' own, in dp on a 218 × 201 widget; anything the
 * draft anchors to the right or bottom edge is measured from that edge, so other sizes keep the
 * same margins.
 */
internal object WidgetColourDesigns {
    /** The alive designs (2026-10-21): each has an object that keeps moving on its own (widget_motion_layers). */
    val alive = setOf(UpNextDesign.COMET, UpNextDesign.LANTERN, UpNextDesign.WATERFALL, UpNextDesign.DROPLET,
        UpNextDesign.STORM, UpNextDesign.WISP, UpNextDesign.FOGGED_GLASS)

    val designs = setOf(UpNextDesign.COLOUR_TILES, UpNextDesign.FILL_COLUMN, UpNextDesign.BATTERY,
        UpNextDesign.HOURGLASS, UpNextDesign.CANDLE, UpNextDesign.LAVA_LAMP, UpNextDesign.SOLID_TIME,
        UpNextDesign.BRIM) + alive

    /** The designs already drawn from their drafts; the rest still use the art page. */
    val drafted = designs

    enum class Align { LEFT, CENTER, RIGHT }

    /** The drafts' fonts and weights. */
    /** [TIME] is the big time in the widget's Time font ([WidgetTimeFont]): Big Shoulders Black unless one is chosen. */
    enum class Face { TALL_900, ROUND_800, ROUND_TEXT_800, WIDE_800, BODY_600, BODY_700, BODY_800, TIME,
        /** Big Shoulders Medium and Bold: Clear water's and Fogged glass's time (2026-11-01). */
        TALL_500, TALL_700 }

    /** A word as the renderer will draw it: its paint (size in dp), the text shown, and where, in dp. */
    class Placed(val paint: android.graphics.Paint, val shown: String, val left: Float, val baseline: Float)

    /** A CSS text-shadow: offset and blur in dp (the blur is twice the Gaussian's sigma). */
    class Shadow(val dx: Float, val dy: Float, val blur: Float, val color: Int)

    /** An alarm after the one on the page. */
    class Later(val time: String, val label: String, val color: Int, val index: Int)

    /** What a page shows: the drafts' data, for one alarm. */
    class Page(
        val width: Float,
        val height: Float,
        val label: String,
        val time: String,
        val amPm: String?,
        val minutes: Long,
        val active: Boolean,
        val accent: Int,
        val later: List<Later>,
        val strength: Float,
        /** The quick delay's label, "+30m". */
        val quickLabel: String,
        /** How far left the chips sit: a later page adds the chip back to the first alarm at the right. */
        val chipShift: Float,
        /** The widget's corner radius. */
        val radius: Float,
        /** 0 far off to 1 due, over the design's hours: the glow drafts' --p. */
        val progress: Float,
        /** Whether the quick delay and ⋯ chips are on the card (not while ringing, done or skipped). */
        val quickShown: Boolean = true,
        val adjustShown: Boolean = true,
        /** Width in dp of [text] in [face] at [size] dp with [spacing] em letter spacing, as the app draws it. */
        val measure: (Face, Float, String, Float) -> Float,
        /** A repeating alarm's ↻ badge ("↻1d"), null for a one-time alarm. Fill column, Colour tiles and Battery show it. */
        val repeat: String? = null,
        /** Where the renderer will draw a word (its face, the Time font, ellipsis), for designs that draw around it. */
        val place: ((Text) -> Placed?)? = null,
        /** The See-through setting, 0 solid to 1, for the designs that offer it (Fogged glass). */
        val seeThrough: Float = 0f,
        /**
         * Pixels a dp for a drawing the launcher shows on this page instead of the shapes (Brim, on the first
         * alarm's page: the screen's own, so its glass is as sharp as its draft), or 0 for shapes only.
         */
        val liveUnit: Float = 0f,
        /** Whether that drawing moves: not while the card is skipped, done, ringing or showing an Undo. */
        val liveMoves: Boolean = false,
        /**
         * The words' colour where it is not [accent]: Brim with a colour Rohit picked himself keeps the liquid
         * exactly that colour, however dark, and only the countdown is lightened to stay readable (2026-11-29).
         */
        val ink: Int? = null,
    )

    /** One word or line, set in [view]'s font; its baseline starts at ([x], [baseline]) as aligned. */
    class Text(
        val view: Int,
        val text: String,
        val sizeDp: Float,
        val color: Int,
        val x: Float,
        val baseline: Float,
        val align: Align = Align.LEFT,
        val letterSpacingEm: Float = 0f,
        val flipTo: Int? = null,
        val face: Face? = null,
        val shadows: List<Shadow> = emptyList(),
        /** The widest it may be, in dp; longer text ends in "…". The drafts' names were short. */
        val maxWidth: Float? = null,
        /** The tap target's box in dp, when it is not just the word (a whole tile). */
        val hit: RectF? = null,
    )

    /**
     * A moving part: one of the art page's motion views (widget_motion_layers), placed in the drafts'
     * dp and tinted by the renderer. [tintView] takes the tint when it is not [view] itself (a clipped
     * channel's frame is placed, the spinner inside it is tinted).
     */
    class Motion(val view: Int, val left: Float, val top: Float, val width: Float, val height: Float,
        val tint: Int? = null, val tintView: Int? = null, val alpha: Float = 1f)

    /** The shapes, the texts, and where the buttons' centre sits from the bottom edge. */
    class Drawn(
        val shapes: Bitmap,
        val texts: List<Text>,
        val chipsFromBottomDp: Float,
        /** The chips' right edge from the widget's right edge, before [Page.chipShift]. */
        val chipsRightDp: Float = 12f,
        /** The quick delay chip's width. */
        val quickChipDp: Float = 40f,
        /** Dark chips, for a design whose colour fills the card behind them (Lava lamp). */
        val darkChips: Boolean = false,
        /** The chips stand in a rail down the right edge (Waterfall) instead of a row. */
        val rail: Boolean = false,
        /** The design's moving parts. */
        val motion: List<Motion> = emptyList(),
        /** A remote drawing for the launcher to show under the words, in place of the shapes ([WidgetBrim.document]). */
        val live: ByteArray? = null,
    )

    /** What a design's drawing returns about its chips. */
    private data class Chips(val fromBottom: Float, val right: Float = 12f, val quickWidth: Float = 40f,
        val dark: Boolean = false, val rail: Boolean = false, val motion: List<Motion> = emptyList(),
        val live: ByteArray? = null)

    /**
     * The draft's chips: ✓ 28, the quick delay 40, ⋯ 28, four apart, ending 12dp from the right
     * ([chipShift] further left on a later page). The chips themselves are the card's; the label on
     * the quick delay is drawn in the draft's font over it.
     */
    private fun chipLabel(texts: MutableList<Text>, page: Page, fromBottom: Float,
        right: Float = page.width - 12f - page.chipShift) {
        val centre = right - 28f - 4f - 20f
        texts += Text(R.id.widget_colour_chip_label, page.quickLabel, 10.5f, Color.WHITE, centre,
            page.height - fromBottom + 4f, Align.CENTER)
    }

    // The drafts' colour bands and their names.
    fun bandName(minutes: Long): String = when {
        minutes <= 15 -> "Within 15 min"
        minutes <= 60 -> "Within the hour"
        minutes <= 240 -> "Within 4 h"
        else -> "More than 4 h"
    }

    fun band(minutes: Long): Int = when {
        minutes <= 15 -> 0
        minutes <= 60 -> 1
        minutes <= 240 -> 2
        else -> 3
    }

    /** The drafts' countdown: "In 2h 25m", "In 40m". */
    fun countdown(minutes: Long): String =
        if (minutes >= 60) "In ${minutes / 60}h ${minutes % 60}m" else "In ${minutes.coerceAtLeast(0)}m"

    /**
     * A colour as the drafts used it: a dark one (his crimson, #BF0A30) is lifted to full brightness
     * so it glows on the glass, as the drafts showed it (#FF2D4F).
     */
    fun lifted(color: Int): Int {
        // His crimson exactly as the drafts lifted it.
        if (color and 0xFFFFFF == 0xBF0A30) return 0xFFFF2D4F.toInt()
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (hsv[2] >= 0.85f) return color or (0xFF shl 24)
        hsv[2] = 1f
        hsv[1] = minOf(hsv[1], 0.82f)
        return Color.HSVToColor(hsv)
    }

    /** The drafts' text colour on a colour: near-black on a light one, white on a dark one. */
    fun onColour(color: Int): Int {
        val l = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return if (l > 150) 0xFF0B0C0E.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * t).roundToInt()
        return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }

    private fun lighten(c: Int, t: Float) = mix(c, Color.WHITE, t)
    private fun darken(c: Int, t: Float) = mix(c, Color.BLACK, t)
    private fun alpha(c: Int, a: Float) = (c and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    private val WHITE_88 = alpha(Color.WHITE, 0.88f)
    private val WHITE_90 = alpha(Color.WHITE, 0.9f)
    private val WHITE_50 = alpha(Color.WHITE, 0.5f)
    private val WHITE_60 = alpha(Color.WHITE, 0.6f)

    /** The space between the countdown and the ↻ badge after it. */
    private const val REPEAT_GAP = 6f

    /** The ↻ badge's size: a step under the countdown's 13, as the other designs set it under the name. */
    private const val REPEAT_SIZE = 12f

    /**
     * The ↻ badge [REPEAT_GAP] after a left-aligned countdown ([countdown] at [x], [baseline], ExtraBold
     * 13), in [color]: a repeating alarm comes round again, which is why a long move can be refused.
     * Left out when it would pass [right].
     */
    private fun repeatAfter(texts: MutableList<Text>, page: Page, countdown: String, x: Float, baseline: Float,
        color: Int, right: Float, size: Float = REPEAT_SIZE) {
        val badge = page.repeat ?: return
        val left = x + page.measure(Face.BODY_800, 13f, countdown, 0f) + REPEAT_GAP
        if (left + page.measure(Face.BODY_800, size, badge, 0f) > right) return
        texts += Text(R.id.widget_colour_repeat, badge, size, color, left, baseline, face = Face.BODY_800)
    }

    /** The object drafts' ↻ badge (2026-10-19): body ExtraBold 11, a step under the countdown. */
    private const val OBJECT_REPEAT_SIZE = 11f
    private val WHITE_55 = alpha(Color.WHITE, 0.55f)

    /** Draws in the drafts' dp coordinates at [u] pixels a dp, with the drafts' canvas glow. */
    private class Pen(val canvas: Canvas, val u: Float) {
        fun rr(x: Float, y: Float, w: Float, h: Float, r: Float) = Path().apply {
            addRoundRect(RectF(x * u, y * u, (x + w) * u, (y + h) * u), r * u, r * u, Path.Direction.CW)
        }

        fun circle(cx: Float, cy: Float, r: Float) = Path().apply { addCircle(cx * u, cy * u, r * u, Path.Direction.CW) }
        fun oval(cx: Float, cy: Float, rx: Float, ry: Float) = Path().apply {
            addOval(RectF((cx - rx) * u, (cy - ry) * u, (cx + rx) * u, (cy + ry) * u), Path.Direction.CW)
        }

        /** A path drawn in dp, as the drafts' canvas paths are. */
        fun shape(block: Shape.() -> Unit) = Shape(u).apply(block).path

        class Shape(private val u: Float) {
            val path = Path()
            fun moveTo(x: Float, y: Float) = path.moveTo(x * u, y * u)
            fun lineTo(x: Float, y: Float) = path.lineTo(x * u, y * u)
            fun quadTo(x1: Float, y1: Float, x: Float, y: Float) = path.quadTo(x1 * u, y1 * u, x * u, y * u)
            fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) =
                path.cubicTo(x1 * u, y1 * u, x2 * u, y2 * u, x * u, y * u)
            fun close() = path.close()
        }
        fun rect(x: Float, y: Float, w: Float, h: Float) = Path().apply { addRect(x * u, y * u, (x + w) * u, (y + h) * u, Path.Direction.CW) }

        fun fill(path: Path, color: Int) = canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        fun fill(path: Path, shader: Shader, glowColor: Int? = null, blur: Float = 0f) {
            if (glowColor != null) glow(path, glowColor, blur)
            canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })
        }

        fun fillGlow(path: Path, color: Int, glowColor: Int, blur: Float) {
            glow(path, glowColor, blur)
            fill(path, color)
        }

        fun stroke(path: Path, color: Int, width: Float) = canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width * u
            this.color = color
        })

        /** An arc of a circle, [sweep] degrees from [start] (clockwise, 0 at three o'clock), stroked. */
        fun strokeArc(cx: Float, cy: Float, r: Float, start: Float, sweep: Float, color: Int, width: Float) =
            canvas.drawArc(RectF((cx - r) * u, (cy - r) * u, (cx + r) * u, (cy + r) * u), start, sweep, false,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = width * u
                    strokeCap = Paint.Cap.ROUND
                    this.color = color
                })

        /**
         * The drafts' canvas glow: the shape again behind itself in [color], blurred. A canvas
         * `shadowBlur` of [blur] is a Gaussian of sigma blur / 2 in the canvas's own pixels, which
         * the drafts drew at three a dp, so sigma blur / 6 dp; a blur filter's radius r has sigma
         * 0.57735 r + 0.5 (in pixels).
         */
        fun glow(path: Path, color: Int, blur: Float) {
            val radius = ((blur / 6f * u - 0.5f) / 0.57735f).coerceAtLeast(0.1f)
            canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                maskFilter = android.graphics.BlurMaskFilter(radius, android.graphics.BlurMaskFilter.Blur.NORMAL)
            })
        }

        fun linear(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray) =
            LinearGradient(x0 * u, y0 * u, x1 * u, y1 * u, colors, stops, Shader.TileMode.CLAMP)

        fun radial(cx: Float, cy: Float, r: Float, colors: IntArray, stops: FloatArray) =
            RadialGradient(cx * u, cy * u, r * u, colors, stops, Shader.TileMode.CLAMP)
    }

    /** The draft's `timeWithAp`: the time in [view], then AM/PM in body ExtraBold 11 three dp after it. */
    private fun timeWithAp(texts: MutableList<Text>, page: Page, view: Int, size: Float, x: Float, baseline: Float,
        color: Int, apColor: Int, align: Align = Align.LEFT, right: Float = page.width - 10f, minScale: Float = 0.6f) {
        // The time and AM/PM keep inside [right]: a wide time ("10:45") steps down from the draft's size
        // rather than spilling out of its tile (the draft spilled).
        val apWidth = page.amPm?.let { 3f + page.measure(Face.BODY_800, 11f, it, 0f) } ?: 0f
        val wide = page.measure(Face.TALL_900, size, page.time, 0f) + apWidth
        val fitted = if (x + wide <= right) size
            else size * ((right - x - apWidth) / (wide - apWidth)).coerceIn(minScale, 1f)
        texts += Text(view, page.time, fitted, color, x, baseline, align)
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, apColor, x, baseline, align) }
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.S)
    fun draw(design: UpNextDesign, page: Page, unit: Float): Drawn {
        val bitmap = Bitmap.createBitmap((page.width * unit).roundToInt().coerceAtLeast(1),
            (page.height * unit).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val pen = Pen(Canvas(bitmap), unit)
        val texts = ArrayList<Text>()
        // No drawn card: the widget's own glass (Opacity, tint) shows behind the shapes.
        pen.canvas.clipPath(pen.rr(0f, 0f, page.width, page.height, page.radius))
        val chips = when (design) {
            UpNextDesign.COLOUR_TILES -> Chips(tiles(pen, page, texts))
            UpNextDesign.FILL_COLUMN -> Chips(column(pen, page, texts))
            UpNextDesign.BATTERY -> Chips(battery(pen, page, texts))
            UpNextDesign.HOURGLASS -> Chips(hourglass(pen, page, texts))
            UpNextDesign.CANDLE -> Chips(candle(pen, page, texts))
            UpNextDesign.LAVA_LAMP -> Chips(lava(pen, page, texts), dark = true)
            UpNextDesign.SOLID_TIME -> Chips(solidTime(pen, page, texts))
            UpNextDesign.COMET -> comet(pen, page, texts)
            UpNextDesign.LANTERN -> lantern(pen, page, texts)
            UpNextDesign.WATERFALL -> waterfall(pen, page, texts)
            UpNextDesign.DROPLET -> droplet(pen, page, texts)
            UpNextDesign.FOGGED_GLASS -> fogged(pen, page, texts)
            UpNextDesign.STORM -> storm(pen, page, texts)
            UpNextDesign.WISP -> wisp(pen, page, texts)
            UpNextDesign.BRIM -> brim(pen, page, texts)
            else -> Chips(25f)
        }
        return Drawn(bitmap, texts, chips.fromBottom, chips.right, chips.quickWidth, chips.dark, chips.rail, chips.motion,
            chips.live)
    }

    // ---- Brim (2026-11-21), from its approved draft. See [WidgetBrim]: its pictures and its
    // motion are the draft's own, and are not to be reworked here.

    /** Brim's finished stills and drawings, kept while nothing that shapes them changes. */
    private val brimStills = object : LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 24
    }
    private val brimDrawings = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 3
    }

    /**
     * Where finished drawings are also kept on disk (the app's cache), set by the widget's page code: Android often
     * ends Ringwise's process between taps, and the first tap after that must not wait for a loop to be drawn again.
     */
    @Volatile var brimDir: java.io.File? = null
    private const val BRIM_FILES = 4
    private const val BRIM_STILL_FILES = 48

    /**
     * Part of every kept still's and drawing's key, so a change to how pictures are checked leaves behind what was
     * kept under the old check. 3 (2026-11-24, 17:45): pictures checked over the whole card; anything kept before was
     * never checked (one broken loop played on Rohit's Pixel from 17:08 to 17:13 that day). The check inside the
     * digits' outline ([WidgetBrim.whole]) followed at 18:08, still under 3; 4 (18:48) leaves behind what passed only
     * the whole-card check.
     */
    const val BRIM_CACHE_VERSION = 5

    /** Tests only: while [brimRecordKeys] is on, every key a still or drawing was looked up by, newest last. */
    @androidx.annotation.VisibleForTesting
    @Volatile var brimRecordKeys = false
    @androidx.annotation.VisibleForTesting
    val brimKeysSeen: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())

    /** Tests only: forgets what is kept in memory, as a fresh process would. */
    @androidx.annotation.VisibleForTesting
    fun brimForgetMemory() {
        synchronized(brimStills) { brimStills.clear() }
        synchronized(brimDrawings) { brimDrawings.clear() }
    }

    internal fun brimFile(key: String, kind: String = "drawing"): java.io.File? = brimDir?.let { dir ->
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        java.io.File(dir, digest.take(10).joinToString("") { "%02x".format(it) } + ".$kind")
    }

    /**
     * A later page's still, from memory, else from disk, else drawn and kept in both. Measured on Rohit's Pixel on
     * 2026-11-21: a freshly started Ringwise took 6.9 s to draw his twenty Brim pages, about 3 s of it these stills
     * (each one starts the graphics chip and blurs its digits), and his widget stood empty meanwhile. A repeating
     * alarm far off has the same still every day, so nearly every one is on disk.
     */
    private fun brimStill(key: String, make: () -> Bitmap?): Bitmap? {
        if (brimRecordKeys) brimKeysSeen += "still:$key"
        synchronized(brimStills) { brimStills[key] }?.takeIf { !it.isRecycled }?.let { return it }
        val file = brimFile(key, "still")
        val kept = runCatching {
            file?.takeIf { it.isFile && it.length() > 0 }?.let { it.setLastModified(System.currentTimeMillis()); android.graphics.BitmapFactory.decodeFile(it.path) }
        }.getOrNull()
        val still = kept ?: make()?.also { made ->
            runCatching {
                file ?: return@runCatching
                file.parentFile?.mkdirs()
                val part = java.io.File(file.path + ".part")
                part.outputStream().use { made.compress(Bitmap.CompressFormat.PNG, 100, it) }
                part.renameTo(file)
                file.parentFile?.listFiles { f -> f.name.endsWith(".still") }?.sortedByDescending { it.lastModified() }
                    ?.drop(BRIM_STILL_FILES)?.forEach { it.delete() }
            }
        }
        return still?.also { synchronized(brimStills) { brimStills[key] = it } }
    }

    private fun brimDrawing(key: String, make: () -> ByteArray?): ByteArray? =
        (if (brimRecordKeys) brimKeysSeen.add("drawing:$key") else false).let { synchronized(brimDrawings) { brimDrawings[key] } }
            ?: runCatching {
                brimFile(key)?.takeIf { it.isFile && it.length() > 0 }?.let { it.setLastModified(System.currentTimeMillis()); it.readBytes() }
            }.getOrNull()?.also { synchronized(brimDrawings) { brimDrawings[key] = it } }
            ?: make()?.also { bytes ->
                synchronized(brimDrawings) { brimDrawings[key] = bytes }
                runCatching {
                    val file = brimFile(key) ?: return@runCatching
                    file.parentFile?.mkdirs()
                    val part = java.io.File(file.path + ".part")
                    part.writeBytes(bytes)
                    part.renameTo(file)
                    file.parentFile?.listFiles { f -> f.name.endsWith(".drawing") }?.sortedByDescending { it.lastModified() }
                        ?.drop(BRIM_FILES)?.forEach { it.delete() }
                }
            }

    // Brim: one row of very tall glass digits across the card, the alarm's colour a glowing liquid in them whose
    // level is the closeness. Name and countdown above, AM/PM and the ↻ badge under the countdown, the next alarm
    // and the buttons below: every word where the draft has it, measured from the draft page (a 216 × 195 dp card;
    // what the draft anchors to the right or the bottom is measured from there). The page it is given is the
    // card as the launcher shows it (see [BRIM_HOST_SPARE_DP]); a card smaller than the draft's gets the whole
    // design smaller by the same share, its buttons alone keeping their size.
    private fun brim(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val w = page.width
        val h = page.height
        // The buttons keep their size, so on a short card the digits (which end 153 dp down the draft) also shrink
        // until they stand 4 dp clear of them.
        val k = minOf(1f, w / 216f, h / 195f, (h - 19f - 14f - 4f) / 153f)
        // The buttons' middle from the card's bottom: the draft's 22.8 dp, and never nearer the edge than 5 dp.
        val chipsUp = maxOf(22.8f * k, 19f)
        val countdown = countdown(page.minutes)
        val countdownWidth = page.measure(Face.BODY_800, 13f * k, countdown, 0f)
        texts += Text(R.id.widget_colour_label, page.label, 13f * k, alpha(Color.WHITE, 0.92f), 14f * k, 22.8f * k, face = Face.BODY_700,
            maxWidth = minOf(118f * k, w - 14f * k - countdownWidth - 14f * k - 8f * k))
        texts += Text(R.id.widget_colour_countdown, countdown, 13f * k, page.ink ?: c, w - 14f * k, 22.8f * k, Align.RIGHT, face = Face.BODY_800)
        val badgeWidth = page.repeat?.let {
            texts += Text(R.id.widget_colour_repeat, it, 10.5f * k, WHITE_55, w - 14f * k, 40.6f * k, Align.RIGHT, face = Face.BODY_700)
            page.measure(Face.BODY_700, 10.5f * k, it, 0f) + 2.3f * k
        } ?: 0f
        page.amPm?.let {
            texts += Text(R.id.widget_colour_ampm, it, 11.5f * k, alpha(Color.WHITE, 0.88f), w - 14f * k - badgeWidth, 40.4f * k, Align.RIGHT,
                face = Face.BODY_800)
        }
        // The next alarm's time, where the buttons leave it room (a later page's fourth button does not).
        page.later.firstOrNull()?.let { "then ${it.time}" }
            ?.takeIf { page.measure(Face.BODY_700, 11.5f * k, it, 0f) <= chipsLeftOf(page, 10f, 52f) - 14f * k - 4f }?.let {
                texts += Text(R.id.widget_colour_note_4, it, 11.5f * k, alpha(Color.WHITE, 0.62f), 14f * k, h - chipsUp + 5.1f * k, face = Face.BODY_700)
            }
        // The buttons: the draft's row ends 10 dp from the right, centred 22.8 dp up, its middle button 52 dp wide.
        if (page.quickShown) {
            val right = w - 10f - page.chipShift
            texts += Text(R.id.widget_colour_chip_label, page.quickLabel, 12.5f, Color.WHITE,
                right - (if (page.adjustShown) 28f + 4f else 0f) - 26f, h - chipsUp + 4.5f, Align.CENTER)
        }
        // The time is the picture, so its word is only the tap target that opens the alarm.
        texts += Text(R.id.widget_colour_time_tall, page.time, 8f, 0x00FFFFFF, 12f * k, 152f * k, face = Face.BODY_800,
            hit = RectF(12f * k, 58f * k, w - 12f * k, 153f * k))
        val live = page.liveUnit > 0f
        // The tiny draw that only lists the words skips the glass.
        if (pen.u < 0.5f) return Chips(chipsUp, right = 10f, quickWidth = 52f)
        val face = page.place?.invoke(Text(R.id.widget_colour_note_1, "0", 86f, Color.WHITE, 0f, 0f, face = Face.TALL_900))?.paint?.typeface
        // A dark colour he picked himself keeps its colour in the deep liquid, where the draft's goes near black.
        val deep = if (page.ink != null && FloatArray(3).also { Color.colorToHSV(c, it) }[2] < 0.85f) WidgetBrim.PICKED_DEEP else 0f
        fun scene(u: Float) = WidgetBrim.Scene((w * u).roundToInt().coerceAtLeast(1), (h * u).roundToInt().coerceAtLeast(1), u * k, c,
            if (page.active || page.progress >= 1f) WidgetBrim.closeness(page.minutes) else 0f, WidgetBrim.pace(page.minutes), page.time, face, deep = deep)
        if (live) {
            val made = scene(page.liveUnit)
            val moves = page.liveMoves
            val seconds = WidgetBrim.loopSeconds(page.minutes)
            val key = listOf(BRIM_CACHE_VERSION, made.width, made.height, made.pxPerDp, c, made.close, made.pace, page.time, moves, seconds, WidgetBrim.FRAMES, deep).joinToString("|")
            val drawing = brimDrawing(key) {
                val started = System.nanoTime()
                val phases = if (moves) List(WidgetBrim.FRAMES) { WidgetBrim.TAU * it / WidgetBrim.FRAMES } else listOf(0f)
                val frames = runCatching { WidgetBrim.pictures(made, phases) }
                    .onFailure { android.util.Log.w("RingwiseWidget", "brim: the glass could not be drawn", it) }.getOrNull()
                    ?: return@brimDrawing null
                val drawnMs = (System.nanoTime() - started) / 1_000_000
                // Too many pictures for the launcher's player at this size: the still, rather than a softer loop.
                (WidgetBrim.document(frames, seconds) ?: WidgetBrim.document(frames.take(1), seconds)).also { bytes ->
                    android.util.Log.d("RingwiseWidget", "brim: ${frames.size} pictures ${made.width}x${made.height} drawn in $drawnMs ms, " +
                        "drawing ${bytes?.size?.div(1024)} KB after ${(System.nanoTime() - started) / 1_000_000} ms, part that moves ${if (moves) WidgetBrim.movingBox(frames) else null}")
                    frames.forEach { it.recycle() }
                }
            }
            if (drawing != null) return Chips(chipsUp, right = 10f, quickWidth = 52f, live = drawing)
        }
        // A still, a step sharper than asked: reused across the small shifts in a page's sharpness from minute to minute.
        val uq = ceil(pen.u * 8f) / 8f
        val still = scene(uq)
        val key = listOf(BRIM_CACHE_VERSION, still.width, still.height, still.pxPerDp, c, still.close, still.pace, page.time, deep).joinToString("|")
        val picture = brimStill(key) {
            runCatching { WidgetBrim.pictures(still, listOf(0f))[0] }
                .onFailure { android.util.Log.w("RingwiseWidget", "brim: the glass could not be drawn", it) }.getOrNull()
        } ?: WidgetBrim.plainDigits(still)
        pen.canvas.drawBitmap(picture, null, RectF(0f, 0f, pen.canvas.width.toFloat(), pen.canvas.height.toFloat()),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return Chips(chipsUp, right = 10f, quickWidth = 52f)
    }

    /**
     * How much taller a launcher may report a widget than it shows it. Pixel Launcher reports Rohit's two-row
     * widget as 214 dp and shows 202 (measured on his Pixel, 2026-11-21: 562 px reported, 530 on screen). A page
     * is drawn at the reported height and the launcher centres it, so 6 dp at its top and bottom are never seen.
     * Brim's words and buttons stand at the draft's distances from the card's real edges, so its page is this
     * much shorter than reported, centred the same way; on a launcher that reports the true height it keeps 6 dp
     * clear at the top and the bottom.
     */
    const val BRIM_HOST_SPARE_DP = 12f

    /** Where a row of buttons ending [right] dp from the card's right edge begins, its middle button [quick] dp wide. */
    private fun chipsLeftOf(page: Page, right: Float, quick: Float): Float =
        page.width - right - page.chipShift - 28f - (if (page.quickShown) 4f + quick else 0f) - (if (page.adjustShown) 4f + 28f else 0f)

    // Colour tiles: the alarm on the page is a big tile in its colour; the next three are small tiles.
    private fun tiles(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        val ink = onColour(c)
        val w = page.width
        val bigW = w - 90f
        val bigH = page.height - 61f
        pen.fill(pen.rr(10f, 10f, bigW, bigH, 18f),
            pen.linear(10f, 10f, 10f + bigW, 10f + bigH, intArrayOf(lighten(c, 0.3f), c, darken(c, 0.25f)), floatArrayOf(0f, 0.55f, 1f)),
            alpha(c, 0.6f), 18f)
        pen.canvas.save()
        pen.canvas.clipPath(pen.rr(10f, 10f, bigW, bigH, 18f))
        pen.fill(pen.rect(10f, 10f, bigW, 2f), alpha(Color.WHITE, 0.18f))
        pen.canvas.restore()
        texts += Text(R.id.widget_colour_label, page.label, 13f, ink, 22f, 32f, maxWidth = w - 110f)
        timeWithAp(texts, page, R.id.widget_colour_time_tall, 58f, 21f, 94f, ink, ink, right = w - 88f)
        val countdown = countdown(page.minutes)
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, ink, 22f, 122f)
        val softInk = alpha(if (ink == 0xFFFFFFFF.toInt()) Color.WHITE else Color.BLACK, 0.6f)
        // Inside the big tile: no further right than the name may run.
        repeatAfter(texts, page, countdown, 22f, 122f, softInk, right = w - 88f)
        texts += Text(R.id.widget_colour_note_1, bandName(page.minutes).uppercase(), 9f, softInk, 22f, 139f)
        val tx = w - 74f
        val tileViews = listOf(
            R.id.widget_colour_tile_1_time to R.id.widget_colour_tile_1_name,
            R.id.widget_colour_tile_2_time to R.id.widget_colour_tile_2_name,
            R.id.widget_colour_tile_3_time to R.id.widget_colour_tile_3_name,
        )
        page.later.take(3).forEachIndexed { i, a ->
            val y = 10f + i * 48f
            pen.fill(pen.rr(tx, y, 64f, 44f, 12f), alpha(a.color, 0.88f))
            val k = onColour(a.color)
            // One tap target per tile, the whole tile: each target carries its own action in the update.
            texts += Text(tileViews[i].first, a.time, 17f, k, tx + 9f, y + 21f, flipTo = a.index, hit = RectF(tx, y, tx + 64f, y + 44f))
            texts += Text(tileViews[i].second, a.label, 9.5f,
                alpha(if (k == 0xFFFFFFFF.toInt()) Color.WHITE else Color.BLACK, 0.7f), tx + 9f, y + 36f, maxWidth = 50f)
        }
        chipLabel(texts, page, 25f)
        return 25f
    }

    // Fill column: a glass column fills with the colour as the alarm nears, past ticks where the colour changes.
    private fun column(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        val x = 16f
        val y = 14f
        val w = 36f
        val h = page.height - 28f
        val level = (1f - page.minutes / 300f).coerceIn(0.06f, 1f).let { if (page.active) it else 0.06f }
        pen.fill(pen.rr(x, y, w, h, 18f), alpha(Color.WHITE, 0.05f))
        pen.stroke(pen.rr(x, y, w, h, 18f), alpha(Color.WHITE, 0.14f), 1.2f)
        pen.canvas.save()
        pen.canvas.clipPath(pen.rr(x + 3f, y + 3f, w - 6f, h - 6f, 15f))
        val top = y + 3f + (h - 6f) * (1f - level)
        pen.fill(pen.rect(x, top, w, h),
            pen.linear(0f, top, 0f, y + h, intArrayOf(lighten(c, 0.5f), c, darken(c, 0.35f)), floatArrayOf(0f, 0.2f, 1f)),
            c, 16f)
        pen.fill(pen.rect(x, top, w, 1.5f), WHITE_50)
        pen.fill(pen.rect(x + 8f, top + 6f, 4f, (y + h - top - 14f).coerceAtLeast(0f)), alpha(Color.WHITE, 0.25f))
        pen.canvas.restore()
        val notes = listOf(R.id.widget_colour_note_1, R.id.widget_colour_note_2, R.id.widget_colour_note_3)
        listOf(240f to "4h", 60f to "1h", 15f to "15m").forEachIndexed { i, (m, s) ->
            val yy = y + 3f + (h - 6f) * (m / 300f)
            pen.fill(pen.rect(x + w + 3f, yy, 6f, 1.2f), alpha(Color.WHITE, 0.45f))
            texts += Text(notes[i], s, 9f, WHITE_50, x + w + 12f, yy + 3.5f)
        }
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 86f, 34f, maxWidth = page.width - 98f)
        timeWithAp(texts, page, R.id.widget_colour_time_tall, 62f, 85f, 96f, Color.WHITE, c)
        val countdown = countdown(page.minutes)
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, c, 86f, 118f)
        repeatAfter(texts, page, countdown, 86f, 118f, WHITE_60, right = page.width - 12f)
        page.later.firstOrNull()?.let {
            texts += Text(R.id.widget_colour_note_4, "then ${it.time} ${it.label}", 11f, WHITE_60, 86f, 140f, maxWidth = page.width - 98f)
        }
        chipLabel(texts, page, 25f)
        return 25f
    }

    // Battery: twelve 20-minute cells of the last four hours; it fills in the colour as the alarm comes
    // (Rohit's choice over the draft, which drained: empty 4 h or more away, full when due or ringing).
    private fun battery(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        val x = 14f
        val y = 40f
        val w = page.width - 40f
        val h = 50f
        val cells = 12
        // No "N × 20 min" note beside the name: the countdown under the cells already says how long
        // in hours and minutes, as every design does (Rohit, 2026-10-19).
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 16f, 28f, maxWidth = page.width - 14f - 16f)
        pen.stroke(pen.rr(x, y, w, h, 12f), alpha(Color.WHITE, 0.35f), 2f)
        pen.fill(pen.rr(x + w + 2f, y + 16f, 6f, 18f, 3f), alpha(Color.WHITE, 0.35f))
        val lit = when {
            page.active -> (cells - ceil(page.minutes / 20.0).toInt()).coerceIn(0, cells)
            page.progress >= 1f -> cells
            else -> 0
        }
        val cw = (w - 10f - (cells - 1) * 2.5f) / cells
        for (i in 0 until cells) {
            val cx = x + 5f + i * (cw + 2.5f)
            val cell = pen.rr(cx, y + 5f, cw, h - 10f, 3.5f)
            if (i < lit) {
                pen.fill(cell, pen.linear(0f, y + 5f, 0f, y + h - 5f, intArrayOf(lighten(c, 0.35f), c), floatArrayOf(0f, 1f)), c, 8f)
            } else {
                pen.fill(cell, alpha(Color.WHITE, 0.05f))
            }
        }
        timeWithAp(texts, page, R.id.widget_colour_time_tall, 54f, 15f, 150f, Color.WHITE, c)
        texts += Text(R.id.widget_colour_countdown, countdown(page.minutes), 13f, c, page.width - 14f, 116f, Align.RIGHT)
        // The ↻ badge on its own line under the countdown, right-aligned with it and the "then" line:
        // beside the countdown the big time leaves no room. Left out if it would come within
        // [REPEAT_GAP] of the time's digits, which reach up beside this column.
        page.repeat?.let { badge ->
            val time = texts.last { it.view == R.id.widget_colour_time_tall }
            val timeRight = time.x + page.measure(Face.TALL_900, time.sizeDp, time.text, 0f)
            if (page.width - 14f - page.measure(Face.BODY_800, REPEAT_SIZE, badge, 0f) >= timeRight + REPEAT_GAP) {
                texts += Text(R.id.widget_colour_repeat, badge, REPEAT_SIZE, WHITE_60, page.width - 14f, 132f, Align.RIGHT,
                    face = Face.BODY_800)
            }
        }
        page.later.firstOrNull()?.let {
            texts += Text(R.id.widget_colour_note_2, "then ${it.time}", 11f, WHITE_55, page.width - 14f, 150f, Align.RIGHT)
        }
        chipLabel(texts, page, 19f)
        return 19f
    }

    // The object designs Rohit picked on 2026-10-19 (Round 25 of docs/widget-pairing-polish.md):
    // Hourglass, Candle, Lava lamp and Solid time, drawn from their drafts.

    /** The left edge of the three chips ([chipLabel]'s row), in dp from the widget's left. */
    private fun chipsLeft(page: Page) = page.width - 12f - page.chipShift - 28f - 4f - 40f - 4f - 28f

    /** How close the alarm is for the object designs: 0 five hours or more away, 1 when due or ringing. */
    private fun closeness(page: Page): Float = when {
        page.active -> (1f - page.minutes / 300f).coerceIn(0f, 1f)
        page.progress >= 1f -> 1f
        else -> 0f
    }

    // Hourglass: the sand is the alarm's colour; the top bulb holds what is left of the last five
    // hours and runs into the bottom bulb as the alarm comes.
    private fun hourglass(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        val p = closeness(page)
        val cx = page.width - 40f
        val top = 22f
        val bot = page.height - 55f
        val neck = (top + bot) / 2f
        pen.fill(pen.rect(0f, 0f, page.width, page.height),
            pen.radial(cx, bot - 10f, 70f, intArrayOf(alpha(c, 0.18f + 0.25f * p), alpha(c, 0.18f + 0.25f * p), alpha(c, 0f)),
                floatArrayOf(0f, 4f / 70f, 1f)))
        val glass = pen.shape {
            moveTo(cx - 23f, top)
            cubicTo(cx - 25f, top + 34f, cx - 4f, neck - 16f, cx - 2.5f, neck)
            cubicTo(cx - 4f, neck + 16f, cx - 25f, bot - 34f, cx - 23f, bot)
            lineTo(cx + 23f, bot)
            cubicTo(cx + 25f, bot - 34f, cx + 4f, neck + 16f, cx + 2.5f, neck)
            cubicTo(cx + 4f, neck - 16f, cx + 25f, top + 34f, cx + 23f, top)
            close()
        }
        pen.fill(glass, alpha(Color.WHITE, 0.05f))
        pen.canvas.save()
        pen.canvas.clipPath(glass)
        val sand = pen.linear(cx - 24f, 0f, cx + 24f, 0f,
            intArrayOf(darken(c, 0.3f), lighten(c, 0.3f), c, darken(c, 0.4f)), floatArrayOf(0f, 0.35f, 0.6f, 1f))
        // The top bulb: what is left, resting on the neck.
        val left = 1f - p
        val surface = neck - (neck - top - 8f) * left
        if (left > 0.01f) {
            pen.fill(pen.rect(cx - 30f, surface, 60f, neck - surface + 2f), sand)
            pen.fill(pen.rect(cx - 30f, surface, 60f, 1.2f), alpha(Color.WHITE, 0.35f))
        }
        // The bottom bulb: what has run, a mound.
        val mound = bot - (6f + (bot - neck - 14f) * p)
        pen.fill(pen.shape {
            moveTo(cx - 30f, bot + 2f)
            lineTo(cx - 30f, mound + 8f)
            quadTo(cx, mound - 6f, cx + 30f, mound + 8f)
            lineTo(cx + 30f, bot + 2f)
            close()
        }, sand, c, 14f)
        if (left > 0.01f && p > 0f) pen.fill(pen.rect(cx - 0.8f, neck, 1.6f, mound - neck + 2f), lighten(c, 0.2f))
        pen.canvas.restore()
        pen.stroke(glass, alpha(Color.WHITE, 0.32f), 1.3f)
        pen.fill(pen.rect(cx - 17f, top + 6f, 2.5f, 22f), alpha(Color.WHITE, 0.22f))
        pen.fill(pen.rect(cx - 17f, bot - 30f, 2.5f, 20f), alpha(Color.WHITE, 0.22f))
        for (y in floatArrayOf(top - 8f, bot)) {
            val cap = pen.rr(cx - 29f, y, 58f, 8f, 4f)
            pen.fill(cap, pen.linear(0f, y, 0f, y + 8f, intArrayOf(0xFF5B5E66.toInt(), 0xFF2A2C31.toInt(), 0xFF16171A.toInt()),
                floatArrayOf(0f, 0.5f, 1f)))
            pen.stroke(cap, alpha(Color.WHITE, 0.15f), 1f)
        }
        // The words keep left of the hourglass's caps.
        val right = cx - 29f - 4f
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 16f, 32f, maxWidth = right - 16f - 3f)
        timeWithAp(texts, page, R.id.widget_colour_time_tall, 64f, 15f, 96f, Color.WHITE, c, right = right, minScale = 0.3f)
        val countdown = countdown(page.minutes)
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, c, 16f, 120f)
        repeatAfter(texts, page, countdown, 16f, 120f, WHITE_60, right = right, size = OBJECT_REPEAT_SIZE)
        // Beside the chips, when there is room for it.
        val thenRoom = chipsLeft(page) - 6f - 16f
        page.later.firstOrNull()?.takeIf { thenRoom >= 40f }?.let {
            texts += Text(R.id.widget_colour_note_4, "then ${it.time}", 11f, WHITE_55, 16f, page.height - 20f, maxWidth = thenRoom)
        }
        chipLabel(texts, page, 25f)
        return 25f
    }

    // Candle: a candle in the alarm's colour burns down over the last five hours, past marks where
    // the colour changes; its flame grows and lights the card more near the end.
    private fun candle(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        val p = closeness(page)
        val cx = 37f
        val x = 20f
        val w = 34f
        val base = page.height - 23f
        // The wax's height over five hours: 112dp on the draft's 201.
        val span = page.height - 89f
        val wax = base - (14f + span * (1f - p))
        val flameScale = 1f + 0.45f * p
        val flameBase = wax - 7f
        val glowR = 70f + 30f * p
        pen.fill(pen.rect(0f, 0f, page.width, page.height),
            pen.radial(cx, flameBase - 10f, glowR, intArrayOf(alpha(lighten(c, 0.4f), 0.38f + 0.3f * p),
                alpha(c, 0.14f + 0.16f * p), alpha(c, 0f)), floatArrayOf(2f / glowR, 0.4f, 1f)))
        // The dish.
        pen.fill(pen.oval(cx, base + 3f, 27f, 7f),
            pen.linear(0f, base - 2f, 0f, base + 10f, intArrayOf(0xFF6D7079.toInt(), 0xFF1D1F24.toInt()), floatArrayOf(0f, 1f)))
        // The wax, lit from the flame.
        val body = pen.rr(x, wax, w, base - wax, 5f)
        pen.fill(body, pen.linear(x, 0f, x + w, 0f,
            intArrayOf(darken(c, 0.45f), lighten(c, 0.15f), c, darken(c, 0.5f)), floatArrayOf(0f, 0.3f, 0.55f, 1f)))
        pen.canvas.save()
        pen.canvas.clipPath(body)
        pen.fill(pen.rect(x, wax, w, 40f), pen.radial(cx, wax, 34f,
            intArrayOf(alpha(lighten(c, 0.7f), 0.85f), alpha(lighten(c, 0.7f), 0.85f), alpha(c, 0f)), floatArrayOf(0f, 1f / 34f, 1f)))
        pen.canvas.restore()
        pen.fill(pen.oval(cx, wax + 1f, 16f, 3.5f), lighten(c, 0.35f))
        for ((dx, longest) in listOf(-12f to 16f, 9f to 10f)) {
            val drip = minOf(longest, base - wax - 6f)
            if (drip > 3f) pen.fill(pen.rr(cx + dx, wax, 4f, drip, 2f), lighten(c, 0.2f))
        }
        // The wick and the flame.
        pen.stroke(pen.shape { moveTo(cx, wax); lineTo(cx + 0.5f, flameBase) }, 0xFF1A1410.toInt(), 1.6f)
        val fh = 24f * flameScale
        val fw = 8f * flameScale
        pen.fill(pen.shape {
            moveTo(cx, flameBase - fh)
            cubicTo(cx + fw * 0.4f, flameBase - fh * 0.55f, cx + fw, flameBase - fh * 0.25f, cx, flameBase + 2f)
            cubicTo(cx - fw, flameBase - fh * 0.25f, cx - fw * 0.4f, flameBase - fh * 0.55f, cx, flameBase - fh)
            close()
        }, pen.radial(cx, flameBase - fh * 0.35f, fh * 0.75f,
            intArrayOf(Color.WHITE, 0xFFFFF6D8.toInt(), lighten(c, 0.35f), c), floatArrayOf(0f, 0.35f, 0.75f, 1f)), c, 22f)
        // Marks where the colour changes.
        val notes = listOf(R.id.widget_colour_note_1, R.id.widget_colour_note_2, R.id.widget_colour_note_3)
        listOf(240f to "4h", 60f to "1h", 15f to "15m").forEachIndexed { i, (m, s) ->
            val y = base - (14f + span * (m / 300f))
            pen.fill(pen.rect(x + w + 5f, y, 6f, 1.2f), alpha(Color.WHITE, 0.4f))
            // On a small widget the chips' row can reach the lowest mark: its word gives way.
            val onChips = y + 3.5f > page.height - 25f - 14f - 1f && x + w + 14f + 18f > chipsLeft(page)
            if (!onChips) texts += Text(notes[i], s, 9f, WHITE_50, x + w + 14f, y + 3.5f)
        }
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 86f, 34f, maxWidth = page.width - 98f)
        timeWithAp(texts, page, R.id.widget_colour_time_tall, 62f, 85f, 96f, Color.WHITE, c, minScale = 0.3f)
        val countdown = countdown(page.minutes)
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, c, 86f, 118f)
        repeatAfter(texts, page, countdown, 86f, 118f, WHITE_60, right = page.width - 12f, size = OBJECT_REPEAT_SIZE)
        // Above the chips, on a widget tall enough for both.
        page.later.firstOrNull()?.takeIf { 140f + 4f <= page.height - 25f - 14f }?.let {
            texts += Text(R.id.widget_colour_note_4, "then ${it.time} ${it.label}", 11f, WHITE_60, 86f, 140f,
                maxWidth = page.width - 98f)
        }
        chipLabel(texts, page, 25f)
        return 25f
    }

    // Lava lamp: the whole card is lava in the alarm's colour. Far off a little rests at the bottom;
    // as the alarm comes it rises, more blobs float up, and the card fills.
    private fun lava(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val all = pen.rect(0f, 0f, w, h)
        pen.fill(all, pen.linear(0f, 0f, 0f, h, intArrayOf(alpha(darken(c, 0.6f), 0.25f), alpha(darken(c, 0.3f), 0.55f)),
            floatArrayOf(0f, 1f)))
        val pool = h - (24f + 92f * p)
        val lava = pen.shape {
            moveTo(0f, h)
            lineTo(0f, pool + 6f)
            var x = 0f
            while (x <= w) {
                lineTo(x, pool + kotlin.math.sin(x / 22f) * 5f + kotlin.math.sin(x / 9f + 1f) * 2f)
                x += 6f
            }
            lineTo(w, h)
            close()
        }
        // The draft's blobs where the draft has them, more of them and bigger as the alarm comes. They
        // may float behind the big digits and the name (Rohit, so a long name keeps the draft's blobs);
        // a blob that would cover AM/PM or the countdown and its ↻ is left out. Moving blobs aside
        // instead stacked them into lumps with flat sides (Rohit's Pixel, 2026-10-19).
        val countdown = countdown(page.minutes)
        val timeWidth = page.measure(Face.TALL_900, 66f, page.time, 0f)
        val apWidth = page.amPm?.let { page.measure(Face.BODY_800, 11f, it, 0f) } ?: 0f
        val countdownRight = 16f + page.measure(Face.BODY_800, 13f, countdown, 0f) +
            (page.repeat?.let { REPEAT_GAP + page.measure(Face.BODY_800, OBJECT_REPEAT_SIZE, it, 0f) } ?: 0f)
        // The small words' boxes (left, top, right, bottom), 4 dp clear.
        val words = listOf(RectF(15f + timeWidth - 1f, 82f, 15f + timeWidth + 3f + apWidth + 4f, 98f),
            RectF(12f, 104f, countdownRight + 4f, 124f))
        val blobs = listOf(Triple(176f, 0.2f, 17f), Triple(150f, 0.55f, 14f), Triple(196f, 0.75f, 10f),
            Triple(128f, 0.3f, 9f), Triple(184f, 0.95f, 12f), Triple(40f, 0.12f, 11f), Triple(150f, 0.98f, 8f))
        val shown = 2 + (5f * p).roundToInt()
        val blobPaths = ArrayList<Path>()
        for ((x, rise, r) in blobs.take(shown)) {
            val size = r * (0.65f + 0.55f * p)
            val cy = pool - 12f - rise * (pool - 40f)
            val cx = x * w / 218f
            val box = RectF(cx - size, cy - size * 1.18f, cx + size, cy + size * 1.18f)
            if (words.any { RectF.intersects(it, box) }) continue
            blobPaths += pen.oval(cx, cy, size, size * 1.18f)
        }
        // The pool, then each blob over it in turn, each with its own glow, as the draft paints them:
        // a blob in front keeps a glowing edge over the one behind instead of melting into it (one
        // shape for all of them looked like colliding lumps on Rohit's Pixel, 2026-10-19).
        val lavaShader = pen.linear(0f, 30f, 0f, h, intArrayOf(lighten(c, 0.45f), c, darken(c, 0.4f)), floatArrayOf(0f, 0.45f, 1f))
        for (shape in listOf(lava) + blobPaths) pen.fill(shape, lavaShader, alpha(c, 0.85f), 18f)
        // The glass's sheen down the left, and a shade behind the words.
        pen.fill(pen.rect(8f, 0f, 40f, h), pen.linear(0f, 0f, 40f, 0f,
            intArrayOf(alpha(Color.WHITE, 0.1f), alpha(Color.WHITE, 0f)), floatArrayOf(0f, 1f)))
        pen.fill(all, pen.radial(60f, 80f, 120f, intArrayOf(alpha(Color.BLACK, 0.42f), alpha(Color.BLACK, 0.42f),
            alpha(Color.BLACK, 0f)), floatArrayOf(0f, 10f / 120f, 1f)))
        // The draft's text shadow: black at 60%, a canvas blur of 12 at three pixels a dp.
        val shade = listOf(Shadow(0f, 0f, 4f, alpha(Color.BLACK, 0.6f)))
        texts += Text(R.id.widget_colour_label, page.label, 13f, alpha(Color.WHITE, 0.95f), 16f, 30f, shadows = shade,
            maxWidth = w - 32f)
        texts += Text(R.id.widget_colour_time_tall, page.time, 66f, Color.WHITE, 15f, 94f, shadows = shade)
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, Color.WHITE, 15f, 94f, shadows = shade) }
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, Color.WHITE, 16f, 118f, shadows = shade)
        repeatAfter(texts, page, countdown, 16f, 118f, WHITE_60, right = w - 12f, size = OBJECT_REPEAT_SIZE)
        chipLabel(texts, page, 25f)
        return 25f
    }

    // Solid time: the time itself is the object, giant digits made of the alarm's colour with a
    // solid depth behind them. Only a few words go round it.
    private fun solidTime(pen: Pen, page: Page, texts: MutableList<Text>): Float {
        val c = page.accent
        pen.fill(pen.rect(0f, 0f, page.width, page.height), pen.radial(page.width / 2f, 104f, 110f,
            intArrayOf(alpha(c, 0.26f), alpha(c, 0.26f), alpha(c, 0f)), floatArrayOf(0f, 4f / 110f, 1f)))
        // The countdown sits beside the chips; where they leave no room, under the name.
        val countdown = countdown(page.minutes)
        val countdownLow = 16f + page.measure(Face.BODY_800, 13f, countdown, 0f) + 6f <= chipsLeft(page)
        // As big as fits: 132 on the draft, smaller for a wider time or a shorter widget. The digits
        // stand about three quarters of their size tall, and their depth goes 9.5 dp lower still.
        val baseline = minOf(142f, page.height - 25f - 14f - 4f - 9.5f - 6f)
        val top = if (countdownLow) 36f else 52f
        var size = 132f
        while ((page.measure(Face.TIME, size, page.time, 0f) > page.width - 50f || size * 0.75f > baseline - top) &&
            size > 24f) size -= 2f
        val x = 14f
        val depth = 10
        // The depth is the time again, ten times, stepping down and right and darkening away from the
        // face; over it the face's glow. A mask is one colour, so the face is the draft's gradient's
        // middle, not the gradient.
        val layers = (1..depth).map { i ->
            Shadow(0.7f * i, 0.95f * i, 0f, mix(darken(c, 0.62f), darken(c, 0.25f), 1f - i / depth.toFloat()))
        }
        texts += Text(R.id.widget_colour_time_tall, page.time, size, lighten(c, 0.25f), x, baseline, face = Face.TIME,
            shadows = listOf(Shadow(0f, 0f, 6f, alpha(c, 0.7f))) + layers)
        page.amPm?.let {
            val right = x + page.measure(Face.TIME, size, page.time, 0f)
            texts += Text(R.id.widget_colour_ampm, it, 12f, lighten(c, 0.3f), right + 6f, baseline - size * 0.62f,
                face = Face.BODY_800)
        }
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 16f, 26f, maxWidth = page.width - 68f)
        page.repeat?.let {
            texts += Text(R.id.widget_colour_repeat, it, OBJECT_REPEAT_SIZE, WHITE_60, page.width - 14f, 26f, Align.RIGHT,
                face = Face.BODY_800)
        }
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, c, 16f, if (countdownLow) page.height - 20f else 44f)
        chipLabel(texts, page, 25f)
        return 25f
    }

    // The alive designs, drawn from their drafts (2026-10-21, design drafts):
    // each has a moving part the launcher animates on its own. The drafts' blurs were drawn at two
    // canvas pixels a dp, so a draft blur of b is a Pen blur of 1.5 b and a word Shadow blur of b / 2.

    /** The biggest size at or under [start] at which [text] in the Time font is at most [maxWidth] wide and [maxCap] tall. */
    private fun fitTall(page: Page, text: String, start: Float, maxWidth: Float, maxCap: Float = Float.MAX_VALUE): Float {
        var size = start
        while ((page.measure(Face.TIME, size, text, 0f) > maxWidth || size * 0.75f > maxCap) && size > 24f) size -= 2f
        return size
    }

    /** The ↻ badge's width with its gap, when there is one. */
    private fun badgeRoom(page: Page): Float =
        page.repeat?.let { page.measure(Face.BODY_800, OBJECT_REPEAT_SIZE, it, 0f) + 8f } ?: 0f

    // Comet: the time inside a thin ring; a comet in the alarm's colour circles it once a minute, a
    // real second hand, and the ring fills behind it as the alarm comes. A dim moon goes the other way.
    private fun comet(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val r = minOf(w / 2f - 27f, (h - 37f) / 2f)
        val cx = w / 2f
        val cy = 14f + r
        val halo = 0.1f + 0.12f * p
        pen.fill(pen.rect(0f, 0f, w, h), pen.radial(cx, cy, r * 1.34f,
            intArrayOf(alpha(c, halo), alpha(c, halo), alpha(c, 0f)), floatArrayOf(0f, 0.04f, 1f)))
        // The track, and the part of it already behind us.
        pen.stroke(pen.circle(cx, cy, r), alpha(Color.WHITE, 0.1f), 1.5f)
        if (p > 0f) pen.strokeArc(cx, cy, r, -90f, 360f * p, alpha(c, 0.45f), 2f)
        // The words inside the ring: the name above the time, the countdown under it, where the draft
        // has them on its 82 dp ring and as far round a smaller one (a short widget's ring is smaller,
        // and its chips sit higher).
        val nameBase = cy - 0.634f * r
        val nameRoom = 2f * kotlin.math.sqrt(r * r - (cy - nameBase) * (cy - nameBase)) - 14f
        texts += Text(R.id.widget_colour_label, page.label, 11f, alpha(Color.WHITE, 0.85f), cx, nameBase, Align.CENTER,
            face = Face.BODY_700, maxWidth = nameRoom)
        val baseline = cy + 0.463f * r
        val size = fitTall(page, page.time, 132f, 1.6f * r, baseline - nameBase - 14f)
        texts += Text(R.id.widget_colour_time_tall, page.time, size, Color.WHITE, cx, baseline, Align.CENTER, face = Face.TIME,
            shadows = listOf(Shadow(0f, 0f, 8f, alpha(c, 0.6f))))
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, c, cx, baseline - size * 0.66f) }
        texts += Text(R.id.widget_colour_countdown, countdown(page.minutes), 13f, c, cx, cy + 0.732f * r, Align.CENTER)
        page.repeat?.let {
            texts += Text(R.id.widget_colour_repeat, it, OBJECT_REPEAT_SIZE, WHITE_60, w - 14f, 24f, Align.RIGHT, face = Face.BODY_800)
        }
        // The chips centred under the ring, four of them on a later page.
        val rowWidth = if (page.chipShift > 0f) 136f else 104f
        val right = cx + rowWidth / 2f
        chipLabel(texts, page, 21f, right = right - page.chipShift)
        // The comet and the moon ride the ring: the drawable's ring is 57.5/120 of its side.
        val side = r / 0.479f
        return Chips(21f, right = w - right, motion = listOf(
            Motion(R.id.widget_motion_comet, cx - side / 2f, cy - side / 2f, side, side, tint = c),
            Motion(R.id.widget_motion_moon, cx - side / 2f, cy - side / 2f, side, side, tint = c)))
    }

    // Lantern: a lamp hangs from the top and swings; its light, in the alarm's colour, sweeps across the
    // big digits under it, brighter as the alarm comes.
    private fun lantern(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 16f, 26f, maxWidth = w - 68f)
        page.repeat?.let {
            texts += Text(R.id.widget_colour_repeat, it, OBJECT_REPEAT_SIZE, WHITE_60, w - 14f, 26f, Align.RIGHT, face = Face.BODY_800)
        }
        // The lamp's drawing keeps the draft's 218 × 201 proportions, centred on the card; the time
        // stands clear of its bulb.
        val lampScale = minOf(w / 218f, h / 201f)
        val bulb = 62f * lampScale + (h - 201f * lampScale) / 2f
        val baseline = h - 41f
        val size = fitTall(page, page.time, 140f, w - 58f, baseline - bulb - 6f)
        texts += Text(R.id.widget_colour_time_tall, page.time, size, alpha(Color.WHITE, 0.9f), w / 2f, baseline, Align.CENTER, face = Face.TIME)
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, alpha(Color.WHITE, 0.7f), 0f, baseline - size * 0.66f) }
        // The countdown beside the chips, a step smaller where a later page's extra chip crowds it.
        val countdown = countdown(page.minutes)
        val room = chipsLeft(page) - 6f - 16f
        val cdSize = if (page.measure(Face.BODY_800, 13f, countdown, 0f) <= room) 13f else 11f
        texts += Text(R.id.widget_colour_countdown, countdown, cdSize, c, 16f, h - 18f, maxWidth = room)
        chipLabel(texts, page, 23f)
        return Chips(23f, motion = listOf(
            Motion(R.id.widget_motion_lamp, 0f, 0f, w, h, tint = c, alpha = 0.72f + 0.28f * p)))
    }

    // Waterfall: hours over minutes, as big as they go; beside them a channel where light falls into a
    // pool that rises over the last five hours. The buttons stand in a rail down the right edge.
    private fun waterfall(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val x0 = w - 92f
        val y0 = 14f
        val cw = 36f
        val ch = h - 55f
        val channel = pen.rr(x0, y0, cw, ch, 14f)
        pen.fill(channel, alpha(Color.WHITE, 0.05f))
        pen.canvas.save()
        pen.canvas.clipPath(channel)
        // The pool at the bottom, full when the alarm is due, with a lit surface.
        val level = y0 + ch - (6f + (ch - 6f) * p)
        pen.fillGlow(pen.rect(x0, level, cw, ch), alpha(c, 0.85f), alpha(c, 0.8f), 21f)
        pen.fill(pen.rect(x0, level, cw, 1.4f), alpha(lighten(c, 0.6f), 0.8f))
        pen.canvas.restore()
        pen.stroke(pen.rr(x0 + 0.5f, y0 + 0.5f, cw - 1f, ch - 1f, 13.5f), alpha(Color.WHITE, 0.14f), 1f)
        // Hours over minutes: as big as the room beside the channel and the height allow.
        val hours = page.time.substringBefore(':')
        val minutes = page.time.substringAfter(':')
        // A widget too short for a rail of four puts the countdown under the channel, beside the minutes,
        // so the digits leave it a line.
        val shortRail = h - 26f < 12f + 4f * 36f
        var size = minOf(96f, (h - if (shortRail) 84f else 73f) / 1.5f)
        while ((page.measure(Face.TIME, size, hours, 0f) > x0 - 22f ||
                page.measure(Face.TIME, size, minutes, 0f) > x0 - 22f) && size > 24f) size -= 2f
        // The digits stand about four fifths of their size tall: the hours start under the name's descenders.
        val hoursBase = 34f + 0.75f * size
        val minutesBase = hoursBase + 0.75f * size + 20f
        texts += Text(R.id.widget_colour_label, page.label, 11f, alpha(Color.WHITE, 0.85f), 14f, 22f, face = Face.BODY_700,
            maxWidth = x0 - 20f - badgeRoom(page))
        page.repeat?.let {
            texts += Text(R.id.widget_colour_repeat, it, OBJECT_REPEAT_SIZE, WHITE_60, x0 - 16f, 22f, Align.RIGHT, face = Face.BODY_800)
        }
        texts += Text(R.id.widget_colour_time_tall, hours, size, Color.WHITE, 12f, hoursBase, face = Face.TIME)
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 10f, c, 0f, hoursBase - size * 0.66f) }
        texts += Text(R.id.widget_colour_time_round, minutes, size, Color.WHITE, 12f, minutesBase, face = Face.TIME,
            shadows = listOf(Shadow(0f, 0f, 6f, alpha(c, 0.5f))))
        // The countdown under the rail, or under the channel on a widget too short for a rail of four.
        val countdownRight = if (shortRail) x0 + cw else w - 14f
        texts += Text(R.id.widget_colour_countdown, countdown(page.minutes), 12f, c, countdownRight, h - 16f, Align.RIGHT)
        // The quick delay's label on its round button, second down the rail.
        texts += Text(R.id.widget_colour_chip_label, page.quickLabel, 10f, Color.WHITE, w - 27f, 14f + 36f + 16f + 3.5f, Align.CENTER)
        return Chips(0f, right = 54f, quickWidth = 32f, rail = true, motion = listOf(
            Motion(R.id.widget_motion_fall_clip, x0, y0, cw, ch, tint = lighten(c, 0.45f), tintView = R.id.widget_motion_fall)))
    }

    // ---- Clear water and Fogged glass (2026-11-01), from the drafts in scripts/widget_motion/droplet_drafts.

    /** The drafts' seeded random numbers (mulberry32), so beads fall where the drafts put them. */
    private class Seeded(private var seed: Int) {
        fun next(): Float {
            seed += 0x6D2B79F5
            var t = (seed xor (seed ushr 15)) * (1 or seed)
            t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
            return (((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0).toFloat()
        }
    }

    /** True while the page's alarm rings. */
    private fun ringing(page: Page) = !page.active && page.progress >= 1f

    /** The time's size: as big as [maxWidth] and an ink height of [maxCap] allow, measured as it will be drawn. */
    private fun fitInk(page: Page, face: Face, start: Float, maxWidth: Float, maxCap: Float): Float {
        fun inkOf(size: Float): Pair<Float, Float> {
            val placed = page.place?.invoke(Text(R.id.widget_colour_time_tall, page.time, size, Color.WHITE, 0f, 0f, face = face))
                ?: return page.measure(face, size, page.time, 0f) to size * 0.75f
            // The ink's top above the line it was asked for (a font whose digits hang low is lifted by the renderer).
            return placed.paint.measureText(placed.shown) to -(placed.baseline + inkTop(placed))
        }
        // Text grows in proportion to its size: one measure gives the size, a few small steps settle rounding.
        val (w100, c100) = inkOf(100f)
        var size = minOf(start, kotlin.math.floor(100f * minOf(maxWidth / w100, maxCap / c100))).coerceAtLeast(24f)
        repeat(6) {
            val (w, c) = inkOf(size)
            if (w <= maxWidth && c <= maxCap || size <= 24f) return size
            size -= 1f
        }
        return size
    }

    /** The top of [placed]'s ink above its baseline, in dp (negative), measured ten times larger for precision. */
    private fun inkTop(placed: Placed): Float {
        val ink = android.graphics.Rect()
        Paint(placed.paint).apply { textSize = placed.paint.textSize * 10f }.getTextBounds(placed.shown, 0, placed.shown.length, ink)
        return ink.top / 10f
    }

    /** A small bead of water left on the glass: a dark rim, its light gathered low, a pin of light. */
    private fun bead(pen: Pen, x: Float, y: Float, r: Float, c: Int, light: Float) {
        pen.fill(pen.oval(x, y, r, r), pen.radial(x, y + r * 0.25f, r,
            intArrayOf(alpha(c, 0.10f), alpha(Color.BLACK, 0.12f), alpha(Color.BLACK, 0.45f)), floatArrayOf(0f, 0.7f, 1f)))
        pen.fill(pen.oval(x + r * 0.1f, y + r * 0.55f, r * 0.45f, r * 0.2f), alpha(lighten(c, 0.4f), 0.5f * light))
        val pin = maxOf(r * 0.22f, 0.35f)
        pen.fill(pen.oval(x + r * 0.35f, y - r * 0.38f, pin, pin), alpha(Color.WHITE, 0.85f * light))
        if (r >= 1.6f) {
            pen.stroke(pen.oval(x, y, r, r), alpha(Color.WHITE, 0.32f * light), 0.5f)
            pen.fill(pen.oval(x, y + r * 0.6f, r * 0.55f, r * 0.22f), alpha(lighten(c, 0.3f), 0.7f * light))
        }
    }

    /** A name in at most two lines from ([x], 24), 16 apart, and the ↻ badge after its last line; returns the last baseline. */
    private fun twoLineName(texts: MutableList<Text>, page: Page, face: Face, color: Int, badgeColor: Int, x: Float,
        room: Float, badgeRight: Float): Float {
        val lines = nameLines(page, 13f, room)
        lines.forEachIndexed { i, line ->
            texts += Text(R.id.widget_colour_label, line, 13f, color, x, 24f + 16f * i, face = face, maxWidth = room)
        }
        val baseline = 24f + 16f * (lines.size - 1)
        page.repeat?.let { badge ->
            val left = x + minOf(page.measure(face, 13f, lines.last(), 0f), room) + 6f
            if (left + page.measure(Face.BODY_800, OBJECT_REPEAT_SIZE, badge, 0f) <= badgeRight) {
                texts += Text(R.id.widget_colour_repeat, badge, OBJECT_REPEAT_SIZE, badgeColor, left, baseline, face = Face.BODY_800)
            }
        }
        return baseline
    }

    /** Where Clear water's trail starts: under the name's two lines. */
    private const val WATER_START = 52f
    private const val WATER_LANE = 37f

    /** The drop's views: drawn 1.24 drop widths wide and 1.75 tall from its tip (droplet_gen.py). */
    private fun waterDrop(lane: Float, top: Float, wd: Float, c: Int) = listOf(
        Motion(R.id.widget_motion_water_shade, lane - 0.62f * wd, top, 1.24f * wd, 1.75f * wd),
        Motion(R.id.widget_motion_water_tint, lane - 0.62f * wd, top, 1.24f * wd, 1.75f * wd, tint = c))

    // Clear water (shown for Droplet since 2026-11-01): a drop of clear water runs down a lane at the left over
    // the last five hours. It is a lens: a dark edge, nearly clear, and the light it focuses, inside its bottom
    // and thrown onto the glass under it, is the alarm's colour. Beads stay on its trail; one slides down and
    // joins it every ten seconds. A thin pool waits at the bottom; rings spread on it while the alarm rings.
    private fun droplet(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val lane = WATER_LANE
        var wd = 38f + 16f * p
        var hd = wd * 1.5f
        val bottom0 = WATER_START + 38f * 1.5f
        var bottom = bottom0 + (h - 16f - bottom0) * p
        // On a narrow widget (or a later page's longer row) the drop stops above the chips rather than on them.
        if (lane + 0.62f * wd > w - 12f - 104f - page.chipShift - 2f) bottom = minOf(bottom, h - 23f - 16f - 0.25f * wd)
        // A short widget has less room between the name and the chips: the drop is smaller there.
        if (bottom - hd < WATER_START) { wd = (bottom - WATER_START) / 1.5f; hd = wd * 1.5f }
        val top = bottom - hd
        val u = pen.u
        // The pool's glow on the glass, and the colour the drop throws round its foot: strong enough that the
        // alarm's colour reads at a glance (Rohit, 2026-11-01).
        pen.fill(pen.rect(0f, 0f, w, h), pen.radial(lane, h + 6f, 90f + 30f * p,
            intArrayOf(alpha(c, 0.42f + 0.18f * p), alpha(c, 0.16f + 0.08f * p), alpha(c, 0f)), floatArrayOf(0f, 0.5f, 1f)))
        pen.fill(pen.rect(0f, 0f, w, h), pen.radial(lane + wd * 0.08f, top + hd * 1.02f, wd * 1.1f,
            intArrayOf(alpha(c, 0.38f), alpha(c, 0.14f), alpha(c, 0f)), floatArrayOf(0f, 0.5f, 1f)))
        // The wet line it has left, and the beads on it.
        val trailEnd = top + hd * 0.3f
        if (trailEnd > WATER_START + 4f) {
            pen.canvas.drawLine((lane - 0.5f) * u, WATER_START * u, lane * u, trailEnd * u, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 1.6f * u; strokeCap = Paint.Cap.ROUND
                shader = pen.linear(0f, WATER_START, 0f, trailEnd, intArrayOf(alpha(Color.WHITE, 0f), alpha(Color.WHITE, 0.10f)), floatArrayOf(0f, 1f))
            })
            val r = Seeded(7)
            var y = WATER_START + 8f
            while (y < trailEnd - 8f) {
                val x = lane + (r.next() - 0.5f) * 3.5f
                bead(pen, x, y, 1.1f + r.next() * 1.7f, c, 1f)
                y += 8f + r.next() * 11f
            }
        }
        // The pool: a thin lens of water along the bottom with a bright surface line.
        val ph = 3f + 5f * p
        val pw = 64f + 26f * p
        pen.fill(pen.shape { moveTo(lane - pw, h); quadTo(lane, h - ph * 2f, lane + pw, h); close() },
            pen.linear(0f, h - ph, 0f, h, intArrayOf(alpha(c, 0.55f), alpha(c, 0.2f)), floatArrayOf(0f, 1f)))
        pen.stroke(pen.shape { moveTo(lane - pw * 0.8f, h - ph * 0.4f); quadTo(lane, h - ph * 1.9f, lane + pw * 0.8f, h - ph * 0.4f) },
            alpha(lighten(c, 0.35f), 1f), 1f)
        // The words: the name in two lines at the top left, AM/PM at the top right, the time at the right.
        val apWidth = page.amPm?.let { page.measure(Face.BODY_800, 11f, it, 0f) } ?: 0f
        twoLineName(texts, page, Face.BODY_700, WHITE_90, WHITE_50, 14f, minOf(128f, w - 14f - apWidth - 28f), w - 14f - apWidth - 8f)
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, WHITE_55, w - 14f, 24f, Align.RIGHT, face = Face.BODY_800) }
        val baseline = h - 62f
        // As tall as the draft has it: from 52 dp above the line, clear of the name's second line.
        val size = fitInk(page, Face.TALL_500, 150f, w - 86f, baseline - 52f)
        texts += Text(R.id.widget_colour_time_tall, page.time, size, alpha(Color.WHITE, 0.95f), w - 14f, baseline, Align.RIGHT,
            face = Face.TALL_500, shadows = listOf(Shadow(0f, 0f, 6f, alpha(Color.BLACK, 0.45f))))
        texts += Text(R.id.widget_colour_countdown, countdown(page.minutes), 12.5f, alpha(lighten(c, 0.15f), 0.95f), w - 14f, h - 46f,
            Align.RIGHT, face = Face.BODY_700)
        chipLabel(texts, page, 23f)
        val motion = ArrayList<Motion>()
        if (ringing(page)) motion += Motion(R.id.widget_motion_water_ripple, lane - 28f, h - ph - 8f, 56f, 16f, tint = lighten(c, 0.4f))
        // A bead slides down the trail into the drop: the longer slide where there is room for it.
        val gap = top - WATER_START
        val slide = when { gap >= 40f -> 40f; gap >= 20f -> 20f; else -> 0f }
        if (slide > 0f && !ringing(page)) {
            motion += Motion(if (slide == 40f) R.id.widget_motion_water_bead_long else R.id.widget_motion_water_bead_short,
                lane - 5f, top - 0.5f - slide, 10f, slide + 5f)
        }
        motion += waterDrop(lane, top, wd, c)
        return Chips(23f, motion = motion)
    }

    /** Fogged glass's condensation, drawn once per picture size: thousands of tiny beads, denser near the edges. */
    private val condensation = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 3
    }

    private fun condensation(width: Int, height: Int, u: Float, w: Float, h: Float): Bitmap = synchronized(condensation) {
        condensation.getOrPut("$width/$height/$u") { condensationOf(width, height, u, w, h) }
    }

    private fun condensationOf(width: Int, height: Int, u: Float, w: Float, h: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pen = Pen(Canvas(bitmap), u)
        val r = Seeded(42)
        val count = (2600 * (w * h) / (218f * 201f)).roundToInt()
        val dark = 0x33282440   // rgba(40,36,60,0.20)
        val glass = alpha(Color.WHITE, 0.22f)
        val pin = alpha(Color.WHITE, 0.75f)
        repeat(count) {
            val x = r.next() * w
            val y = r.next() * h
            val edge = minOf(x, y, w - x, h - y)
            if (edge > 24f && r.next() < 0.35f) return@repeat
            val big = r.next() < 0.04f
            val rad = if (big) 1.3f + r.next() * 1.4f else 0.3f + r.next() * 0.9f
            pen.fill(pen.oval(x + rad * 0.25f, y + rad * 0.3f, rad, rad), dark)
            pen.fill(pen.oval(x, y, rad * 0.9f, rad * 0.9f), glass)
            pen.fill(pen.oval(x - rad * 0.35f, y - rad * 0.35f, rad * 0.3f, rad * 0.3f), pin)
        }
        return bitmap
    }

    /** The chips' boxes as the card lays them out: a row ending [right] dp from the left edge, hidden ones taking no room. */
    private fun chipBoxes(page: Page, right: Float, fromBottom: Float, quickWidth: Float): List<RectF> {
        val widths = buildList {
            add(28f)
            if (page.quickShown) add(quickWidth)
            if (page.adjustShown) add(28f)
            if (page.chipShift > 0f) add(28f)
        }
        val cy = page.height - fromBottom
        var x = right
        return widths.reversed().map { cw -> RectF(x - cw, cy - 14f, x, cy + 14f).also { x -= cw + 4f } }.reversed()
    }

    // Fogged glass (2026-11-01): the card is glass fogged with condensation, lit from behind in the alarm's colour.
    // The time is wiped clear in the fog, deep in the colour; a drop runs down the right edge clearing a streak
    // that fogs over again where it passed long ago; beads gather at every wiped edge. The fog breathes, a light
    // drifts behind it, beads slip down the streak.
    private fun fogged(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val u = pen.u
        val night = 0xFF06050C.toInt()
        val inkDark = 0xFF0D0B18.toInt()
        val lane = w - 30f
        // The drop moves in steps of about 2 dp (one every few minutes), so a card's fog, which is cut round its
        // streak, can be reused between minutes instead of redrawn (see [fogCache]).
        val steps = maxOf(1, ((h - 86f) / 2f).toInt())
        val pq = (p * steps).roundToInt() / steps.toFloat()
        val wd = 30f + 16f * pq
        var bottom = 70f + (h - 86f) * pq
        if (lane - 0.62f * wd < 116f + page.chipShift + 2f) bottom = minOf(bottom, h - 23f - 16f - 0.25f * wd)
        val top = bottom - wd * 1.5f
        val frost = frostOf(page)
        // Behind the fog: dark glass in the colour, lit from the lower left. Thinner frost shows a stronger colour
        // ([FrostLook.bleed]); See-through lets the card's glass and the wallpaper show through it.
        val bleed = frost.bleed
        val solid = 1f - page.seeThrough * 0.85f
        pen.fill(pen.rect(0f, 0f, w, h), pen.linear(0f, 0f, w * 0.4f, h, intArrayOf(alpha(mix(c, night, 0.86f - 0.36f * bleed), solid),
            alpha(mix(c, night, 0.66f - 0.36f * bleed), solid)), floatArrayOf(0f, 1f)))
        val glow = 1f - 0.5f * page.seeThrough
        pen.fill(pen.rect(0f, 0f, w, h), pen.radial(w * 0.12f, h * 1.02f, 120f + 60f * bleed,
            intArrayOf(alpha(c, 0.85f * glow), alpha(c, (0.3f + 0.25f * bleed) * glow), alpha(c, 0f)), floatArrayOf(0f, 0.45f, 1f)))
        // The words, in dark ink on the fog; the time is the colour behind the glass, wiped clear. On thin frost
        // dark ink no longer stands out, so the words turn light and the time shows the colour lit.
        val light = frost.lightWords
        val ink = if (light) mix(c, Color.WHITE, 0.86f) else mix(c, inkDark, 0.82f)
        val nameBaseline = twoLineName(texts, page, Face.BODY_800, ink, alpha(ink, 0.7f), 14f, w - 14f - 64f, w - 14f - 52f)
        val countdownBaseline = nameBaseline + 17f
        texts += Text(R.id.widget_colour_countdown, countdown(page.minutes), 12.5f,
            if (light) lighten(c, 0.55f) else mix(c, inkDark, 0.55f), 14f, countdownBaseline,
            face = Face.BODY_800)
        val baseline = h - 50f
        val capRoom = minOf(baseline - 50f, baseline - countdownBaseline - 5f)
        val apWidth = page.amPm?.let { page.measure(Face.BODY_800, 11f, it, 0f) } ?: 0f
        val drop = RectF(lane - 0.62f * wd, top, lane + 0.62f * wd, top + 1.75f * wd)
        // The time and its AM/PM: as wide as the draft has them, narrower only where AM/PM would meet the drop.
        fun timeAt(maxWidth: Float): Triple<Float, Placed?, RectF> {
            val size = fitInk(page, Face.TALL_700, 150f, maxWidth, capRoom)
            val placed = page.place?.invoke(Text(R.id.widget_colour_time_tall, page.time, size, Color.WHITE, 12f, baseline, face = Face.TALL_700))
            val (tw, inkTop) = placed?.let { it.paint.measureText(it.shown) to it.baseline + inkTop(it) }
                ?: (page.measure(Face.TALL_700, size, page.time, 0f) to baseline - size * 0.75f)
            return Triple(size, placed, RectF(12f + tw + 4f, inkTop, 12f + tw + 4f + apWidth, inkTop + 9f))
        }
        var (size, placed, ap) = timeAt(w - 12f - 66f)
        if (page.amPm != null && RectF.intersects(ap, drop)) {
            val narrower = timeAt(drop.left - 4f - apWidth - 4f - 12f)
            size = narrower.first; placed = narrower.second; ap = narrower.third
        }
        // The colour behind the glass where the digits stand (a mask is one colour: the draft's middle of its gradient).
        val timeText = Text(R.id.widget_colour_time_tall, page.time, size, if (light) lighten(c, 0.4f) else mix(c, night, 0.68f),
            12f, baseline, face = Face.TALL_700)
        texts += timeText
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, ink, ap.left, ap.top + 9f, face = Face.BODY_800) }
        val chips = leftChips(texts, page, 23f)
        // The tiny draw that only lists the words skips the fog.
        if (u >= 0.5f) drawFog(pen, page, placed, lane, wd, top, chips.quickWidth, frost.cover)
        // The moving parts: the fog breathing and a light behind it (under the words), the beads and the drop.
        val motion = arrayListOf(
            Motion(R.id.widget_motion_fog_breath, 0f, 0f, w, h, tint = mix(c, night, 0.7f), alpha = frost.cover.coerceAtMost(1f)),
            Motion(R.id.widget_motion_fog_light, 0f, 0f, w, h, tint = lighten(c, 0.5f), alpha = (0.4f + 0.6f * frost.cover).coerceAtMost(1f)))
        if (ringing(page)) motion += Motion(R.id.widget_motion_water_ripple, lane - 28f, h - 14f, 56f, 16f, tint = Color.WHITE)
        val gap = top - 10f
        val slide = when { gap >= 44f -> 40f; gap >= 24f -> 20f; else -> 0f }
        if (slide > 0f) {
            motion += Motion(if (slide == 40f) R.id.widget_motion_fog_beads_long else R.id.widget_motion_fog_beads_short,
                lane - 12f, top - 4f - slide, 24f, slide + 5f)
        }
        // Three runners in the open fog (2026-11-01): down the left edge, through the time, and between AM/PM and
        // the streak. Each view keeps its drawing's shape (52 wide by its run on Rohit's widget, droplet_gen.py): a
        // wandering path, so the view is wider than the bead.
        val tw = (ap.left - 4f) - 12f
        // The drawing is scaled no more than 12% either way, so every bead is about the same size (28 dp); a longer
        // run than drawn ends a little early, a shorter one a little past its end (still inside the card).
        fun runner(view: Int, x: Float, from: Float, to: Float, drawn: Float) {
            val length = to - from
            if (length < 30f) return
            val k = (length / drawn).coerceIn(0.88f, 1.12f).coerceAtMost((h - 2f - from) / drawn)
            val width = 52f * k
            motion += Motion(view, (x - width / 2f).coerceAtLeast(0f), from, width, drawn * k)
        }
        // Starts under the countdown and ends above the buttons: a big bead starting at the top covered the
        // countdown, and one finishing on the ✓ covered its tick.
        runner(R.id.widget_motion_fog_runner_left, 7f, countdownBaseline + 6f, h - 44f, 92f)
        runner(R.id.widget_motion_fog_runner_middle, 12f + tw * 0.56f, countdownBaseline + 6f, h - 40f, 104f)
        val rightX = if (page.amPm != null) minOf(ap.right + 6f, drop.left - 3f) else minOf(12f + tw + 8f, drop.left - 3f)
        runner(R.id.widget_motion_fog_runner_right, rightX, (if (page.amPm != null) ap.bottom + 6f else countdownBaseline + 6f), h - 40f, 90f)
        motion += waterDrop(lane, top, wd, c)
        return chips.copy(motion = motion)
    }

    /**
     * Fogged glass's Frost setting (the style's strength): [cover] scales the fog's opacity, 1 at the designed 80%,
     * down to a faint 0.12 at 0% and up to 1.2 at 100%; [bleed] is 0 at 80% and 1 at 0%, how much stronger the colour
     * behind is; [lightWords] when the fog is too thin for dark ink.
     */
    internal class FrostLook(val cover: Float, val bleed: Float, val lightWords: Boolean)

    internal fun frostOf(page: Page): FrostLook {
        val f = page.strength.coerceIn(0f, 1f)
        val cover = when {
            f == FROST_DESIGNED -> 1f   // exactly the fog as designed, not a rounding away from it
            f < FROST_DESIGNED -> 0.12f + 0.88f * f / FROST_DESIGNED
            else -> 1f + (f - FROST_DESIGNED)
        }
        return FrostLook(cover, ((FROST_DESIGNED - f) / FROST_DESIGNED).coerceIn(0f, 1f), cover < LIGHT_WORDS_BELOW)
    }

    private const val FROST_DESIGNED = 0.8f
    private const val LIGHT_WORDS_BELOW = 0.6f

    /**
     * Each card's finished fog, kept while nothing that shapes it changes (2026-11-01: drawn afresh for all 20 cards on
     * every minute and every tap, Fogged glass took 0.9 to 3 s a redraw on Rohit's Pixel and its buttons lagged).
     */
    private val fogCache = object : LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > FOG_CACHE_SIZE
    }
    private const val FOG_CACHE_SIZE = 24

    /** The edge beads, drawn once per scale in a few sizes and stamped: 0.6, 0.85, 1.1, 1.35 and 1.6 dp. */
    private val beadStamps = HashMap<Float, List<Bitmap>>()
    private val BEAD_RADII = floatArrayOf(0.6f, 0.85f, 1.1f, 1.35f, 1.6f)

    private fun beadStamps(u: Float): List<Bitmap> = synchronized(beadStamps) {
        beadStamps.getOrPut(u) {
            BEAD_RADII.map { rad ->
                val px = ((rad * 2f + 1f) * u).roundToInt().coerceAtLeast(2)
                Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
                    val stamp = Pen(Canvas(it), u)
                    val cxy = rad + 0.5f - 0.15f
                    stamp.fill(stamp.oval(cxy + 0.3f, cxy + 0.4f, rad, rad), 0x591E1A32)
                    stamp.fill(stamp.oval(cxy, cxy, rad * 0.85f, rad * 0.85f), alpha(Color.WHITE, 0.45f))
                    stamp.fill(stamp.oval(cxy - rad * 0.3f, cxy - rad * 0.3f, rad * 0.3f, rad * 0.3f), alpha(Color.WHITE, 0.9f))
                }
            }
        }
    }

    /** Fogged glass's fog over the page: condensation, the wiped time, chips and streak, beads at the wiped edges. */
    private fun drawFog(pen: Pen, page: Page, placed: Placed?, lane: Float, wd: Float, top: Float, quickWidth: Float, cover: Float) {
        // The page's sharpness shifts a little from minute to minute (its share of the update's picture budget follows the
        // words' widths), so the fog is drawn at the nearest step at or above it and scaled into place: a shift within a
        // step reuses the same fog.
        val uq = ceil(pen.u * 8f) / 8f
        val key = listOf(uq, cover, page.accent, page.width, page.height, lane, wd, top, quickWidth,
            page.chipShift, page.quickShown, page.adjustShown, placed?.shown, placed?.left, placed?.baseline,
            placed?.paint?.textSize, placed?.paint?.typeface?.hashCode()).joinToString("|")
        val fog = synchronized(fogCache) { fogCache[key] }?.takeIf { !it.isRecycled }
            ?: renderFog(uq, page, placed, lane, wd, top, quickWidth, cover)
                .also { synchronized(fogCache) { fogCache[key] = it } }
        if (fog.width == pen.canvas.width && fog.height == pen.canvas.height) pen.canvas.drawBitmap(fog, 0f, 0f, null)
        else pen.canvas.drawBitmap(fog, null, RectF(0f, 0f, pen.canvas.width.toFloat(), pen.canvas.height.toFloat()),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }

    private fun renderFog(u: Float, page: Page, placed: Placed?, lane: Float, wd: Float, top: Float, quickWidth: Float,
        cover: Float): Bitmap {
        val c = page.accent
        val w = page.width
        val h = page.height
        // The fog, on its own picture so the wiped parts can be cut out of it.
        val fog = Bitmap.createBitmap((w * u).roundToInt().coerceAtLeast(1), (h * u).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val fogPen = Pen(Canvas(fog), u)
        // At the Frost setting's [cover] (1 as designed); never quite solid.
        fun a(of: Float) = (of * cover).coerceAtMost(0.94f)
        fogPen.fill(fogPen.rect(0f, 0f, w, h), fogPen.radial(w * 0.28f, h * 0.9f, 230f,
            intArrayOf(alpha(lighten(c, 0.62f), a(0.78f)), alpha(mix(c, 0xFFD6D4E2.toInt(), 0.8f), a(0.70f)), alpha(0xFFC0BED0.toInt(), a(0.66f))),
            floatArrayOf(0f, 0.6f, 1f)))
        fogPen.canvas.drawBitmap(condensation(fog.width, fog.height, u, w, h), 0f, 0f,
            if (cover == 1f) null else Paint().apply { alpha = (255 * cover.coerceAtMost(1f)).roundToInt() })
        // What is wiped: the time, the chips, and the streak (faint at the top, clear just behind the drop).
        val mask = Bitmap.createBitmap(fog.width, fog.height, Bitmap.Config.ALPHA_8)
        val maskPen = Pen(Canvas(mask), u)
        placed?.let {
            maskPen.canvas.drawText(it.shown, it.left * u, it.baseline * u,
                Paint(it.paint).apply { textSize = it.paint.textSize * u; color = Color.BLACK })
        }
        for (box in chipBoxes(page, 116f + page.chipShift, 23f, quickWidth)) {
            maskPen.fill(maskPen.rr(box.left, box.top, box.width(), box.height(), 14f), Color.BLACK)
        }
        val sw = wd * 0.3f
        val streakEnd = top + wd * 0.4f
        var streakPath: android.graphics.Path? = null
        if (streakEnd > 0f) {
            val r = Seeded(9)
            val streak = maskPen.shape {
                moveTo(lane - sw * 0.35f, -2f)
                var y = 0f
                while (y <= streakEnd) { lineTo(lane - sw * (0.35f + 0.65f * y / streakEnd) - r.next() * 1.2f, y); y += 3f }
                y -= 3f
                while (y >= 0f) { lineTo(lane + sw * (0.35f + 0.65f * y / streakEnd) + r.next() * 1.2f, y); y -= 3f }
                close()
            }
            maskPen.fill(streak, maskPen.linear(0f, 0f, 0f, streakEnd, intArrayOf(alpha(Color.BLACK, 0.12f), alpha(Color.BLACK, 0.7f),
                Color.BLACK), floatArrayOf(0f, 0.75f, 1f)))
            streakPath = streak
        }
        // Cut it out with softened edges (the drafts' half-dp blur), then gather beads along every wiped edge.
        fogPen.canvas.drawBitmap(mask, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
            maskFilter = android.graphics.BlurMaskFilter((0.5f * u).coerceAtLeast(0.1f), android.graphics.BlurMaskFilter.Blur.NORMAL)
        })
        // Beads gather along the wiped edges: found on the mask with the streak solid, so its fading top
        // does not read as an edge across it.
        streakPath?.let { Canvas(mask).drawPath(it, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }) }
        val bytes = ByteArray(mask.width * mask.height)
        mask.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(bytes))
        fun inside(x: Int, y: Int) = (bytes[y * mask.width + x].toInt() and 0xFF) > 128
        val step = maxOf(1, u.roundToInt())
        val reach = maxOf(1, (0.8f * u).roundToInt())
        val r3 = Seeded(5)
        val stamps = beadStamps(u)
        // Thinner frost gathers fainter beads: at full strength they made the wiped digits look ragged on thin fog.
        val beadPaint = if (cover >= 1f) null else Paint().apply { alpha = (255 * cover * cover).roundToInt() }
        var y = reach
        while (y < mask.height - reach) {
            var x = reach
            while (x < mask.width - reach) {
                if (!inside(x, y) && (inside(x + reach, y) || inside(x - reach, y) || inside(x, y + reach) || inside(x, y - reach)) &&
                    r3.next() <= 0.3f) {
                    // A step larger and brighter than the draft's: the page is drawn at 65% of the screen's density.
                    val k = (r3.next() * BEAD_RADII.size).toInt().coerceAtMost(BEAD_RADII.size - 1)
                    val rad = BEAD_RADII[k]
                    fogPen.canvas.drawBitmap(stamps[k], x - (rad + 0.35f) * u, y - (rad + 0.35f) * u, beadPaint)
                }
                x += step
            }
            y += step
        }
        mask.recycle()
        return fog
    }

    // ---- The alive designs for a grown-up (2026-10-22): Storm and Wisp. Each one's pace follows
    // closeness by choosing one of three views (calm, brisk, urgent), each with its own drawable.

    /** 0 calm (more than four hours), 1 brisk (within four hours), 2 urgent (within the hour, or ringing). */
    private fun pace(page: Page): Int = when {
        page.active -> if (page.minutes > 240) 0 else if (page.minutes > 60) 1 else 2
        page.progress >= 1f -> 2
        else -> 0
    }

    private val STORM = intArrayOf(R.id.widget_motion_storm_calm, R.id.widget_motion_storm_brisk, R.id.widget_motion_storm_urgent)
    private val STORM_CORES = intArrayOf(R.id.widget_motion_storm_cores_calm, R.id.widget_motion_storm_cores_brisk, R.id.widget_motion_storm_cores_urgent)
    private val WISP = intArrayOf(R.id.widget_motion_wisp_calm, R.id.widget_motion_wisp_brisk, R.id.widget_motion_wisp_urgent)
    private val WISP_FRONT = intArrayOf(R.id.widget_motion_wisp_front_calm, R.id.widget_motion_wisp_front_brisk, R.id.widget_motion_wisp_front_urgent)

    /** Wisp's front strands, drawn see-through. */
    val wispFrontViews: IntArray get() = WISP_FRONT

    /** Every moving view these two designs use, for the renderer to hide when a page is not theirs. */
    val pacedViews: IntArray = STORM + intArrayOf(R.id.widget_motion_storm_rain) + STORM_CORES + WISP + WISP_FRONT

    /** The ↻ badge after a left-aligned name ([label] at [x], [baseline]), as the grown-up drafts set it; left out past [right]. */
    private fun badgeAfterName(texts: MutableList<Text>, page: Page, x: Float, baseline: Float, nameRoom: Float, right: Float) {
        val badge = page.repeat ?: return
        val shown = minOf(page.measure(Face.BODY_700, 13f, page.label, 0f), nameRoom)
        val left = x + shown + 6f
        if (left + page.measure(Face.BODY_800, OBJECT_REPEAT_SIZE, badge, 0f) > right) return
        texts += Text(R.id.widget_colour_repeat, badge, OBJECT_REPEAT_SIZE, WHITE_60, left, baseline, face = Face.BODY_800)
    }

    /** Storm's name lines (baseline of the first, and the step to the second) and the centre of its chips' row. */
    private const val STORM_NAME_BASELINE = 22f
    private const val STORM_NAME_LEADING = 16f
    private const val STORM_CHIP_CENTRE = 61f

    /**
     * The alarm's name in at most two lines of [room] dp at [size]: whole words on the first line, the rest on
     * the second (which the renderer ends in "…" if it is still too long). A first word too long for a line
     * keeps the name on one line, ended in "…".
     */
    private fun nameLines(page: Page, size: Float, room: Float): List<String> {
        val words = page.label.split(' ').filter { it.isNotEmpty() }
        var first = ""
        var used = 0
        while (used < words.size) {
            val next = if (first.isEmpty()) words[used] else "$first ${words[used]}"
            if (page.measure(Face.BODY_700, size, next, 0f) > room) break
            first = next
            used++
        }
        if (first.isEmpty() || used == words.size) return listOf(page.label)
        return listOf(first, words.drop(used).joinToString(" "))
    }

    /** The chips in a row from the left edge (ending 116 in from it), the extra chip of a later page to their right. */
    private fun leftChips(texts: MutableList<Text>, page: Page, fromBottom: Float): Chips {
        chipLabel(texts, page, fromBottom, right = 116f)
        return Chips(fromBottom, right = page.width - 116f - page.chipShift)
    }

    // Storm: a cloud bank in the alarm's colour drifts over the time, which stands on the bottom edge; fine rain
    // falls between, and lightning strikes the digits, more often as the alarm comes. The buttons sit in the top row.
    private fun storm(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val card = pen.rect(0f, 0f, w, h)
        // A faint glow behind the supercell, and the night under it (2026-10-31: darker, so the lit anvil,
        // the rain curtains and the strikes stand out).
        val glow = (0.35f + 0.2f * p) * 0.35f
        pen.fill(card, pen.radial(110f, 86f, 120f, intArrayOf(alpha(c, glow), alpha(c, glow * 0.6f), alpha(c, 0f)), floatArrayOf(0f, 0.5f, 1f)))
        pen.fill(pen.rect(0f, 100f, w, 50f), pen.linear(0f, 100f, 0f, 150f,
            intArrayOf(alpha(darken(c, 0.9f), 0.9f), alpha(darken(c, 0.9f), 0f)), floatArrayOf(0f, 1f)))
        // The name across the whole top, on up to two lines (2026-10-31: beside the chips it showed about 12
        // letters). The chips sit a row down in one place on every page, whatever the name's length, with the
        // countdown at the left of their row; the ↻ badge follows the name, or the countdown when the name's
        // last line is full. Dark halos keep the words readable on the lit anvil.
        val halo = listOf(Shadow(0f, 0f, 4f, alpha(Color.BLACK, 0.6f)), Shadow(0f, 0f, 12f, alpha(Color.BLACK, 0.8f)))
        val nameRoom = w - 28f
        val lines = nameLines(page, 13f, nameRoom)
        lines.forEachIndexed { i, line ->
            texts += Text(R.id.widget_colour_label, line, 13f, WHITE_88, 14f, STORM_NAME_BASELINE + STORM_NAME_LEADING * i,
                maxWidth = nameRoom, shadows = halo)
        }
        val chipsAt = STORM_CHIP_CENTRE
        val rowBaseline = chipsAt + 4.5f
        val rowEnd = chipsLeft(page) - 8f
        val countdown = countdown(page.minutes)
        val cdWidth = page.measure(Face.BODY_800, 13f, countdown, 0f)
        // In the chips' row when it fits; on a later page (four chips) with a long countdown, on its own line
        // under the row, never shrunk or cut (2026-10-31: "In 14h 1…" on the Pixel).
        val inRow = 14f + cdWidth <= rowEnd
        val cdBaseline = if (inRow) rowBaseline else chipsAt + 14f + 17f
        val cdEnd = if (inRow) rowEnd else w - 14f
        // Near-white, not the alarm's colour: the whole cloud already shows the colour, and coloured words on a
        // cloud of the same colour could not be read (crimson on the lit anvil, 2026-10-31).
        val strongHalo = listOf(Shadow(0f, 0f, 3f, alpha(Color.BLACK, 0.85f)), Shadow(0f, 0f, 10f, alpha(Color.BLACK, 0.9f)))
        texts += Text(R.id.widget_colour_countdown, countdown, 13f, alpha(Color.WHITE, 0.95f), 14f, cdBaseline,
            maxWidth = cdEnd - 14f, shadows = strongHalo)
        page.repeat?.let { badge ->
            val badgeWidth = page.measure(Face.BODY_800, OBJECT_REPEAT_SIZE, badge, 0f)
            val lastBaseline = STORM_NAME_BASELINE + STORM_NAME_LEADING * (lines.size - 1)
            val afterName = 14f + minOf(page.measure(Face.BODY_700, 13f, lines.last(), 0f), nameRoom) + 6f
            val afterCountdown = 14f + cdWidth + 8f
            when {
                afterName + badgeWidth <= w - 14f ->
                    texts += Text(R.id.widget_colour_repeat, badge, OBJECT_REPEAT_SIZE, WHITE_60, afterName, lastBaseline, face = Face.BODY_800, shadows = halo)
                afterCountdown + badgeWidth <= cdEnd ->
                    texts += Text(R.id.widget_colour_repeat, badge, OBJECT_REPEAT_SIZE, WHITE_60, afterCountdown, cdBaseline, face = Face.BODY_800, shadows = halo)
                // No room anywhere (a narrow widget's later page): the badge is left out.
            }
        }
        // The time on the bottom edge, as big as the width allows, its top clear of the chips and the countdown.
        val baseline = h - 9f
        val apWidth = page.amPm?.let { 3f + page.measure(Face.BODY_800, 11f, it, 0f) } ?: 0f
        val above = if (inRow) chipsAt + 14f else cdBaseline + 4f
        val size = fitTall(page, page.time, 100f, w - 24f - apWidth, baseline - (above + 8f))
        texts += Text(R.id.widget_colour_time_tall, page.time, size, Color.WHITE, 12f, baseline, face = Face.TIME,
            shadows = listOf(Shadow(0f, 0f, 10f, alpha(Color.BLACK, 0.6f))))
        page.amPm?.let { texts += Text(R.id.widget_colour_ampm, it, 11f, c, 0f, baseline - size * 0.66f) }
        // The chips a row down, at the right.
        chipLabel(texts, page, h - chipsAt)
        val k = pace(page)
        return Chips(h - chipsAt, motion = listOf(
            Motion(STORM[k], 0f, 0f, w, h, tint = lighten(c, 0.3f)),
            Motion(R.id.widget_motion_storm_rain, 0f, 96f, w, h - 96f, tint = lighten(c, 0.6f), alpha = 0.14f + 0.1f * p),
            Motion(STORM_CORES[k], 0f, 0f, w, h)))
    }

    // Wisp: smoke in the alarm's colour rises from the bottom-right corner in slow ribbons that curl past the
    // digits and thin away; one passes in front of them. The time stands at the top right.
    private fun wisp(pen: Pen, page: Page, texts: MutableList<Text>): Chips {
        val c = page.accent
        val p = closeness(page)
        val w = page.width
        val h = page.height
        val glow = 0.45f + 0.3f * p
        pen.fill(pen.rect(0f, 0f, w, h), pen.radial(w - 42f, h + 13f, 130f,
            intArrayOf(alpha(c, glow), alpha(c, glow * 0.6f), alpha(c, 0f)), floatArrayOf(0f, 0.5f, 1f)))
        // The name has the whole top row: the smoke stops below it (2026-10-31).
        val nameRoom = w - 28f - badgeRoom(page)
        texts += Text(R.id.widget_colour_label, page.label, 13f, WHITE_88, 14f, 24f, maxWidth = nameRoom)
        badgeAfterName(texts, page, 14f, 24f, nameRoom, w - 14f)
        // The time at the top right, AM/PM before it, the countdown under it.
        val baseline = 108f
        val apWidth = page.amPm?.let { 6f + page.measure(Face.BODY_800, 11f, it, 0f) } ?: 0f
        val size = fitTall(page, page.time, 92f, w - 28f - apWidth, baseline - 36f)
        texts += Text(R.id.widget_colour_time_tall, page.time, size, Color.WHITE, w - 14f, baseline, Align.RIGHT, face = Face.TIME,
            shadows = listOf(Shadow(0f, 0f, 12f, alpha(Color.BLACK, 0.6f))))
        page.amPm?.let {
            val timeWidth = page.measure(Face.TIME, size, page.time, 0f)
            texts += Text(R.id.widget_colour_ampm, it, 11f, c, w - 14f - timeWidth - 6f, baseline, Align.RIGHT, face = Face.BODY_800)
        }
        // The countdown under the time, and clear of the chip row on a short widget; a dark halo keeps it
        // readable where the smoke is brightest (2026-10-31).
        texts += Text(R.id.widget_colour_countdown, countdown(page.minutes), 13f, c, w - 14f, minOf(baseline + 22f, h - 38f), Align.RIGHT,
            shadows = listOf(Shadow(0f, 0f, 4f, alpha(Color.BLACK, 0.55f)), Shadow(0f, 0f, 12f, alpha(Color.BLACK, 0.75f))))
        val chips = leftChips(texts, page, 21f)
        val k = pace(page)
        return chips.copy(motion = listOf(
            Motion(WISP[k], 0f, 0f, w, h, tint = lighten(c, 0.3f)),
            Motion(WISP_FRONT[k], 0f, 0f, w, h, tint = lighten(c, 0.3f), alpha = 0.24f)))
    }
}
