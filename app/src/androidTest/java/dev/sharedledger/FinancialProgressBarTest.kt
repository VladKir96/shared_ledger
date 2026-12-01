package dev.sharedledger

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.sharedledger.data.Budget
import dev.sharedledger.data.Category
import dev.sharedledger.data.Entry
import dev.sharedledger.data.Ledger
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.Period
import dev.sharedledger.domain.ThemeMode
import dev.sharedledger.presentation.FinancialProgressBar
import dev.sharedledger.presentation.LedgerState
import dev.sharedledger.presentation.LedgerTheme
import dev.sharedledger.presentation.PeriodComparisonPanel
import dev.sharedledger.presentation.PlanProgress
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class FinancialProgressBarTest {
    @get:Rule val ui = createComposeRule()
    private val progressNode = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test fun lightThemeShowsContinuousBars() = verifyBars(ThemeMode.LIGHT)

    @Test fun darkThemeShowsContinuousBars() = verifyBars(ThemeMode.DARK)

    private fun verifyBars(mode: ThemeMode) {
        val values = listOf(0f, .01f, .5f, .99f, 1f)
        lateinit var colors: List<Color>
        ui.setContent {
            LedgerTheme(mode, dynamic = false) {
                val surface = MaterialTheme.colorScheme.surface
                val fill = ProgressIndicatorDefaults.linearColor
                val track = ProgressIndicatorDefaults.linearTrackColor
                val exceeded = MaterialTheme.colorScheme.error
                SideEffect { colors = listOf(surface, fill, track, exceeded) }
                Column(Modifier.width(280.dp).background(surface), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    values.forEachIndexed { index, value ->
                        Box(Modifier.testTag("progress-slot-$index")) { FinancialProgressBar({ value }) }
                    }
                    Column(Modifier.testTag("exceeded-limit")) {
                        PlanProgress(BigDecimal(135), BigDecimal(100))
                    }
                }
            }
        }

        val (surface, fill, track, exceeded) = ui.runOnIdle { colors }
        values.forEachIndexed { index, value ->
            val slot = hasTestTag("progress-slot-$index")
            ui.onNode(progressNode and hasAnyAncestor(slot)).assert(
                SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(value, 0f..1f))
            )
            val pixels = ui.onNode(slot).captureToImage().toPixelMap()
            val centerY = pixels.height / 2
            val centerRow = (0 until pixels.width).map { pixels[it, centerY] }
            if (value == 0f) {
                assertFalse(fill in centerRow)
                assertEquals(track, centerRow[pixels.width / 2])
            } else {
                assertTrue(fill in centerRow.take(pixels.height * 2))
            }
            if (value in listOf(.01f, .5f)) assertEquals(track, centerRow[pixels.width - centerY - 1])
            if (value == .5f) {
                val junction = pixels.width / 2
                for (x in junction - pixels.height..junction + pixels.height) {
                    assertNotEquals("Background leaked through the junction at pixel $x", surface, pixels[x, 1])
                }
            }
            if (value == 1f) assertFalse(track in centerRow.drop(1).dropLast(1))
            assertEquals(surface, pixels[0, 0])
        }
        ui.onNodeWithText("135%").assertIsDisplayed()
        val limit = ui.onNode(progressNode and hasAnyAncestor(hasTestTag("exceeded-limit")))
        limit.assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(1f, 0f..1f)))
        val pixels = limit.captureToImage().toPixelMap()
        assertEquals(exceeded, pixels[pixels.width * 3 / 4, pixels.height / 2])
    }

    @Test fun categoryComparisonPreservesEachPeriodsProgress() {
        val budget = Budget("budget", "Test budget", "RSD")
        val category = Category("groceries", budget.id, "Groceries", EntryType.EXPENSE, "basket", 0xFF397D63)
        val month = LocalDate.of(2025, 6, 1)
        val entries = listOf(month to "80", month.minusMonths(1) to "20").map { (date, amount) ->
            Entry(date.toString(), budget.id, "cash", category.id, EntryType.EXPENSE, amount,
                "RSD", "RSD", "RSD", date.toString(), budgetAmount = amount)
        }
        val state = LedgerState(budget = budget, period = Period(anchor = month),
            ledger = Ledger(categories = listOf(category), entries = entries))
        ui.setContent {
            LedgerTheme(ThemeMode.LIGHT, dynamic = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) { PeriodComparisonPanel(state) }
            }
        }
        ui.onNodeWithTag("open-period-comparison").performClick()
        ui.waitUntil(5_000) { ui.onAllNodes(progressNode).fetchSemanticsNodes().size == 2 }
        assertEquals(listOf(1f, .25f), ui.onAllNodes(progressNode).fetchSemanticsNodes().map {
            it.config[SemanticsProperties.ProgressBarRangeInfo].current
        })
    }
}
