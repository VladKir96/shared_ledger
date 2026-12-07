package dev.sharedledger.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.sync.isShopping
import kotlinx.coroutines.flow.collectLatest

@Composable
internal fun ShoppingScreen(state: LedgerState, vm: LedgerViewModel, leave: () -> Unit) {
    val budget = state.budget ?: return
    val writable = budget.role != Role.VIEWER
    val plans = state.ledger.plans
    val lists = remember(plans) { plans.filter { it.kind == PlanKind.SHOPPING_LIST }.map { it to it.read<ShoppingList>() } }
    val pending by remember(vm) { vm.repository.dao.pendingFlow() }.collectAsStateWithLifecycle(emptyList())
    val changes = pending.filter { it.budgetId == budget.id && it.principal == budget.principal && it.isShopping() }
    var selected by rememberSaveable(budget.id) { mutableStateOf<String?>(null) }
    var archived by rememberSaveable(budget.id) { mutableStateOf(false) }
    var editingList by remember(budget.id) { mutableStateOf<Pair<String, ShoppingList?>?>(null) }
    var deletingList by remember(budget.id) { mutableStateOf<String?>(null) }
    BackHandler(selected != null) { selected = null }
    val current = lists.find { it.first.id == selected }
    if (current == null) {
        LazyColumn(Modifier.testTag("shopping-lists"), contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(leave) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("Back")) }
                    Text(tr("Shopping lists"), style = MaterialTheme.typography.headlineSmall)
                }
                if (writable) Button({ editingList = id() to null }) { Text(tr("New shopping list")) }
                PlanToggle("Archived shopping lists", archived) { archived = it }
                if (changes.isNotEmpty()) ShoppingSyncStatus(changes, vm)
            }
            itemsIndexed(lists.filter { it.second.archived == archived }, key = { _, row -> row.first.id }) { _, (record, list) ->
                val items = remember(plans, record.id) { shoppingItems(plans, record.id) }
                Panel {
                    SettingsLink(list.name, if (record.shared) "Shared" else "Personal", iconFor(list.icon)) { selected = record.id }
                    ShoppingProgress(items)
                }
            }
        }
    } else {
        val (record, list) = current
        key(record.id) {
            ShoppingChecklist(state, vm, record, list, changes, writable, { selected = null }, { editingList = record.id to list },
                { deletingList = record.id })
        }
    }
    editingList?.let { (key, old) ->
        val record = lists.find { it.first.id == key }?.first
        var name by remember(key) { mutableStateOf(old?.name.orEmpty()) }
        var icon by remember(key) { mutableStateOf(old?.icon ?: "basket") }
        var shared by remember(key) { mutableStateOf(record?.shared ?: false) }
        EditDialog(if (old == null) "New shopping list" else "Edit shopping list", { editingList = null },
            name.trim().length in 1..80, {
                vm.execute(finished = { editingList = null; selected = key }) {
                    vm.shopping.saveList(budget.id, key, ShoppingList(name, icon, old?.archived ?: false), shared)
                }
            }) {
            Field(tr("Name"), name, { name = it })
            Select("Icon", icon, categoryIcons, { it }, Modifier.fillMaxWidth()) { icon = it }
            if (record == null && budget.type == BudgetType.SHARED && budget.principal != null)
                PlanToggle("Share with budget members", shared) { shared = it }
        }
    }
    deletingList?.let { key ->
        Confirm("Delete shopping list?", "This removes the list and all its items.", { deletingList = null }, tr("Delete")) {
            vm.execute(finished = { deletingList = null; selected = null }) { vm.shopping.removeList(budget.id, key) }
        }
    }
}

@Composable
private fun ShoppingSyncStatus(changes: List<PendingChange>, vm: LedgerViewModel) {
    Text(tr(if (changes.any { it.remoteVersion != null || it.failure != null }) "Shopping changes need attention" else "Shopping changes waiting to sync"),
        style = MaterialTheme.typography.labelMedium)
    for (conflict in changes.filter { it.remoteVersion != null && it.remoteBody == null }) {
        TextButton({ vm.execute { vm.sync.resolve(conflict, false) } }) { Text(tr("Discard unavailable shopping change")) }
    }
}

@Composable
private fun ShoppingChecklist(state: LedgerState, vm: LedgerViewModel, record: PlanningRecord, list: ShoppingList,
                              changes: List<PendingChange>, writable: Boolean, back: () -> Unit, editList: () -> Unit, deleteList: () -> Unit) {
    val budget = requireNotNull(state.budget)
    val items = remember(state.ledger.plans, record.id) { shoppingItems(state.ledger.plans, record.id) }
    val open = writable && !list.archived
    val busy by vm.busy.collectAsStateWithLifecycle()
    var input by rememberSaveable(record.id) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Pair<PlanningRecord, ShoppingItem>?>(null) }
    var all by remember { mutableStateOf(false) }
    fun add() {
        if (!open || busy || input.isBlank()) return
        val submitted = input
        vm.execute(finished = { if (input == submitted) input = "" }) { vm.shopping.addProducts(budget.id, record.id, submitted) }
    }
    val listState = rememberLazyListState()
    val drag = remember(listState) { ShoppingDrag(listState) }
    val ordered = remember(items, drag.drop) { drag.order(items) }
    val latestItems by rememberUpdatedState(items)
    val haptics = LocalHapticFeedback.current
    val (edge, maxSpeed) = with(LocalDensity.current) { 64.dp.toPx() to 14.dp.toPx() }
    LaunchedEffect(drag.dragged != null, edge, maxSpeed) {
        if (drag.dragged != null) snapshotFlow { drag.speed(edge, maxSpeed) }.collectLatest { speed ->
            if (speed != 0f) while (drag.dragged != null) {
                withFrameNanos { }
                if (listState.scrollBy(speed) == 0f) break
                drag.updateTarget(latestItems)
            }
        }
    }
    val canDrag = open && !busy
    LaunchedEffect(canDrag) { if (!canDrag) drag.stop() }
    val gesture = if (canDrag) Modifier.pointerInput(drag, record.id) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!drag.isProduct(down.position.y, latestItems)) return@awaitEachGesture
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!drag.start(held.position.y, latestItems)) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                // The LazyColumn can scroll normally until long-press claims the pointer.
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == held.id } ?: break
                    if (change.isConsumed) break
                    if (change.changedToUp()) {
                        change.consume()
                        drag.stop()?.let { drop ->
                            vm.execute { vm.shopping.reorder(budget.id, record.id, drop.id, drop.target, drop.after, drop.checked) }
                        }
                        break
                    }
                    if (change.position != change.previousPosition) {
                        change.consume()
                        drag.track(change.position.y, latestItems)
                    }
                }
            } finally {
                drag.stop()
            }
        }
    } else Modifier
    Box(Modifier.fillMaxSize().clipToBounds()) {
        LazyColumn(Modifier.fillMaxSize().testTag("shopping-checklist").then(gesture), state = listState,
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("Back")) }
                    Text(list.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    if (writable) Box {
                        IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, tr("Shopping list actions")) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(tr("Edit shopping list")) }, { menu = false; editList() })
                            DropdownMenuItem({ Text(tr(if (list.archived) "Restore" else "Archive")) }, {
                                menu = false
                                vm.execute(finished = back) { vm.shopping.saveList(budget.id, record.id, list.copy(archived = !list.archived), record.shared) }
                            })
                            if (open && items.any { it.second.checked }) {
                                DropdownMenuItem({ Text(tr("Clear purchased items")) }, {
                                    menu = false
                                    vm.execute { vm.shopping.bulk(budget.id, record.id, ShoppingBulk.CLEAR_PURCHASED) }
                                })
                                DropdownMenuItem({ Text(tr("Uncheck all items")) }, {
                                    menu = false
                                    vm.execute { vm.shopping.bulk(budget.id, record.id, ShoppingBulk.UNCHECK) }
                                })
                            }
                            if (open && items.isNotEmpty()) DropdownMenuItem({ Text(tr("Delete all items")) }, { menu = false; all = true })
                            DropdownMenuItem({ Text(tr("Delete shopping list")) }, { menu = false; deleteList() })
                        }
                    }
                }
                ShoppingProgress(items)
                if (changes.isNotEmpty()) ShoppingSyncStatus(changes, vm)
            }
            if (open) item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it }, Modifier.weight(1f).testTag("shopping-quick-entry"),
                        label = { Text(tr("Product name")) }, minLines = 1, maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
                    Button(::add, enabled = !busy && input.isNotBlank()) { Text(tr("Add")) }
                }
            }
            itemsIndexed(ordered, key = { _, pair -> pair.first.id }) { _, row ->
                val hidden = drag.dragged?.first?.id == row.first.id
                val placement = if (hidden) Modifier else Modifier.animateItem()
                ShoppingProduct(row.second, open && !busy,
                    placement.graphicsLayer { alpha = if (hidden) 0f else 1f }.testTag("shopping-product-${row.first.id}"),
                    check = { checked -> vm.execute { vm.shopping.check(budget.id, row.first.id, checked) } },
                    edit = { edit = row },
                    move = { step -> vm.execute { vm.shopping.move(budget.id, row.first.id, step) } },
                    remove = { vm.execute { vm.shopping.removeItem(budget.id, row.first.id) } })
            }
        }
        drag.dragged?.let { (_, item) ->
            ShoppingProduct(item, writable = true,
                modifier = Modifier.offset { IntOffset(0, drag.top) }.padding(horizontal = 18.dp)
                    .clearAndSetSemantics { testTag = "shopping-dragged-product" },
                dragging = true, check = {}, edit = {}, move = {}, remove = {})
        }
    }
    edit?.let { (row, item) ->
        var name by remember(row.id) { mutableStateOf(item.name) }
        var qty by remember(row.id) { mutableStateOf(item.quantity) }
        var unit by remember(row.id) { mutableStateOf(item.unit) }
        var note by remember(row.id) { mutableStateOf(item.note) }
        EditDialog("Edit product", { edit = null }, name.trim().length in 1..80 && qty.length <= 40 && unit.length <= 40 && note.length <= 2000, {
            vm.execute(finished = { edit = null }) { vm.shopping.editItem(budget.id, row.id, name, qty, unit, note) }
        }) {
            Field(tr("Product name"), name, { name = it })
            Field(tr("Quantity"), qty, { qty = it })
            Field(tr("Unit"), unit, { unit = it })
            Field(tr("Note (optional)"), note, { note = it }, singleLine = false)
        }
    }
    if (all) Confirm("Delete all items?", "This removes every product from the list.", { all = false }, tr("Delete")) {
        vm.execute(finished = { all = false }) { vm.shopping.bulk(budget.id, record.id, ShoppingBulk.DELETE_ALL) }
    }
}

@Composable
private fun ShoppingProgress(items: List<Pair<PlanningRecord, ShoppingItem>>) {
    val checked = items.count { it.second.checked }
    Text(pluralStringResource(R.plurals.shopping_purchased, items.size, checked, items.size), style = MaterialTheme.typography.labelMedium)
    if (items.isNotEmpty()) FinancialProgressBar({ checked.toFloat() / items.size }, Modifier.fillMaxWidth().padding(vertical = 4.dp))
}

@Composable
private fun ShoppingProduct(item: ShoppingItem, writable: Boolean, modifier: Modifier, dragging: Boolean = false,
                            check: (Boolean) -> Unit, edit: () -> Unit, move: (Int) -> Unit, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(modifier, shape = MaterialTheme.shapes.medium,
        color = if (dragging) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        shadowElevation = if (dragging) 8.dp else 0.dp) {
        Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(item.checked, check, enabled = writable, modifier = Modifier.size(52.dp).semantics { contentDescription = item.name })
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(item.name, textDecoration = if (item.checked) TextDecoration.LineThrough else null)
                listOf(item.quantity, item.unit).filter(String::isNotBlank).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(" "), style = MaterialTheme.typography.bodySmall)
                }
                if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall)
            }
            if (writable) Box {
                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, tr("Product actions")) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(tr("Edit")) }, { menu = false; edit() })
                    DropdownMenuItem({ Text(tr("Move up")) }, { menu = false; move(-1) })
                    DropdownMenuItem({ Text(tr("Move down")) }, { menu = false; move(1) })
                    DropdownMenuItem({ Text(tr("Delete")) }, { menu = false; remove() })
                }
            }
        }
    }
}
