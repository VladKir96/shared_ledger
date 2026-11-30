package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

private data class AgendaItem(
    val id: String, val day: LocalDate, val payment: PlannedPayment, val status: PaymentStatus,
    val entry: Entry?, val rule: Rule? = null
)

private enum class AgendaStatus { ALL, UPCOMING, OVERDUE, COMPLETED }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PaymentsScreen(state: LedgerState, vm: LedgerViewModel, complete: (String, EntryType, LocalDate) -> Unit) {
    val budget = state.budget ?: return
    val today = LocalDate.now()
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var selected by remember { mutableStateOf(today) }
    var calendar by remember { mutableStateOf(false) }
    var assignee by remember { mutableStateOf<String?>(null) }
    var type by remember { mutableStateOf<EntryType?>(null) }
    var status by remember { mutableStateOf(AgendaStatus.ALL) }
    var editor by remember { mutableStateOf<Triple<String, PlannedPayment?, Boolean>?>(null) }
    var actions by remember { mutableStateOf<AgendaItem?>(null) }
    var link by remember { mutableStateOf<AgendaItem?>(null) }
    val members = state.ledger.members.associate { it.userId to it.name }
    val me = budget.principal
    val allowed = budget.role != Role.VIEWER
    val from = month.atDay(1)
    val through = month.atEndOfMonth()
    val plans = state.ledger.plans
    val rules = state.ledger.rules
    val ledgerEntries = state.ledger.entries
    val agenda by produceState(emptyList<AgendaItem>(), month, plans, rules, ledgerEntries) {
        value = withContext(Dispatchers.Default) {
            val entries = ledgerEntries.filter { it.deletedAt == null }
            val byId = entries.associateBy(Entry::id)
            val recurring = entries.filter { it.ruleId != null }.associateBy { it.ruleId to it.date }
            val occurrences = plans.filter { it.kind == PlanKind.OCCURRENCE }.associate { it.id to it.read<PaymentOccurrence>() }
            val scheduled = plans.filter { it.kind == PlanKind.PAYMENT }.flatMap { record ->
                val item = record.read<PlannedPayment>()
                val recorded = occurrences.values.filter { it.paymentId == record.id }.map { LocalDate.parse(it.date) }.filter { it in from..through }
                (item.occurrenceDates(from, through) + recorded).distinct().map { day ->
                    val stored = occurrences[occurrenceId(record.id, day)]
                    AgendaItem(record.id, day, item, paymentStatus(day, today, stored), byId[stored?.entryId])
                }
            }
            val legacy = rules.filter { it.deletedAt == null && it.active }.flatMap { rule ->
                val name = rule.note.takeIf { it.isNotBlank() }.orEmpty()
                val item = PlannedPayment(name, rule.type, rule.categoryId, rule.currency, rule.amount, rule.start,
                    rule.accountId, rule.end, rule.frequency, rule.interval, rule.payer, if (rule.remind) 0 else null, rule.note)
                item.occurrenceDates(from, through).map { day ->
                    val actual = recurring[rule.id to day.toString()]
                    AgendaItem(rule.id, day, item, when {
                        actual != null -> PaymentStatus.COMPLETED
                        rule.nextDate()?.let { day < it } == true -> PaymentStatus.CANCELLED
                        else -> paymentStatus(day, today, null)
                    }, actual, rule)
                }
            }
            (scheduled + legacy).sortedWith(compareBy({ it.day }, { it.payment.name }))
        }
    }
    val visible = agenda.filter {
        (assignee == null || assignee == "unassigned" && it.payment.assignee == null ||
            assignee == "mine" && me != null && it.payment.assignee == me || it.payment.assignee == assignee) &&
            (type == null || it.payment.type == type) && when (status) {
                AgendaStatus.ALL -> true
                AgendaStatus.UPCOMING -> it.status in listOf(PaymentStatus.UPCOMING, PaymentStatus.DUE)
                AgendaStatus.OVERDUE -> it.status == PaymentStatus.OVERDUE
                AgendaStatus.COMPLETED -> it.status == PaymentStatus.COMPLETED
            }
    }
    fun navigateMonth(delta: Long) {
        month = month.plusMonths(delta)
        selected = month.atDay(1)
    }
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ navigateMonth(-1) }) { Icon(Icons.Outlined.ChevronLeft, tr("Previous period")) }
                Text(Period(PeriodMode.MONTH, month.atDay(1)).title(), style = MaterialTheme.typography.titleMedium)
                IconButton({ navigateMonth(1) }) { Icon(Icons.Outlined.ChevronRight, tr("Next period")) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!calendar, { calendar = false }, { Text(tr("Agenda")) })
                FilterChip(calendar, { calendar = true }, { Text(tr("Calendar")) })
                if (allowed) TextButton({ editor = Triple(id(), null, false) }) { Text(tr("Add payment")) }
            }
        }
        item {
            PlanSelect("Assigned member", assignee, mapOf("unassigned" to tr("Shared responsibility")) +
                (if (me == null) emptyMap() else mapOf("mine" to tr("Assigned to me"))) + members, true, "All members") { assignee = it }
            Select("Type", type, listOf(null, EntryType.EXPENSE, EntryType.INCOME), { it?.label() ?: "All types" },
                Modifier.fillMaxWidth()) { type = it }
            Select("Status", status, AgendaStatus.entries, { it.label() }, Modifier.fillMaxWidth()) { status = it }
        }
        item { PaymentSummary(visible, budget.currency, vm) }
        if (calendar) item {
            val offset = from.dayOfWeek.value - 1
            Row(Modifier.fillMaxWidth()) {
                DayOfWeek.entries.forEach { weekday ->
                    Text(weekday.getDisplayName(java.time.format.TextStyle.NARROW, LedgerFormats.locale),
                        Modifier.weight(1f), textAlign = TextAlign.Center)
                }
            }
            List(42) { index -> (index - offset + 1).takeIf { it in 1..month.lengthOfMonth() } }
                .chunked(7).filter { it.any { day -> day != null } }.forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { number ->
                            if (number == null) Spacer(Modifier.weight(1f))
                            else {
                                val day = month.atDay(number)
                                val items = visible.filter { it.day == day }
                                TextButton({ selected = day }, Modifier.weight(1f), contentPadding = PaddingValues(0.dp),
                                    colors = ButtonDefaults.textButtonColors(containerColor = if (selected == day)
                                        MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(number.toString())
                                        Row {
                                            if (items.any { it.payment.type == EntryType.INCOME })
                                                Text("+", color = MaterialTheme.colorScheme.primary)
                                            if (items.any { it.payment.type == EntryType.EXPENSE })
                                                Text("−", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        }
        val rows = if (calendar) visible.filter { it.day == selected } else visible
        if (rows.isEmpty()) item { Text(tr("No payments in this period")) }
        rows.groupBy(AgendaItem::day).forEach { (day, itemsForDay) ->
            item { Text(day.shortDate(), style = MaterialTheme.typography.titleMedium) }
            items(itemsForDay, key = { "${it.id}/${it.day}" }) { item ->
                val category = state.ledger.categories.find { it.id == item.payment.categoryId }
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CategoryMark(category?.icon ?: "more", category?.color ?: budget.color)
                        Column(Modifier.weight(1f)) {
                            Text(item.payment.name.ifBlank { category?.name ?: tr("Payment") }, style = MaterialTheme.typography.titleMedium)
                            Text("${tr(item.status.label())} · ${budget.name}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text((if (item.payment.type == EntryType.INCOME) "+" else "−") + money(item.payment.amount.decimal(), item.payment.currency))
                    }
                    val responsible = item.payment.assignee?.let { members[it] ?: tr("Former member") } ?: tr("Shared responsibility")
                    Text("${tr("Assigned member")} · $responsible")
                    item.entry?.let { actual ->
                        val payer = members[actual.payer] ?: members[actual.creator]
                        Text(listOfNotNull(tr("Recorded"), money(actual.amount.decimal(), actual.currency), payer).joinToString(" · "))
                    }
                    if (allowed) TextButton({ actions = item }) { Text(tr("Payment details")) }
                }
            }
        }
    }
    actions?.let { item ->
        val record = plans.find { it.id == item.id }
        val actionable = item.status in listOf(PaymentStatus.UPCOMING, PaymentStatus.DUE, PaymentStatus.OVERDUE)
        AlertDialog(onDismissRequest = { actions = null }, title = { Text(tr("Payment details")) }, text = {
            Column {
                if (record != null) TextButton({ actions = null; editor = Triple(item.id, item.payment, record.shared) }) { Text(tr("Edit")) }
                if (actionable && item.rule == null) {
                    TextButton({ actions = null; complete(item.id, item.payment.type, item.day) }) {
                        Text(tr(if (item.payment.type == EntryType.INCOME) "Mark as received" else "Mark as paid"))
                    }
                    TextButton({ actions = null; link = item }) { Text(tr("Link existing transaction")) }
                    for ((choice, label) in listOf(PaymentStatus.SKIPPED to "Skip occurrence", PaymentStatus.CANCELLED to "Cancel occurrence")) {
                        TextButton({ vm.execute(finished = { actions = null }) { vm.planning.skip(budget.id, item.id, item.day, choice) } }) {
                            Text(tr(label))
                        }
                    }
                }
                if (actionable && item.rule?.nextDate() == item.day && item.day <= today) {
                    TextButton({ vm.execute(finished = { actions = null }) { vm.recurring.confirm(requireNotNull(item.rule)) } }) {
                        Text(tr("Record occurrence"))
                    }
                }
            }
        }, confirmButton = { TextButton({ actions = null }) { Text(tr("Close")) } })
    }
    link?.let { item ->
        var entry by remember { mutableStateOf<String?>(null) }
        val used = plans.filter { it.kind == PlanKind.OCCURRENCE }.mapNotNull { it.read<PaymentOccurrence>().entryId }.toSet()
        val choices = ledgerEntries.filter { it.deletedAt == null && it.type == item.payment.type && it.id !in used }
            .associate { it.id to "${LocalDate.parse(it.date).shortDate()} · ${money(it.amount.decimal(), it.currency)} · ${it.note}" }
        EditDialog("Link existing transaction", { link = null }, entry in choices, {
            vm.execute(finished = { link = null }) { vm.planning.link(budget.id, item.id, item.day, requireNotNull(entry)) }
        }) { PlanSelect("Transaction", entry, choices) { entry = it } }
    }
    editor?.let { (id, item, shared) -> PaymentEditor(state, vm, id, item, shared) { editor = null } }
}

@Composable
private fun PaymentSummary(items: List<AgendaItem>, currency: String, vm: LedgerViewModel) {
    val active = items.filter { it.status !in listOf(PaymentStatus.SKIPPED, PaymentStatus.CANCELLED) }
    val estimate by produceState<Pair<BigDecimal, Boolean>?>(null, active, currency) {
        val foreign = active.any { it.payment.currency != currency }
        value = if (!foreign) null else withContext(Dispatchers.IO) {
            var partial = false
            val net = active.fold(BigDecimal.ZERO) { total, item ->
                val payment = item.payment
                val rate = vm.planning.suggestedContributionRate(payment.currency, currency, item.day)?.decimal()
                if (rate == null) total.also { partial = true } else {
                    val amount = payment.amount.decimal() * rate
                    total + if (payment.type == EntryType.INCOME) amount else -amount
                }
            }
            net to partial
        }
    }
    Panel {
        Text(tr("Planned cash flow"), style = MaterialTheme.typography.titleMedium)
        active.groupBy { it.payment.currency }.forEach { (code, group) ->
            fun sum(kind: EntryType) = group.filter { it.payment.type == kind }.fold(BigDecimal.ZERO) { total, item -> total + item.payment.amount.decimal() }
            val income = sum(EntryType.INCOME)
            val expenses = sum(EntryType.EXPENSE)
            Text("${tr("Expected income")} · ${money(income, code)}")
            Text("${tr("Expected expenses")} · ${money(expenses, code)}")
            Text("${tr("Expected net cash flow")} · ${money(income - expenses, code)}")
        }
        estimate?.let { (net, partial) ->
            Text("${tr("Estimated net cash flow")} · ≈ ${money(net, currency)}" +
                if (partial) " · ${tr("Partial total")}" else "")
        }
        val done = active.count { it.status == PaymentStatus.COMPLETED }
        Text("${tr("Completed")} · $done   ${tr("Remaining")} · ${active.size - done}   ${tr("Overdue")} · ${active.count { it.status == PaymentStatus.OVERDUE }}")
    }
}

@Composable
private fun PaymentEditor(state: LedgerState, vm: LedgerViewModel, id: String, old: PlannedPayment?, wasShared: Boolean,
                          dismiss: () -> Unit) {
    val budget = state.budget ?: return
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var type by remember { mutableStateOf(old?.type ?: EntryType.EXPENSE) }
    var category by remember { mutableStateOf(old?.categoryId) }
    var account by remember { mutableStateOf(old?.accountId) }
    var currency by remember { mutableStateOf(old?.currency ?: budget.currency) }
    var amount by remember { mutableStateOf(old?.amount.orEmpty()) }
    var start by remember { mutableStateOf(old?.start?.let(LocalDate::parse) ?: LocalDate.now()) }
    var end by remember { mutableStateOf(old?.end?.let(LocalDate::parse)) }
    var frequency by remember { mutableStateOf(old?.frequency) }
    var interval by remember { mutableStateOf((old?.interval ?: 1).toString()) }
    var shared by remember { mutableStateOf(wasShared) }
    var assignee by remember { mutableStateOf(old?.assignee) }
    var reminder by remember { mutableStateOf(old?.reminderDays?.toString().orEmpty()) }
    val categories = state.ledger.categories.filter { it.type == type && !it.archived }.associate { it.id to it.name }
    val accounts = state.ledger.accounts.filter { !it.archived }.associate { it.id to it.name }
    EditDialog("Scheduled payment", dismiss, name.isNotBlank() && category in categories && parseCurrencyInput(amount)?.signum() == 1 &&
        interval.toIntOrNull() in 1..366 && (end?.let { it >= start } ?: true) &&
        (reminder.isBlank() || reminder.toIntOrNull() in 0..365), {
        val item = PlannedPayment(name, type, requireNotNull(category), currency, amount, start.toString(), account, end?.toString(),
            frequency, interval.toInt(), assignee.takeIf { shared }, reminder.toIntOrNull(), note)
        vm.execute(finished = dismiss) { vm.planning.savePayment(budget.id, id, item, shared) }
    }) {
        Field(tr("Name"), name, { name = it })
        Select("Type", type, listOf(EntryType.EXPENSE, EntryType.INCOME), { it.label() }, Modifier.fillMaxWidth()) { type = it; category = null }
        PlanSelect("Category", category, categories) { category = it }
        PlanSelect("Account", account, accounts, true, "None") { account = it }
        MonetaryTextField(tr("Expected amount"), amount, { amount = it }, Modifier.fillMaxWidth())
        Select("Currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it }
        DateButton("Payment date", start, Modifier.fillMaxWidth()) { start = it }
        Select("Repeat", frequency, listOf(null) + Frequency.entries, { it?.label() ?: "One time" }, Modifier.fillMaxWidth()) { frequency = it }
        if (frequency != null) {
            Field(tr("Repeat every"), interval, { interval = it })
            PlanDate("End", end, start) { end = it }
        }
        if (budget.principal != null && budget.type == BudgetType.SHARED) PlanToggle("Share with budget members", shared) { shared = it }
        if (shared) PlanSelect("Assigned member", assignee, state.ledger.members.filter { it.active }.associate { it.userId to it.name },
            true, "Shared responsibility") { assignee = it }
        Field(tr("Remind days before payment"), reminder, { reminder = it })
        Field(tr("Note (optional)"), note, { note = it }, singleLine = false)
    }
}
