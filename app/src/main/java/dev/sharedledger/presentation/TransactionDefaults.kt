package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sharedledger.data.*
import dev.sharedledger.domain.*

@Composable
internal fun TransactionDefaultsScreen(state: LedgerState, vm: LedgerViewModel) {
    val budget = state.budget ?: return
    val user by vm.repository.principal.collectAsStateWithLifecycle()
    key(user, budget.id) {
        val store = vm.budgetPreferences
        val settings by remember { store.observe(user, budget.id) }
            .collectAsStateWithLifecycle(store.get(user, budget.id))
        val accounts = state.ledger.accounts.filter { it.budgetId == budget.id && !it.archived && it.deletedAt == null }
            .associate { it.id to "${it.name} · ${it.currency}" }
        LazyColumn(Modifier.fillMaxSize().testTag("transaction-defaults"), contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Select("Budget", budget, state.budgets, { it.name }, Modifier.fillMaxWidth()) { vm.select(it.id) }
            }
            for (type in listOf(EntryType.EXPENSE, EntryType.INCOME)) item(type) {
                val expense = type == EntryType.EXPENSE
                val current = settings.transaction(type)
                fun update(change: (TransactionDefault) -> TransactionDefault) {
                    store.edit(user, budget.id) {
                        if (expense) it.copy(expense = change(it.expense)) else it.copy(income = change(it.income))
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    Text(tr(if (expense) "Expenses" else "Income"), style = MaterialTheme.typography.titleLarge)
                    PlanSelect(if (expense) "Default expense account" else "Default income account",
                        current.accountId?.takeIf(accounts::containsKey), accounts, optional = true, fallback = "No preference") {
                        val account = it
                        update { it.copy(accountId = account) }
                    }
                    val choices = listOf<String?>(null) + currencyCodes
                    val inherited = "${tr("Budget currency")} · ${budget.currency}"
                    Select(if (expense) "Default expense currency" else "Default income currency",
                        current.currency?.takeIf { it in currencyCodes }, choices,
                        { it ?: inherited }, Modifier.fillMaxWidth()) { currency ->
                        update { it.copy(currency = currency) }
                    }
                }
            }
            item {
                OutlinedButton({ store.edit(user, budget.id) { it.copy(expense = TransactionDefault(), income = TransactionDefault()) } },
                    enabled = settings.expense != TransactionDefault() || settings.income != TransactionDefault()) {
                    Text(tr("Reset to defaults"))
                }
            }
        }
    }
}
