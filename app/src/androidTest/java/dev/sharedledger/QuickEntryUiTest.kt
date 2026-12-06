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
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class QuickEntryUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun transactionDetailsAnalyticsAndShoppingUseTheNewLayouts() {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val budget = Budget(id(), "Weekend household", "RSD")
        val wallet = Account(id(), budget.id, "Everyday cash", "RSD", opening = "60000")
        val card = Account(id(), budget.id, "Bakai bank Visa", "USD", opening = "500")
        val food = Category(id(), budget.id, "Groceries", EntryType.EXPENSE, "basket", 0xFF397D63)
        val cinema = Category(id(), budget.id, "Entertainment and cultural events", EntryType.EXPENSE, "film", 0xFF956CB0)
        val template = id()
        val today = LocalDate.now()
        val note = "Cineplexx tickets for the evening screening\nIncludes two tickets and snacks for the family."
        val previous = runBlocking {
            repo.initialize()
            val saved = repo.dao.preferences()
            repo.dao.put(budget)
            repo.dao.put(wallet)
            repo.dao.put(card)
            repo.dao.put(food)
            repo.dao.put(cinema)
            vm.planning.saveTemplate(budget.id, template, Template("Saturday market", EntryType.EXPENSE, food.id,
                wallet.id, "RSD", "1800", "Vegetables and fruit"), false)
            vm.planning.saveTemplate(budget.id, id(), Template("Household supplies", EntryType.EXPENSE, food.id,
                wallet.id, "RSD"), false)
            repo.dao.put(Entry(id(), budget.id, card.id, cinema.id, EntryType.EXPENSE, "1660", "RSD", "USD",
                "RSD", today.toString(), note = note, accountAmount = "15.54", budgetAmount = "1660",
                accountRate = "0.00936", accountRateSource = "Fixture", bankConversion = BankConversion(BankSource.REFERENCE_API)))
            repo.preferences { it.copy(activeBudget = budget.id, theme = ThemeMode.LIGHT, dynamicColor = false) }
            saved
        }
        try {
            vm.period.value = Period(PeriodMode.MONTH, today)
            ui.waitUntil(12_000) { vm.state.value.budget?.id == budget.id && vm.state.value.entries.size == 1 }
            ui.onNodeWithTag("home-list").performScrollToNode(hasText(note))
            ui.onNodeWithTag("transaction-note", useUnmergedTree = true).assertTextEquals(note)
            capture("transaction-row.png")
            ui.onNode(hasText(note) and hasClickAction()).performClick()
            ui.onNodeWithTag("transaction-details").assertExists()
            ui.onNodeWithText("Reference API · Estimated").assertExists()
            ui.onNodeWithText("Effective account rate", substring = true).assertDoesNotExist()
            capture("transaction-details.png")
            ui.onNodeWithTag("transaction-more-details").performClick()
            ui.onNodeWithText("Effective account rate", substring = true).assertExists()
            capture("transaction-details-expanded.png")
            ui.onNodeWithTag("transaction-more-details").performClick()
            ui.onNodeWithText("Effective account rate", substring = true).assertDoesNotExist()
            ui.onNodeWithContentDescription("Close").performClick()

            ui.onNodeWithTag("home-list").performScrollToNode(hasTestTag("template-shortcut"))
            ui.onNodeWithTag("template-shortcut").performClick()
            ui.onNodeWithText("Saturday market", substring = true).performClick()
            ui.onNodeWithTag("recent-templates").assertExists()
            ui.onNodeWithTag("transaction-amount").assertExists()
            capture("recent-templates.png")
            pressBack()
            assertEquals(1, runBlocking { repo.dao.entries(budget.id).size })
            assertEquals(0, runBlocking { repo.dao.templateUsage(budget.id, "").first().size })

            ui.onNodeWithTag("tab-analytics").performClick()
            ui.onNodeWithTag("analytics-list").performScrollToNode(hasTestTag("analytics-section-Breakdown"))
            ui.onNodeWithTag("analytics-section-Breakdown").assertExists()
            ui.onNodeWithText("Spending by account").assertDoesNotExist()
            capture("analytics-collapsed.png")
            section("Breakdown")
            ui.onNodeWithTag("analytics-list").performScrollToNode(hasText("Spending by account"))
            capture("analytics-expanded.png")
            section("Expense trends")
            assertEquals(setOf("Breakdown", "Expense trends"), vm.analyticsSections.value)
            vm.filters.value = Filters(category = cinema.id)
            ui.waitUntil(8_000) { vm.state.value.filters.category == cinema.id }
            assertEquals(setOf("Breakdown", "Expense trends"), vm.analyticsSections.value)

            ui.onNodeWithText("Planning").performClick()
            ui.onNodeWithText("Shopping lists").performClick()
            ui.onNodeWithText("New shopping list").performClick()
            ui.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Weekly groceries")
            ui.onNodeWithText("Save").performClick()
            ui.onNodeWithTag("shopping-quick-entry").performTextInput("Milk\nBread\nApples")
            ui.onNodeWithText("Add").performClick()
            ui.onNodeWithContentDescription("Bread").performClick()
            ui.onNodeWithText("1 of 3 items purchased").assertExists()
            capture("shopping-checklist.png")
            ui.onNodeWithContentDescription("Bread").performClick()
            ui.onNodeWithText("0 of 3 items purchased").assertExists()
        } finally {
            if (previous != null && !screenshots()) runBlocking { repo.preferences { previous } }
        }
    }

    private fun section(name: String) {
        val tag = "analytics-section-$name"
        ui.onNodeWithTag("analytics-list").performScrollToNode(hasTestTag(tag))
        ui.onNodeWithTag(tag).performClick()
    }

    private fun pressBack() { ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() } }

    private fun screenshots() = InstrumentationRegistry.getArguments().getString("quickEntryScreenshots") == "true"

    private fun capture(name: String) {
        if (!screenshots()) return
        ui.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(250, 3_000)
        android.os.SystemClock.sleep(250)
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        instrumentation.targetContext.cacheDir.resolve(name).outputStream().use {
            check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
