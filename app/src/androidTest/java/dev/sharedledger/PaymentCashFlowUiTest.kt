package dev.sharedledger

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.presentation.LedgerViewModel
import dev.sharedledger.presentation.title
import dev.sharedledger.sync.Session
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PaymentCashFlowUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun summaryUsesBudgetPeriodAndPaymentFiltersAndUpdatesWhenQuotesArrive() {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val user = id()
        val partner = id()
        val budget = Budget(id(), "Cash flow test budget", "RSD", BudgetType.SHARED, principal = user, owner = user)
        val empty = Budget(id(), "Empty test budget", "EUR")
        val cash = Account(id(), budget.id, "Cash flow wallet", "RSD")
        val income = Category(id(), budget.id, "Cash flow salary", EntryType.INCOME, "wallet", 1)
        val expense = Category(id(), budget.id, "Cash flow bills", EntryType.EXPENSE, "bill", 1)
        val today = LocalDate.now()
        val first = today.minusMonths(1).withDayOfMonth(1)
        val future = today.plusMonths(3).withDayOfMonth(1)
        val salary = id()
        val subscription = id()
        val utilities = id()
        val skipped = id()
        val rateSource = "Payment cash flow UI fixture"
        fun plan(id: String, name: String, category: Category, currency: String, amount: String, member: String,
                 day: LocalDate, repeats: Boolean = false) = PlanningRecord(id, budget.id, PlanKind.PAYMENT,
            ledgerJson.encodeToString(PlannedPayment(name, category.type, category.id, currency, amount, day.toString(),
                frequency = if (repeats) Frequency.MONTHLY else null, end = if (repeats) first.plusDays(20).toString() else null,
                assignee = member)), user, shared = true)
        fun occurrence(payment: String, day: LocalDate, status: PaymentStatus, entry: String? = null) =
            PlanningRecord(occurrenceId(payment, day), budget.id, PlanKind.OCCURRENCE,
                ledgerJson.encodeToString(PaymentOccurrence(payment, day.toString(), status, entry)), user, shared = true)
        val existingPrincipal = repo.principal.value
        val existingSession = vm.auth.session.value
        val previous = runBlocking {
            repo.initialize()
            val saved = repo.dao.preferences()
            vm.auth.session.value = Session(user, "fixture-access", "fixture-refresh", Long.MAX_VALUE)
            repo.principal.value = user
            repo.dao.put(budget)
            repo.dao.put(empty)
            repo.dao.put(cash)
            repo.dao.put(income)
            repo.dao.put(expense)
            repo.dao.put(Member(budget.id, user, "Owner fixture", Role.OWNER))
            repo.dao.put(Member(budget.id, partner, "Partner fixture", Role.EDITOR))

            val actual = Entry(id(), budget.id, cash.id, income.id, EntryType.INCOME, "125", "RSD", "RSD", "RSD",
                first.toString(), accountAmount = "125", budgetAmount = "125")
            repo.dao.put(actual)
            repo.dao.put(plan(salary, "Salary plan", income, "RSD", "4000", user, first, repeats = true))
            repo.dao.put(occurrence(salary, first, PaymentStatus.COMPLETED, actual.id))
            repo.dao.put(plan(subscription, "Subscription plan", expense, "USD", "22.40", partner, first.plusDays(1)))
            repo.dao.put(plan(utilities, "Utilities plan", expense, "RSD", "700", user, first.plusDays(2)))
            repo.dao.put(plan(skipped, "Skipped deposit", income, "GBP", "10", partner, first.plusDays(3)))
            repo.dao.put(occurrence(skipped, first.plusDays(3), PaymentStatus.SKIPPED))
            repo.dao.put(Rate("USD", "RSD", first.plusDays(1).toString(), first.plusDays(1).toString(), "99", rateSource))
            repo.dao.put(Rate("RSD", "USD", today.toString(), today.toString(), "0.02", rateSource))
            repo.dao.put(Rate("USD", "RSD", today.toString(), today.toString(), "107.92", rateSource))
            repo.preferences { it.copy(activeBudget = budget.id, theme = ThemeMode.LIGHT, dynamicColor = false) }
            saved
        }
        try {
            ui.waitUntil(10_000) { vm.state.value.budget?.id == budget.id && vm.state.value.ledger.plans.size == 6 }
            ui.onNodeWithTag("tab-planning").performClick()
            ui.onNodeWithText("Payment calendar").performClick()
            verifySummary("0.00 RSD", completed = 0, remaining = 0, overdue = 0)
            ui.onNodeWithTag("payment-currency-breakdown").assertDoesNotExist()
            val previousPeriod = hasContentDescription("Previous period")
            ui.onNodeWithTag("payment-agenda").performScrollToNode(previousPeriod)
            ui.onNode(previousPeriod).performClick()
            ui.onNodeWithText(Period(anchor = first).title()).assertExists()
            assertEquals(budget.id, vm.state.value.budget?.id)
            verifySummary("≈ 882.59 RSD", completed = 1, remaining = 2, overdue = 2)
            summaryText("4,000.00 RSD").assertExists()
            summaryText("≈ 3,117.41 RSD").assertExists()
            ui.onNodeWithTag("payment-currency-table").assertDoesNotExist()
            ui.onNodeWithTag("payment-currency-breakdown").performClick()
            val table = hasAnyAncestor(hasTestTag("payment-currency-table"))
            ui.onNode(hasText("22.40") and table).assertExists()
            ui.onNode(hasText("700.00") and table).assertExists()
            ui.onNode(hasText("GBP") and table).assertDoesNotExist()
            ui.onNodeWithTag("payment-currency-breakdown").performClick()

            select("All members", "Partner fixture")
            verifySummary("≈ −2,417.41 RSD", completed = 0, remaining = 1, overdue = 1)
            select("All types", "Income")
            verifySummary("0.00 RSD", completed = 0, remaining = 0, overdue = 0)
            ui.onNodeWithTag("payment-currency-breakdown").assertDoesNotExist()
            select("Income", "All types")
            select("Partner fixture", "All members")
            select("All", "Paid / Received")
            verifySummary("4,000.00 RSD", completed = 1, remaining = 0, overdue = 0)
            ui.onNodeWithTag("payment-currency-breakdown").assertDoesNotExist()
            select("Paid / Received", "All")

            val missingDay = first.plusDays(4).toString()
            runBlocking { repo.dao.put(plan(id(), "Travel plan", expense, "CHF", "5", partner, LocalDate.parse(missingDay))) }
            verifySummary("≈ 882.59 RSD", completed = 1, remaining = 3, overdue = 3)
            val incomplete = "Exchange rate unavailable for 5.00 CHF (Expenses)."
            summaryText(incomplete).assertExists()
            ui.onNode(hasText("Expected expenses · Partial total") and hasText("≈ 3,117.41 RSD")).assertExists()
            runBlocking { repo.dao.put(Rate("CHF", "RSD", today.toString(), today.toString(), "120", rateSource)) }
            verifySummary("≈ 282.59 RSD", completed = 1, remaining = 3, overdue = 3)
            summaryText(incomplete).assertDoesNotExist()

            runBlocking {
                repo.dao.put(plan(id(), "First dinar payment", expense, "RSD", "700", user, future))
                repo.dao.put(plan(id(), "Second dinar payment", expense, "RSD", "700", user, future.plusDays(19)))
                repo.dao.put(plan(id(), "First dollar payment", expense, "USD", "22.40", partner, future.plusDays(3)))
                repo.dao.put(plan(id(), "Second dollar payment", expense, "USD", "24.00", partner, future.plusDays(25)))
            }
            val nextPeriod = hasContentDescription("Next period")
            repeat(4) {
                ui.onNodeWithTag("payment-agenda").performScrollToNode(nextPeriod)
                ui.onNode(nextPeriod).performClick()
            }
            ui.onNodeWithText(Period(anchor = future).title()).assertExists()
            verifySummary("≈ −6,407.49 RSD", completed = 0, remaining = 4, overdue = 0)
            ui.onNodeWithTag("payment-currency-breakdown").performClick()
            ui.onNode(hasText("46.40") and table).assertExists()
            ui.onNode(hasText("1,400.00") and table).assertExists()
            assertEquals("125", runBlocking { repo.dao.entries(budget.id).single().amount })

            runBlocking { repo.preferences { it.copy(activeBudget = empty.id) } }
            ui.waitUntil(10_000) { vm.state.value.budget?.id == empty.id }
            verifySummary("0.00 EUR", completed = 0, remaining = 0, overdue = 0)
            ui.onNodeWithTag("payment-currency-breakdown").assertDoesNotExist()
        } finally {
            vm.auth.session.value = existingSession
            repo.principal.value = existingPrincipal
            runBlocking {
                if (previous != null) {
                    repo.preferences { it.copy(activeBudget = previous.activeBudget, theme = previous.theme, dynamicColor = previous.dynamicColor) }
                }
                repo.db.openHelper.writableDatabase.execSQL("DELETE FROM rates WHERE source = ?", arrayOf(rateSource))
                repo.purgeBudget(budget.id)
                repo.purgeBudget(empty.id)
            }
        }
    }

    private fun summaryText(value: String) = ui.onNode(hasText(value) and hasAnyAncestor(hasTestTag("planned-cash-flow")))

    private fun verifySummary(net: String, completed: Int, remaining: Int, overdue: Int) {
        ui.onNodeWithTag("payment-agenda").performScrollToNode(hasTestTag("planned-cash-flow"))
        try {
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasText("Expected net cash flow", substring = true) and hasText(net)).fetchSemanticsNodes().isNotEmpty() &&
                    ui.onAllNodes(hasTestTag("payment-count-remaining") and hasText(remaining.toString())).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Expected $net and $remaining remaining\n" + ui.onNodeWithTag("payment-agenda").printToString(), e)
        }
        ui.onNodeWithTag("payment-count-completed").assert(hasText(completed.toString()))
        ui.onNodeWithTag("payment-count-remaining").assert(hasText(remaining.toString()))
        ui.onNodeWithTag("payment-count-overdue").assert(hasText(overdue.toString()))
    }

    private fun select(current: String, option: String) {
        val selector = hasText(current) and hasClickAction()
        ui.onNodeWithTag("payment-agenda").performScrollToNode(selector)
        ui.onNode(selector).performSemanticsAction(SemanticsActions.OnClick) { it() }
        val choice = hasText(option) and hasClickAction() and hasAnyAncestor(isDialog())
        ui.onNode(choice).performSemanticsAction(SemanticsActions.OnClick) { it() }
        ui.onNode(hasText(option) and hasClickAction() and hasAnyAncestor(hasTestTag("payment-agenda"))).assertExists()
    }
}
