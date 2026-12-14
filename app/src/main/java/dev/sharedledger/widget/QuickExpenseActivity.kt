package dev.sharedledger.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.currencyCodes
import dev.sharedledger.presentation.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class QuickExpenseActivity : AppCompatActivity() {
    @Inject lateinit var widgets: QuickExpenseWidgets
    private val vm: LedgerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val uri = intent.data
        val mode = uri?.authority
        val segments = uri?.pathSegments.orEmpty()
        val valid = uri?.scheme == "sharedledger-widget" && segments.firstOrNull() == id.toString() &&
            (mode in setOf(QuickExpenseWidgets.NEW, QuickExpenseWidgets.ALL) && segments.size == 1 ||
                mode == QuickExpenseWidgets.TEMPLATE && segments.size == 2)
        val config = if (valid && widgets.bound(id)) widgets.config(id) else null
        setContent { WidgetTheme(vm) { preferences ->
            if (config == null) WidgetError(R.string.quick_widget_unavailable, ::returnToLauncher)
            else OpenExpense(config, mode, segments.getOrNull(1), preferences)
        } }
    }

    private fun returnToLauncher() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishAndRemoveTask()
    }

    @Composable
    private fun OpenExpense(config: WidgetConfig, mode: String?, template: String?, preferences: Preferences) {
        var loaded by remember { mutableStateOf(false) }
        val destination by produceState<Pair<Budget, Ledger>?>(null, config) {
            vm.auth.restore()
            widgets.destination(config).collect {
                value = it
                loaded = true
            }
        }
        val messages = remember { SnackbarHostState() }
        val context = this
        LaunchedEffect(Unit) { vm.messages.collect { messages.showSnackbar(translated(context, it)) } }
        val target = destination
        if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        if (target == null) {
            WidgetError(R.string.quick_widget_unavailable, ::returnToLauncher)
            return
        }

        val (budget, ledger) = target
        val choices = remember(ledger, budget) { ledger.eligibleTemplates(budget, EntryType.EXPENSE) }
        val principal by vm.repository.principal.collectAsStateWithLifecycle()
        val general = remember(principal, budget.id) { vm.budgetPreferences.get(principal, budget.id).expense }
        var selectedId by rememberSaveable { mutableStateOf(template) }
        val selected = choices.find { it.first.id == selectedId }
        val confirmed = tr("Transaction saved")
        Scaffold(snackbarHost = { SnackbarHost(messages) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
                when {
                    selectedId != null && selected == null -> WidgetError(R.string.quick_widget_template_missing, ::returnToLauncher)
                    selectedId == null && mode == QuickExpenseWidgets.ALL -> TemplatePicker(ledger, choices, config.expenseCurrency(budget.currency, general = general.currency), ::returnToLauncher) { id, _ ->
                        selectedId = id
                    }
                    else -> EditorScreen(
                        LedgerState(budget = budget, ledger = ledger, preferences = preferences), vm, EntryType.EXPENSE,
                        entry = null, duplicate = false, prefill = selected?.second, templateId = selected?.first?.id,
                        defaultAccount = config.accountId, defaultCurrency = config.defaultCurrency,
                        quick = true, heading = budget.name,
                        onSaved = {
                            Toast.makeText(this@QuickExpenseActivity, confirmed, Toast.LENGTH_SHORT).show()
                            returnToLauncher()
                        }, navigateBack = ::returnToLauncher
                    )
                }
            }
        }
    }
}

@AndroidEntryPoint
class ConfigureQuickExpenseWidget : AppCompatActivity() {
    @Inject lateinit var widgets: QuickExpenseWidgets
    private val vm: LedgerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (!widgets.bound(id)) { finish(); return }
        val current = widgets.config(id)
        setContent { WidgetTheme(vm) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) { Configure(id, current) }
        } }
    }

    @Composable
    private fun Configure(id: Int, current: WidgetConfig?) {
        val budgets by produceState<List<Budget>?>(null) {
            vm.auth.restore()
            widgets.budgets.collect { value = it }
        }
        val options = budgets
        if (options == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        if (options.isEmpty()) {
            WidgetError(R.string.quick_widget_no_budgets, ::finish)
            return
        }
        var budgetId by rememberSaveable { mutableStateOf(current?.budgetId ?: options.first().id) }
        val budget = options.find { it.id == budgetId }
        var accountId by rememberSaveable { mutableStateOf(current?.accountId) }
        val available by produceState(emptyList<Account>(), budget?.id) {
            value = emptyList()
            budget?.let { widgets.accounts(it.id).collect { value = it } }
        }
        var selectedCurrency by rememberSaveable { mutableStateOf(current?.defaultCurrency) }
        val expenseCurrency = budget?.let { WidgetConfig(it.id, defaultCurrency = selectedCurrency).expenseCurrency(it.currency) }
        var amounts by rememberSaveable { mutableStateOf(current?.showAmounts ?: false) }
        var favorites by rememberSaveable { mutableStateOf(current?.favorites ?: false) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.quick_widget_title), style = MaterialTheme.typography.headlineSmall)
            PlanSelect(tr("Budget"), budget?.id, options.associate { it.id to it.name }) {
                if (it != null && it != budgetId) {
                    budgetId = it
                    accountId = null
                    selectedCurrency = null
                }
            }
            PlanSelect(stringResource(R.string.quick_widget_account), accountId, available.associate { it.id to it.name },
                optional = true, fallback = stringResource(R.string.quick_widget_no_account)) { accountId = it }
            if (expenseCurrency != null) Select(stringResource(R.string.quick_widget_currency), expenseCurrency, currencyCodes,
                { it }, Modifier.fillMaxWidth()) { selectedCurrency = it }
            PlanToggle(stringResource(R.string.quick_widget_show_amounts), amounts) { amounts = it }
            PlanToggle(stringResource(R.string.quick_widget_favorites), favorites) { favorites = it }
            if (error) Text(stringResource(R.string.quick_widget_unavailable), color = MaterialTheme.colorScheme.error)
            Button(enabled = budget != null && !saving, onClick = {
                if (budget == null || saving) return@Button
                saving = true
                scope.launch {
                    val configuration = WidgetConfig(budget.id, accountId?.takeIf { account -> available.any { it.id == account } },
                        amounts, favorites, defaultCurrency = expenseCurrency)
                    if (widgets.configure(id, configuration)) {
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                        finish()
                    } else {
                        error = true
                        saving = false
                    }
                }
            }) { Text(tr("Save")) }
        }
    }
}

@Composable
private fun WidgetTheme(vm: LedgerViewModel, content: @Composable (Preferences) -> Unit) {
    val flow = remember(vm) { vm.repository.dao.preferencesFlow().map { it ?: Preferences() }.distinctUntilChanged() }
    val preferences by flow.collectAsStateWithLifecycle(Preferences())
    LedgerTheme(preferences.theme, preferences.dynamicColor) {
        Surface(Modifier.fillMaxSize()) { content(preferences) }
    }
}

@Composable
private fun WidgetError(message: Int, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(message))
        TextButton(close) { Text(tr("Close")) }
    }
}
