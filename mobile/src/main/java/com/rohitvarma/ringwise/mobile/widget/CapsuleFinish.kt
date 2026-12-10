package com.rohitvarma.ringwise.mobile.widget

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Capsule's finishes, from the drafts Rohit marked Build on 2026-10-25 (Capsule colourways page):
 * the same capsule, layout and fill, in a different material. Noir is smoked glass with a deep lit
 * liquid and white digits; Champagne a gold frame round a fizzing liquid with champagne digits;
 * Frost satin glass with the colour glowing through it and white digits.
 */
enum class CapsuleFinish {
    NOIR, CHAMPAGNE, FROST;

    /** The time's colour under the liquid and above it, each with its opacity (0–255). */
    class Digits(val under: Int, val underAlpha: Int, val above: Int, val aboveAlpha: Int)

    fun digits(ramp: CapsuleRamp): Digits = when (this) {
        NOIR -> Digits(CapsuleRamp.argb(CapsuleRamp.mix(CapsuleRamp.WHITE, ramp.bright, 0.14f)), 255, WHITE, 247)
        CHAMPAGNE -> Digits(if (ramp.lightMid) CapsuleRamp.argb(ramp.abyss) else 0xFFF7EAD0.toInt(), 255,
            0xFFECD6A8.toInt(), 255)
        FROST -> Digits(WHITE, 255, WHITE, 255)
    }

    /** A soft shadow under the digits, drawn in the glass: its colour, blur (sigma, dp) and drop (dp). */
    class Shadow(val color: Int, val sigma: Float, val dy: Float)

    fun shadow(ramp: CapsuleRamp): Shadow? = when (this) {
        NOIR -> Shadow(0x73000000, 2f, 0.6f)
        CHAMPAGNE -> null
        FROST -> Shadow(CapsuleRamp.argb(ramp.night, 0.55f), 2.5f, 1f)
    }

    /** The name, the ↻ badge, the countdown, the "then" line and the small capsules' times. */
    class Words(val name: Int, val badge: Int, val countdown: Int, val then: Int, val pill: Int)

    val words: Words get() = when (this) {
        NOIR -> Words(0xEDFFFFFF.toInt(), 0x80FFFFFF.toInt(), 0xEBFFFFFF.toInt(), 0x9EFFFFFF.toInt(), WHITE)
        CHAMPAGNE -> Words(0xFFF3E6CC.toInt(), 0x99ECD6A8.toInt(), 0xFFECD6A8.toInt(), 0xA8F3E6CC.toInt(),
            0xFFF7EAD0.toInt())
        FROST -> Words(0xF0FFFFFF.toInt(), 0x8CFFFFFF.toInt(), 0xF0FFFFFF.toInt(), 0xA8FFFFFF.toInt(), WHITE)
    }

    /** The buttons' symbols. */
    val glyph: Int get() = when (this) {
        NOIR -> 0xEBFFFFFF.toInt()
        CHAMPAGNE -> 0xFFECD6A8.toInt()
        FROST -> 0xF2FFFFFF.toInt()
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()

        fun of(design: UpNextDesign): CapsuleFinish? = when (design) {
            UpNextDesign.CAPSULE_NOIR -> NOIR
            UpNextDesign.CAPSULE_CHAMPAGNE -> CHAMPAGNE
            UpNextDesign.CAPSULE_FROST -> FROST
            else -> null
        }

        /**
         * How sharp each page's glass may be, in pixels per dp. Every page travels in one update
         * under Android's cap ([budgetBytes] for the whole widget), and each page's time takes
         * [inkBytes] first. The first page, the next alarm and the one on show nearly all the
         * time, gets the full [density]; the next two get three quarters of it; the rest share
         * what is left. When that would leave them too soft, every page gets an equal share
         * instead, as the other designs do. [glassBytesPerDensity] is the glass's bytes at one
         * pixel per dp.
         */
        fun glassUnit(position: Int, pages: Int, budgetBytes: Float, inkBytes: Float, glassBytesPerDensity: Float,
            density: Float): Float {
            val count = pages.coerceAtLeast(1)
            fun unitFor(bytes: Float) = sqrt((bytes / glassBytesPerDensity).coerceAtLeast(0f))
            val room = budgetBytes * HEADROOM - count * inkBytes
            val even = unitFor(room / count).coerceAtMost(density)
            if (even >= density) return density
            val front = listOf(density, density * 0.75f, density * 0.75f).take(count)
            val frontBytes = front.sumOf { (it * it * glassBytesPerDensity).toDouble() }.toFloat()
            val rest = count - front.size
            val restUnit = if (rest > 0) unitFor((room - frontBytes) / rest).coerceAtMost(density) else density
            if (room - frontBytes < 0f || restUnit < density * FLOOR) return even
            return if (position < front.size) front[position] else restUnit
        }

        /** The share of the budget the pages may fill, leaving a little for rounding. */
        private const val HEADROOM = 0.96f

        /** The softest the later pages may be drawn before every page goes back to an equal share. */
        private const val FLOOR = 0.3f
    }
}

/**
 * A colour's shades as the Capsule drafts made them, in OKLab: [bright] and [glint] lighter and
 * paler, [deep], [abyss] and [night] darker. Channels are 0..1, so mixes round only once.
 */
class CapsuleRamp(argb: Int) {
    val mid = floatArrayOf(((argb shr 16) and 255) / 255f, ((argb shr 8) and 255) / 255f, (argb and 255) / 255f)
    val bright: FloatArray
    val glint: FloatArray
    val deep: FloatArray
    val abyss: FloatArray
    val night: FloatArray

    /** True when dark text reads on [mid]: the widget's own test for a light colour. */
    val lightMid: Boolean

    init {
        val (l, c, h) = lch(mid)
        bright = fromLch(minOf(0.95, l + 0.16), c * 0.72, h)
        glint = fromLch(minOf(0.985, l + 0.3), c * 0.3, h)
        deep = fromLch(l * 0.58, minOf(c * 1.08, 0.32), h)
        abyss = fromLch(l * 0.3, c * 0.75, h)
        night = fromLch(l * 0.17, c * 0.55, h)
        val (r, g, b) = mid.map { toLinear(it.toDouble()) }
        lightMid = 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.179
    }

    companion object {
        val WHITE = floatArrayOf(1f, 1f, 1f)
        val BLACK = floatArrayOf(0f, 0f, 0f)

        fun mix(a: FloatArray, b: FloatArray, t: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * t }

        fun argb(rgb: FloatArray, alpha: Float = 1f): Int =
            ((alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24) or
                ((rgb[0] * 255).roundToInt().coerceIn(0, 255) shl 16) or
                ((rgb[1] * 255).roundToInt().coerceIn(0, 255) shl 8) or
                (rgb[2] * 255).roundToInt().coerceIn(0, 255)

        private fun toLinear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        private fun toSrgb(c: Double) = if (c <= 0.0031308) 12.92 * c else 1.055 * maxOf(c, 0.0).pow(1 / 2.4) - 0.055

        private fun lch(rgb: FloatArray): Triple<Double, Double, Double> {
            val r = toLinear(rgb[0].toDouble())
            val g = toLinear(rgb[1].toDouble())
            val b = toLinear(rgb[2].toDouble())
            val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val lab = doubleArrayOf(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)
            return Triple(lab[0], hypot(lab[1], lab[2]), atan2(lab[2], lab[1]))
        }

        private fun oklabToRgb(lightness: Double, a: Double, b: Double): DoubleArray {
            val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            return doubleArrayOf(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s).map(::toSrgb).toDoubleArray()
        }

        /** The colour at [lightness], [chroma] and [hue], with the chroma eased off until it fits sRGB. */
        private fun fromLch(lightness: Double, chroma: Double, hue: Double): FloatArray {
            var c = chroma
            repeat(40) {
                val rgb = oklabToRgb(lightness, c * cos(hue), c * sin(hue))
                if (rgb.all { it >= -0.002 && it <= 1.002 }) return FloatArray(3) { rgb[it].coerceIn(0.0, 1.0).toFloat() }
                c *= 0.92
            }
            val grey = oklabToRgb(lightness, 0.0, 0.0)
            return FloatArray(3) { grey[it].coerceIn(0.0, 1.0).toFloat() }
        }
    }
}
