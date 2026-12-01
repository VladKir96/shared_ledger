package dev.sharedledger.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.PieChart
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
import java.time.YearMonth
import java.time.temporal.ChronoUnit

@Composable
internal fun PlanningScreen(
    state: LedgerState, vm: LedgerViewModel,
    onPayment: (String, EntryType, LocalDate) -> Unit, onLimit: (String, DateSpan) -> Unit
) {
    var screen by rememberSaveable { mutableStateOf("") }
    BackHandler(screen.isNotEmpty()) { screen = "" }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (screen.isNotEmpty()) IconButton({ screen = "" }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("Back")) }
            Text(tr(screen.ifEmpty { "Planning" }), style = MaterialTheme.typography.headlineSmall)
        }
        when (screen) {
            "Spending limits" -> LimitsScreen(state, vm, onLimit)
            "Savings goals" -> GoalsScreen(state, vm)
            "Payment calendar" -> PaymentsScreen(state, vm, complete = onPayment)
            else -> Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val budget = state.budget
                if (budget != null) Select("Budget", budget, state.budgets, { it.name }, Modifier.fillMaxWidth()) { vm.select(it.id) }
                Panel {
                    SettingsLink("Spending limits", "Track category spending", Icons.Outlined.PieChart) { screen = it }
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
    LinearProgressIndicator(progress = { progress.movePointLeft(2).toFloat().coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(), color = color)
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
                    Text(category?.name ?: tr("Category"), style = MaterialTheme.typography.titleLarge)
                }
                Text("${requireNotNull(use.window.from).shortDate()} – ${requireNotNull(use.window.to).shortDate()}")
                Text("${valuationMoney(use.total.amount, limit.currency, use.total.approximate)} / ${money(use.cap, limit.currency)}")
                PlanProgress(use.total.amount, use.cap)
                Text("${tr(if (use.remaining.signum() < 0) "Over limit" else "Remaining")} · ${money(use.remaining.abs(), limit.currency)}")
                Text("${tr("Days remaining")} · ${use.daysLeft}")
                if (use.total.pending > 0) Text(tr("Partial total"))
                Row {
                    TextButton({ onLimit(limit.categoryId, use.window) }) { Text(tr("View transactions")) }
                    if (allowed) TextButton({ editor = record.id to limit }) { Text(tr("Edit")) }
                }
            }
        }
        if (allowed && limits.any { it.second.archived || LocalDate.parse(it.second.start) > date }) {
            item { Text(tr("Scheduled and archived limits"), style = MaterialTheme.typography.titleMedium) }
            items(limits.filter { it.second.archived || LocalDate.parse(it.second.start) > date }, key = { it.first.id }) { (record, limit) ->
                val label = state.ledger.categories.find { it.id == limit.categoryId }?.name ?: tr("Category")
                TextButton({ editor = record.id to limit }) { Text("$label · ${LocalDate.parse(limit.start).shortDate()}") }
            }
        }
    }
    editor?.let { (id, existing) -> LimitEditor(state, vm, id, existing) { editor = null } }
}

@Composable
private fun LimitEditor(state: LedgerState, vm: LedgerViewModel, id: String, existing: SpendingLimit?, dismiss: () -> Unit) {
    val budget = state.budget ?: return
    val categories = state.ledger.categories.filter { it.type == EntryType.EXPENSE && !it.archived }.associate { it.id to it.name }
    var category by remember { mutableStateOf(existing?.categoryId.orEmpty()) }
    var amount by remember { mutableStateOf(existing?.amount.orEmpty()) }
    var period by remember { mutableStateOf(existing?.period ?: LimitPeriod.MONTHLY) }
    var start by remember { mutableStateOf(existing?.start?.let(LocalDate::parse) ?: LocalDate.now()) }
    var end by remember { mutableStateOf(existing?.end?.let(LocalDate::parse)) }
    var repeats by remember { mutableStateOf(existing?.repeats ?: true) }
    var archived by remember { mutableStateOf(existing?.archived ?: false) }
    var future by remember { mutableStateOf(false) }
    var thresholds by remember { mutableStateOf(existing?.thresholds.orEmpty()) }
    EditDialog("Spending limit", dismiss, category in categories && parseCurrencyInput(amount)?.signum() == 1 &&
        (end?.let { it >= start } ?: (period != LimitPeriod.CUSTOM)), {
        val item = SpendingLimit(category, amount, budget.currency, period, start.toString(),
            end?.toString(), repeats && period != LimitPeriod.CUSTOM, thresholds, archived)
        vm.execute(finished = dismiss) { vm.planning.saveLimit(budget.id, id, item, future) }
    }) {
        PlanSelect("Category", category, categories) { category = it.orEmpty() }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoalsScreen(state: LedgerState, vm: LedgerViewModel) {
    val budget = state.budget ?: return
    val canEdit = budget.role != Role.VIEWER
    var editor by remember { mutableStateOf<Pair<String, SavingsGoal?>?>(null) }
    var detail by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<String?>(null) }
    var archived by remember { mutableStateOf(false) }
    var contribution by remember { mutableStateOf<Pair<String, Pair<PlanningRecord, GoalContribution>?>?>(null) }
    val goals = state.plans<SavingsGoal>(PlanKind.GOAL)
    val contributions = state.plans<GoalContribution>(PlanKind.CONTRIBUTION)
    val goal = goals.firstOrNull { it.first.id == detail }
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (canEdit) Button({ editor = id() to null }) { Text(tr("Add savings goal")) }
            PlanToggle("Completed and archived goals", archived) { archived = it }
        }
        items(goals.filter { (it.second.status != GoalStatus.ACTIVE) == archived }, key = { it.first.id }) { (record, item) ->
            val amounts = contributions.filter { it.second.goalId == record.id }.map { it.second }
            val total = amounts.fold(BigDecimal.ZERO) { sum, row -> sum + row.goalAmount.decimal() }
            val target = item.amount.decimal()
            val remaining = (target - total).max(BigDecimal.ZERO)
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryMark(item.icon, item.color)
                    Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text(tr(if (record.shared) "Shared" else "Personal"))
                }
                Text(tr(item.status.label()))
                if (item.description.isNotBlank()) Text(item.description)
                Text("${money(total, item.currency)} / ${money(target, item.currency)}")
                PlanProgress(total, target)
                Text("${tr("Remaining")} · ${money(remaining, item.currency)}")
                item.targetDate?.let {
                    val end = LocalDate.parse(it)
                    val today = LocalDate.now()
                    val days = ChronoUnit.DAYS.between(today, end)
                    Text("${end.shortDate()} · ${tr("Days remaining")} ${days.coerceAtLeast(0)}")
                    if (days > 0 && remaining.signum() > 0) {
                        val months = ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(end)).coerceAtLeast(1)
                        val estimate = remaining.divide(BigDecimal.valueOf(months), currencyScale(item.currency), RoundingMode.CEILING)
                        Text("${tr("Estimated monthly contribution")} · ${money(estimate, item.currency)}")
                    }
                }
                item.accountId?.let { id ->
                    val account = state.ledger.accounts.find { it.id == id }
                    if (account != null) GoalAllocation(account, goals, contributions, state.ledger.entries)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton({ detail = record.id }) { Text(tr("Contribution history")) }
                    if (canEdit) {
                        if (item.status != GoalStatus.ARCHIVED) TextButton({ contribution = record.id to null }) { Text(tr("Add contribution")) }
                        TextButton({ editor = record.id to item }) { Text(tr("Edit")) }
                        TextButton({ remove = record.id }) { Text(tr("Delete")) }
                    }
                }
            }
        }
    }
    editor?.let { (id, item) -> GoalEditor(state, vm, id, item, goals.firstOrNull { it.first.id == id }?.first?.shared == true) { editor = null } }
    remove?.let { id ->
        Confirm("Delete savings goal?", "Actual transactions remain in your history.", { remove = null }, tr("Delete")) {
            vm.execute(finished = { remove = null }) { vm.planning.delete(budget.id, id) }
        }
    }
    if (goal != null && contribution == null) {
        val memberNames = state.ledger.members.associate { it.userId to it.name }
        val rows = contributions.filter { it.second.goalId == goal.first.id }.sortedByDescending { it.second.date }
        var deleting by remember(goal.first.id) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { detail = null }, title = { Text(tr("Contribution history")) }, text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                rows.groupBy { it.second.originalContributor ?: it.first.creator }.forEach { (creator, values) ->
                    item {
                        val total = values.fold(BigDecimal.ZERO) { sum, row -> sum + row.second.goalAmount.decimal() }
                        Text("${memberNames[creator] ?: tr("Contributor")} · ${money(total, goal.second.currency)}",
                            style = MaterialTheme.typography.titleSmall)
                    }
                    items(values, key = { it.first.id }) { (record, row) ->
                        Text("${LocalDate.parse(row.date).shortDate()} · ${money(row.goalAmount.decimal(), goal.second.currency)}")
                        if (row.note.isNotBlank()) Text(row.note)
                        if (canEdit) Row {
                            TextButton({ contribution = goal.first.id to (record to row) }) { Text(tr("Edit")) }
                            TextButton({ deleting = record.id }) { Text(tr("Delete")) }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton({ detail = null }) { Text(tr("Close")) } })
        deleting?.let { id ->
            Confirm("Delete contribution?", "Actual transactions remain in your history.", { deleting = null }, tr("Delete")) {
                vm.execute(finished = { deleting = null }) { vm.planning.delete(budget.id, id) }
            }
        }
    }
    contribution?.let { (goalId, previous) ->
        val item = goals.firstOrNull { it.first.id == goalId }?.second
        if (item != null) ContributionEditor(state, vm, goalId, item, previous) { contribution = null }
    }
}

@Composable
private fun GoalAllocation(account: Account, goals: List<Pair<PlanningRecord, SavingsGoal>>,
                           contributions: List<Pair<PlanningRecord, GoalContribution>>, entries: List<Entry>) {
    val linked = goals.filter { it.second.accountId == account.id && it.second.status != GoalStatus.ARCHIVED }
        .associate { it.first.id to it.second.currency }
    var incomplete = false
    val allocated = contributions.fold(BigDecimal.ZERO) { total, (_, row) ->
        when {
            row.goalId !in linked -> total
            linked[row.goalId] == account.currency -> total + row.goalAmount.decimal()
            row.currency == account.currency -> total + row.amount.decimal()
            else -> total.also { incomplete = true }
        }
    }
    val actual = accountBalance(account, entries)
    Text("${tr("Account balance")} · ${money(actual.value, account.currency)}")
    Text("${tr("Allocated")} · ${money(allocated, account.currency)}")
    if (!incomplete && actual.pending == 0) Text("${tr("Available to allocate")} · ${money(actual.value - allocated, account.currency)}")
    if (incomplete || actual.pending > 0) Text(tr("Partial total"))
    if (allocated > actual.value) Text(tr("Allocations exceed the recorded account balance."), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun GoalEditor(state: LedgerState, vm: LedgerViewModel, id: String, old: SavingsGoal?, wasShared: Boolean, dismiss: () -> Unit) {
    val budget = state.budget ?: return
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var description by remember { mutableStateOf(old?.description.orEmpty()) }
    var amount by remember { mutableStateOf(old?.amount.orEmpty()) }
    var currency by remember { mutableStateOf(old?.currency ?: budget.currency) }
    var due by remember { mutableStateOf(old?.targetDate?.let(LocalDate::parse)) }
    var account by remember { mutableStateOf(old?.accountId) }
    var shared by remember { mutableStateOf(wasShared) }
    var status by remember { mutableStateOf(old?.status ?: GoalStatus.ACTIVE) }
    var notify by remember { mutableStateOf(old?.notify ?: false) }
    var icon by remember { mutableStateOf(old?.icon ?: "wallet") }
    var color by remember { mutableLongStateOf(old?.color ?: budget.color) }
    val accounts = state.ledger.accounts.filter { !it.archived }.associate { it.id to it.name }
    EditDialog("Savings goal", dismiss, name.isNotBlank() && parseCurrencyInput(amount)?.signum() == 1, {
        val goal = SavingsGoal(name, amount, currency, due?.toString(), account, description,
            icon, color, status, notify)
        vm.execute(finished = dismiss) { vm.planning.saveGoal(budget.id, id, goal, shared) }
    }) {
        Field(tr("Name"), name, { name = it })
        Field(tr("Description"), description, { description = it }, singleLine = false)
        MonetaryTextField(tr("Target amount"), amount, { amount = it }, Modifier.fillMaxWidth())
        Select("Currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it }
        PlanSelect("Savings account", account, accounts, true, "None") { account = it }
        PlanDate("Target date", due, LocalDate.now()) { due = it }
        Select("Status", status, GoalStatus.entries, { it.label() }, Modifier.fillMaxWidth()) { status = it }
        if (budget.principal != null && budget.type == BudgetType.SHARED) PlanToggle("Share with budget members", shared) { shared = it }
        IconColor(icon, { icon = it }, color, { color = it })
        PlanToggle("Goal notifications", notify) { notify = it }
    }
}

@Composable
private fun ContributionEditor(state: LedgerState, vm: LedgerViewModel, goalId: String, goal: SavingsGoal,
                               existing: Pair<PlanningRecord, GoalContribution>?, dismiss: () -> Unit) {
    val budget = state.budget ?: return
    val old = existing?.second
    val record = remember { existing?.first?.id ?: id() }
    var amount by remember { mutableStateOf(old?.amount?.removePrefix("-").orEmpty()) }
    var currency by remember { mutableStateOf(old?.currency ?: goal.currency) }
    var rate by remember { mutableStateOf(old?.rate.orEmpty()) }
    var date by remember { mutableStateOf(old?.date?.let(LocalDate::parse) ?: LocalDate.now()) }
    var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var account by remember { mutableStateOf(old?.accountId) }
    var transfer by remember { mutableStateOf(old?.entryId) }
    var withdrawal by remember { mutableStateOf(old?.amount?.startsWith('-') == true) }
    val linked = state.plans<GoalContribution>(PlanKind.CONTRIBUTION).filter { it.first.id != record }.mapNotNull { it.second.entryId }.toSet()
    val transfers = state.ledger.entries.filter { it.deletedAt == null && it.type == EntryType.TRANSFER &&
        it.id !in linked && (goal.accountId == null || it.destinationId == goal.accountId) }.associate {
        it.id to "${LocalDate.parse(it.date).shortDate()} · ${money(it.amount.decimal(), it.currency)}"
    }
    val hint by produceState<String?>(null, currency, goal.currency, date) {
        value = vm.planning.suggestedContributionRate(currency, goal.currency, date)
    }
    EditDialog("Goal contribution", dismiss, parseCurrencyInput(amount)?.signum() == 1 &&
        (currency == goal.currency || parseValuationRate(rate) != null), {
        vm.execute(finished = dismiss) { vm.planning.saveContribution(budget.id, record, goalId,
            if (withdrawal) "-$amount" else amount, currency, rate, date, note, account, transfer.takeUnless { withdrawal }) }
    }) {
        PlanToggle("Withdrawal", withdrawal) { withdrawal = it }
        MonetaryTextField(tr("Amount"), amount, { amount = it }, Modifier.fillMaxWidth())
        Select("Currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it; rate = "" }
        DateButton("Date", date, Modifier.fillMaxWidth()) { date = it }
        if (currency != goal.currency) {
            MonetaryTextField("${tr("Exchange rate")} · ${goal.currency}/$currency", rate, { rate = it }, Modifier.fillMaxWidth())
            hint?.let { TextButton({ rate = it }) { Text("${tr("Use saved rate")} · $it") } }
        }
        PlanSelect("Source account", account, state.ledger.accounts.filter { !it.archived }.associate { it.id to it.name }, true, "None") { account = it }
        if (!withdrawal) PlanSelect("Linked transfer", transfer, transfers, true, "None") { transfer = it }
        Field(tr("Note (optional)"), note, { note = it })
    }
}
