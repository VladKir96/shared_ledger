package dev.sharedledger

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.presentation.LedgerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class TransactionRowsUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun recentAndGroupedRowsKeepNotesAndAmountsAligned() {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val repo = vm.repository
        val args = InstrumentationRegistry.getArguments()
        val capture = args.getString("transactionRowCapture")
        val dark = args.getString("transactionRowTheme") == "dark"
        val budget = Budget(id(), "Household budget", "RSD")
        val cash = Account(id(), budget.id, "Everyday cash", "RSD")
        val card = Account(id(), budget.id, "Bakai bank Visa", "USD")
        val theatre = Category(id(), budget.id, "Entertainment and cultural events", EntryType.EXPENSE, "film", 0xFF956CB0)
        val income = Category(id(), budget.id, "Reimbursements", EntryType.INCOME, "wallet", 0xFF397D63)
        val anna = Member(budget.id, id(), "Anna Petrova", Role.OWNER)
        val marko = Member(budget.id, id(), "Marko Ilić", Role.EDITOR)
        val today = LocalDate.of(2026, 12, 14)
        val note = "Cineplexx tickets for the evening screening.\nIncludes two tickets and snacks for the family."
        val refundNote = "Ticket refund"
        val large = "1234567890123456.78"
        val previous = runBlocking {
            repo.initialize()
            val saved = repo.dao.preferences()
            repo.dao.put(budget)
            listOf(cash, card).forEach { repo.dao.put(it) }
            listOf(theatre, income).forEach { repo.dao.put(it) }
            listOf(anna, marko).forEach { repo.dao.put(it) }
            repo.dao.put(Entry(id(), budget.id, card.id, theatre.id, EntryType.EXPENSE, "1660", "RSD", "USD", "RSD",
                today.toString(), "15.54", "1660", note = note, payer = anna.userId, createdAt = 40,
                bankConversion = BankConversion(BankSource.BANK_STALE)))
            repo.dao.put(Entry(id(), budget.id, cash.id, theatre.id, EntryType.EXPENSE, "820", "RSD", "RSD", "RSD",
                today.toString(), "820", "820", payer = marko.userId, createdAt = 30))
            repo.dao.put(Entry(id(), budget.id, cash.id, income.id, EntryType.INCOME, "2000", "RSD", "RSD", "RSD",
                today.toString(), "2000", "2000", note = refundNote, payer = anna.userId, createdAt = 20))
            repo.dao.put(Entry(id(), budget.id, cash.id, null, EntryType.TRANSFER, large, "RSD", "RSD", "RSD",
                today.minusDays(1).toString(), large, destinationId = card.id, destinationCurrency = "USD",
                destinationAmount = "10500", creator = marko.userId, createdAt = 10))
            repo.preferences { it.copy(activeBudget = budget.id, theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
                dynamicColor = false) }
            saved
        }
        try {
            vm.period.value = Period(PeriodMode.MONTH, today)
            vm.filters.value = Filters()
            ui.waitUntil(12_000) { vm.state.value.budget?.id == budget.id && vm.state.value.entries.size == 4 }
            val home = ui.onNodeWithTag("home-list")
            home.performScrollToNode(hasText(note))
            capture?.let { screenshot("recent-activity-$it.png") }
            val converted = row(hasText(note))
            val unnoted = row(hasText("−820.00 RSD"))
            val refund = row(hasText(refundNote))
            val transfer = row(hasText("1,234,567,890,123,456.78 RSD"))
            if (capture != "before") {
                ui.onAllNodesWithTag("transaction-divider", useUnmergedTree = true).assertCountEquals(3)
                assertNote(converted, theatre.name, anna.name, note)
                assertNote(refund, income.name, anna.name, refundNote)
                inRow(unnoted, hasTestTag("transaction-note")).assertDoesNotExist()
                inRow(unnoted, hasText(marko.name)).assertExists()
                assertAmounts(converted, "−1,660.00 RSD", "≈ −15.54 USD")
                assertAmounts(refund, "+2,000.00 RSD")
            }

            ui.onNodeWithTag("tab-history").performClick()
            val history = ui.onNodeWithTag("history-list")
            val expand = hasTestTag("expand-all-groups")
            history.performScrollToNode(expand)
            ui.onNode(expand).performClick()
            history.performScrollToNode(hasText(note))
            if (capture != null) {
                history.performScrollToIndex(5)
                screenshot("transactions-$capture.png")
                history.performScrollToNode(hasText(note))
            }
            if (capture != "before") {
                ui.onAllNodesWithTag("transaction-divider", useUnmergedTree = true).assertCountEquals(0)
                assertNote(converted, theatre.name, anna.name, note)
                assertAmounts(converted, "−1,660.00 RSD", "≈ −15.54 USD")
                history.performScrollToNode(hasText("1,234,567,890,123,456.78 RSD"))
                assertAmounts(transfer, "1,234,567,890,123,456.78 RSD", "10,500.00 USD")
                inRow(transfer, hasTestTag("transaction-note")).assertDoesNotExist()
                inRow(transfer, hasText("Everyday cash → Bakai bank Visa")).assertExists()
                inRow(transfer, hasText(marko.name)).assertExists()

                vm.filters.value = Filters(category = theatre.id)
                ui.waitUntil(6_000) { vm.state.value.historyEntries.size == 2 }
                history.performScrollToNode(hasText(note))
                assertNote(converted, theatre.name, anna.name, note)
                vm.filters.value = Filters(account = card.id)
                ui.waitUntil(6_000) { vm.state.value.historyEntries.size == 2 }
                history.performScrollToNode(hasText(note))
                assertAmounts(converted, "−1,660.00 RSD", "≈ −15.54 USD")
            }
        } finally {
            runBlocking {
                if (previous != null) repo.preferences { previous }
                repo.purgeBudget(budget.id)
            }
        }
    }

    private fun row(content: SemanticsMatcher) = hasTestTag("transaction-row") and hasAnyDescendant(content)

    private fun inRow(row: SemanticsMatcher, content: SemanticsMatcher) =
        ui.onNode(content and hasAnyAncestor(row), useUnmergedTree = true)

    private fun assertNote(row: SemanticsMatcher, category: String, member: String, note: String) {
        val noteNode = inRow(row, hasTestTag("transaction-note")).assertTextEquals(note)
        val text = noteNode.getUnclippedBoundsInRoot()
        val label = inRow(row, hasText(category)).getUnclippedBoundsInRoot()
        val payer = inRow(row, hasText(member)).getUnclippedBoundsInRoot()
        assertTrue("Note aligns with the category label", abs((text.left - label.left).value) < 1f)
        assertTrue("Note follows the member", text.top >= payer.bottom)
        val layouts = mutableListOf<TextLayoutResult>()
        noteNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("Full note fits in its text layout", layout.hasVisualOverflow)
        assertTrue(layout.lineCount >= note.lines().size)
    }

    private fun assertAmounts(row: SemanticsMatcher, vararg lines: String) {
        val right = ui.onNode(row, useUnmergedTree = true).getUnclippedBoundsInRoot().right
        for (line in lines) {
            val edge = inRow(row, hasText(line)).getUnclippedBoundsInRoot().right
            assertEquals(right.value, edge.value, 1f)
        }
    }

    private fun screenshot(filename: String) {
        ui.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(350, 4_000)
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        instrumentation.targetContext.cacheDir.resolve(filename).outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
