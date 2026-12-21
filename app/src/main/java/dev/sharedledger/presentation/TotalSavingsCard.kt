package dev.sharedledger.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.domain.*
import java.text.NumberFormat

private val savingsColors = listOf(0xFF397D63, 0xFF557FA1, 0xFF936BAB, 0xFFA16743, 0xFF70823F,
    0xFFAD5A6B, 0xFF36848C, 0xFF7778BD, 0xFF9A6D2C, 0xFF637D77, 0xFFA46691, 0xFF5C7490)

private fun savingsColor(currency: String) = Color(savingsColors[Math.floorMod(currency.hashCode(), savingsColors.size)])

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TotalSavingsCard(value: TotalSavings, currency: String, loading: Boolean, onCurrency: (String) -> Unit) {
    Panel(Modifier.fillMaxWidth().testTag("total-savings")) {
        Text(tr("Total savings"), style = MaterialTheme.typography.titleLarge)
        if (loading) CircularProgressIndicator(Modifier.size(24.dp))
        else AmountText(valuationMoney(value.total, currency, value.approximate), Modifier.testTag("total-savings-amount").semantics(mergeDescendants = true) {},
            style = MaterialTheme.typography.headlineMedium)
        Select("Display currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth(), onSelect = onCurrency)
        if (value.missing.isNotEmpty()) Text(stringResource(R.string.savings_missing_rates, value.missing.joinToString(", ")),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (value.partialBalance) Text(tr("Partial total · Some account movements are awaiting conversion."),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (value.negative.signum() < 0) FinancialLine("${tr("Negative balances")} · ${valuationMoney(value.negative, currency, value.approximateNegative)}",
            style = MaterialTheme.typography.bodySmall)
        if (value.distribution.isNotEmpty()) {
            Text(tr("Positive balances by currency"), style = MaterialTheme.typography.labelMedium)
            Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
                var left = 0f
                value.distribution.entries.forEachIndexed { index, (code, share) ->
                    val right = if (index == value.distribution.size - 1) size.width
                        else (left + size.width * share.toFloat()).coerceAtMost(size.width)
                    drawRect(savingsColor(code), Offset(left, 0f), Size(right - left, size.height))
                    left = right
                }
            }
            val percent = NumberFormat.getPercentInstance(LedgerFormats.locale).apply { maximumFractionDigits = 1 }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((code, share) in value.distribution) Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Spacer(Modifier.size(8.dp).background(savingsColor(code), CircleShape))
                    Text("$code ${percent.format(share)}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
