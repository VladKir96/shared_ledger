package dev.sharedledger.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.Category
import dev.sharedledger.data.categoryColors
import dev.sharedledger.data.searchNames
import dev.sharedledger.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private enum class ComparisonSort(val label: String) {
    CURRENT("Current spending"), BASELINE("Baseline spending"), INCREASE("Largest increase"),
    DECREASE("Largest decrease"), PERCENT_UP("Largest percentage increase"),
    PERCENT_DOWN("Largest percentage decrease"), NAME("Category name")
}

@Composable
internal fun PeriodComparisonPanel(state: LedgerState, insideSection: Boolean = false) {
    val budget = state.budget ?: return
    val today = LocalDate.now()
    var custom by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    var ranges by remember(budget.id) { mutableStateOf<List<DateSpan>>(emptyList()) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var baseline by remember { mutableIntStateOf(1) }
    var sort by remember { mutableStateOf(ComparisonSort.CURRENT) }
    var expanded by remember { mutableStateOf(false) }
    if (!insideSection && !expanded) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().testTag("open-period-comparison")) { Text(tr("Period comparison")) }
        return
    }
    val automatic = automaticComparison(state.period, today, full)
    val active = if (!custom) automatic else ranges
    val entries = state.ledger.entries
    val names = remember(state.ledger.categories) {
        state.ledger.categories.associate { it.id to it.searchNames().joinToString("\n") }
    }
    val currency = budget.currency
    val filters = state.filters
    val comparison by produceState<Pair<List<DateSpan>, ExpenseComparison>?>(null, active, entries, filters, names, currency) {
        value = withContext(Dispatchers.Default) { active to compareExpenses(active, entries, filters, names, currency) }
    }
    Panel(Modifier.fillMaxWidth().testTag("period-comparison")) {
        if (!insideSection) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Period comparison"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ expanded = false }) { Text(tr("Close")) }
        }
        PlanToggle("Custom comparison", custom) {
            if (it && ranges.isEmpty()) ranges = automatic.ifEmpty {
                val first = today.withDayOfMonth(1)
                listOf(DateSpan(first, today), DateSpan(first.minusMonths(1), first.minusDays(1)))
            }
            custom = it
        }
        if (!custom) PlanToggle("Compare full historical periods", full) { full = it }
        else {
            ranges.forEachIndexed { index, span ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ editing = index }, Modifier.weight(1f)) { Text(rangeLabel(span)) }
                    if (index > 0 && ranges.size > 2) TextButton({ ranges = ranges.filterIndexed { i, _ -> i != index } }) {
                        Text(tr("Remove"))
                    }
                }
            }
            if (ranges.size < 4) TextButton({ editing = ranges.size }) { Text(tr("Add comparison period")) }
        }
        val data = comparison?.takeIf { it.first == active }?.second
        if (active.size >= 2 && data != null) {
            val labels = active.map(::rangeLabel)
            val base = baseline.coerceIn(1, active.lastIndex)
            val colors = remember(active) { active.mapIndexed { index, _ -> categoryColors[index] } }
            Select("Baseline", base, (1..active.lastIndex).toList(), { labels[it] }, Modifier.fillMaxWidth()) { baseline = it }
            Text(tr("Total expenses"), style = MaterialTheme.typography.titleMedium)
            TotalComparisonBars(data.periods.map { it.total }, labels, colors)
            data.periods.forEachIndexed { index, period ->
                Text("${labels[index]} · ${period.days} ${tr("days")}", style = MaterialTheme.typography.labelMedium)
                FinancialLine(comparisonMoney(period.total, currency) + " · " +
                    if (period.total.hasAmount || period.total.pending == 0) "${money(period.perDay, currency)} / ${tr("day")}"
                    else tr("Rate pending"))
            }
            FinancialLine(changeLabel(data.periods.first().total, data.periods[base].total, currency))
            Text(tr("Cumulative spending"), style = MaterialTheme.typography.titleMedium)
            val count = data.periods.maxOf { it.cumulative.size }
            val step = comparisonStep(active)
            val start = requireNotNull(active.first().from)
            val buckets = List(count) { index -> HistoryBucket(start.plusDays(index * step), start.plusDays(index * step)) }
            val series = data.periods.mapIndexed { index, period ->
                HistorySeries(index.toString(), labels[index], colors[index],
                    List(count) { period.cumulative.getOrNull(it) ?: HistoryValue(null) })
            }
            val longest = data.periods.maxOf { it.days }
            val dayLabel = tr("Day")
            HistoryChart(FinancialHistory(buckets, series), currency, "cumulative-comparison") {
                "$dayLabel ${((it + 1) * step).coerceAtMost(longest)}"
            }
            Text(tr("Category comparison"), style = MaterialTheme.typography.titleMedium)
            Select("Sort by", sort, ComparisonSort.entries, { it.label }, Modifier.fillMaxWidth()) { sort = it }
            ComparisonCategoryList(data, state.ledger.categories, base, sort, currency, labels, colors)
        } else if (active.size < 2) Text(tr("Select a finite date range to compare expenses."))
    }
    editing?.let { index ->
        val initial = ranges.getOrNull(index) ?: DateSpan(today.minusMonths(1), today)
        RangeEditor(initial, today, { editing = null }) { replacement ->
            ranges = if (index == ranges.size) ranges + replacement else ranges.mapIndexed { i, span -> if (i == index) replacement else span }
            editing = null
        }
    }
}

private fun rangeLabel(span: DateSpan) =
    "${requireNotNull(span.from).shortDate()} – ${requireNotNull(span.to).shortDate()}"

@Composable
private fun RangeEditor(initial: DateSpan, today: LocalDate, dismiss: () -> Unit, onSave: (DateSpan) -> Unit) {
    var start by remember { mutableStateOf(requireNotNull(initial.from)) }
    var end by remember { mutableStateOf(requireNotNull(initial.to)) }
    EditDialog("Comparison period", dismiss, start <= end && end <= today, { onSave(DateSpan(start, end)) }) {
        DateButton("From", start, Modifier.fillMaxWidth()) { start = it }
        DateButton("Through", end, Modifier.fillMaxWidth()) { end = it }
    }
}

@Composable
private fun TotalComparisonBars(totals: List<DirectionTotal>, labels: List<String>, colors: List<Long>) {
    val maximum = totals.maxOf { it.amount }.coerceAtLeast(BigDecimal.ONE)
    Row(Modifier.fillMaxWidth().height(116.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
        totals.forEachIndexed { index, value ->
            val ratio = (percent(value.amount, maximum)?.movePointLeft(2)?.toFloat() ?: 0f).coerceIn(0f, 1f)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth(.65f).height((88 * ratio).dp.coerceAtLeast(1.dp))
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(Color(colors[index])))
                Text((index + 1).toString(), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    labels.forEachIndexed { index, name ->
        Text("${index + 1} · $name", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ComparisonCategoryList(data: ExpenseComparison, categories: List<Category>, base: Int, sort: ComparisonSort,
                                   currency: String, labels: List<String>, colors: List<Long>) {
    val categoriesById = categories.associateBy(Category::id)
    val labelsById = categoryLabels(categories)
    val missing = tr("Uncategorized")
    fun name(id: String?) = labelsById[id] ?: missing
    val rows = data.categories.entries.sortedWith { a, b ->
        fun measure(row: Map.Entry<String?, List<DirectionTotal>>): BigDecimal? {
            val current = row.value.first()
            val previous = row.value[base]
            val change = if (current.pending + previous.pending == 0) current.amount - previous.amount else null
            return when (sort) {
                ComparisonSort.CURRENT -> current.amount.takeIf { current.pending == 0 || current.hasAmount }
                ComparisonSort.BASELINE -> previous.amount.takeIf { previous.pending == 0 || previous.hasAmount }
                ComparisonSort.INCREASE, ComparisonSort.DECREASE -> change
                ComparisonSort.PERCENT_UP, ComparisonSort.PERCENT_DOWN -> change?.let { percent(it, previous.amount) }
                ComparisonSort.NAME -> null
            }
        }
        val av = measure(a)
        val bv = measure(b)
        when {
            av == null && bv == null -> name(a.key).compareTo(name(b.key), true)
            av == null -> 1
            bv == null -> -1
            av.compareTo(bv) == 0 -> name(a.key).compareTo(name(b.key), true)
            sort == ComparisonSort.DECREASE || sort == ComparisonSort.PERCENT_DOWN -> av.compareTo(bv)
            else -> bv.compareTo(av)
        }
    }
    rows.forEach { (id, values) ->
        HorizontalDivider()
        val category = categoriesById[id]
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (category != null) CategoryMark(category.icon, category.color)
            Text(name(id), style = MaterialTheme.typography.titleSmall)
        }
        val maximum = values.maxOf { it.amount }.coerceAtLeast(BigDecimal.ONE)
        values.forEachIndexed { index, total ->
            FinancialLine("${labels[index]} · ${comparisonMoney(total, currency)}", style = MaterialTheme.typography.bodySmall)
            val ratio = percent(total.amount, maximum)?.movePointLeft(2)?.toFloat() ?: 0f
            FinancialProgressBar(progress = { ratio.coerceIn(0f, 1f) }, color = Color(colors[index]))
        }
        FinancialLine(changeLabel(values.first(), values[base], currency), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun comparisonMoney(total: DirectionTotal, currency: String): String = when {
    !total.hasAmount && total.pending > 0 -> tr("Rate pending")
    total.pending > 0 -> valuationMoney(total.amount, currency, total.approximate) + " · " + tr("Partial total")
    else -> valuationMoney(total.amount, currency, total.approximate)
}

@Composable
private fun changeLabel(current: DirectionTotal, previous: DirectionTotal, currency: String): String {
    if (current.pending + previous.pending > 0) return tr("Change unavailable until conversions complete")
    val difference = current.amount - previous.amount
    val ratio = percent(difference, previous.amount)
    val label = when {
        ratio != null -> (if (ratio.signum() > 0) "+" else "") + ratio.setScale(1, RoundingMode.HALF_EVEN).storage() + "%"
        current.amount.signum() > 0 -> tr("New spending")
        else -> tr("No change")
    }
    val sign = if (difference.signum() > 0) "+" else ""
    return "${tr("Change versus baseline")} · $sign${valuationMoney(difference, currency, current.approximate || previous.approximate)} · $label"
}
