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
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PlanningUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun templatesPrefillWithoutSavingAndPlanningAndComparisonAreReachable() {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val budget = Budget(id(), "Household demo", "RSD")
        val account = Account(id(), budget.id, "Everyday cash", "RSD", opening = "51000")
        val category = Category(id(), budget.id, "Groceries demo", EntryType.EXPENSE, "basket", 0xFF397D63)
        val today = LocalDate.now()
        val first = today.withDayOfMonth(1)
        val previous = runBlocking {
            repo.initialize()
            val saved = repo.dao.preferences()
            repo.dao.put(budget)
            repo.dao.put(account)
            repo.dao.put(category)
            val draft = EntryDraft(EntryType.EXPENSE, BigDecimal(6500), first, account.id, category.id, "RSD", "Local market")
            repo.saveEntry(budget.id, draft)
            repo.saveEntry(budget.id, draft.copy(amount = BigDecimal(23750), note = "Local market ", date = first))
            repo.saveEntry(budget.id, draft.copy(amount = BigDecimal(14200), note = "Supermarket", date = first.minusMonths(1)))
            vm.planning.saveTemplate(budget.id, id(), Template("Saturday shop", EntryType.EXPENSE, category.id,
                account.id, "RSD", "1800"), shared = false)
            vm.planning.saveLimit(budget.id, id(), SpendingLimit(category.id, "36000", "RSD", LimitPeriod.MONTHLY, first.toString()))
            val goal = id()
            vm.planning.saveGoal(budget.id, goal, SavingsGoal("Coastal holiday", "1000", "EUR",
                targetDate = today.plusMonths(6).toString()), shared = false)
            vm.planning.saveContribution(budget.id, id(), goal, "400", "EUR", "1", today, "", null, null)
            vm.planning.savePayment(budget.id, id(), PlannedPayment("Internet bill", EntryType.EXPENSE, category.id, "RSD",
                "3990", today.toString(), accountId = account.id, reminderDays = 0, frequency = Frequency.MONTHLY), shared = false)
            repo.preferences { it.copy(activeBudget = budget.id, theme = ThemeMode.LIGHT, dynamicColor = false) }
            saved
        }
        try {
            ui.onNodeWithTag("home-list").performScrollToNode(hasTestTag("template-shortcut"))
            ui.onNodeWithTag("template-shortcut").performClick()
            ui.onNodeWithText("Saturday shop", substring = true).performClick()
            waitFor("Local market")
            ui.onNodeWithText("Local market").performClick()
            capture("template-note.png")
            assertEquals(3, runBlocking { repo.dao.entries(budget.id).size })
            ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            ui.onNodeWithText("Planning").performClick()
            ui.onNodeWithText("Spending limits").performClick()
            waitFor("Groceries demo")
            capture("spending-limits.png")
            ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithText("Savings goals").performClick()
            waitFor("Coastal holiday")
            capture("savings-goals.png")
            ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithText("Payment calendar").performClick()
            waitFor("Payment calendar")
            capture("payment-agenda.png")
            ui.onNodeWithText("Calendar", substring = false).performClick()
            capture("payment-calendar.png")

            ui.onNodeWithText("Analytics").performClick()
            ui.onNodeWithTag("analytics-list").performScrollToNode(hasTestTag("analytics-section-Period comparison"))
            ui.onNodeWithTag("analytics-section-Period comparison").performClick()
            waitFor("Cumulative spending")
            ui.onNodeWithTag("analytics-list").performScrollToNode(hasTestTag("period-comparison"))
            capture("expense-comparison.png")
        } finally {
            if (previous != null) runBlocking {
                repo.preferences { it.copy(activeBudget = previous.activeBudget, theme = previous.theme, dynamicColor = previous.dynamicColor) }
            }
        }
    }

    private fun waitFor(text: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("planningScreenshots") != "true") return
        ui.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(150, 3_000)
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        instrumentation.targetContext.cacheDir.resolve(name).outputStream().use {
            check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
