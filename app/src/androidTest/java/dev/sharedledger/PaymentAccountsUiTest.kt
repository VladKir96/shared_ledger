package dev.sharedledger

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.presentation.LedgerViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PaymentAccountsUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun calendarShowsMixedStatusesAndDuplicatesAClosedRecurringPaymentIndependently() = fixture { vm, budget ->
        val dao = vm.repository.dao
        val today = LocalDate.now()
        val past = today.minusDays(1)
        val wallet = Account(id(), budget.id, "Household cash", "RSD")
        val expenses = Category(id(), budget.id, "Household bills", EntryType.EXPENSE, "bill", 0xFF397D63)
        val income = Category(id(), budget.id, "Household income", EntryType.INCOME, "wallet", 0xFF557FA1)
        val paid = id()
        val recorded = id()
        val skipped = id()
        val received = id()
        val cancelled = id()
        val config = PaymentReminder(true, listOf(0, 3), "08:25", "Europe/Belgrade")
        val original = PlannedPayment("Electricity", EntryType.EXPENSE, expenses.id, "RSD", "2500",
            past.toString(), wallet.id, today.plusMonths(3).toString(), Frequency.MONTHLY, note = "December meter reading",
            reminder = config)
        val paidOccurrence = occurrenceId(paid, past)
        fun plan(key: String, name: String, day: LocalDate = today, category: Category = expenses) = PlanningRecord(
            key, budget.id, PlanKind.PAYMENT,
            ledgerJson.encodeToString(PlannedPayment(name, category.type, category.id, "RSD", "800", day.toString(), wallet.id)),
            null, false)
        fun terminal(plan: String, status: PaymentStatus, date: LocalDate = today, entry: String? = null) = PlanningRecord(
            occurrenceId(plan, date), budget.id, PlanKind.OCCURRENCE,
            ledgerJson.encodeToString(PaymentOccurrence(plan, date.toString(), status, entry)), null, false)

        runBlocking {
            dao.put(wallet)
            dao.put(expenses)
            dao.put(income)
            dao.put(Entry(recorded, budget.id, wallet.id, expenses.id, EntryType.EXPENSE, "2500", "RSD", "RSD",
                "RSD", past.toString(), accountAmount = "2500", budgetAmount = "2500"))
            vm.planning.savePayment(budget.id, paid, original, false)
            dao.put(terminal(paid, PaymentStatus.COMPLETED, past, recorded))
            dao.put(plan(skipped, "Gym membership"))
            dao.put(plan(received, "Expected reimbursement", category = income))
            dao.put(plan(cancelled, "Cancelled transfer"))
            dao.put(plan(id(), "Internet service"))
            dao.put(plan(id(), "Overdue utility", past))
            dao.put(plan(id(), "Upcoming insurance", today.plusDays(1)))
            dao.put(terminal(skipped, PaymentStatus.SKIPPED))
            dao.put(terminal(received, PaymentStatus.COMPLETED))
            dao.put(terminal(cancelled, PaymentStatus.CANCELLED))
        }
        ui.waitUntil(10_000) { vm.state.value.ledger.plans.size == 11 }
        ui.onNodeWithTag("tab-planning").performClick()
        ui.onNodeWithText("Payment calendar").performClick()
        val agenda = ui.onNodeWithTag("payment-agenda")
        val skippedCard = hasTestTag("payment-card-$skipped-$today")
        agenda.performScrollToNode(skippedCard)
        ui.onNode(hasText("Skipped") and hasAnyAncestor(skippedCard)).assertExists()
        capture("payment-status-agenda.png")
        agenda.performScrollToNode(hasText("Calendar") and hasClickAction())
        ui.onNode(hasText("Calendar") and hasClickAction()).performClick()
        val dayTag = "payment-day-$today"
        agenda.performScrollToNode(hasTestTag(dayTag))
        ui.onNodeWithTag(dayTag).assert(hasContentDescription("Skipped (1)", substring = true))
        ui.onNodeWithTag(dayTag).assert(hasContentDescription("Received (1)", substring = true))
        ui.onNodeWithTag(dayTag).assert(hasContentDescription("Due today (1)", substring = true))
        ui.onNodeWithTag(dayTag).assert(hasContentDescription("Cancelled (1)", substring = true)).performClick()
        capture("payment-status-calendar.png")
        agenda.performScrollToNode(hasText("Agenda") and hasClickAction())
        ui.onNode(hasText("Agenda") and hasClickAction()).performClick()

        fun duplicateSkipped() {
            agenda.performScrollToNode(skippedCard)
            ui.onNode(hasContentDescription("Payment actions") and hasAnyAncestor(skippedCard)).performClick()
            ui.onNodeWithText("Duplicate").performClick()
            ui.onNodeWithText("Duplicate payment").assertExists()
        }
        duplicateSkipped()
        ui.onNodeWithText("Cancel").performClick()
        assertEquals(11, runBlocking { dao.planning(budget.id).size })

        if (today.month != past.month) {
            agenda.performScrollToNode(hasContentDescription("Previous period"))
            ui.onNodeWithContentDescription("Previous period").performClick()
        }
        val paidCard = hasTestTag("payment-card-$paid-$past")
        agenda.performScrollToNode(paidCard)
        ui.onNode(hasText("Paid") and hasAnyAncestor(paidCard)).assertExists()
        capture("payment-status-history.png")
        ui.onNode(hasText("Payment details") and hasAnyAncestor(paidCard)).performClick()
        ui.onNodeWithText("View linked transaction").assertExists()
        ui.onNodeWithText("Duplicate").performClick()
        ui.onNodeWithText("Duplicate payment").assertExists()
        ui.onNode(hasText("Electricity") and hasSetTextAction()).assertExists()
        capture("payment-duplicate.png")
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNodeWithText("I reviewed the new payment date").performScrollTo().performClick()
        ui.onNodeWithText("Save").assertIsEnabled().performClick()

        ui.waitUntil(10_000) { vm.state.value.ledger.plans.size == 12 }
        val records = runBlocking { dao.planning(budget.id) }
        val copy = records.single { it.kind == PlanKind.PAYMENT && it.id != paid && it.read<PlannedPayment>().name == original.name }
        val copyPayment = copy.read<PlannedPayment>()
        assertEquals(today.toString(), copyPayment.start)
        assertEquals(original.amount, copyPayment.amount)
        assertEquals(original.currency, copyPayment.currency)
        assertEquals(original.frequency, copyPayment.frequency)
        assertEquals(original.end, copyPayment.end)
        assertEquals(original.note, copyPayment.note)
        assertEquals(records.single { it.id == paid }.read<PlannedPayment>().reminders(), copyPayment.reminders())
        assertNull(runBlocking { dao.plan(occurrenceId(copy.id, today)) })
        assertEquals(recorded, runBlocking { dao.plan(paidOccurrence)?.read<PaymentOccurrence>()?.entryId })
        assertEquals(listOf(recorded), runBlocking { dao.entries(budget.id).map { it.id } })
    }

    @Test fun settingsDefaultsAreIndependentAndAccountsRevalueFromCachedRates() = fixture { vm, budget ->
        val dao = vm.repository.dao
        val card = Account(id(), budget.id, "Bakai bank", "USD", opening = "2500")
        val rubles = Account(id(), budget.id, "Salary account", "RUB", opening = "-100")
        val cash = Account(id(), budget.id, "Dinar cash", "RSD", opening = "1000")
        val day = LocalDate.now().toString()
        val source = "Accounts UI fixture"
        runBlocking {
            listOf(card, rubles, cash).forEach { dao.put(it) }
            dao.put(Rate("USD", "EUR", day, day, "0.9", source))
            dao.put(Rate("RSD", "EUR", day, day, "0.0085", source))
            dao.put(Rate("RUB", "EUR", day, day, "0.01", source))
            val goal = id()
            vm.planning.saveGoal(budget.id, goal, SavingsGoal("Cash reserve", "5000", "USD"), false)
            vm.planning.saveAllocation(budget.id, id(), goal, card.id, "800")
        }
        try {
            ui.waitUntil(10_000) { vm.state.value.ledger.accounts.size == 3 }
            ui.onNodeWithTag("tab-settings").performClick()
            ui.onNodeWithText("Transaction defaults").performClick()
            choose("Default expense account", "Bakai bank · USD")
            choose("Default income account", "Salary account · RUB")
            choose("Default income currency", "RUB")
            capture("transaction-defaults.png")
            assertEquals(TransactionDefault(card.id, null), vm.budgetPreferences.get(null, budget.id).expense)
            assertEquals(TransactionDefault(rubles.id, "RUB"), vm.budgetPreferences.get(null, budget.id).income)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assertEquals(TransactionDefault(rubles.id, "RUB"), BudgetPreferences(context).get(null, budget.id).income)
            assertEquals(TransactionDefault(), vm.budgetPreferences.get("another user", budget.id).income)
            assertEquals(TransactionDefault(), vm.budgetPreferences.get(null, "another budget").income)

            ui.onNodeWithTag("tab-home").performClick()
            ui.onNodeWithTag("add-expense").performClick()
            ui.onNodeWithText("Transaction amount in RSD").assertExists()
            ui.onNodeWithText("Bakai bank · USD").assertExists()
            ui.onNodeWithText("Account debit in USD").assertExists()
            pressBack()
            ui.onNodeWithTag("add-income").performClick()
            ui.onNodeWithText("Transaction amount in RUB").assertExists()
            ui.onNodeWithText("Salary account · RUB").assertExists()
            pressBack()
            ui.onNodeWithTag("tab-settings").performClick()
            if (ui.onAllNodesWithTag("transaction-defaults").fetchSemanticsNodes().isNotEmpty()) pressBack()
            ui.onNodeWithText("Accounts").performClick()
            choose("Display currency", "EUR")
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("total-savings-amount") and hasText("≈ 2,257.50 EUR")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("Negative balances · ≈ -1.00 EUR").assertExists()
            ui.onNodeWithText("2,500.00 USD").assertExists()
            ui.onNodeWithText("≈ 2,250.00 EUR").assertExists()
            assertEquals("EUR", BudgetPreferences(context).get(null, budget.id).savingsCurrency)
            assertEquals("RSD", runBlocking { dao.budget(budget.id)?.currency })
            assertTrue(runBlocking { dao.entries(budget.id).isEmpty() })
            capture("total-savings.png")
        } finally {
            runBlocking { vm.repository.db.openHelper.writableDatabase.execSQL("DELETE FROM rates WHERE source = ?", arrayOf(source)) }
        }
    }

    private fun fixture(test: (LedgerViewModel, Budget) -> Unit) {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val budget = Budget(id(), "Payment and account fixtures", "RSD")
        val previous = runBlocking {
            repo.initialize()
            val previous = repo.dao.preferences()
            repo.dao.put(budget)
            repo.preferences { it.copy(activeBudget = budget.id, dynamicColor = false,
                theme = if (InstrumentationRegistry.getArguments().getString("paymentTheme") == "dark") ThemeMode.DARK else ThemeMode.LIGHT) }
            previous
        }
        try {
            ui.waitUntil(10_000) { vm.state.value.budget?.id == budget.id }
            test(vm, budget)
        } finally {
            runBlocking {
                if (previous != null) repo.preferences { previous }
                repo.purgeBudget(budget.id)
            }
        }
    }

    private fun choose(label: String, value: String) {
        ui.onNode(hasText(label) and hasClickAction()).performClick()
        ui.onNode(hasText(value) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
    }

    private fun pressBack() { ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("paymentScreenshots") != "true") return
        ui.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(250, 3_000)
        android.os.SystemClock.sleep(250)
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        instrumentation.targetContext.cacheDir.resolve(name).outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
