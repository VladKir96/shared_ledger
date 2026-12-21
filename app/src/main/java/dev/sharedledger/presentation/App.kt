package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import dev.sharedledger.domain.*
import dev.sharedledger.data.*
import dev.sharedledger.R
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

@Composable
fun LedgerApp(vm: LedgerViewModel, link: android.net.Uri? = null, clearLink: () -> Unit = {}) {
    val state by vm.state.collectAsStateWithLifecycle()
    val authCallback by vm.authCallback.collectAsStateWithLifecycle()
    val pendingPush by vm.pendingPush.collectAsStateWithLifecycle()
    val update by vm.updates.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val snackbar = remember { SnackbarHostState() }
    var entryDetails by rememberSaveable { mutableStateOf<String?>(null) }
    var templateEntry by rememberSaveable { mutableStateOf<String?>(null) }
    var openUpdates by rememberSaveable { mutableStateOf(false) }
    var historyVisit by rememberSaveable { mutableIntStateOf(0) }
    var paymentDestination by remember { mutableStateOf<PushDestination?>(null) }
    fun edit(type: EntryType, id: String = "new", duplicate: Boolean = false, feeAccount: String? = null,
             template: String? = null, payment: String? = null, due: LocalDate? = null) {
        val arguments = listOfNotNull(feeAccount?.let { "feeAccount=$it" }, template?.let { "template=$it" },
            payment?.let { "payment=$it" }, due?.let { "due=$it" })
        nav.navigate("entry/${type.name}/$id/$duplicate" + arguments.joinToString("&", if (arguments.isEmpty()) "" else "?"))
    }
    fun go(tab: String) {
        if (tab == "history" && nav.currentDestination?.route != tab) historyVisit++
        nav.navigate(tab) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    fun openCloud() { nav.navigate("cloud-auth") { launchSingleTop = true } }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it, duration = SnackbarDuration.Short) } }
    val pushUnavailable = stringResource(R.string.push_unavailable)
    val pushEntryUnavailable = stringResource(R.string.push_entry_unavailable)
    val paymentUnavailable = stringResource(R.string.payment_notice_unavailable)
    LaunchedEffect(state.budget?.id, paymentDestination, route) {
        val target = paymentDestination ?: return@LaunchedEffect
        val address = target.payment ?: return@LaunchedEffect
        if (state.budget?.id != target.budget || route == null) return@LaunchedEffect
        paymentDestination = null
        val type = target.completeType
        if (type != null) edit(type, payment = address.payment, due = address.due)
        else nav.navigate("payment-notice/${address.budget}/${address.payment}/${address.due}")
    }
    LaunchedEffect(pendingPush, authCallback) {
        val event = pendingPush ?: return@LaunchedEffect
        if (authCallback != null) return@LaunchedEffect
        val destination = try { vm.openPush(event) } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
        vm.clearPush(event)
        if (destination != null && (event.local || destination.user == vm.auth.session.value?.userId)) {
            entryDetails = destination.entry
            paymentDestination = destination.takeIf { it.payment != null }
            if (destination.payment == null) {
                val tab = if (destination.planning) "planning" else "history"
                if (nav.currentDestination?.route != tab) go(tab)
            }
            if (!destination.planning && destination.entry == null) vm.notice(pushEntryUnavailable)
        } else {
            entryDetails = null
            if (!event.local && vm.auth.session.value == null) openCloud()
            vm.notice(if (event.local || event.complete) paymentUnavailable else pushUnavailable)
        }
    }
    LedgerTheme(state.preferences.theme, state.preferences.dynamicColor) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (isLedgerTab(route)) {
                    Column {
                        if (route in listOf("home", "history", "analytics") && state.budget?.role in listOf(Role.OWNER, Role.EDITOR)) {
                            TransactionActions { edit(it) }
                        }
                        LedgerNavigation(route, ::go)
                    }
                }
            }
        ) { padding ->
            NavHost(nav, startDestination = "home", modifier = Modifier.padding(padding).imePadding()) {
                composable("home") {
                    HomeScreen(state, vm, { entryDetails = it.id }, { id, type -> edit(type, template = id) }) { type, category ->
                        vm.filters.value = state.filters.copy(type = type, category = category)
                        go("history")
                    }
                }
                composable("planning") {
                    PlanningScreen(state, vm, onPayment = { id, type, day -> edit(type, payment = id, due = day) },
                        onLimit = { category, range ->
                            vm.filters.value = Filters(category = category, type = EntryType.EXPENSE)
                            vm.period.value = Period(PeriodMode.CUSTOM, custom = range)
                            go("history")
                        }, onEntry = { entryDetails = it.id })
                }
                composable("payment-notice/{budget}/{payment}/{due}") { back ->
                    val budget = back.arguments?.getString("budget")
                    val payment = back.arguments?.getString("payment")
                    val due = back.arguments?.getString("due")?.let(LocalDate::parse)
                    val lifecycle by back.lifecycle.currentStateFlow.collectAsState()
                    var showDetails by rememberSaveable { mutableStateOf(true) }
                    Column(Modifier.fillMaxSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ nav.popBackStack() }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("Back"))
                            }
                            ResponsiveTitle(tr("Payment calendar"))
                        }
                        if (state.budget?.id == budget && payment != null && due != null) {
                            PaymentsScreen(state, vm,
                                focus = (payment to due).takeIf { showDetails && lifecycle == Lifecycle.State.RESUMED },
                                clearFocus = { showDetails = false },
                                openEntry = { entryDetails = it.id }
                            ) { id, type, day -> edit(type, payment = id, due = day) }
                        } else Text(paymentUnavailable, Modifier.padding(18.dp))
                    }
                }
                composable("history") { HistoryScreen(state, vm, historyVisit) { entryDetails = it.id } }
                composable("analytics") {
                    AnalyticsScreen(state, vm) { type, category ->
                        vm.filters.value = state.filters.copy(type = type, category = category)
                        go("history")
                    }
                }
                composable("settings") {
                    SettingsScreen(state, vm, openUpdates, { openUpdates = false }) { go("home") }
                }
                composable("cloud-auth") {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("Back")) }
                            ResponsiveTitle(tr("Cloud sync"))
                        }
                        CloudSettings(state, vm) { go("home") }
                    }
                }
                composable("entry/{type}/{id}/{duplicate}?feeAccount={feeAccount}&template={template}&payment={payment}&due={due}",
                    arguments = listOf(navArgument("duplicate") { type = NavType.BoolType }) +
                        listOf("feeAccount", "template", "payment", "due").map { name ->
                            navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }
                        }) { back ->
                    val type = EntryType.valueOf(back.arguments!!.getString("type")!!)
                    val id = back.arguments!!.getString("id")
                    val existing = state.ledger.entries.find { it.id == id }
                    val templateId = back.arguments?.getString("template")
                    val paymentId = back.arguments?.getString("payment")
                    val due = back.arguments?.getString("due")?.let(LocalDate::parse)
                    val template = if (templateId == null) null else state.budget?.let {
                        state.ledger.eligibleTemplates(it, type).find { (record, _) -> record.id == templateId }?.second
                    }
                    val payment = state.ledger.plans.find { it.id == paymentId && it.kind == PlanKind.PAYMENT }?.read<PlannedPayment>()
                    val prefill = template ?: payment?.let { Template(it.name, it.type, it.categoryId, it.accountId.orEmpty(),
                        it.currency, it.amount, it.note) }
                    if ((id == "new" || existing != null) && (templateId == null && paymentId == null || prefill?.type == type)) {
                        EditorScreen(state, vm, type, existing, back.arguments!!.getBoolean("duplicate"),
                            back.arguments?.getString("feeAccount"), prefill, if (paymentId != null && due != null) paymentId to due else null, templateId = templateId) {
                            nav.popBackStack()
                        }
                    } else Panel { EmptyMessage("Transaction unavailable", "Return to history to review available transactions.") }
                }
            }
        }
        val authState = authCallback
        if (authState != null) {
            AuthCallbackDialog(authState, vm, ::openCloud)
        } else IncomingInvitation(link, vm, clearLink, ::openCloud) { go("home") }
        if (authState == null && pendingPush == null && link == null && update.prompt) update.release?.let { release ->
            UpdatePrompt(release, vm.updates::dismissPrompt) {
                vm.updates.startDownload()
                openUpdates = true
                go("settings")
            }
        }
        val item = if (authState == null) state.ledger.entries.find { it.id == entryDetails } else null
        val source = state.ledger.entries.find { it.id == templateEntry && it.type != EntryType.TRANSFER }
        if (source != null) {
            val templateId = remember(source.id) { id() }
            TemplateEditor(state, vm, templateId, Template(
                suggestedTemplateName(source.note, state.ledger.categories.find { it.id == source.categoryId }?.localizedName(), tr("Transaction template")), source.type,
                source.categoryId.orEmpty(), source.accountId, source.currency, source.amount, source.note
            )) { templateEntry = null }
        }
        val adjustment = if (authState == null) state.ledger.adjustments.find { it.id == entryDetails } else null
        if (adjustment != null) BalanceAdjustmentDetails(state, vm, adjustment) { entryDetails = null }
        if (item != null) TransactionDetails(item, state, vm, dismiss = { entryDetails = null },
            edit = { duplicate -> entryDetails = null; edit(item.type, item.id, duplicate) },
            template = { templateEntry = item.id; entryDetails = null },
            fee = { entryDetails = null; edit(EntryType.EXPENSE, feeAccount = item.accountId) })
    }
}
