package app.lectrice.core.designsystem

import kotlin.math.pow

/** The contrast of two colours (ARGB), from 1 to 21, as WCAG counts it. */
internal fun contrast(a: Long, b: Long): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (maxOf(la, lb) + OFFSET) / (minOf(la, lb) + OFFSET)
}

private fun luminance(argb: Long): Double {
    fun channel(shift: Int): Double {
        val value = ((argb shr shift) and 0xFF) / 255.0
        return if (value <= LINEAR_CUTOFF) value / LINEAR_DIVISOR else ((value + GAMMA_OFFSET) / GAMMA_DIVISOR).pow(GAMMA)
    }
    return RED_WEIGHT * channel(16) + GREEN_WEIGHT * channel(8) + BLUE_WEIGHT * channel(0)
}

/** "#1c1f24" */
internal fun hex(argb: Long) = "#%06x".format(argb and 0xFFFFFF)

private const val OFFSET = 0.05
private const val LINEAR_CUTOFF = 0.03928
private const val LINEAR_DIVISOR = 12.92
private const val GAMMA_OFFSET = 0.055
private const val GAMMA_DIVISOR = 1.055
private const val GAMMA = 2.4
private const val RED_WEIGHT = 0.2126
private const val GREEN_WEIGHT = 0.7152
private const val BLUE_WEIGHT = 0.0722
