package dev.sharedledger.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import java.math.BigDecimal
import java.time.LocalDate
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsScreen(state: LedgerState, vm: LedgerViewModel, openUpdates: Boolean = false,
                   consumedUpdates: () -> Unit = {}, onBudgetJoined: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf("") }
    fun back() { screen = if (screen == "App Updates") "About" else "" }
    BackHandler(screen.isNotEmpty(), ::back)
    LaunchedEffect(openUpdates) {
        if (openUpdates) {
            screen = "App Updates"
            consumedUpdates()
        }
    }
    fun toggle(name: String) { screen = name }
    if (screen.isNotEmpty()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(::back) { Icon(Icons.Outlined.ArrowBack, tr("Back")) }
                ResponsiveTitle(tr(screen))
            }
            when (screen) {
                "Budgets" -> Budgets(state, vm)
                "Accounts" -> Accounts(state, vm)
                "Categories" -> Categories(state, vm)
                "Appearance" -> Appearance(state, vm)
                "Notifications" -> NotificationSettings(state, vm)
                "Transaction defaults" -> TransactionDefaultsScreen(state, vm)
                "Transaction templates" -> TemplatesScreen(state, vm)
                "About" -> Column(Modifier.padding(18.dp)) {
                    Panel { SettingsLink("App Updates", "Check and install new versions", Icons.Outlined.SystemUpdate, ::toggle) }
                }
                "App Updates" -> AppUpdateSettings(vm.updates)
                else -> AdvancedSettings(screen, state, vm, onBudgetJoined)
            }
        }
    } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 14.dp, 20.dp, 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ResponsiveTitle(tr("Settings"), style = MaterialTheme.typography.headlineLarge) }
        item {
            Panel {
                SettingsLink("Budgets", state.budget?.name ?: "Create a budget", Icons.Outlined.AccountBalanceWallet, ::toggle)
                SettingsLink("Accounts", "Balances and wallets", Icons.Outlined.AccountBalance, ::toggle)
                SettingsLink("Categories", "Expense and income categories", Icons.Outlined.Category, ::toggle)
                SettingsLink("Transaction defaults", "Accounts and currencies for new transactions", Icons.Outlined.Tune, ::toggle)
                SettingsLink("Transaction templates", "Reuse frequent transactions", Icons.Outlined.Bookmarks, ::toggle)
                AdditionalSettingsLinks(::toggle)
            }
        }
        item {
            Panel {
                SettingsLink("Appearance", "Theme and colors", Icons.Outlined.Palette, ::toggle)
                SettingsLink("Notifications", "Shared budget activity", Icons.Outlined.Notifications, ::toggle)
                PreferenceSettingsLinks(::toggle)
                SettingsLink("About", "Version and updates", Icons.Outlined.Info, ::toggle)
            }
        }
    }
}

@Composable
fun SettingsLink(title: String, detail: String, icon: ImageVector, onOpen: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onOpen(title) }.heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(tr(title), style = MaterialTheme.typography.titleMedium)
            Text(tr(detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Outlined.ChevronRight, null)
    }
}

@Composable
private fun Budgets(state: LedgerState, vm: LedgerViewModel) {
    var editor by remember { mutableStateOf<Budget?>(null) }
    var creating by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<Budget?>(null) }
    val repository = vm.repository
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Button({ creating = true }, Modifier.fillMaxWidth()) { Text(tr("Create budget")) } }
        items(state.budgets, key = { it.id }) { budget ->
            Panel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryMark(budget.icon, budget.color)
                    Column(Modifier.weight(1f)) {
                        Text(budget.name, style = MaterialTheme.typography.titleMedium)
                        Text("${budget.type.label()} · ${budget.currency} · ${budget.role.label()}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.budget?.id == budget.id) Icon(Icons.Outlined.CheckCircle, "Active budget")
                    else TextButton({ vm.select(budget.id) }) { Text(tr("Switch")) }
                }
                if (budget.role == Role.OWNER) ActionRow {
                    TextButton({ editor = budget }) { Text(tr("Edit")) }
                    TextButton({ removal = budget }) { Text(tr("Delete")) }
                }
            }
        }
    }
    if (creating || editor != null) {
        val value = editor
        var name by remember { mutableStateOf(value?.name.orEmpty()) }
        var currency by remember { mutableStateOf(value?.currency ?: state.preferences.defaultCurrency) }
        var type by remember { mutableStateOf(value?.type ?: BudgetType.PERSONAL) }
        var icon by remember { mutableStateOf(value?.icon ?: "wallet") }
        var color by remember { mutableLongStateOf(value?.color ?: categoryColors.first()) }
        var account by remember { mutableStateOf("Cash") }
        EditDialog(if (creating) "Create budget" else "Edit budget", { creating = false; editor = null }, name.isNotBlank(), {
            vm.execute("Budget saved", { creating = false; editor = null }) {
                if (value == null) repository.createBudget(name, currency, type, icon, color, account)
                else repository.updateBudget(value.copy(name = name, currency = currency, icon = icon, color = color))
            }
        }) {
            Field(tr("Name"), name, { name = it })
            if (creating) Select("Type", type, BudgetType.entries, { it.label() }, Modifier.fillMaxWidth()) { type = it }
            Select("Base currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it }
            if (value != null && value.currency != currency) Text("Existing transactions will use their historical rates where available.")
            if (creating) Field(tr("First account"), account, { account = it })
            IconColor(icon, { icon = it }, color, { color = it })
        }
    }
    removal?.let { budget ->
        Confirm("Delete ${budget.name}?", "Accounts, categories and transactions in this budget will be removed.",
            { removal = null }, "Delete") {
            vm.execute("Budget deleted", { removal = null }) { repository.updateBudget(budget.copy(deletedAt = System.currentTimeMillis())) }
        }
    }
}

@Composable
private fun Accounts(state: LedgerState, vm: LedgerViewModel) {
    val budget = state.budget ?: return
    var editor by remember { mutableStateOf<Account?>(null) }
    var details by remember(budget.id) { mutableStateOf<String?>(null) }
    var adjusting by remember(budget.id) { mutableStateOf<String?>(null) }
    var reviewing by remember(budget.id) { mutableStateOf<String?>(null) }
    val issueFlow = remember(budget.id, budget.principal) { vm.repository.dao.adjustmentConflicts(budget.id, budget.principal) }
    val issues by issueFlow.collectAsStateWithLifecycle(emptyList())
    val drafts = remember(issues) { issues.mapNotNull { change ->
        runCatching { ledgerJson.decodeFromString<BalanceAdjustment>(change.body) }.getOrNull()?.let { it to change }
    } }
    val balances by produceState(emptyMap<String, Balance>(), state.ledger.accounts, state.ledger.entries, state.ledger.adjustments) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val entries = state.ledger.accountEntries
            val today = LocalDate.now()
            state.ledger.accounts.associate { it.id to accountBalance(it, entries, today) }
        }
    }
    val accounts = state.ledger.accounts.filter { it.budgetId == budget.id && it.deletedAt == null }
    val active = accounts.filterNot { it.archived }
    val user by vm.repository.principal.collectAsStateWithLifecycle()
    val settings by key(user, budget.id) {
        val store = vm.budgetPreferences
        remember { store.observe(user, budget.id) }.collectAsStateWithLifecycle(store.get(user, budget.id))
    }
    val displayCurrency = settings.savingsCurrency?.takeIf { it in currencyCodes } ?: budget.currency
    val sources = active.mapTo(sortedSetOf()) { it.currency }
    val today = LocalDate.now()
    val online = onlineRates(vm)
    val quotes by key(budget.id, displayCurrency, sources, today) {
        remember { vm.rates.observeSavingsRates(displayCurrency, sources, today) }.collectAsStateWithLifecycle(emptyMap())
    }
    LaunchedEffect(displayCurrency, sources, today, online) {
        if (online && sources.any { it != displayCurrency }) vm.rates.refreshForecast(displayCurrency, sources, today)
    }
    val savings = remember(active, balances, displayCurrency, quotes) { totalSavings(active, balances, displayCurrency, quotes) }
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            TotalSavingsCard(savings, displayCurrency, active.any { it.id !in balances }) { currency ->
                vm.budgetPreferences.edit(user, budget.id) { it.copy(savingsCurrency = currency) }
            }
        }
        if (budget.role == Role.OWNER) item {
            Button({ editor = Account(id(), budget.id, "", budget.currency, order = accounts.size) }, Modifier.fillMaxWidth()) {
                Text(tr("Add account"))
            }
        }
        items(accounts, key = { it.id }) { account ->
            val canAdjust = budget.role != Role.VIEWER && !account.archived
            Panel(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().clickable { details = account.id }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val balance = balances[account.id]
                    val native = balance?.let { money(it.value, account.currency) }
                    val converted = savings.equivalents[account.id]?.let { valuationMoney(it, displayCurrency, true) }
                    val type = MaterialTheme.typography
                    val required = maxOf(textWidth(native.orEmpty(), type.labelLarge), textWidth(converted.orEmpty(), type.labelSmall))
                    ResponsivePair(144.dp, required, Modifier.weight(1f), first = { modifier ->
                        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CategoryMark(account.icon, account.color)
                            Column(Modifier.weight(1f)) {
                                Text(account.name, style = type.titleMedium)
                                Text(account.type.label() + if (account.archived) " · Archived" else "")
                            }
                        }
                    }) { modifier ->
                        Column(modifier, horizontalAlignment = Alignment.End) {
                            if (native != null) AmountText(native, style = type.labelLarge)
                            if (converted != null) AmountText(converted, style = type.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (balance != null && balance.pending > 0) Text(tr("Partial balance"), style = type.labelSmall)
                        }
                    }
                    if (canAdjust) Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, tr("Account actions")) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(tr("Adjust balance")) }, {
                                menu = false
                                adjusting = account.id
                            })
                        }
                    }
                }
                if (budget.role == Role.OWNER) ActionRow {
                    TextButton({ editor = account }) { Text(tr("Edit")) }
                    TextButton({
                        vm.execute(if (account.archived) "Account restored" else "Account archived") {
                            vm.repository.saveAccount(account.copy(archived = !account.archived))
                        }
                    }) { Text(if (account.archived) "Restore" else "Archive") }
                }
                drafts.filter { (draft, _) -> draft.accountId == account.id }.forEach { (draft, issue) ->
                    Text(tr("Balance adjustment needs review"), color = MaterialTheme.colorScheme.error)
                    val deleted = issue.remoteBody?.let { body ->
                        runCatching { ledgerJson.decodeFromString<BalanceAdjustment>(body).deletedAt != null }.getOrDefault(false)
                    } == true
                    if (budget.role != Role.VIEWER && draft.deletedAt == null && !deleted) {
                        TextButton({ reviewing = issue.recordId }) { Text(tr("Review adjustment")) }
                    }
                    TextButton({ vm.execute { vm.sync.resolve(issue, false) } }) { Text(tr("Discard draft")) }
                }
            }
        }
    }
    state.ledger.accounts.find { it.id == details }?.let { account ->
        val balance = balances[account.id]
        AlertDialog(onDismissRequest = { details = null }, title = { ResponsiveTitle(account.name) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(account.type.label()) + " · " + account.currency)
                FinancialLine(tr("Opening balance") + " · " + money(account.opening.decimal(), account.currency))
                balance?.let { FinancialLine(tr("Current balance") + " · " + money(it.value, account.currency)) }
                if (balance != null && balance.pending > 0) Text(tr("Partial balance"))
            }
        }, confirmButton = {
            if (budget.role != Role.VIEWER && !account.archived) TextButton({
                details = null
                adjusting = account.id
            }) { Text(tr("Adjust balance")) }
        }, dismissButton = { TextButton({ details = null }) { Text(tr("Close")) } })
    }
    state.ledger.accounts.find { it.id == adjusting }?.let { account ->
        BalanceAdjustmentDialog(state, vm, account, null, { adjusting = null })
    }
    drafts.find { (draft, _) -> draft.id == reviewing }?.let { (draft, issue) ->
        state.ledger.accounts.find { it.id == draft.accountId }?.let { account ->
            BalanceAdjustmentDialog(state, vm, account, draft, { reviewing = null }, issue)
        }
    }
    editor?.let { account ->
        var name by remember { mutableStateOf(account.name) }
        var currency by remember { mutableStateOf(account.currency) }
        var type by remember { mutableStateOf(account.type) }
        var opening by remember { mutableStateOf(account.opening) }
        var icon by remember { mutableStateOf(account.icon) }
        var color by remember { mutableLongStateOf(account.color) }
        val openingAmount = parseCurrencyInput(opening)
        EditDialog("Account", { editor = null }, name.isNotBlank() && openingAmount != null, {
            vm.execute("Account saved", { editor = null }) {
                vm.repository.saveAccount(account.copy(name = name, currency = currency, type = type,
                    opening = requireNotNull(openingAmount).storage(), icon = icon, color = color))
            }
        }) {
            Field(tr("Name"), name, { name = it })
            Select("Type", type, AccountType.entries, { it.label() }, Modifier.fillMaxWidth()) { type = it }
            Select("Currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it }
            MonetaryTextField(tr("Opening balance"), opening, { opening = it }, Modifier.fillMaxWidth(),
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Text)
            IconColor(icon, { icon = it }, color, { color = it })
        }
    }
}

@Composable
private fun Categories(state: LedgerState, vm: LedgerViewModel) {
    val budget = state.budget ?: return
    var type by rememberSaveable { mutableStateOf(EntryType.EXPENSE) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var editor by remember { mutableStateOf<Category?>(null) }
    var help by remember { mutableStateOf<Category?>(null) }
    var merge by remember { mutableStateOf<Category?>(null) }
    var restoreDefaults by rememberSaveable { mutableStateOf(false) }
    val all = state.ledger.categories.filter { it.type == type }
    var ordered by remember(all, showArchived) { mutableStateOf(all.filter { it.archived == showArchived }) }
    val list = rememberLazyListState()
    var dragged by remember { mutableStateOf<String?>(null) }
    val canEdit = budget.role == Role.OWNER
    Column(Modifier.padding(horizontal = 18.dp)) {
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            item {
                ActionRow {
                    FilterChip(type == EntryType.EXPENSE, { type = EntryType.EXPENSE }, { Text(tr("Expenses")) })
                    FilterChip(type == EntryType.INCOME, { type = EntryType.INCOME }, { Text(tr("Income")) })
                }
                ActionRow {
                    FilterChip(showArchived, { showArchived = !showArchived }, { Text(tr("Archived")) })
                    if (canEdit) TextButton({ editor = Category(id(), budget.id, "", type, "more", categoryColors.first(), all.size) }) {
                        Icon(Icons.Outlined.Add, null); Text(tr("Add category"))
                    }
                }
                if (canEdit) TextButton({ restoreDefaults = true }) {
                    Text(stringResource(R.string.category_restore_missing))
                }
            }
            items(ordered, key = { it.id }) { category ->
                Surface(shape = RoundedCornerShape(12.dp), color = if (dragged == category.id)
                    MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        CategoryMark(category.icon, category.color)
                        val name = category.localizedName()
                        ResponsiveTitle(name, Modifier.weight(1f).padding(start = 6.dp), MaterialTheme.typography.bodyMedium)
                        CategoryHelpButton(category) { help = category }
                        if (canEdit) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "${tr("Edit")} · $name") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text(tr("Edit")) }, { menu = false; editor = category })
                                    DropdownMenuItem({ Text(if (category.archived) "Restore" else "Archive") }, {
                                        menu = false
                                        vm.execute { vm.repository.saveCategory(category.copy(archived = !category.archived)) }
                                    })
                                    if (!showArchived) {
                                        DropdownMenuItem({ Text("Merge or move transactions") }, { menu = false; merge = category })
                                        listOf(-1 to "Move up", 1 to "Move down").forEach { (offset, label) ->
                                            DropdownMenuItem({ Text(label) }, {
                                                menu = false
                                                val from = ordered.indexOf(category)
                                                val to = from + offset
                                                if (to in ordered.indices) {
                                                    val order = ordered.toMutableList().apply { add(to, removeAt(from)) }
                                                    vm.execute { vm.repository.reorder(order) }
                                                }
                                            })
                                        }
                                    }
                                }
                            }
                            if (!showArchived) Icon(Icons.Outlined.DragHandle, "Hold and drag to reorder",
                                Modifier.size(36.dp).padding(5.dp).pointerInput(category.id) {
                                    var drift = 0f
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { dragged = category.id; drift = 0f },
                                        onDragEnd = {
                                            dragged = null
                                            val order = ordered
                                            vm.execute { vm.repository.reorder(order) }
                                        },
                                        onDragCancel = { dragged = null; ordered = all.filterNot { it.archived } }
                                    ) { change, delta ->
                                        change.consume()
                                        drift += delta.y
                                        val from = ordered.indexOfFirst { it.id == category.id }
                                        val crossed = kotlin.math.abs(drift) > 33.dp.toPx()
                                        val to = if (drift > 0) from + 1 else from - 1
                                        if (crossed && from >= 0 && to in ordered.indices) {
                                            ordered = ordered.toMutableList().apply { add(to, removeAt(from)) }
                                            drift = 0f
                                        }
                                    }
                                })
                        }
                    }
                }
            }
        }
    }
    help?.let { CategoryHelpSheet(it, state.ledger.categories) { help = null } }
    if (restoreDefaults) {
        val catalog by produceState<List<Category>?>(null, budget.id) {
            vm.repository.dao.categoriesFlow(budget.id).collect { value = it }
        }
        catalog?.let { rows ->
            RestoreCategoriesDialog(budget.id, rows, { restoreDefaults = false }) { keys ->
                vm.execute(finished = { restoreDefaults = false }) { vm.repository.restoreMissingCategories(budget.id, keys) }
            }
        }
    }
    editor?.let { category ->
        CategoryEditor(category, state.ledger.categories, { editor = null }) { edited ->
            vm.execute("Category saved", { editor = null }) { vm.repository.saveCategory(edited, category) }
        }
    }
    merge?.let { source ->
        var target by remember { mutableStateOf<String?>(null) }
        var archive by remember { mutableStateOf(true) }
        EditDialog(stringResource(R.string.category_move_from, source.localizedName()), { merge = null }, target != null, {
            val destination = all.find { it.id == target } ?: return@EditDialog
            vm.execute("Transactions moved", { merge = null }) { vm.repository.merge(source, destination, archive) }
        }) {
            CategorySelect("Destination", target, all.filter { it.id != source.id && !it.archived },
                Modifier.fillMaxWidth()) { target = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(archive, { archive = it }); Text("Archive the source category")
            }
        }
    }
}

@Composable
fun IconColor(icon: String, onIcon: (String) -> Unit, color: Long, onColor: (Long) -> Unit) {
    Select("Icon", icon, categoryIcons + listOf("bank", "card"), { it }, Modifier.fillMaxWidth(), onSelect = onIcon)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        CategoryMark(icon, color)
        categoryColors.chunked(4).forEach { row ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                row.forEachIndexed { _, value ->
                    IconButton({ onColor(value) }, Modifier.size(48.dp)) {
                        Icon(if (value == color) Icons.Outlined.CheckCircle else Icons.Outlined.Circle,
                            "Color %06X".format(value and 0xFFFFFF), tint = Color(value))
                    }
                }
            }
        }
    }
}

@Composable
fun EditDialog(title: String, dismiss: () -> Unit, enabled: Boolean, save: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { ResponsiveTitle(tr(title), style = MaterialTheme.typography.titleLarge) },
        text = { Column(Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
        dismissButton = { TextButton(dismiss) { Text(tr("Cancel")) } },
        confirmButton = { TextButton(save, enabled = enabled) { Text(tr("Save")) } })
}

@Composable
private fun Appearance(state: LedgerState, vm: LedgerViewModel) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Select("Theme", state.preferences.theme, ThemeMode.entries, { it.label() }, Modifier.fillMaxWidth()) { mode ->
            vm.execute { vm.repository.preferences { it.copy(theme = mode) } }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Use device colors"), Modifier.weight(1f))
            Switch(state.preferences.dynamicColor, { toggle -> vm.execute { vm.repository.preferences { it.copy(dynamicColor = toggle) } } })
        }
    }
}
