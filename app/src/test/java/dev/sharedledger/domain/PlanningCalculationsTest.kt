package dev.sharedledger.domain

import dev.sharedledger.data.Entry
import dev.sharedledger.data.LimitPeriod
import dev.sharedledger.data.PaymentOccurrence
import dev.sharedledger.data.PaymentStatus
import dev.sharedledger.data.PlannedPayment
import dev.sharedledger.data.SpendingLimit
import dev.sharedledger.push.crossedThresholds
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class PlanningCalculationsTest {
    private val jan = LocalDate.of(2025, 1, 1)

    private fun row(id: Int, day: LocalDate = jan.plusDays(id.toLong()), note: String = "", stored: String? = "1170") =
        Entry(id.toString(), "b", "cash", "groceries", EntryType.EXPENSE, "10", "EUR", "RSD", "RSD",
            day.toString(), budgetAmount = stored, note = note, payer = "owner")

    @Test fun suggestionsRankNormalizedNotesAndIgnoreOtherLedgersAndDeletedRows() {
        val rows = listOf(row(0, note = " Lidl  "), row(1, note = "Lidl"), row(2, note = " LIDL"),
            row(3, note = "Maxi"), row(4, note = "Idea"), row(5, note = "MAXI "),
            row(6, note = "abc"), row(7, note = "   "),
            row(8, note = "abc").copy(deletedAt = 1),
            row(9, note = "abc").copy(budgetId = "another"),
            row(10, note = "abc").copy(categoryId = "other"),
            row(11, note = "abc").copy(type = EntryType.INCOME))
        fun suggestions(entries: List<Entry>) = noteSuggestions(entries, "b", "groceries", EntryType.EXPENSE)
        assertEquals(listOf("LIDL", "MAXI", "abc"), suggestions(rows))
        val changed = rows.map {
            when (it.id) {
                "5" -> it.copy(deletedAt = 1)
                "4" -> it.copy(note = "abc ")
                else -> it
            }
        }
        assertEquals(listOf("LIDL", "abc", "Maxi"), suggestions(changed))
    }

    @Test fun limitsHaveCalendarBoundariesPreserveHistoricalAmountsAndTrackPending() {
        val limit = SpendingLimit("groceries", "4000", "RSD", LimitPeriod.MONTHLY, "2025-01-15", thresholds = setOf(80, 90, 100))
        val day = jan.plusMonths(1).plusDays(6)
        val rows = listOf(row(1, day, stored = "3500"), row(2, day, stored = null).copy(payer = "another-member"),
            row(3, day, stored = "2400").copy(payer = "another-member"),
            row(4, day).copy(type = EntryType.INCOME), row(5, day).copy(deletedAt = 1),
            row(6, day.plusDays(1)), row(7))
        val use = requireNotNull(limit.usage(rows, day))
        assertEquals(DateSpan(day.withDayOfMonth(1), day.withDayOfMonth(28)), use.window)
        assertEquals("5900", use.total.amount.storage())
        assertEquals(1, use.total.pending)
        assertEquals("-1900", use.remaining.storage())
        assertEquals(DateSpan(day.minusDays(4), day.plusDays(2)), limit.copy(period = LimitPeriod.WEEKLY).window(day))
        assertEquals(DateSpan(jan.plusDays(14), LocalDate.of(2025, 12, 31)), limit.copy(period = LimitPeriod.YEARLY).window(day))
        assertNull(limit.copy(repeats = false).window(day))
        val ended = limit.copy(period = LimitPeriod.CUSTOM, end = "2025-02-15")
        assertEquals(LocalDate.of(2025, 2, 15), ended.window(day)?.to)
        assertNull(ended.window(day.plusDays(10)))
        assertTrue(limitsOverlap(limit, limit.copy(start = "2025-02-01")))
        assertFalse(limitsOverlap(limit.copy(end = "2025-01-31"), limit.copy(start = "2025-02-01")))
        val crossed = crossedThresholds(use.cap, use.total.amount, limit.thresholds) { false }
        assertEquals(listOf(100, 90, 80), crossed)
        assertTrue(crossedThresholds(use.cap, use.total.amount, limit.thresholds) { it in crossed }.isEmpty())
    }

    @Test fun recurrenceClipsMonthsWithoutDriftingAndKeepsTerminalStatuses() {
        val start = LocalDate.of(2024, 1, 31)
        val payment = PlannedPayment("Rent", EntryType.EXPENSE, "groceries", "EUR", "250", start.toString(),
            frequency = Frequency.MONTHLY, end = "2024-05-30")
        assertEquals(listOf("2024-02-29", "2024-03-31", "2024-04-30"),
            payment.occurrenceDates(start.plusDays(1), start.plusMonths(4)).map(LocalDate::toString))
        assertEquals(listOf(start), payment.copy(frequency = null).occurrenceDates(start, start.plusYears(1)))
        assertEquals(PaymentStatus.OVERDUE, paymentStatus(start, start.plusDays(1), null))
        assertEquals(PaymentStatus.SKIPPED, paymentStatus(start, start.plusDays(1), PaymentOccurrence("p", start.toString(), PaymentStatus.SKIPPED)))
    }

    @Test fun comparisonAlignsElapsedDaysFiltersEntriesAndUsesRecordedConversions() {
        val today = LocalDate.of(2025, 3, 5)
        val (primary, base) = automaticComparison(Period(anchor = today), today, false)
        assertEquals(DateSpan(today.withDayOfMonth(1), today), primary)
        assertEquals(DateSpan(LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 5)), base)
        assertEquals(LocalDate.of(2025, 2, 28), automaticComparison(Period(anchor = today), today, true)[1].to)
        val rows = listOf(row(1, today, stored = "1234.5"), row(2, base.from!!, stored = "1000"),
            row(3, today).copy(accountId = "card"), row(4, today).copy(payer = "otherMember"),
            row(5, today).copy(type = EntryType.TRANSFER), row(6, today).copy(deletedAt = 1))
        val data = compareExpenses(listOf(primary, base), rows, Filters(account = "cash", payer = "owner"), emptyMap(), "RSD")
        assertEquals(listOf("1234.5", "1000"), data.periods.map { it.total.amount.storage() })
        assertEquals("23.45", percent(data.periods[0].total.amount - data.periods[1].total.amount, data.periods[1].total.amount)?.storage())
        assertNull(percent(data.periods[0].total.amount, BigDecimal.ZERO))
        assertEquals("0", data.periods[0].cumulative.first().amount?.storage())
        assertEquals("1234.5", data.periods[0].cumulative.last().amount?.storage())
        assertEquals(listOf("1234.5", "1000"), data.categories["groceries"]?.map { it.amount.storage() })
    }

    @Test fun comparisonBucketsLongHistoriesWithExactTotals() {
        val range = DateSpan(jan.minusYears(5), jan.plusDays(1))
        val entries = List(10_000) { row(it, jan, stored = "0.1") }
        val result = compareExpenses(listOf(range, range), entries, Filters(), emptyMap(), "RSD")
        assertTrue(result.periods.all { it.cumulative.size <= 120 })
        assertEquals("1000", result.periods.first().cumulative.last().amount?.storage())
    }
}
