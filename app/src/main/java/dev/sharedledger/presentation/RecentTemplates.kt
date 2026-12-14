package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sharedledger.data.*
import dev.sharedledger.domain.*

@Composable
internal fun RecentTemplates(state: LedgerState, vm: LedgerViewModel, type: EntryType, onUse: (String, Template) -> Unit) {
    val budget = state.budget ?: return
    val choices = remember(state.ledger, budget, type) { state.ledger.eligibleTemplates(budget, type) }
    if (choices.isEmpty() || budget.role == Role.VIEWER) return
    val user by vm.repository.principal.collectAsStateWithLifecycle()
    val defaultCurrency = remember(user, budget.id, type) {
        vm.budgetPreferences.get(user, budget.id).transaction(type).currency?.takeIf { it in currencyCodes } ?: budget.currency
    }
    val usages by remember(budget.id, user) {
        vm.repository.dao.templateUsage(budget.id, templatePrincipal(user))
    }.collectAsStateWithLifecycle(emptyList())
    var open by remember { mutableStateOf(false) }
    val quick = quickTemplates(choices, usages)
    Column(Modifier.fillMaxWidth().testTag("recent-templates")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (quick.isNotEmpty()) Text(tr("Recent templates"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton({ open = true }) { Text(tr("All templates")) }
        }
        if (quick.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(quick, key = { it.first.id }) { (record, template) ->
                OutlinedButton({ onUse(record.id, template) }, Modifier.widthIn(max = 200.dp), contentPadding = PaddingValues(6.dp)) {
                    TemplateChoice(state.ledger, template, defaultCurrency)
                }
            }
        }
    }
    if (open) TemplatePicker(state.ledger, choices, defaultCurrency, dismiss = { open = false }) { id, item ->
        open = false
        onUse(id, item)
    }
}

@Composable
internal fun TemplatePicker(ledger: Ledger, choices: List<Pair<PlanningRecord, Template>>, defaultCurrency: String, dismiss: () -> Unit,
                            onUse: (String, Template) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(tr("All templates")) }, text = {
        if (choices.isEmpty()) Text(tr("No templates yet"))
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
            items(choices, key = { it.first.id }) { (record, item) ->
                TextButton({ onUse(record.id, item) }, Modifier.fillMaxWidth()) { TemplateChoice(ledger, item, defaultCurrency) }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text(tr("Close")) } })
}

@Composable
private fun TemplateChoice(ledger: Ledger, item: Template, defaultCurrency: String) {
    val category = ledger.categories.find { it.id == item.categoryId }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CategoryMark(category?.icon ?: "more", category?.color ?: 0xFF719681)
        Column(Modifier.weight(1f, fill = false)) {
            Text(item.name.ifBlank { suggestedTemplateName(item.note, category?.name, tr("Transaction template")) },
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            item.amount?.let { Text(money(it.decimal(), item.currencyOr(defaultCurrency)), style = MaterialTheme.typography.labelSmall) }
        }
    }
}
