package dev.sharedledger.domain

import dev.sharedledger.data.Account
import dev.sharedledger.data.BalanceAdjustment
import dev.sharedledger.data.Entry
import dev.sharedledger.data.LimitPeriod
import dev.sharedledger.data.SpendingLimit
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class BalanceAdjustmentTest {
    private val day = LocalDate.of(2026, 1, 10)
    private val usd = Account("usd", "budget", "USD wallet", "USD", opening = "1258.50", createdAt = time(day.minusDays(1), 0))
    private val rsd = Account("rsd", "budget", "Cash", "RSD", opening = "25000", createdAt = usd.createdAt)
    private val expense = Entry("expense", "budget", usd.id, "food", EntryType.EXPENSE, "10.25", "USD", "USD", "RSD",
        day.toString(), accountAmount = "10.25", budgetAmount = "1100")
    private val incoming = Entry("transfer", "budget", rsd.id, null, EntryType.TRANSFER, "1100", "RSD", "RSD", "RSD",
        day.toString(), destinationId = usd.id, destinationCurrency = "USD", destinationAmount = "10.25", accountAmount = "1100")
    private val debit = adjustment("debit", "-18.5", day, 10)
    private val credit = adjustment("credit", "18.51", day, 18)

    @Test fun separatesTimedHistoricalBalanceFromClosingBalance() {
        val entries = listOf(expense, incoming, expense.copy(id = "future", date = day.plusDays(1).toString()))
        val corrections = listOf(credit, debit)
        val midday = balanceForAdjustment(usd, entries, corrections, day, time(day, 12), null)
        assertEquals("1240", midday.value.storage())
        assertEquals("1258.51", midday.dayEnd.storage())
        val editing = balanceForAdjustment(usd, entries, corrections, day, time(day, 12), debit.id)
        assertEquals("1258.5", editing.value.storage())
        assertEquals("1277.01", editing.dayEnd.storage())
        assertEquals(1, balanceForAdjustment(usd, listOf(expense.copy(accountAmount = null)), corrections,
            day, time(day, 12), null).pending)
    }

    @Test fun changesOnlySubsequentAccountHistoryAndExcludesCorrectionsFromCashFlow() {
        val movements = listOf(expense, incoming, debit.historyEntry(), credit.copy(deletedAt = 1).historyEntry())
        val period = Period(PeriodMode.MONTH, day)
        val history = accountHistory(period, listOf(usd, rsd), movements, ZoneOffset.UTC, day.plusDays(1))
        val usdHistory = history.getValue("USD")
        fun value(date: LocalDate) = usdHistory.series.single().values[
            usdHistory.buckets.indexOfFirst { !it.opening && it.through == date }].amount?.storage()

        assertEquals("1258.5", value(day.minusDays(1)))
        assertEquals("1240", value(day))
        assertEquals("1240", value(day.plusDays(1)))
        assertEquals("23900", accountBalance(rsd, movements).value.storage())
        assertEquals(totals(listOf(expense, incoming), "RSD"), totals(movements, "RSD"))
        assertEquals(mapOf("food" to "1100".decimal()), spendingBy(movements, "RSD") { it.categoryId })
        val limit = SpendingLimit("food", "2000", "RSD", LimitPeriod.MONTHLY, day.minusDays(1).toString())
        assertEquals(limit.usage(listOf(expense), day), limit.usage(movements, day))
        val ranges = listOf(DateSpan(day, day), DateSpan(day.minusDays(1), day.minusDays(1)))
        assertEquals(compareExpenses(ranges, listOf(expense), Filters(), emptyMap(), "RSD"),
            compareExpenses(ranges, movements, Filters(), emptyMap(), "RSD"))
        val filtered = filterEntries(movements, DateSpan(), Filters(type = EntryType.BALANCE_ADJUSTMENT), emptyMap(), "RSD")
        assertEquals(listOf(debit.id), filtered.map(Entry::id))
        assertTrue(transactionGroups(filtered, "RSD") { it.date }.single().transfersByCurrency.isEmpty())
    }

    private fun time(date: LocalDate, hour: Int) = date.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun adjustment(id: String, amount: String, date: LocalDate, hour: Int) =
        BalanceAdjustment(id, "budget", usd.id, usd.currency, amount, "1258.5", date.toString(), time(date, hour), "UTC")
}
