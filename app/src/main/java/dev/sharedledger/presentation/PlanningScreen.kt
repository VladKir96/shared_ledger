package dev.sharedledger.presentation

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

@Composable
internal fun PlanningScreen(
    state: LedgerState, vm: LedgerViewModel,
    onPayment: (String, EntryType, LocalDate) -> Unit, onLimit: (String, DateSpan) -> Unit, onEntry: (Entry) -> Unit
) {
    var screen by rememberSaveable { mutableStateOf("") }
    BackHandler(screen.isNotEmpty()) { screen = "" }
    Column(Modifier.fillMaxSize()) {
        if (screen != "Shopping lists") Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (screen.isNotEmpty()) IconButton({ screen = "" }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("Back")) }
            ResponsiveTitle(tr(screen.ifEmpty { "Planning" }))
        }
        when (screen) {
            "Spending limits" -> LimitsScreen(state, vm, onLimit)
            "Shopping lists" -> ShoppingScreen(state, vm) { screen = "" }
            "Savings goals" -> GoalsScreen(state, vm)
            "Payment calendar" -> PaymentsScreen(state, vm, openEntry = onEntry, complete = onPayment)
            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val budget = state.budget
                if (budget != null) Select("Budget", budget, state.budgets, { it.name }, Modifier.fillMaxWidth()) { vm.select(it.id) }
                Panel {
                    SettingsLink("Spending limits", "Track category spending", Icons.Outlined.PieChart) { screen = it }
                    SettingsLink("Shopping lists", "Personal and shared checklists", Icons.Outlined.ShoppingBasket) { screen = it }
                    SettingsLink("Savings goals", "Track savings allocations", Icons.Outlined.Flag) { screen = it }
                    SettingsLink("Payment calendar", "Review scheduled income and expenses", Icons.Outlined.EventNote) { screen = it }
                }
            }
        }
    }
}

@Composable
internal fun PlanDate(label: String, day: LocalDate?, fallback: LocalDate, onChange: (LocalDate?) -> Unit) {
    DateButton(label, day ?: fallback, Modifier.fillMaxWidth()) { onChange(it) }
    if (day != null) TextButton({ onChange(null) }) { Text(tr("Clear date")) }
    else Text(tr("No date set"), style = MaterialTheme.typography.labelMedium)
}

internal inline fun <reified T> LedgerState.plans(kind: String): List<Pair<PlanningRecord, T>> =
    ledger.plans.filter { it.kind == kind }.map { it to it.read<T>() }

@Composable
internal fun PlanProgress(amount: BigDecimal, target: BigDecimal) {
    val progress = percent(amount, target) ?: BigDecimal.ZERO
    val color = when {
        progress >= BigDecimal(100) -> MaterialTheme.colorScheme.error
        progress >= BigDecimal(80) -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    FinancialProgressBar(progress = { progress.movePointLeft(2).toFloat().coerceIn(0f, 1f) }, color = color)
    Text(progress.setScale(1, RoundingMode.HALF_EVEN).storage() + "%", color = color)
}

@Composable
private fun LimitsScreen(state: LedgerState, vm: LedgerViewModel, onLimit: (String, DateSpan) -> Unit) {
    val budget = state.budget ?: return
    val allowed = budget.role != Role.VIEWER
    var date by remember { mutableStateOf(LocalDate.now()) }
    var editor by remember(budget.id) { mutableStateOf<Pair<String, SpendingLimit?>?>(null) }
    val limits = state.plans<SpendingLimit>(PlanKind.LIMIT)
    val visible = limits.filter { (_, limit) -> limit.window(date) != null && !limit.archived }
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            DateButton("View limits on", date, Modifier.fillMaxWidth()) { date = it }
            if (allowed) Button({ editor = id() to null }) { Text(tr("Add spending limit")) }
        }
        if (visible.isEmpty()) item { Text(tr("No limits for this period")) }
        items(visible, key = { it.first.id }) { (record, limit) ->
            val use = limit.usage(state.ledger.entries, date) ?: return@items
            val category = state.ledger.categories.find { it.id == limit.categoryId }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryMark(category?.icon ?: "more", category?.color ?: budget.color)
                    Text(category?.localizedName() ?: tr("Category"), style = MaterialTheme.typography.titleLarge)
                }
                Text("${requireNotNull(use.window.from).shortDate()} – ${requireNotNull(use.window.to).shortDate()}")
                FinancialLine("${valuationMoney(use.total.amount, limit.currency, use.total.approximate)} / ${money(use.cap, limit.currency)}")
                PlanProgress(use.total.amount, use.cap)
                FinancialLine("${tr(if (use.remaining.signum() < 0) "Over limit" else "Remaining")} · ${money(use.remaining.abs(), limit.currency)}")
                Text("${tr("Days remaining")} · ${use.daysLeft}")
                if (use.total.pending > 0) Text(tr("Partial total"))
                ActionRow {
                    TextButton({ onLimit(limit.categoryId, use.window) }) { Text(tr("View transactions")) }
                    if (allowed) TextButton({ editor = record.id to limit }) { Text(tr("Edit")) }
                }
            }
        }
        if (allowed && limits.any { it.second.archived || LocalDate.parse(it.second.start) > date }) {
            item { Text(tr("Scheduled and archived limits"), style = MaterialTheme.typography.titleMedium) }
            items(limits.filter { it.second.archived || LocalDate.parse(it.second.start) > date }, key = { it.first.id }) { (record, limit) ->
                val label = state.ledger.categories.find { it.id == limit.categoryId }?.localizedName() ?: tr("Category")
                TextButton({ editor = record.id to limit }) { Text("$label · ${LocalDate.parse(limit.start).shortDate()}") }
            }
        }
    }
    editor?.let { (id, existing) -> LimitEditor(state, vm, id, existing) { editor = null } }
}

@Composable
private fun LimitEditor(state: LedgerState, vm: LedgerViewModel, id: String, existing: SpendingLimit?, dismiss: () -> Unit) {
    val budget = state.budget ?: return
    val categories = state.ledger.categories.filter { it.type == EntryType.EXPENSE && !it.archived }
    var category by remember { mutableStateOf(existing?.categoryId.orEmpty()) }
    var amount by remember { mutableStateOf(existing?.amount.orEmpty()) }
    var period by remember { mutableStateOf(existing?.period ?: LimitPeriod.MONTHLY) }
    var start by remember { mutableStateOf(existing?.start?.let(LocalDate::parse) ?: LocalDate.now()) }
    var end by remember { mutableStateOf(existing?.end?.let(LocalDate::parse)) }
    var repeats by remember { mutableStateOf(existing?.repeats ?: true) }
    var archived by remember { mutableStateOf(existing?.archived ?: false) }
    var future by remember { mutableStateOf(false) }
    var thresholds by remember { mutableStateOf(existing?.thresholds.orEmpty()) }
    EditDialog("Spending limit", dismiss, categories.any { it.id == category } && parseCurrencyInput(amount)?.signum() == 1 &&
        (end?.let { it >= start } ?: (period != LimitPeriod.CUSTOM)), {
        val item = SpendingLimit(category, amount, budget.currency, period, start.toString(),
            end?.toString(), repeats && period != LimitPeriod.CUSTOM, thresholds, archived)
        vm.execute(finished = dismiss) { vm.planning.saveLimit(budget.id, id, item, future) }
    }) {
        CategorySelect("Category", category, categories, Modifier.fillMaxWidth()) { category = it.orEmpty() }
        MonetaryTextField(tr("Limit amount") + " · " + budget.currency, amount, { amount = it }, Modifier.fillMaxWidth())
        Select("Period", period, LimitPeriod.entries, { it.label() }, Modifier.fillMaxWidth()) { period = it }
        DateButton("Start", start, Modifier.fillMaxWidth()) { start = it }
        PlanDate("End", end, start) { end = it }
        if (period != LimitPeriod.CUSTOM) PlanToggle("Repeat each period", repeats) { repeats = it }
        if (existing != null) {
            PlanToggle("Apply to future periods only", future) { future = it }
            PlanToggle("Archived", archived) { archived = it }
        }
        for (threshold in listOf(80, 90, 100)) PlanToggle("${tr("Notify at")} $threshold%", threshold in thresholds) {
            thresholds = if (it) thresholds + threshold else thresholds - threshold
        }
    }
}
