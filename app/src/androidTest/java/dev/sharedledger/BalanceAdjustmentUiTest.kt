package dev.sharedledger

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sharedledger.data.Account
import dev.sharedledger.data.Budget
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.Filters
import dev.sharedledger.domain.Period
import dev.sharedledger.domain.id
import dev.sharedledger.presentation.LedgerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class BalanceAdjustmentUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun adjustsThroughAccountDetailsAndShowsTheCorrectionInFilteredHistory() {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val budget = Budget(id(), "Adjustment UI fixture", "RSD")
        val account = Account(id(), budget.id, "Bakai test wallet", "USD", opening = "1258.5")
        val previous = runBlocking {
            repo.initialize()
            val active = repo.dao.preferences()?.activeBudget
            repo.dao.put(budget)
            repo.dao.put(account)
            repo.preferences { it.copy(activeBudget = budget.id) }
            active
        }
        val filters = vm.filters.value
        val period = vm.period.value
        try {
            vm.filters.value = Filters()
            vm.period.value = Period(anchor = LocalDate.now())
            ui.waitUntil(10_000) { vm.state.value.budget?.id == budget.id }
            ui.onNodeWithTag("tab-settings").performClick()
            ui.onNodeWithText("Accounts").performClick()
            ui.onNodeWithContentDescription("Account actions").performClick()
            ui.onNodeWithText("Adjust balance").performClick()
            ui.onNodeWithText("Save").assertIsNotEnabled()
            ui.onNodeWithTag("actual-balance-calculator").assertExists()
            ui.onNodeWithText("Cancel").performClick()
            ui.onNodeWithText(account.name).performClick()
            ui.onNodeWithText("Adjust balance").performClick()

            ui.onNodeWithTag("actual-balance").performTextReplacement("1240.00")
            ui.onNodeWithText("Adjustment · −18.50 USD").assertExists()
            ui.onNodeWithText("Save").performClick()
            ui.waitUntil(10_000) { vm.state.value.ledger.adjustments.size == 1 }
            assertEquals("-18.5", vm.state.value.ledger.adjustments.single().amount)
            assertEquals("1258.5", vm.state.value.ledger.accounts.single().opening)

            ui.onNodeWithTag("tab-history").performClick()
            ui.onNodeWithText("Filters").performClick()
            ui.onNodeWithTag("history-list").performScrollToNode(hasText("All types"))
            ui.onNodeWithText("All types").performClick()
            ui.onNodeWithText("Balance adjustment").performClick()
            ui.waitUntil(10_000) {
                vm.state.value.filters.type == EntryType.BALANCE_ADJUSTMENT && vm.state.value.historyEntries.size == 1
            }
            ui.onNodeWithTag("history-list").performScrollToNode(hasText("Filters"))
            ui.onNodeWithText("Filters").performClick()
            val group = "history-group-${vm.state.value.ledger.adjustments.single().date}"
            ui.onNodeWithTag("history-list").performScrollToNode(hasTestTag(group))
            ui.onNode(hasTestTag(group) and hasStateDescription("Collapsed")).performClick()
            val amount = hasText("−18.50 USD") and hasClickAction()
            ui.onNodeWithTag("history-list").performScrollToNode(amount)
            ui.onNode(amount).performClick()
            ui.onNodeWithText("Edit").assertExists()
            ui.onNodeWithText("Delete").assertExists()
        } finally {
            vm.filters.value = filters
            vm.period.value = period
            runBlocking { repo.preferences { it.copy(activeBudget = previous) } }
        }
    }
}
