package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.sync.isGoalAllocation
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.math.BigDecimal
import java.time.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalsScreen(state: LedgerState, vm: LedgerViewModel) {
    val budget = state.budget ?: return
    val canEdit = budget.role != Role.VIEWER
    val goals = state.plans<SavingsGoal>(PlanKind.GOAL)
    val allocations = remember(state.ledger.plans) { state.ledger.plans.activeGoalAllocations() }
    val grouped = remember(allocations) { allocations.groupBy { it.second.goalId } }
    val legacy = state.plans<GoalContribution>(PlanKind.CONTRIBUTION)
    val accounts = state.ledger.accounts.associateBy(Account::id)
    val members = state.ledger.members.associate { it.userId to it.name }
    val privateRow by remember(budget.id) { vm.repository.dao.privateReservationsFlow(budget.id) }.collectAsStateWithLifecycle(null)
    val hidden = remember(privateRow, budget.principal) { privateRow.forBudget(budget) }
    val allPending by remember(vm) { vm.repository.dao.pendingFlow() }.collectAsStateWithLifecycle(emptyList())
    val conflicts = remember(allPending, budget.id, budget.principal) {
        allPending.filter { it.budgetId == budget.id && it.principal == budget.principal &&
            (it.remoteVersion != null || it.failure != null) && it.isGoalAllocation() }
    }
    val requests = remember(goals, grouped) {
        goals.groupBy { it.second.currency }.mapValues { (currency, items) ->
            items.flatMap { grouped[it.first.id].orEmpty() }.map { it.second.currency }.filterNot { it == currency }.toSet()
        }.filterValues { it.isNotEmpty() }
    }
    val quotes = goalQuotes(requests, vm)
    var menu by remember(budget.id) { mutableStateOf<Pair<String, SavingsGoal?>?>(null) }
    var detail by remember(budget.id) { mutableStateOf<String?>(null) }
    var deleting by remember(budget.id) { mutableStateOf<String?>(null) }
    var removeAllocation by remember(budget.id) { mutableStateOf<String?>(null) }
    var releasing by remember(budget.id) { mutableStateOf<String?>(null) }
    var editingAllocation by remember(budget.id) { mutableStateOf<AllocationEdit?>(null) }
    var closed by remember(budget.id) { mutableStateOf(false) }
    LaunchedEffect(budget.id, budget.principal) { vm.planning.migrateLocalAllocations(budget.id) }

    val balances by produceState(emptyMap<String, Balance>(), state.ledger.accounts, state.ledger.entries, state.ledger.adjustments) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val movements = state.ledger.accountEntries
            val day = allocationDay()
            accounts.mapValues { (_, account) -> accountBalance(account, movements, day) }
        }
    }
    fun capacity(account: Account, editing: String? = null): AllocationCapacity? = balances[account.id]?.let { balance ->
        allocationCapacity(balance, account.id, allocations.filter { it.second.currency == account.currency }.map { it.first.id to it.second },
            hidden, editing)
    }

    LazyColumn(Modifier.testTag("savings-goals"), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (canEdit) Button({ menu = id() to null }) { Text(tr("Add savings goal")) }
            PlanToggle("Completed and archived goals", closed) { closed = it }
        }
        items(conflicts, key = { "conflict/${it.recordId}" }) { conflict ->
            val draft = runCatching { ledgerJson.decodeFromString<PlanningRecord>(conflict.body).read<GoalAllocation>() }.getOrNull()
            Panel {
                Text(tr(if (conflict.remoteVersion != null) "Allocation needs review" else "Allocation sync needs attention"),
                    color = MaterialTheme.colorScheme.error)
                draft?.let { FinancialLine(listOfNotNull(accounts[it.accountId]?.name, money(it.amount.decimal(), it.currency)).joinToString(" · ")) }
                if (conflict.remoteVersion != null) {
                    Text(tr("Review the current account funds before allocating again."))
                    TextButton({ vm.execute { vm.sync.resolve(conflict, false) } }) { Text(tr("Discard draft")) }
                }
            }
        }
        items(goals.filter { (it.second.status != GoalStatus.ACTIVE) == closed }, key = { it.first.id }) { (record, goal) ->
            val rows = grouped[record.id].orEmpty()
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryMark(goal.icon, goal.color)
                    Text(goal.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Text(tr(if (record.shared) "Shared" else "Personal"))
                }
                if (goal.status != GoalStatus.ACTIVE) Text(tr(goal.status.label()))
                GoalFunding(goal, rows.map { it.second }, quotes[goal.currency].orEmpty())
                if (rows.any { (_, item) -> accounts[item.accountId]?.let { account ->
                        account.currency != item.currency || capacity(account)?.shortfall?.signum() == 1
                    } != false }) Text(tr("Some allocations are not backed by account funds."), color = MaterialTheme.colorScheme.error)
                TextButton({ detail = record.id }) { Text(tr("Goal details")) }
            }
        }
    }
    menu?.let { (key, previous) ->
        val shared = goals.firstOrNull { it.first.id == key }?.first?.shared == true
        val allocated = grouped[key].orEmpty().isNotEmpty()
        GoalEditor(budget, vm, key, previous, shared, allocated,
            allocated || legacy.any { it.second.goalId == key }) { menu = null }
    }
    deleting?.let { key ->
        Confirm("Delete savings goal?", "Deleting this goal releases its allocations.", { deleting = null }, tr("Delete")) {
            vm.execute(finished = { deleting = null; detail = null }) { vm.planning.delete(budget.id, key) }
        }
    }
    removeAllocation?.let { key ->
        Confirm("Remove allocation?", "These funds will be available to allocate again.", { removeAllocation = null }, tr("Remove")) {
            vm.execute(finished = { removeAllocation = null }) { vm.planning.delete(budget.id, key) }
        }
    }
    releasing?.let { key ->
        Confirm("Release allocations?", "These funds will be available to allocate again.", { releasing = null }, tr("Release allocations")) {
            vm.execute(finished = { releasing = null }) { vm.planning.releaseGoalAllocations(budget.id, key) }
        }
    }

    val selected = goals.firstOrNull { it.first.id == detail }
    if (selected != null && menu == null && editingAllocation == null && deleting == null && removeAllocation == null && releasing == null) {
        val (record, goal) = selected
        val rows = grouped[record.id].orEmpty()
        AlertDialog(onDismissRequest = { detail = null }, title = { Text(goal.name) }, text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (goal.description.isNotBlank()) Text(goal.description)
                GoalFunding(goal, rows.map { it.second }, quotes[goal.currency].orEmpty())
                for ((accountId, items) in rows.groupBy { it.second.accountId }) {
                    HorizontalDivider()
                    val account = accounts[accountId]
                    Text(account?.name ?: tr("Account unavailable"), style = MaterialTheme.typography.titleSmall)
                    account?.let { value ->
                        capacity(value)?.let { allocation ->
                            if (allocation.balance.pending > 0) Text(tr("Account balance is incomplete."), color = MaterialTheme.colorScheme.error)
                            else if (allocation.shortfall.signum() > 0) {
                                Text(tr("Some allocations are not backed by account funds."), color = MaterialTheme.colorScheme.error)
                                val backed = allocation.allocated - allocation.shortfall
                                FinancialLine("${tr("Backed across goals")} · ${money(backed, value.currency)} / ${money(allocation.allocated, value.currency)}")
                            }
                        }
                    }
                    for ((allocation, item) in items) {
                        val amount = money(item.amount.decimal(), item.currency)
                        FinancialLine(if (record.shared) "$amount · ${members[allocation.creator] ?: tr("Former member")}" else amount)
                        item.legacy?.let { original ->
                            FinancialLine("${tr("Recorded")} · ${LocalDate.parse(original.date).shortDate()} · ${money(original.amount.decimal(), original.currency)}",
                                style = MaterialTheme.typography.bodySmall)
                            if (original.note.isNotBlank()) Text(original.note, style = MaterialTheme.typography.bodySmall)
                        }
                        if (account?.currency != item.currency) Text(tr("Check the source account currency."), color = MaterialTheme.colorScheme.error)
                        if (canEdit) FlowRow {
                            TextButton({ editingAllocation = AllocationEdit(record.id, allocation.id, item) }) { Text(tr("Edit allocation")) }
                            TextButton({ removeAllocation = allocation.id }) { Text(tr("Remove")) }
                        }
                    }
                }
                val history = legacy.filter { it.second.goalId == record.id }
                if (history.isNotEmpty()) {
                    HorizontalDivider()
                    Text(tr("Unassigned historical contributions"), style = MaterialTheme.typography.titleSmall)
                    for ((old, item) in history) {
                        FinancialLine("${LocalDate.parse(item.date).shortDate()} · ${money(item.amount.decimal(), item.currency)}")
                        if (item.note.isNotBlank()) Text(item.note)
                        if (canEdit && goal.status == GoalStatus.ACTIVE && item.amount.decimal().signum() > 0)
                            TextButton({ editingAllocation = AllocationEdit(record.id, old.id, legacy = item) }) { Text(tr("Assign account")) }
                    }
                }
                if (canEdit) FlowRow {
                    TextButton({ menu = record.id to goal }) { Text(tr("Edit goal")) }
                    if (rows.isNotEmpty() && goal.status != GoalStatus.ACTIVE)
                        TextButton({ releasing = record.id }) { Text(tr("Release allocations")) }
                    TextButton({ deleting = record.id }) { Text(tr("Delete goal")) }
                }
            }
        }, confirmButton = {
            if (canEdit && goal.status == GoalStatus.ACTIVE) Button({ editingAllocation = AllocationEdit(record.id, id()) }) {
                Text(tr("Allocate funds"))
            }
        }, dismissButton = { TextButton({ detail = null }) { Text(tr("Close")) } })
    }
    editingAllocation?.let { edit ->
        val goal = goals.firstOrNull { it.first.id == edit.goalId }?.second
        if (goal != null) AllocationEditor(goal, edit, accounts, ::capacity, vm, budget.id) { editingAllocation = null }
    }
}

private data class AllocationEdit(
    val goalId: String, val id: String, val allocation: GoalAllocation? = null, val legacy: GoalContribution? = null
)

@Composable
private fun GoalFunding(goal: SavingsGoal, allocations: List<GoalAllocation>, quotes: Map<String, RateQuote>) {
    val total = allocationProgress(allocations, goal.currency, quotes)
    val target = goal.amount.decimal()
    FinancialLine("${tr("Target amount")} · ${money(target, goal.currency)}")
    if (total.pending > 0) Text(tr("Some allocations need an exchange rate."), color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (total.count == 0 || total.hasAmount) {
        val qualifier = if (total.pending > 0) " · ${tr("Partial total")}" else ""
        FinancialLine("${tr("Allocated")}$qualifier · ${valuationMoney(total.amount, goal.currency, total.approximate)}")
        PlanProgress(total.amount, target)
        if (total.pending == 0)
            FinancialLine("${tr("Remaining")} · ${valuationMoney((target - total.amount).max(BigDecimal.ZERO), goal.currency, total.approximate)}")
    }
    goal.targetDate?.let { Text("${tr("Target date")} · ${LocalDate.parse(it).shortDate()}") }
}

@Composable
private fun AllocationEditor(
    goal: SavingsGoal, edit: AllocationEdit, accounts: Map<String, Account>, capacity: (Account, String?) -> AllocationCapacity?,
    vm: LedgerViewModel, budget: String, dismiss: () -> Unit
) {
    val old = edit.allocation
    var selected by remember(edit.id) { mutableStateOf(old?.accountId ?: edit.legacy?.accountId?.takeIf { it in accounts && !accounts.getValue(it).archived }) }
    val account = accounts[selected]
    var amount by remember(edit.id) { mutableStateOf(
        old?.takeIf { it.currency == account?.currency }?.amount ?: edit.legacy?.takeIf { it.currency == account?.currency }?.amount.orEmpty()
    ) }
    val value = account?.let { parseCurrencyInput(amount)?.forCurrency(it.currency) }
    val available = account?.let { capacity(it, edit.id) }
    val allowed = value?.let { available?.allows(it) } == true &&
        (goal.status == GoalStatus.ACTIVE && account?.archived == false || value != null && available != null && value <= available.editing)
    val currency = account?.currency
    val requests = if (currency != null && currency != goal.currency) mapOf(goal.currency to setOf(currency)) else emptyMap()
    val rate = goalQuotes(requests, vm)[goal.currency]?.get(currency)
    EditDialog(if (old == null) "Allocate funds" else "Edit allocation", dismiss, allowed, {
        vm.execute(finished = dismiss) { vm.planning.saveAllocation(budget, edit.id, edit.goalId, requireNotNull(selected), amount) }
    }) {
        Text(goal.name, style = MaterialTheme.typography.titleMedium)
        PlanSelect("Source account", selected, accounts.values.filter { !it.archived || it.id == old?.accountId }
            .associate { it.id to "${it.name} · ${it.currency}" }) { key ->
            selected = key
            val next = accounts[key]
            amount = old?.takeIf { it.accountId == key && it.currency == next?.currency }?.amount
                ?: edit.legacy?.takeIf { it.currency == next?.currency }?.amount.orEmpty()
        }
        if (account != null && available != null) {
            val code = account.currency
            FinancialLine("${tr("Account balance")} · ${money(available.balance.value, code)}")
            if (available.allocatedElsewhere.signum() > 0)
                FinancialLine("${tr("Other allocations")} · ${money(available.allocatedElsewhere, code)}")
            if (available.balance.pending == 0)
                FinancialLine("${tr("Available to allocate")} · ${money(available.available, code)}")
            else Text(tr("Account balance is incomplete."), color = MaterialTheme.colorScheme.error)
            AmountField("${tr("Allocation amount")} · $code", amount, { amount = it }, Modifier.fillMaxWidth(), tag = "goal-allocation-amount")
            if (value != null && value.signum() > 0 && !available.allows(value))
                Text(tr("This allocation exceeds the available account funds."), color = MaterialTheme.colorScheme.error)
            if (code != goal.currency && value != null && value.signum() > 0) {
                FinancialLine(if (rate == null) tr("Rate pending") else
                    "${tr("Estimated equivalent")} · ${valuationMoney(value * rate.value.decimal(), goal.currency, true)}")
            }
        }
    }
}

@Composable
private fun goalQuotes(requests: Map<String, Set<String>>, vm: LedgerViewModel): Map<String, Map<String, RateQuote>> {
    val today = LocalDate.now()
    val online = onlineRates(vm)
    val quotes by produceState(emptyMap<String, Map<String, RateQuote>>(), requests, today) {
        if (requests.isEmpty()) value = emptyMap() else {
            val flows = requests.map { (target, sources) ->
                vm.rates.observeForecast(target, sources, today).map { target to it }
            }
            combine(flows) { it.toMap() }.collect { value = it }
        }
    }
    LaunchedEffect(requests, today, online) {
        if (online) for ((target, sources) in requests) vm.rates.refreshForecast(target, sources, today)
    }
    return quotes
}

@Composable
private fun GoalEditor(budget: Budget, vm: LedgerViewModel, id: String, old: SavingsGoal?, wasShared: Boolean,
                       allocated: Boolean, locked: Boolean, dismiss: () -> Unit) {
    var name by remember(id) { mutableStateOf(old?.name.orEmpty()) }
    var description by remember(id) { mutableStateOf(old?.description.orEmpty()) }
    var amount by remember(id) { mutableStateOf(old?.amount.orEmpty()) }
    var currency by remember(id) { mutableStateOf(old?.currency ?: budget.currency) }
    var due by remember(id) { mutableStateOf(old?.targetDate?.let(LocalDate::parse)) }
    var shared by remember(id) { mutableStateOf(wasShared) }
    var status by remember(id) { mutableStateOf(old?.status ?: GoalStatus.ACTIVE) }
    var release by remember(id) { mutableStateOf(false) }
    var notify by remember(id) { mutableStateOf(old?.notify ?: false) }
    var icon by remember(id) { mutableStateOf(old?.icon ?: "wallet") }
    var color by remember(id) { mutableLongStateOf(old?.color ?: budget.color) }
    EditDialog("Savings goal", dismiss, name.isNotBlank() && parseCurrencyInput(amount)?.signum() == 1, {
        val goal = SavingsGoal(name, amount, currency, due?.toString(), old?.accountId, description, icon, color, status, notify)
        vm.execute(finished = dismiss) { vm.planning.saveGoal(budget.id, id, goal, shared, allocated && release && status != GoalStatus.ACTIVE) }
    }) {
        Field(tr("Name"), name, { name = it })
        Field(tr("Description"), description, { description = it }, singleLine = false)
        MonetaryTextField(tr("Target amount"), amount, { amount = it }, Modifier.fillMaxWidth())
        Select("Currency", currency, if (locked) listOf(currency) else currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it }
        PlanDate("Target date", due, LocalDate.now()) { due = it }
        Select("Status", status, GoalStatus.entries, { it.label() }, Modifier.fillMaxWidth()) { status = it }
        if (allocated && status != GoalStatus.ACTIVE) PlanToggle("Release allocations", release) { release = it }
        if (!locked && budget.principal != null && budget.type == BudgetType.SHARED)
            PlanToggle("Share with budget members", shared) { shared = it }
        IconColor(icon, { icon = it }, color, { color = it })
        PlanToggle("Goal notifications", notify) { notify = it }
    }
}
