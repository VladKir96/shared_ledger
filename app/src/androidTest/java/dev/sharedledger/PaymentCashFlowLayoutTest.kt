package dev.sharedledger

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.LedgerDatabase
import dev.sharedledger.data.PaymentStatus
import dev.sharedledger.data.Rate
import dev.sharedledger.data.Rates
import dev.sharedledger.domain.CashFlowOccurrence
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.ThemeMode
import dev.sharedledger.domain.decimal
import dev.sharedledger.presentation.LedgerTheme
import dev.sharedledger.presentation.PaymentSummary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PaymentCashFlowLayoutTest {
    @get:Rule val ui = createComposeRule()

    @Test fun narrowDarkCardAtLargeFontKeepsStatusLabelsAndAllowsScrollingWideAmounts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val day = LocalDate.of(2026, 11, 15)
            runBlocking { db.ledger().put(Rate("USD", "RSD", day.toString(), day.toString(), "108", "Fixture")) }
            val occurrences = listOf(
                CashFlowOccurrence(EntryType.INCOME, "USD", "10000000".decimal(), PaymentStatus.COMPLETED),
                CashFlowOccurrence(EntryType.EXPENSE, "RSD", "1234567.89".decimal(), PaymentStatus.OVERDUE)
            )
            val rates = Rates(db, emptyList())
            ui.setContent {
                LedgerTheme(ThemeMode.DARK, dynamic = false) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.85f)) {
                        Box(Modifier.width(280.dp)) { PaymentSummary(occurrences, "RSD", rates, day, online = false) }
                    }
                }
            }
            val expectedNet = "≈ 1,078,765,432.11"
            ui.waitUntil(10_000) { ui.onAllNodesWithText(expectedNet, substring = true).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(expectedNet, substring = true).assertIsDisplayed()
            val completed = layout("Completed")
            val remaining = layout("Remaining")
            val overdue = layout("Overdue")
            listOf(completed, remaining, overdue).forEach {
                assertEquals(1, it.lineCount)
                assertFalse(it.isLineEllipsized(0))
            }
            assertNotEquals(remaining.layoutInput.style.color, overdue.layoutInput.style.color)
            val counters = listOf("completed", "remaining", "overdue").map {
                ui.onNodeWithTag("payment-count-$it").fetchSemanticsNode().boundsInRoot.width
            }
            assertTrue(counters.max() - counters.min() <= 1)
            ui.onNodeWithTag("payment-currency-table").assertDoesNotExist()
            ui.onNodeWithTag("payment-currency-breakdown").performClick()
            val scroll = ui.onNodeWithTag("payment-currency-table")
            assertTrue(scroll.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].maxValue() > 0f)
            scroll.performTouchInput { swipeLeft() }
            ui.waitUntil(5_000) {
                scroll.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value() > 0f
            }
        } finally {
            db.close()
        }
    }

    private fun layout(value: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(value, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }
}
