package dev.sharedledger

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sharedledger.data.Account
import dev.sharedledger.data.Budget
import dev.sharedledger.data.SavingsGoal
import dev.sharedledger.domain.ThemeMode
import dev.sharedledger.domain.id
import dev.sharedledger.presentation.LedgerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavingsAllocationUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun editsVirtualFundsThroughTheGoalWithoutChangingAccounts() {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val budget = Budget(id(), "Allocation UI test", "USD")
        val wallet = Account(id(), budget.id, "Virtual allocation wallet", "USD", opening = "1000")
        val goal = id()
        val previous = runBlocking {
            repo.initialize()
            val saved = repo.dao.preferences()
            repo.dao.put(budget)
            repo.saveAccount(wallet)
            vm.planning.saveGoal(budget.id, goal, SavingsGoal("Summer trip", "800", "USD"), false)
            repo.preferences { it.copy(activeBudget = budget.id, theme = ThemeMode.LIGHT, dynamicColor = false) }
            saved
        }
        try {
            ui.waitUntil(10_000) { vm.state.value.budget?.id == budget.id }
            ui.onNodeWithTag("tab-planning").performClick()
            ui.onNodeWithText("Savings goals").performClick()
            ui.onNodeWithText("Goal details").performClick()
            ui.onNodeWithText("Allocate funds").performClick()
            ui.onNode(hasText("Source account") and hasClickAction()).performClick()
            ui.onNodeWithText("Virtual allocation wallet · USD").performClick()
            ui.onNodeWithText("Available to allocate · 1,000.00 USD").assertExists()
            ui.onNodeWithTag("goal-allocation-amount-calculator").assertExists()
            ui.onNodeWithTag("goal-allocation-amount").performTextReplacement("1001")
            ui.onNodeWithText("Save").assertIsNotEnabled()
            ui.onNodeWithTag("goal-allocation-amount").performTextReplacement("400")
            ui.onNodeWithText("Save").performClick()
            waitFor("Allocated · 400.00 USD")

            ui.onNodeWithText("Edit allocation").performClick()
            ui.onNodeWithText("Available to allocate · 1,000.00 USD").assertExists()
            ui.onNodeWithTag("goal-allocation-amount").performTextReplacement("550")
            ui.onNodeWithText("Save").performClick()
            waitFor("Allocated · 550.00 USD")
            ui.onNode(hasText("Remove") and hasAnyAncestor(isDialog())).performClick()
            ui.onNodeWithText("Remove allocation?").assertExists()
            ui.onNodeWithText("Remove").performClick()
            waitFor("Allocated · 0.00 USD")

            ui.onNodeWithText("Close").performClick()
            ui.onNodeWithTag("tab-settings").performClick()
            ui.onNodeWithText("Accounts").performClick()
            ui.onNodeWithText(wallet.name, substring = true).assertExists()
            ui.onNodeWithText("Allocated", substring = true).assertDoesNotExist()
            assertEquals("1000", runBlocking { repo.dao.account(wallet.id)?.opening })
            assertEquals(emptyList<Any>(), runBlocking { repo.dao.entries(budget.id) })
        } finally {
            runBlocking {
                if (previous != null) repo.preferences { it.copy(activeBudget = previous.activeBudget,
                    theme = previous.theme, dynamicColor = previous.dynamicColor) }
                repo.purgeBudget(budget.id)
            }
        }
    }

    private fun waitFor(label: String) = ui.waitUntil(10_000) {
        ui.onAllNodes(hasText(label) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
    }
}
