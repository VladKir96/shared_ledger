package dev.sharedledger.presentation

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import kotlin.math.roundToInt

private fun LedgerState.templates(): List<Pair<PlanningRecord, Template>> =
    ledger.plans.filter { it.kind == PlanKind.TEMPLATE }.map { it to it.read<Template>() }

@Composable
internal fun TemplateShortcut(state: LedgerState, type: EntryType, onUse: (String, Template) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val budget = state.budget ?: return
    val items = listOf(EntryType.EXPENSE, EntryType.INCOME).flatMap { state.ledger.eligibleTemplates(budget, it) }.sortedWith(compareByDescending<Pair<PlanningRecord, Template>> { it.second.type == type }
        .thenByDescending { it.second.favorite }.thenBy { it.second.order })
    if (items.isEmpty() || budget.role == Role.VIEWER) return
    TextButton({ open = true }, Modifier.testTag("template-shortcut")) { Text(tr("Templates")) }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(tr("Templates")) }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            itemsIndexed(items, key = { _, (record) -> record.id }) { _, (record, template) ->
                TextButton({ open = false; onUse(record.id, template) }, Modifier.fillMaxWidth()) {
                    val name = template.name.ifBlank {
                        suggestedTemplateName(template.note, state.ledger.categories.find { it.id == template.categoryId }?.localizedName(),
                            tr("Transaction template"))
                    }
                    Text(if (template.favorite) "★ $name" else name,
                        Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tr(template.type.label()))
                }
            }
        }
    }, confirmButton = { TextButton({ open = false }) { Text(tr("Close")) } })
}

@Composable
internal fun TemplatesScreen(state: LedgerState, vm: LedgerViewModel) {
    val budget = state.budget ?: return
    val templates = state.templates().sortedWith(compareBy({ it.second.order }, { it.first.createdAt }))
    val allowed = budget.role != Role.VIEWER
    var editor by remember(budget.id) { mutableStateOf<Triple<String, Template?, Boolean>?>(null) }
    var remove by remember { mutableStateOf<PlanningRecord?>(null) }
    LazyColumn(contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (allowed) item { Button({ editor = Triple(id(), null, false) }) { Text(tr("Add template")) } }
        if (templates.isEmpty()) item { Text(tr("No templates yet")) }
        itemsIndexed(templates, key = { _, (record, _) -> record.id }) { index, (record, template) ->
            fun move(target: Int) {
                val to = target.coerceIn(templates.indices)
                if (to == index) return
                val ordered = templates.map { it.first.id }.toMutableList()
                ordered.add(to, ordered.removeAt(index))
                vm.execute { vm.planning.reorderTemplates(budget.id, ordered) }
            }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val category = state.ledger.categories.find { it.id == template.categoryId }
                    CategoryMark(template.icon ?: category?.icon ?: "more", category?.color ?: budget.color)
                    Spacer(Modifier.width(8.dp))
                    val displayName = template.name.ifBlank { suggestedTemplateName(template.note, category?.localizedName(), tr("Transaction template")) }
                    Column(Modifier.weight(1f)) {
                        Text(displayName,
                            style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(tr(template.type.label()), tr(if (record.shared) "Shared" else "Personal")).joinToString(" · "))
                    }
                    if (allowed) {
                        var menu by remember { mutableStateOf(false) }
                        Icon(Icons.Outlined.DragHandle, tr("Reorder template"), Modifier.padding(8.dp).size(24.dp)
                            .pointerInput(index, templates) {
                                var distance = 0f
                                detectDragGesturesAfterLongPress(onDragStart = { distance = 0f },
                                    onDragEnd = { move(index + (distance / 76.dp.toPx()).roundToInt()) }) { change, delta ->
                                    change.consume()
                                    distance += delta.y
                                }
                            })
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, tr("Template actions")) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text(tr("Edit")) }, { menu = false; editor = Triple(record.id, template, record.shared) })
                                DropdownMenuItem({ Text(tr("Duplicate")) }, {
                                    menu = false
                                    editor = Triple(id(), template.copy(order = templates.size), false)
                                })
                                DropdownMenuItem({ Text(tr(if (template.favorite) "Remove favorite" else "Mark as favorite")) }, {
                                    menu = false
                                    vm.execute { vm.planning.saveTemplate(budget.id, record.id, template.copy(name = displayName, favorite = !template.favorite), record.shared) }
                                })
                                if (index > 0) DropdownMenuItem({ Text(tr("Move up")) }, { menu = false; move(index - 1) })
                                if (index < templates.lastIndex) DropdownMenuItem({ Text(tr("Move down")) }, { menu = false; move(index + 1) })
                                DropdownMenuItem({ Text(tr("Delete")) }, { menu = false; remove = record })
                            }
                        }
                    }
                }
                template.amount?.let { AmountText(money(it.decimal(), template.currencyOr(budget.currency))) }
            }
        }
    }
    editor?.let { (id, item, shared) ->
        TemplateEditor(state, vm, id, item, shared, templates.size) { editor = null }
    }
    remove?.let { item ->
        Confirm("Delete template?", "Transactions created from it remain in your history.", { remove = null }, tr("Delete")) {
            vm.execute(finished = { remove = null }) { vm.planning.delete(budget.id, item.id) }
        }
    }
}

@Composable
internal fun TemplateEditor(
    state: LedgerState, vm: LedgerViewModel, id: String, existing: Template?, visible: Boolean = false,
    order: Int = state.templates().size, dismiss: () -> Unit
) {
    val budget = state.budget ?: return
    var type by remember { mutableStateOf(existing?.type ?: EntryType.EXPENSE) }
    val fallback = tr("Transaction template")
    val categoryFallback = state.ledger.categories.find { it.id == existing?.categoryId }?.localizedName()
    var name by remember {
        mutableStateOf(existing?.let {
            it.name.ifBlank { suggestedTemplateName(it.note, categoryFallback, fallback) }
        }.orEmpty())
    }
    var account by remember { mutableStateOf(existing?.accountId.orEmpty()) }
    var category by remember { mutableStateOf(existing?.categoryId.orEmpty()) }
    var currency by remember { mutableStateOf(existing?.currencyOr(budget.currency) ?: budget.currency) }
    var amount by remember { mutableStateOf(existing?.amount.orEmpty()) }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }
    var shared by remember { mutableStateOf(visible) }
    var favorite by remember { mutableStateOf(existing?.favorite ?: true) }
    var icon by remember { mutableStateOf(existing?.icon) }
    val accounts = state.ledger.accounts.filter { !it.archived }.associate { it.id to it.name }
    val categories = state.ledger.categories.filter { !it.archived && it.type == type }
    val writable = budget.role != Role.VIEWER
    EditDialog("Transaction template", dismiss, writable && name.trim().length in 1..80 && account in accounts && categories.any { it.id == category } &&
        (amount.isBlank() || parseCurrencyInput(amount)?.signum() == 1), {
        val item = Template(name, type, category, account, currency, amount.takeIf { it.isNotBlank() }, note,
            favorite, existing?.order ?: order, icon)
        vm.execute(finished = dismiss) { vm.planning.saveTemplate(budget.id, id, item, shared) }
    }) {
        Field(tr("Template name"), name, { name = it })
        Select("Type", type, listOf(EntryType.EXPENSE, EntryType.INCOME), { it.label() }, Modifier.fillMaxWidth()) {
            type = it
            category = ""
        }
        CategorySelect("Category", category, categories, Modifier.fillMaxWidth()) { category = it.orEmpty() }
        PlanSelect("Account", account, accounts) { account = it.orEmpty() }
        Select("Currency", currency, currencyCodes, { it }, Modifier.fillMaxWidth()) { currency = it }
        MonetaryTextField(tr("Optional amount"), amount, { amount = it }, Modifier.fillMaxWidth())
        Field(tr("Note (optional)"), note, { note = it }, singleLine = false)
        Select("Icon", icon, listOf(null) + categoryIcons, { it ?: "Category" }, Modifier.fillMaxWidth()) { icon = it }
        PlanToggle("Favorite", favorite) { favorite = it }
        if (budget.principal != null && budget.type == BudgetType.SHARED) PlanToggle("Share with budget members", shared) { shared = it }
    }
}

@Composable
internal fun PlanSelect(label: String, selected: String?, options: Map<String, String>, optional: Boolean = false,
                        fallback: String = "Choose an option", onSelect: (String?) -> Unit) {
    val keys: List<String?> = if (optional) listOf(null) + options.keys else options.keys.toList()
    Select(label, selected, keys, { options[it] ?: fallback }, Modifier.fillMaxWidth(), onSelect = onSelect)
}

@Composable
internal fun PlanToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, role = SemanticsRole.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, Modifier.padding(horizontal = 12.dp))
        Text(tr(label))
    }
}
