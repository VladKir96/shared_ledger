package dev.sharedledger.domain

import dev.sharedledger.data.*
import java.math.BigDecimal
import java.math.MathContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

internal fun SpendingLimit.window(day: LocalDate): DateSpan? {
    val first = LocalDate.parse(start)
    val last = end?.let(LocalDate::parse)
    if (day < first || last != null && day > last) return null
    val anchor = if (repeats) day else first
    val calendar = when (period) {
        LimitPeriod.WEEKLY -> anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { DateSpan(it, it.plusDays(6)) }
        LimitPeriod.MONTHLY -> YearMonth.from(anchor).let { DateSpan(it.atDay(1), it.atEndOfMonth()) }
        LimitPeriod.YEARLY -> DateSpan(anchor.withDayOfYear(1), anchor.withMonth(12).withDayOfMonth(31))
        LimitPeriod.CUSTOM -> DateSpan(first, last)
    }
    val through = minOf(calendar.to ?: return null, last ?: LocalDate.MAX)
    return if (day > through) null else DateSpan(maxOf(first, requireNotNull(calendar.from)), through)
}

internal fun SpendingLimit.effectiveEnd(): LocalDate =
    if (repeats && period != LimitPeriod.CUSTOM) end?.let(LocalDate::parse) ?: LocalDate.MAX
    else window(LocalDate.parse(start))?.to ?: LocalDate.parse(start)

internal fun limitsOverlap(a: SpendingLimit, b: SpendingLimit): Boolean =
    !a.archived && !b.archived && a.categoryId == b.categoryId && a.period == b.period &&
        LocalDate.parse(a.start) <= b.effectiveEnd() && LocalDate.parse(b.start) <= a.effectiveEnd()

internal data class LimitUsage(val window: DateSpan, val total: DirectionTotal, val cap: BigDecimal, val daysLeft: Long) {
    val remaining get() = cap - total.amount
    val percentage get() = percent(total.amount, cap)
}

internal fun SpendingLimit.usage(entries: List<Entry>, today: LocalDate): LimitUsage? {
    val span = window(today) ?: return null
    val actual = totals(entries.filter {
        it.categoryId == categoryId && LocalDate.parse(it.date) in span && it.date <= today.toString()
    }, currency).outgoing
    return LimitUsage(span, actual, amount.decimal(), ChronoUnit.DAYS.between(today, span.to))
}

internal fun percent(amount: BigDecimal, base: BigDecimal): BigDecimal? =
    base.takeIf { it.signum() > 0 }?.let { amount.divide(it, MathContext.DECIMAL64).movePointRight(2) }

internal fun PlannedPayment.occurrenceDates(from: LocalDate, through: LocalDate): List<LocalDate> =
    occurrenceSequence(from, through).toList()

internal fun PlannedPayment.occurrenceSequence(from: LocalDate, through: LocalDate = LocalDate.MAX): Sequence<LocalDate> {
    if (retired || deletedFrom?.let { from >= LocalDate.parse(it) } == true) return emptySequence()
    val first = LocalDate.parse(start)
    val last = minOf(through, end?.let(LocalDate::parse) ?: through,
        deletedFrom?.let { LocalDate.parse(it).minusDays(1) } ?: through)
    if (from > last || first > last) return emptySequence()
    val frequency = frequency ?: return sequenceOf(first).filter { it in from..last }
    fun date(index: Long) = occurrence(first, frequency, interval.toLong(), index)
    var low = 0L
    var high = maxOf(0L, ChronoUnit.DAYS.between(first, from))
    while (low < high) {
        val middle = (low + high) / 2
        if (date(middle) < from) low = middle + 1 else high = middle
    }
    return generateSequence(low) { it + 1 }.map(::date).takeWhile { it <= last }
}

internal fun paymentStatus(day: LocalDate, today: LocalDate, stored: PaymentOccurrence?): PaymentStatus = stored?.status ?: when {
    day < today -> PaymentStatus.OVERDUE
    day == today -> PaymentStatus.DUE
    else -> PaymentStatus.UPCOMING
}

internal data class ComparedPeriod(val span: DateSpan, val total: DirectionTotal, val cumulative: List<HistoryValue>) {
    val days: Long get() = ChronoUnit.DAYS.between(span.from, span.to) + 1
    val perDay: BigDecimal get() = total.amount.divide(BigDecimal.valueOf(days), MathContext.DECIMAL64)
}

internal data class ExpenseComparison(val periods: List<ComparedPeriod>, val categories: Map<String?, List<DirectionTotal>>)

internal fun comparisonStep(ranges: List<DateSpan>): Long = ranges.maxOfOrNull {
    (ChronoUnit.DAYS.between(it.from, it.to) + 120) / 120
} ?: 1

internal fun automaticComparison(period: Period, today: LocalDate, full: Boolean): List<DateSpan> {
    val current = period.span
    val previous = period.shift(-1).span
    val first = current.from ?: return emptyList()
    val last = current.to ?: return emptyList()
    val previousStart = previous.from ?: return emptyList()
    val previousEnd = previous.to ?: return emptyList()
    if (first > today) return emptyList()
    val currentEnd = minOf(today, last)
    val matchedEnd = if (!full && today < last)
        minOf(previousEnd, previousStart.plusDays(ChronoUnit.DAYS.between(first, currentEnd))) else previousEnd
    return listOf(DateSpan(first, currentEnd), DateSpan(previousStart, matchedEnd))
}

internal fun compareExpenses(
    ranges: List<DateSpan>, entries: List<Entry>, filters: Filters, names: Map<String, String>, currency: String
): ExpenseComparison {
    val categoryTotals = linkedMapOf<String?, MutableList<DirectionTotal>>()
    val step = comparisonStep(ranges)
    val periods = ranges.mapIndexed { index, span ->
        val filtered = filterEntries(entries, span, filters.copy(type = EntryType.EXPENSE), names, currency)
        val first = requireNotNull(span.from)
        val last = requireNotNull(span.to)
        val days = ChronoUnit.DAYS.between(first, last) + 1
        val grouped = filtered.groupBy { ChronoUnit.DAYS.between(first, LocalDate.parse(it.date)) / step }
        val expense = totals(filtered, currency).outgoing
        for ((category, rows) in filtered.groupBy(Entry::categoryId)) {
            categoryTotals.getOrPut(category) { MutableList(ranges.size) { DirectionTotal() } }[index] = totals(rows, currency).outgoing
        }
        var amount = BigDecimal.ZERO
        var known = 0
        var pending = 0
        var approximate = false
        val points = (0L..(days - 1) / step).map { bucket ->
            val next = totals(grouped[bucket].orEmpty(), currency).outgoing
            amount += next.amount
            known += next.count - next.pending
            pending += next.pending
            approximate = approximate || next.approximate
            HistoryValue(amount.takeIf { pending == 0 || known > 0 }, pending, approximate)
        }
        ComparedPeriod(span, expense, points)
    }
    return ExpenseComparison(periods, categoryTotals)
}
