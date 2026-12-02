package dev.sharedledger.presentation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sharedledger.R
import dev.sharedledger.data.RateQuote
import dev.sharedledger.data.Rates
import dev.sharedledger.domain.*
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate

@Composable
internal fun PaymentSummary(occurrences: List<CashFlowOccurrence>, currency: String, rates: Rates, today: LocalDate, online: Boolean) {
    val sources = remember(occurrences, currency) {
        occurrences.asSequence().filter { it.included && it.currency != currency }.map { it.currency }.toSet()
    }
    val reference = currency to today
    val observed by produceState(reference to emptyMap<String, RateQuote>(), rates, reference, sources) {
        if (sources.isEmpty()) {
            value = reference to emptyMap()
        } else {
            rates.observeForecast(currency, sources, today).collect { value = reference to it }
        }
    }
    var checking by remember(rates, reference, sources, online) { mutableStateOf(online && sources.isNotEmpty()) }
    LaunchedEffect(rates, reference, sources, online) {
        if (online && sources.isNotEmpty()) {
            rates.refreshForecast(currency, sources, today)
            checking = false
        }
    }
    val quotes = observed.second.takeIf { observed.first == reference }.orEmpty()
    val summary = remember(occurrences, currency, quotes) { plannedCashFlow(occurrences, currency, quotes) }
    PlannedCashFlowCard(summary, currency, checking)
}

@Composable
private fun PlannedCashFlowCard(summary: PlannedCashFlow, currency: String, checking: Boolean) {
    val totals = summary.totals
    val showBreakdown = summary.byCurrency.keys.any { it != currency }
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showBreakdown) { if (!showBreakdown) expanded = false }
    val colors = MaterialTheme.colorScheme
    val incomeColor = if (colors.surface.luminance() > .5f) Forest else Mint
    val expenseColor = colors.error
    val net = totals.net.takeIf { totals.pending == 0 || totals.incoming.hasAmount || totals.outgoing.hasAmount }
    val netColor = when (net?.forCurrency(currency)?.signum()) {
        1 -> incomeColor
        -1 -> expenseColor
        else -> colors.onSurface
    }

    Panel(Modifier.fillMaxWidth().testTag("planned-cash-flow")) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("Planned cash flow"), style = MaterialTheme.typography.titleMedium)
            CashFlowMetric(cashFlowLabel("Expected income", totals.incoming.pending), cashFlowAmount(totals.incoming, currency), incomeColor)
            CashFlowMetric(cashFlowLabel("Expected expenses", totals.outgoing.pending), cashFlowAmount(totals.outgoing, currency), expenseColor)
            CashFlowMetric(cashFlowLabel("Expected net cash flow", totals.pending), cashFlowAmount(net, currency, totals.approximate),
                netColor, emphasized = true)
            if (checking && totals.pending > 0) {
                Text(tr("Checking exchange rates…"), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            } else {
                for ((code, amounts) in summary.unconverted) {
                    if (amounts.incoming.count > 0) UnconvertedPaymentAmount(amounts.income, code, tr("Income"))
                    if (amounts.outgoing.count > 0) UnconvertedPaymentAmount(amounts.expenses, code, tr("Expenses"))
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PaymentCount(summary.completed, tr("Completed"), incomeColor, Modifier.weight(1f).testTag("payment-count-completed"))
            PaymentCount(summary.remaining, tr("Remaining"), colors.onSurface, Modifier.weight(1f).testTag("payment-count-remaining"))
            PaymentCount(summary.overdue, tr("Overdue"), if (summary.overdue > 0) expenseColor else colors.onSurface,
                Modifier.weight(1f).testTag("payment-count-overdue"), alert = summary.overdue > 0)
        }
        if (showBreakdown) {
            val expansionState = stringResource(if (expanded) R.string.history_group_expanded else R.string.history_group_collapsed)
            Column {
                TextButton({ expanded = !expanded }, Modifier.fillMaxWidth().testTag("payment-currency-breakdown")
                    .semantics { stateDescription = expansionState }, contentPadding = PaddingValues(vertical = 6.dp)) {
                    Text(stringResource(R.string.plan_currency_breakdown), Modifier.weight(1f))
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                }
                if (expanded) CurrencyBreakdown(summary.byCurrency)
            }
        }
    }
}

@Composable
private fun cashFlowLabel(label: String, pending: Int): String =
    if (pending == 0) tr(label) else "${tr(label)} · ${tr("Partial total")}"

@Composable
private fun UnconvertedPaymentAmount(amount: BigDecimal, currency: String, direction: String) {
    Text(stringResource(R.string.plan_unconverted_cash_flow, money(amount, currency), direction),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

private fun cashFlowAmount(total: DirectionTotal, currency: String) =
    cashFlowAmount(total.amount.takeIf { total.count == 0 || total.hasAmount }, currency, total.approximate)

private fun cashFlowAmount(amount: BigDecimal?, currency: String, approximate: Boolean): String =
    if (amount == null) "—" else (if (approximate) "≈ " else "") + cashFlowNumber(amount, currency) + " " + currency

private fun cashFlowNumber(amount: BigDecimal, currency: String): String {
    val rounded = amount.forCurrency(currency)
    return (if (rounded.signum() < 0) "−" else "") + moneyNumber(rounded.abs(), currency)
}

@Composable
private fun CashFlowMetric(label: String, amount: String, color: Color, emphasized: Boolean = false) {
    val type = MaterialTheme.typography
    val labelStyle = type.bodyMedium.copy(fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal)
    val amountStyle = (if (emphasized) type.titleMedium else type.bodyMedium).copy(fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val minimumLabelWidth = label.split(' ').maxOf { measurer.measure(it, labelStyle, maxLines = 1).size.width }
    val amountWidth = measurer.measure(amount, amountStyle, maxLines = 1).size.width
    val metric = Modifier.semantics(mergeDescendants = true) {}
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (with(density) { (minimumLabelWidth + amountWidth).toDp() } + 8.dp <= maxWidth) {
            Row(metric, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = labelStyle)
                Text(amount, color = color, style = amountStyle)
            }
        } else {
            Column(metric) {
                Text(label, style = labelStyle)
                Text(amount, Modifier.fillMaxWidth(), color = color, style = amountStyle, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun PaymentCount(count: Int, label: String, valueColor: Color, modifier: Modifier, alert: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(NumberFormat.getIntegerInstance(LedgerFormats.locale).format(count), color = valueColor,
            style = MaterialTheme.typography.titleMedium)
        BasicText(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall.copy(textAlign = TextAlign.Center,
                color = if (alert) valueColor else MaterialTheme.colorScheme.onSurfaceVariant),
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelSmall.fontSize, stepSize = .5.sp))
    }
}

@Composable
private fun CurrencyBreakdown(byCurrency: Map<String, Totals>) {
    val headers = listOf(tr("Currency"), tr("Income"), tr("Expenses"), stringResource(R.string.plan_breakdown_net))
    val rows = byCurrency.map { (code, value) ->
        listOf(code, cashFlowNumber(value.income, code), cashFlowNumber(value.expenses, code), cashFlowNumber(value.net, code))
    }
    val header = MaterialTheme.typography.labelSmall
    val body = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widths = headers.indices.map { column ->
            val minimum = measurer.measure(headers[column], header, maxLines = 1).size.width
            val measured = rows.maxOf { measurer.measure(it[column], body, maxLines = 1).size.width }
            with(density) { maxOf(minimum, measured).toDp() } + 8.dp
        }
        val extra = (maxWidth - widths.reduce(Dp::plus)).coerceAtLeast(0.dp) / 3
        val columns = widths.mapIndexed { index, width -> if (index == 0) width else width + extra }
        Column(Modifier.horizontalScroll(rememberScrollState()).testTag("payment-currency-table"),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CurrencyBreakdownRow(headers, columns, header, MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.width(columns.reduce(Dp::plus)))
            for (row in rows) CurrencyBreakdownRow(row, columns, body, MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun CurrencyBreakdownRow(cells: List<String>, widths: List<Dp>, style: TextStyle, color: Color) {
    Row {
        cells.forEachIndexed { index, cell ->
            Text(cell, Modifier.width(widths[index]).padding(horizontal = 4.dp), style = style, color = color,
                textAlign = if (index == 0) TextAlign.Start else TextAlign.End, softWrap = false)
        }
    }
}
