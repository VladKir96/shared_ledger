package dev.sharedledger.domain

import dev.sharedledger.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PaymentAndAccountsTest {
    private val today = LocalDate.of(2026, 12, 14)

    @Test fun paymentCopyKeepsScheduleSettingsAndClearsHistoryRestrictions() {
        val source = PlannedPayment("Electricity", EntryType.EXPENSE, "bill", "RSD", "2500", "2026-11-20",
            "card", "2026-12-03", Frequency.MONTHLY, 2, "former", note = "Reference",
            reminder = PaymentReminder(true, listOf(0, 7), "07:15", "Europe/Belgrade", ReminderRecipients.SELECTED,
                setOf("present", "former"), onlyUser = "old creator"),
            deletedFrom = "2026-12-01", retired = true)
        val copy = source.duplicateFrom(LocalDate.parse(source.start), today, setOf("present"))
        assertTrue(copy.reviewDate)
        assertTrue(copy.reviewMembers)
        assertEquals(today.toString(), copy.payment.start)
        assertEquals(source.end, copy.payment.end)
        assertEquals(source.frequency, copy.payment.frequency)
        assertEquals(source.interval, copy.payment.interval)
        assertEquals(source.accountId, copy.payment.accountId)
        assertEquals(source.currency, copy.payment.currency)
        assertEquals(source.amount, copy.payment.amount)
        assertEquals(source.note, copy.payment.note)
        assertEquals(source.reminder!!.copy(members = setOf("present"), onlyUser = null), copy.payment.reminder)
        assertNull(copy.payment.assignee)
        assertNull(copy.payment.deletedFrom)
        assertFalse(copy.payment.retired)
        assertEquals("2026-11-20", source.start)
        val future = today.plusDays(3)
        assertEquals(future.toString(), source.duplicateFrom(future, today, setOf("present")).payment.start)
        assertFalse(source.copy(frequency = null).duplicateFrom(today, today, setOf("present")).reviewDate)
    }

    @Test fun entryDefaultsResolveEachFieldIndependentlyAndDiscardUnavailableAccounts() {
        val budget = Budget("family", "Family", "RSD")
        val card = Account("card", budget.id, "Bakai", "USD")
        val cash = Account("cash", budget.id, "Cash", "RSD")
        val salary = Account("salary", budget.id, "Salary", "RUB")
        val archived = Account("archived", budget.id, "Closed", "EUR", archived = true)
        val foreign = Account("foreign", "elsewhere", "Other", "EUR")
        val accounts = listOf(card, cash, salary, archived, foreign)
        val prefs = BudgetSettings(TransactionDefault(card.id, "RSD"), TransactionDefault(salary.id, "RUB"))
        fun starting(type: EntryType, fields: TransactionDefault = prefs.transaction(type), template: Template? = null,
                     widget: TransactionDefault = TransactionDefault(), existing: Entry? = null) =
            transactionStartingValues(accounts, budget, type, fields, cash.id, existing, template, widget.accountId, widget.currency)
        assertEquals(prefs.expense, starting(EntryType.EXPENSE))
        assertEquals(prefs.income, starting(EntryType.INCOME))
        assertEquals(TransactionDefault(cash.id, "RSD"), starting(EntryType.EXPENSE, TransactionDefault(archived.id, "unsupported")))
        assertEquals(TransactionDefault(cash.id, "EUR"), starting(EntryType.EXPENSE, TransactionDefault(foreign.id, "EUR")))
        val template = Template("Rent", EntryType.EXPENSE, "rent", cash.id, "CHF")
        assertEquals(TransactionDefault(cash.id, "CHF"), starting(EntryType.EXPENSE, template = template,
            widget = TransactionDefault(salary.id, "EUR")))
        assertEquals(TransactionDefault(card.id, "CHF"), starting(EntryType.EXPENSE, template = template.copy(accountId = "")))
        assertEquals(TransactionDefault(salary.id, "EUR"), starting(EntryType.EXPENSE,
            widget = TransactionDefault(salary.id, "EUR")))
        val existing = Entry("entry", budget.id, archived.id, "rent", EntryType.EXPENSE, "2500", "USD", "EUR", "RSD", today.toString())
        assertEquals(TransactionDefault(archived.id, "USD"), starting(EntryType.EXPENSE, existing = existing))
        assertEquals(TransactionDefault(cash.id), starting(EntryType.TRANSFER, fields = prefs.expense))
    }

    @Test fun savingsUseTheNewestReferencePathAndKeepUnknownAndNegativeAmountsSeparate() {
        val budget = "household"
        val usd = Account("usd", budget, "Bank", "USD", opening = "2500")
        val eur = Account("eur", budget, "EUR cash", "EUR", opening = "300")
        val loan = Account("loan", budget, "Loan", "EUR", opening = "-150")
        val missing = Account("gbp", budget, "GBP", "GBP", opening = "15")
        val zero = Account("zero", budget, "Zero", "CHF")
        val closed = eur.copy(id = "archived", archived = true)
        val accounts = listOf(usd, eur, loan, missing, zero, closed, usd)
        val day = today.toString()
        val transfer = Entry("transfer", budget, usd.id, null, EntryType.TRANSFER, "100", "USD", "USD", "EUR", day,
            accountAmount = "100", destinationId = eur.id, destinationCurrency = "EUR", destinationAmount = "90")
        val adjustment = Entry("adjustment", budget, eur.id, null, EntryType.BALANCE_ADJUSTMENT, "10", "EUR", "EUR", "EUR", day,
            accountAmount = "10")
        val pendingExpense = Entry("pending", budget, usd.id, "bills", EntryType.EXPENSE, "50", "RSD", "USD", "EUR", day)
        val entries = listOf(transfer, adjustment, pendingExpense)
        val balances = accounts.associate { it.id to accountBalance(it, entries, today) }
        val old = today.minusDays(1).toString()
        val references = listOf(
            Rate("USD", "EUR", old, old, "0.8", "Frankfurter"),
            Rate("USD", "RSD", day, day, "108", "Frankfurter"),
            Rate("EUR", "RSD", day, day, "120", "Frankfurter"),
            Rate("GBP", "EUR", day, day, "8", "Manual")
        )
        val rates = savingsQuotes("EUR", setOf("USD", "GBP", "CHF", "EUR"), references)
        assertEquals(0, "0.9".decimal().compareTo(rates.getValue("USD").value.decimal()))
        val result = totalSavings(accounts, balances, "EUR", rates)
        assertEquals("2410", result.total.forCurrency("EUR").storage())
        assertEquals("-150", result.negative.storage())
        assertFalse(result.approximateNegative)
        assertTrue(result.approximate)
        assertTrue(result.partialBalance)
        assertEquals(listOf("GBP"), result.missing)
        assertEquals("2160", result.equivalents.getValue(usd.id).forCurrency("EUR").storage())
        assertEquals(setOf("EUR", "USD"), result.distribution.keys)
        assertTrue(result.distribution.values.all { it.signum() > 0 })
        assertEquals("2500", usd.opening)
        assertEquals("100", transfer.amount)
    }

    @Test fun sameCurrencyBalanceIncludesLargeValuesExactly() {
        val account = Account("a", "b", "Balance", "EUR")
        val amount = "1234567890123456.78".decimal()
        val total = totalSavings(listOf(account), mapOf(account.id to Balance(amount, 0)), "EUR", emptyMap())
        assertEquals(amount, total.total)
        assertFalse(total.approximate)
        assertEquals("1", total.distribution.getValue("EUR").storage())
    }
}
