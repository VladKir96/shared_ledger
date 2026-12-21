package dev.sharedledger.domain

import dev.sharedledger.data.categoryNameKey

import dev.sharedledger.data.Account
import dev.sharedledger.data.BalanceAdjustment
import dev.sharedledger.data.Entry
import java.math.BigDecimal
import java.time.LocalDate

data class DirectionTotal(
    val amount: BigDecimal = BigDecimal.ZERO, val count: Int = 0, val pending: Int = 0, val approximate: Boolean = false
) {
    val hasAmount get() = count > pending
}

data class Totals(val incoming: DirectionTotal = DirectionTotal(), val outgoing: DirectionTotal = DirectionTotal()) {
    val income get() = incoming.amount
    val expenses get() = outgoing.amount
    val pending get() = incoming.pending + outgoing.pending
    val approximateIncome get() = incoming.approximate
    val approximateExpenses get() = outgoing.approximate
    val net: BigDecimal get() = income.subtract(expenses)
    val approximate get() = approximateIncome || approximateExpenses
}

fun totals(entries: List<Entry>, currency: String): Totals {
    val income = DirectionAccumulator()
    val expenses = DirectionAccumulator()
    entries.forEach { entry ->
        if (entry.deletedAt != null || !entry.type.isCashFlow) return@forEach
        (if (entry.type == EntryType.INCOME) income else expenses).add(entry, currency)
    }
    return Totals(income.summary(), expenses.summary())
}

private class DirectionAccumulator {
    private var amount = BigDecimal.ZERO
    private var count = 0
    private var pending = 0
    private var approximate = false

    fun add(entry: Entry, currency: String) {
        count++
        val value = entry.budgetAmount?.takeIf { entry.budgetCurrency == currency }?.decimal()
        if (value == null) pending++ else {
            amount += value
            approximate = approximate || entry.isBudgetApproximate()
        }
    }

    fun summary() = DirectionTotal(amount, count, pending, approximate)
}

data class TransactionGroup(
    val key: String, val entries: List<Entry>, val totals: Totals, val transfersByCurrency: Map<String, BigDecimal>
)

fun transactionGroups(entries: List<Entry>, currency: String, key: (Entry) -> String): List<TransactionGroup> =
    entries.asSequence().filter { it.deletedAt == null }.groupBy(key).map { (group, rows) ->
        val totals = totals(rows, currency)
        // Transfer-only groups can show what was sent, without counting either leg as budget activity.
        val transfers = if (totals.incoming.count == 0 && totals.outgoing.count == 0) {
            rows.filter { it.type == EntryType.TRANSFER }.groupingBy(Entry::currency).fold(BigDecimal.ZERO) { amount, entry -> amount + entry.amount.decimal() }
        } else emptyMap()
        TransactionGroup(group, rows, totals, transfers)
    }

data class Balance(val value: BigDecimal, val pending: Int)

fun accountBalance(account: Account, entries: List<Entry>, through: LocalDate? = null): Balance {
    var value = account.opening.decimal()
    var pending = 0
    entries.forEach { entry ->
        if (entry.deletedAt != null || through != null && entry.date > through.toString()) return@forEach
        val movement = accountMovement(account.id, entry) ?: return@forEach
        pending += movement.pending
        value += movement.value
    }
    return Balance(value, pending)
}

internal data class AdjustmentBalance(val value: BigDecimal, val dayEnd: BigDecimal, val pending: Int)

internal fun balanceForAdjustment(
    account: Account, entries: List<Entry>, adjustments: List<BalanceAdjustment>,
    date: LocalDate, effectiveAt: Long, excluding: String?
): AdjustmentBalance {
    // Date-only transactions use their booked day and precede timed corrections on that day.
    val baseline = accountBalance(account, entries, date)
    val day = date.toString()
    var value = baseline.value
    var dayEnd = value
    adjustments.forEach {
        if (it.accountId != account.id || it.deletedAt != null || it.id == excluding || it.date > day) return@forEach
        val delta = it.amount.decimal()
        dayEnd += delta
        if (it.date < day || it.effectiveAt <= effectiveAt) value += delta
    }
    return AdjustmentBalance(value, dayEnd, baseline.pending)
}

internal fun accountMovement(accountId: String, entry: Entry): Balance? {
    val value = when (accountId) {
        entry.accountId -> entry.accountAmount?.decimal()?.let { if (entry.type == EntryType.INCOME || entry.type == EntryType.BALANCE_ADJUSTMENT) it else it.negate() }
        entry.destinationId -> entry.destinationAmount?.decimal()
        else -> return null
    }
    return if (value == null) Balance(BigDecimal.ZERO, 1) else Balance(value, 0)
}

data class Filters(
    val category: String? = null, val account: String? = null, val payer: String? = null,
    val type: EntryType? = null, val currency: String? = null, val minimum: BigDecimal? = null,
    val maximum: BigDecimal? = null, val query: String = ""
)

fun filterEntries(entries: List<Entry>, span: DateSpan, filters: Filters, categories: Map<String, String>, budgetCurrency: String): List<Entry> {
    val lower = span.from?.toString()
    val upper = span.to?.toString()
    val query = filters.query.categoryNameKey()
    val matchingCategories = if (query.isEmpty()) emptySet() else
        categories.filterValues { it.categoryNameKey().contains(query) }.keys
    val matching = entries.filter { entry ->
        val amount = if (entry.type == EntryType.BALANCE_ADJUSTMENT && entry.currency == budgetCurrency)
            entry.amount.decimal().abs() else entry.budgetAmount?.takeIf { entry.budgetCurrency == budgetCurrency }?.decimal()
        entry.deletedAt == null && (lower == null || entry.date >= lower) && (upper == null || entry.date <= upper) &&
            (filters.category == null || filters.category == entry.categoryId) &&
            (filters.account == null || filters.account == entry.accountId || filters.account == entry.destinationId) &&
            (filters.payer == null || filters.payer == entry.payer) &&
            (filters.type == null || filters.type == entry.type) &&
            (filters.currency == null || filters.currency == entry.currency) &&
            (filters.minimum == null || amount != null && amount >= filters.minimum) &&
            (filters.maximum == null || amount != null && amount <= filters.maximum) &&
            (query.isEmpty() || entry.note.categoryNameKey().contains(query) ||
                entry.categoryId in matchingCategories)
    }
    return matching.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
}

fun spendingBy(entries: List<Entry>, currency: String, type: EntryType = EntryType.EXPENSE, key: (Entry) -> String?): Map<String?, BigDecimal> {
    val result = mutableMapOf<String?, BigDecimal>()
    entries.forEach { entry ->
        val amount = entry.budgetAmount?.takeIf { entry.budgetCurrency == currency && entry.type == type && entry.deletedAt == null }
            ?.decimal() ?: return@forEach
        result.merge(key(entry), amount, BigDecimal::add)
    }
    return result.toList().sortedByDescending { it.second }.toMap()
}

fun estimatedGroups(entries: List<Entry>, currency: String, type: EntryType, key: (Entry) -> String?): Set<String?> =
    entries.asSequence().filter {
        it.deletedAt == null && it.type == type && it.budgetCurrency == currency && it.isBudgetApproximate()
    }.map(key).toSet()
