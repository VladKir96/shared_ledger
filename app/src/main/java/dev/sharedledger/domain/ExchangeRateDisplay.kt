package dev.sharedledger.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

internal fun formatExchangeRate(rate: BigDecimal, locale: Locale = LedgerFormats.locale): String {
    val display = if (rate.abs() < BigDecimal("0.1")) rate.round(MathContext(4, RoundingMode.HALF_EVEN))
        else rate.setScale(4, RoundingMode.HALF_EVEN)
    return NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = display.stripTrailingZeros().scale().coerceAtLeast(0)
    }.format(display)
}

internal fun exchangeRateText(rate: BigDecimal, base: String, target: String, inverse: Boolean = false,
                              approximate: Boolean = false, locale: Locale = LedgerFormats.locale): String {
    val units = if (inverse) BigDecimal.ONE.divide(rate, MathContext.DECIMAL128) else rate
    val from = if (inverse) target else base
    val to = if (inverse) base else target
    val relation = if (approximate) "≈" else "="
    return "1 $from $relation ${formatExchangeRate(units, locale)} $to"
}
