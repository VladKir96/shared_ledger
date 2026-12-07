package dev.sharedledger

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.presentation.LedgerViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        val exchange = "0.00936288088642659279778393351800554"
        val expenseId = id()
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
            repo.dao.put(Entry(expenseId, budget.id, card.id, cinema.id, EntryType.EXPENSE, "1660", "RSD", "USD",
                "RSD", today.toString(), note = note, accountAmount = "15.54", budgetAmount = "1660",
                accountRate = exchange, accountRateSource = "Fixture", bankConversion = BankConversion(BankSource.BANK_STALE)))
            repo.preferences { it.copy(activeBudget = budget.id, theme = if (InstrumentationRegistry.getArguments().getString("refineTheme") == "dark")
                    ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false) }
            saved
        }
        try {
            vm.period.value = Period(PeriodMode.MONTH, today)
            ui.waitUntil(12_000) { vm.state.value.budget?.id == budget.id && vm.state.value.entries.size == 1 }
            ui.onNodeWithTag("home-list").performScrollToNode(hasText(note))
            ui.onNodeWithTag("transaction-note", useUnmergedTree = true).assertTextEquals(note)
            assertAmountAlignment()
            capture("home-transaction-row.png")
            ui.onNode(hasText(note) and hasClickAction()).performClick()
            ui.onNodeWithTag("transaction-details").assertExists()
            ui.onNodeWithText("Last bank rate · Estimated").assertExists()
            ui.onNodeWithText("Effective account rate", substring = true).assertDoesNotExist()
            capture("transaction-details.png")
            ui.onNodeWithTag("transaction-more-details").performClick()
            ui.onNodeWithText("Effective account rate · 1 USD = 106.8211 RSD").assertExists()
            ui.onNodeWithText("Last confirmed bank rate · 1 USD ≈ 106.8047 RSD").assertExists()
            assertEquals(exchange, runBlocking { repo.dao.entry(expenseId)?.accountRate })
            capture("formatted-exchange-rates.png")
            ui.onNodeWithTag("transaction-more-details").performClick()
            ui.onNodeWithText("Effective account rate", substring = true).assertDoesNotExist()
            ui.onNodeWithContentDescription("Close").performClick()
            ui.onNodeWithTag("tab-history").performClick()
            ui.onNodeWithTag("history-list").performScrollToNode(hasTestTag("expand-all-groups"))
            ui.onNodeWithTag("expand-all-groups").performClick()
            ui.onNodeWithTag("history-list").performScrollToNode(hasText(note))
            assertAmountAlignment()
            capture("transactions-row.png")
            ui.onNodeWithTag("tab-home").performClick()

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
            ui.waitUntil(6_000) { !vm.busy.value }
            val planning = requireNotNull(vm.state.value.ledger.plans.find { it.kind == PlanKind.SHOPPING_LIST })
            fun products() = shoppingItems(vm.state.value.ledger.plans, planning.id).map { it.second.name }
            val checklist = ui.onNodeWithTag("shopping-checklist")
            val origin = checklist.getUnclippedBoundsInRoot()
            fun position(name: String) = ui.onNodeWithText(name).getUnclippedBoundsInRoot().let { bounds ->
                with(ui.density) { Offset((bounds.left - origin.left + 12.dp).toPx(),
                    ((bounds.top + bounds.bottom) / 2f - origin.top).toPx()) }
            }
            val apple = position("Apples")
            val milk = position("Milk")
            checklist.performTouchInput { down(apple) }
            ui.mainClock.advanceTimeBy(650)
            checklist.performTouchInput { moveTo(milk - Offset(0f, 16f)) }
            ui.onNodeWithTag("shopping-dragged-product", useUnmergedTree = true).assertExists()
            capture("shopping-dragging.png")
            checklist.performTouchInput { up() }
            ui.waitUntil(6_000) { products() == listOf("Apples", "Milk", "Bread") }
            ui.onNodeWithText("1 of 3 items purchased").assertExists()
            capture("shopping-reordered.png")
            ui.onNodeWithContentDescription("Bread").performClick()
            ui.onNodeWithText("0 of 3 items purchased").assertExists()
            ui.waitUntil(6_000) { products() == listOf("Apples", "Bread", "Milk") }

            runBlocking { vm.shopping.addProducts(budget.id, planning.id, (4..27).joinToString("\n") { "Product $it" }) }
            ui.waitUntil(6_000) { products().size == 27 }
            val first = position("Apples")
            checklist.performTouchInput { down(first) }
            ui.mainClock.advanceTimeBy(650)
            checklist.performTouchInput { moveTo(Offset(first.x, height - 12f)) }
            ui.waitUntil(10_000) { ui.onAllNodesWithText("Product 27").fetchSemanticsNodes().isNotEmpty() }
            checklist.performTouchInput { up() }
            ui.waitUntil(6_000) { products().last() == "Apples" }

            val longAccount = "Everyday cash and emergency reserve account"
            val large = "1234567890123456.78"
            runBlocking {
                repo.dao.put(wallet.copy(name = longAccount))
                repo.dao.put(Entry(id(), budget.id, wallet.id, null, EntryType.TRANSFER, large, "RSD", "RSD", "RSD",
                    today.toString(), accountAmount = large, destinationId = card.id, destinationAmount = "10500",
                    destinationCurrency = "USD", transferRate = "0.000000000008505"))
            }
            vm.filters.value = Filters()
            ui.waitUntil(6_000) { vm.state.value.entries.any { it.type == EntryType.TRANSFER } }
            ui.onNodeWithTag("tab-history").performClick()
            ui.onNodeWithTag("history-list").performScrollToNode(hasTestTag("expand-all-groups"))
            ui.onNodeWithTag("expand-all-groups").performClick()
            val largeText = "1,234,567,890,123,456.78 RSD"
            ui.onNodeWithTag("history-list").performScrollToNode(hasText(largeText))
            val transfer = hasTestTag("transaction-row") and hasAnyDescendant(hasText(largeText))
            ui.onNode(transfer and hasAnyDescendant(hasText("$longAccount → Bakai bank Visa")), useUnmergedTree = true)
                .assertExists()
            ui.onNode(hasTestTag("transaction-note") and hasAnyAncestor(transfer), useUnmergedTree = true)
                .assertDoesNotExist()
            ui.onNode(hasText("10,500.00 USD") and hasAnyAncestor(transfer), useUnmergedTree = true).assertExists()
        } finally {
            if (previous != null && !screenshots()) runBlocking { repo.preferences { previous } }
        }
    }

    private fun assertAmountAlignment() {
        val row = ui.onNodeWithTag("transaction-row", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val amounts = ui.onNodeWithTag("transaction-amount-column", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val inAmount = hasAnyAncestor(hasTestTag("transaction-amount-column"))
        val primary = ui.onNode(hasText("−1,660.00 RSD") and inAmount, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val secondary = ui.onNode(hasText("≈ −15.54 USD") and inAmount, useUnmergedTree = true).getUnclippedBoundsInRoot()
        for (right in listOf(amounts.right, primary.right, secondary.right))
            assertTrue("Expected right edge ${row.right}, got $right", kotlin.math.abs((row.right - right).value) < 1f)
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
