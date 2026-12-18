package dev.sharedledger.presentation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

@Composable
internal fun textWidth(text: String, style: TextStyle, longestWord: Boolean = false): Dp {
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, style, measure, density, longestWord) {
        fun width(value: String) = measure.measure(value, style, softWrap = false).size.width
        val pixels = if (longestWord) text.split(' ').maxOf(::width) else width(text)
        with(density) { pixels.toDp() }
    }
}

@Composable
internal fun ResponsiveTitle(title: String, modifier: Modifier = Modifier,
                             style: TextStyle = MaterialTheme.typography.headlineSmall) {
    BoxWithConstraints(modifier) {
        val longest = textWidth(title, style, longestWord = true)
        val compact = if (longest > maxWidth) {
            val ratio = (maxWidth / longest * .98f).coerceIn(.65f, 1f)
            style.copy(fontSize = style.fontSize * ratio, lineHeight = style.lineHeight * ratio)
        } else style
        Text(title, style = compact)
    }
}

@Composable
internal fun ResponsivePair(
    firstWidth: Dp, secondWidth: Dp, modifier: Modifier = Modifier,
    first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = 8.dp
        val available = maxWidth - gap
        if (firstWidth + secondWidth > available) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        } else {
            val left = (available / 2).coerceIn(firstWidth, maxOf(firstWidth, available - secondWidth))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically) {
                first(Modifier.width(left))
                second(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun selectorWidth(label: String, value: String = ""): Dp {
    val type = MaterialTheme.typography
    return maxOf(78.dp, textWidth(tr(label), type.labelSmall),
        textWidth(value, type.labelLarge).coerceAtMost(155.dp)) + 48.dp
}

@Composable
internal fun AmountText(
    text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current, fontWeight: FontWeight? = null,
    textAlign: TextAlign = TextAlign.Start
) {
    val normal = if (fontWeight == null) style else style.copy(fontWeight = fontWeight)
    BoxWithConstraints(modifier, propagateMinConstraints = true) {
        val width = textWidth(text, normal)
        val compact = if (width > maxWidth && normal.fontSize.isSp) {
            val minimum = minOf(normal.fontSize.value, 12f).sp
            val size = maxOf(minimum.value, normal.fontSize.value * (maxWidth / width * .98f)).sp
            normal.copy(fontSize = size, lineHeight = size * 1.3f)
        } else normal
        // Even exceptionally long values must remain readable at accessibility scales.
        val scroll = if (width > maxWidth && textWidth(text, compact) > maxWidth)
            Modifier.horizontalScroll(rememberScrollState()) else Modifier
        Text(text, scroll, color = color, style = compact, softWrap = false, textAlign = textAlign)
    }
}

@Composable
internal fun LabelAndAmount(label: String, amount: String, modifier: Modifier = Modifier,
                            labelStyle: TextStyle = MaterialTheme.typography.bodyMedium,
                            amountStyle: TextStyle = MaterialTheme.typography.labelLarge,
                            color: Color = Color.Unspecified) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val labelWidth = textWidth(label, labelStyle, longestWord = true).coerceAtLeast(96.dp)
        if (labelWidth + textWidth(amount, amountStyle) + 8.dp <= maxWidth) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = labelStyle)
                Text(amount, color = color, style = amountStyle, textAlign = TextAlign.End)
            }
        } else {
            Column {
                Text(label, style = labelStyle)
                AmountText(amount, Modifier.fillMaxWidth(), color, amountStyle, textAlign = TextAlign.End)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionRow(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

// Keep translated captions free to wrap while keeping each monetary value together.
@Composable
internal fun FinancialLine(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
                           color: Color = Color.Unspecified) {
    BoxWithConstraints(modifier) {
        if (textWidth(text, style) <= maxWidth) {
            Text(text, style = style, color = color)
        } else {
            Column {
                for (part in text.split(" · ")) {
                    if (part.firstOrNull { it !in "≈ −+-" }?.isDigit() != true) {
                        Text(part, style = style, color = color)
                    } else if (" / " in part && textWidth(part, style) > this@BoxWithConstraints.maxWidth) {
                        AmountText(part.substringBefore(" / "), style = style, color = color)
                        AmountText("/ " + part.substringAfter(" / "), style = style, color = color)
                    } else AmountText(part, style = style, color = color)
                }
            }
        }
    }
}

@Composable
internal fun SectionWithAction(title: String, action: String, style: TextStyle, onClick: () -> Unit) {
    val buttonWidth = textWidth(action, MaterialTheme.typography.labelLarge) + 28.dp
    ResponsivePair(textWidth(title, style), buttonWidth, first = {
        ResponsiveTitle(title, it, style)
    }) {
        Box(it, contentAlignment = Alignment.CenterEnd) {
            TextButton(onClick) { Text(action) }
        }
    }
}
