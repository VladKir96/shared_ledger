package dev.sharedledger.domain

import dev.sharedledger.data.GoalAllocation
import dev.sharedledger.data.RateQuote
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

internal fun allocationDay(): LocalDate = LocalDate.now(ZoneOffset.UTC)

internal data class AllocationCapacity(val balance: Balance, val allocated: BigDecimal, val editing: BigDecimal) {
    val allocatedElsewhere get() = allocated - editing
    val available get() = (balance.value - allocatedElsewhere).max(BigDecimal.ZERO)
    val shortfall get() = (allocated - balance.value.max(BigDecimal.ZERO)).max(BigDecimal.ZERO)

    fun allows(amount: BigDecimal): Boolean =
        amount.signum() > 0 && (amount <= editing || balance.pending == 0 && amount <= available)
}

internal fun allocationCapacity(
    balance: Balance, accountId: String, allocations: List<Pair<String, GoalAllocation>>,
    hidden: Map<String, String>, editingId: String?
): AllocationCapacity {
    val forAccount = allocations.filter { it.second.accountId == accountId }
    val total = forAccount.fold(hidden[accountId]?.decimal() ?: BigDecimal.ZERO) { sum, (_, item) ->
        sum + item.amount.decimal()
    }
    val editing = forAccount.firstOrNull { it.first == editingId }?.second?.amount?.decimal() ?: BigDecimal.ZERO
    return AllocationCapacity(balance, total, editing)
}

internal fun allocationProgress(allocations: List<GoalAllocation>, currency: String, quotes: Map<String, RateQuote>): DirectionTotal =
    allocations.fold(DirectionTotal()) { total, item ->
        val foreign = item.currency != currency
        val native = item.amount.decimal()
        val amount = if (foreign) quotes[item.currency]?.let { native * it.value.decimal() } else native
        total.copy(amount = total.amount + (amount ?: BigDecimal.ZERO), count = total.count + 1,
            pending = total.pending + if (amount == null) 1 else 0,
            approximate = total.approximate || (foreign && amount != null))
    }
