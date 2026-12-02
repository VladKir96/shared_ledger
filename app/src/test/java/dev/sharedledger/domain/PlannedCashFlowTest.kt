package dev.sharedledger.domain

import dev.sharedledger.data.PaymentStatus
import dev.sharedledger.data.RateQuote
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PlannedCashFlowTest {
    private val day = LocalDate.of(2026, 11, 12)

    @Test fun emptyAndSameCurrencySummariesHaveExactTotals() {
        val empty = plannedCashFlow(emptyList(), "RSD", emptyMap())
        assertEquals("0", empty.totals.net.storage())
        assertTrue(empty.byCurrency.isEmpty())

        val items = listOf(
            payment(EntryType.INCOME, "700", status = PaymentStatus.COMPLETED),
            payment(EntryType.EXPENSE, "700", status = PaymentStatus.OVERDUE),
            payment(EntryType.EXPENSE, "90", "USD", status = PaymentStatus.SKIPPED),
            payment(EntryType.INCOME, "25", "USD", status = PaymentStatus.CANCELLED)
        )
        val sameCurrency = plannedCashFlow(items, "RSD", emptyMap())
        assertEquals(setOf("RSD"), sameCurrency.byCurrency.keys)
        assertEquals("0", sameCurrency.totals.net.storage())
        assertFalse(sameCurrency.totals.approximate)
        assertEquals(0, sameCurrency.totals.pending)
        assertEquals(listOf(1, 1, 1), with(sameCurrency) { listOf(completed, remaining, overdue) })
    }

    @Test fun consolidatesWithOccurrenceDateRatesAndKeepsOriginalTotals() {
        val next = day.plusDays(1)
        val items = listOf(
            payment(EntryType.EXPENSE, "22.40", "USD"),
            payment(EntryType.EXPENSE, "700"),
            payment(EntryType.INCOME, "40", "USD", status = PaymentStatus.COMPLETED).copy(day = next),
            payment(EntryType.INCOME, "5", "EUR"),
            payment(EntryType.EXPENSE, "0.60", "USD")
        )
        val quotes = mapOf(day to mapOf("USD" to quote("107.92"), "EUR" to quote("117.2")),
            next to mapOf("USD" to quote("110", next)))
        val summary = plannedCashFlow(items, "RSD", quotes)
        assertEquals("4986", summary.totals.income.storage())
        assertEquals("3182.16", summary.totals.expenses.storage())
        assertEquals("1803.84", summary.totals.net.storage())
        assertTrue(summary.totals.approximateIncome)
        assertTrue(summary.totals.approximateExpenses)
        assertEquals(listOf("EUR", "RSD", "USD"), summary.byCurrency.keys.toList())
        assertEquals("23", summary.byCurrency.getValue("USD").expenses.storage())
        assertEquals("17", summary.byCurrency.getValue("USD").net.storage())
        assertEquals("−3,117.41", "−" + moneyNumber(
            plannedCashFlow(items.take(2), "RSD", quotes).totals.net.abs(), "RSD", java.util.Locale.US))
    }

    @Test fun keepsKnownSubtotalsAndDistinguishesMissingQuotesFromZero() {
        val summary = plannedCashFlow(listOf(
            payment(EntryType.INCOME, "30", "GBP"),
            payment(EntryType.EXPENSE, "700"),
            payment(EntryType.EXPENSE, "5", "USD"),
            payment(EntryType.EXPENSE, "80", "CHF", status = PaymentStatus.OVERDUE)
        ), "RSD", mapOf(day to mapOf("USD" to quote("107.92"))))
        assertEquals(2, summary.totals.pending)
        assertFalse(summary.totals.incoming.hasAmount)
        assertTrue(summary.totals.outgoing.hasAmount)
        assertTrue(summary.totals.approximateExpenses)
        assertEquals("1239.6", summary.totals.expenses.storage())
        assertEquals("30", summary.byCurrency.getValue("GBP").income.storage())
        assertEquals("80", summary.byCurrency.getValue("CHF").expenses.storage())
        assertEquals(4, summary.remaining)
        assertEquals(1, summary.overdue)
    }

    @Test fun netMatchesTheDisplayedIncomeAndExpensesAtBudgetPrecision() {
        val summary = plannedCashFlow(listOf(
            payment(EntryType.INCOME, "0.06", "USD"),
            payment(EntryType.EXPENSE, "0.14", "USD")
        ), "RSD", mapOf(day to mapOf("USD" to quote("0.1"))))
        assertEquals("0.01", summary.totals.income.storage())
        assertEquals("0.01", summary.totals.expenses.storage())
        assertEquals("0", summary.totals.net.storage())
        assertTrue(summary.totals.approximate)
    }

    private fun payment(type: EntryType, amount: String, currency: String = "RSD",
                        status: PaymentStatus = PaymentStatus.UPCOMING) =
        CashFlowOccurrence(day, type, currency, amount.decimal(), status)

    private fun quote(value: String, date: LocalDate = day) = RateQuote(value, date.toString(), "Fixture")
}
