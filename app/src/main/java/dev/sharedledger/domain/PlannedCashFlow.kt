package dev.sharedledger.domain

import dev.sharedledger.data.PaymentStatus
import dev.sharedledger.data.RateQuote
import java.math.BigDecimal
import java.time.LocalDate

internal data class CashFlowOccurrence(
    val day: LocalDate, val type: EntryType, val currency: String, val amount: BigDecimal, val status: PaymentStatus
) {
    val included: Boolean get() = status != PaymentStatus.SKIPPED && status != PaymentStatus.CANCELLED
}

internal data class PlannedCashFlow(
    val totals: Totals, val byCurrency: Map<String, Totals>, val completed: Int, val remaining: Int, val overdue: Int
)

internal fun plannedCashFlow(
    occurrences: List<CashFlowOccurrence>, base: String, quotes: Map<LocalDate, Map<String, RateQuote?>>
): PlannedCashFlow {
    var budget = Totals()
    val original = sortedMapOf<String, Totals>()
    var completed = 0
    var remaining = 0
    var overdue = 0
    for (item in occurrences) {
        if (!item.included) continue
        if (item.status == PaymentStatus.COMPLETED) completed++ else remaining++
        if (item.status == PaymentStatus.OVERDUE) overdue++

        original[item.currency] = (original[item.currency] ?: Totals()).add(item.type, item.amount, false)
        val foreign = item.currency != base
        val converted = if (foreign) quotes[item.day]?.get(item.currency)?.let { item.amount * it.value.decimal() } else item.amount
        budget = budget.add(item.type, converted, foreign)
    }
    // Round each consolidated total once at the budget's precision so the displayed net equals their difference.
    return PlannedCashFlow(Totals(
        budget.incoming.copy(amount = budget.income.forCurrency(base)),
        budget.outgoing.copy(amount = budget.expenses.forCurrency(base))
    ), original, completed, remaining, overdue)
}

private fun Totals.add(type: EntryType, value: BigDecimal?, estimate: Boolean): Totals {
    val income = type == EntryType.INCOME
    val direction = if (income) incoming else outgoing
    val updated = direction.copy(
        amount = direction.amount + (value ?: BigDecimal.ZERO),
        count = direction.count + 1,
        pending = direction.pending + if (value == null) 1 else 0,
        approximate = direction.approximate || (estimate && value != null)
    )
    return if (income) copy(incoming = updated) else copy(outgoing = updated)
}
