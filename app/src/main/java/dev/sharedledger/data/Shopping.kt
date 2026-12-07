package dev.sharedledger.data

import androidx.room.withTransaction
import dev.sharedledger.domain.BudgetType
import dev.sharedledger.domain.id
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

internal const val SHOPPING_BASE = "shoppingBase"

@Serializable
internal data class ShoppingList(val name: String, val icon: String = "basket", val archived: Boolean = false)

@Serializable
internal data class ShoppingItem(
    val listId: String, val name: String, val quantity: String = "", val unit: String = "",
    val note: String = "", val checked: Boolean = false, val order: Long = 0
)

@Singleton
class Shopping @Inject constructor(private val repo: LedgerRepository) {
    private val dao get() = repo.dao

    internal suspend fun saveList(budgetId: String, key: String, value: ShoppingList, shared: Boolean) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val previous = dao.plan(key)?.also { require(it.visibleIn(budget) && it.kind == PlanKind.SHOPPING_LIST && it.deletedAt == null) }
        require(!shared || budget.type == BudgetType.SHARED && budget.principal != null)
        require(previous == null || previous.shared == shared)
        write(budget, key, PlanKind.SHOPPING_LIST, value.copy(name = value.name.cleanName()), shared, previous)
    }

    internal suspend fun addProducts(budgetId: String, listId: String, text: String) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val list = list(budget, listId)
        val names = text.lineSequence().map(String::trim).filter(String::isNotEmpty).map(String::cleanName).toList()
        val start = items(budget, listId).maxOfOrNull { it.second.order } ?: 0L
        names.forEachIndexed { index, name ->
            write(budget, id(), PlanKind.SHOPPING_ITEM, ShoppingItem(listId, name, order = start + index + 1), list.shared)
        }
    }

    internal suspend fun editItem(budgetId: String, key: String, name: String, quantity: String, unit: String, note: String) =
        change(budgetId, key) {
            require(quantity.length <= 40 && unit.length <= 40 && note.length <= 2000)
            it.copy(name = name.cleanName(), quantity = quantity.trim(), unit = unit.trim(), note = note.trim())
        }

    internal suspend fun check(budgetId: String, key: String, checked: Boolean) = change(budgetId, key) { it.copy(checked = checked) }

    internal suspend fun move(budgetId: String, key: String, delta: Int) = repo.db.withTransaction {
        require(delta == 1 || delta == -1)
        val budget = repo.writable(budgetId)
        val current = record(budget, key, PlanKind.SHOPPING_ITEM).read<ShoppingItem>()
        list(budget, current.listId)
        val siblings = items(budget, current.listId).filter { it.second.checked == current.checked }
        val index = siblings.indexOfFirst { it.first.id == key }
        val neighbor = siblings.getOrNull(index + delta)
        if (index >= 0 && neighbor != null) {
            persistOrder(budget, siblings, siblings.placeShoppingItem(key, neighbor.first.id, after = delta > 0))
        }
    }

    internal suspend fun reorder(budgetId: String, listId: String, key: String, target: String, after: Boolean,
                                 checked: Boolean) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        list(budget, listId)
        val siblings = items(budget, listId).filter { it.second.checked == checked }
        persistOrder(budget, siblings, siblings.placeShoppingItem(key, target, after))
    }

    private suspend fun persistOrder(budget: Budget, before: List<ShoppingRow>, after: List<ShoppingRow>) {
        if (before == after) return
        val slots = before.map { it.second.order }
        val distinct = slots.distinct().size == slots.size
        after.forEachIndexed { index, (row, value) ->
            val order = if (distinct) slots[index] else slots.first() + index
            if (value.order != order) write(budget, row.id, row.kind, value.copy(order = order), row.shared, row)
        }
    }

    internal suspend fun bulk(budgetId: String, listId: String, action: ShoppingBulk) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        list(budget, listId)
        for ((row, item) in items(budget, listId)) when (action) {
            ShoppingBulk.CLEAR_PURCHASED -> if (item.checked) delete(budget, row)
            ShoppingBulk.UNCHECK -> if (item.checked) write(budget, row.id, row.kind, item.copy(checked = false), row.shared, row)
            ShoppingBulk.DELETE_ALL -> delete(budget, row)
        }
    }

    internal suspend fun removeItem(budgetId: String, key: String) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val row = record(budget, key, PlanKind.SHOPPING_ITEM)
        list(budget, row.read<ShoppingItem>().listId)
        delete(budget, row)
    }

    internal suspend fun removeList(budgetId: String, key: String) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val list = record(budget, key, PlanKind.SHOPPING_LIST)
        items(budget, key).forEach { delete(budget, it.first) }
        delete(budget, list)
    }

    private suspend fun change(budgetId: String, key: String, update: (ShoppingItem) -> ShoppingItem) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val row = record(budget, key, PlanKind.SHOPPING_ITEM)
        val item = row.read<ShoppingItem>()
        list(budget, item.listId)
        val next = update(item)
        if (next != item) write(budget, key, row.kind, next, row.shared, row)
    }

    private suspend fun list(budget: Budget, id: String) =
        record(budget, id, PlanKind.SHOPPING_LIST).also { require(!it.read<ShoppingList>().archived) }

    private suspend fun record(budget: Budget, id: String, kind: String) =
        requireNotNull(dao.plan(id)?.takeIf { it.kind == kind && it.deletedAt == null && it.visibleIn(budget) }) {
            "This shopping list or item is unavailable."
        }

    private suspend fun items(budget: Budget, listId: String) = shoppingItems(dao.planning(budget.id).filter { it.visibleIn(budget) }, listId)

    private suspend fun delete(budget: Budget, row: PlanningRecord) {
        val now = System.currentTimeMillis()
        val pending = dao.pending("planning", row.id)
        if (pending?.remoteVersion != null && (pending.principal == null || pending.principal == budget.principal))
            dao.removePending("planning", row.id)
        repo.store(budget, row.copy(deletedAt = now, updatedAt = now))
    }

    private suspend inline fun <reified T> write(budget: Budget, key: String, kind: String, item: T, shared: Boolean,
                                                old: PlanningRecord? = null) {
        require(java.util.UUID.fromString(key).toString() == key)
        val now = System.currentTimeMillis()
        repo.store(budget, PlanningRecord(key, budget.id, kind, ledgerJson.encodeToString(item),
            old?.creator ?: budget.principal, shared, old?.createdAt ?: now, now),
            shoppingBase = old?.payload?.takeIf { kind == PlanKind.SHOPPING_ITEM })
    }
}

internal typealias ShoppingRow = Pair<PlanningRecord, ShoppingItem>

internal fun List<ShoppingRow>.placeShoppingItem(key: String, target: String, after: Boolean): List<ShoppingRow> {
    if (key == target) return this
    val moving = firstOrNull { it.first.id == key } ?: return this
    val remaining = filterNot { it.first.id == key }.toMutableList()
    val index = remaining.indexOfFirst { it.first.id == target && it.second.checked == moving.second.checked }
    if (index < 0) return this
    remaining.add(if (after) index + 1 else index, moving)
    return remaining
}

internal fun shoppingItems(plans: List<PlanningRecord>, parent: String): List<ShoppingRow> =
    plans.asSequence().filter { it.kind == PlanKind.SHOPPING_ITEM && it.deletedAt == null }.map { it to it.read<ShoppingItem>() }
        .filter { it.second.listId == parent }.sortedWith(compareBy({ it.second.checked }, { it.second.order }, { it.first.id })).toList()

internal enum class ShoppingBulk { CLEAR_PURCHASED, UNCHECK, DELETE_ALL }
