package dev.sharedledger

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.*
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.Budget
import dev.sharedledger.domain.ThemeMode
import dev.sharedledger.presentation.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class ResponsiveUiTest {
    @get:Rule val ui = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val budget = Budget("sample", "Household expenses and travel savings", "RSD")
    private val amounts = listOf("1,250,000.00 RSD", "125,450.75 USD", "12,500,000.00 RUB")

    private data class Scenario(val width: Int, val scale: Float, val language: String)

    @Test fun headerActionsNavigationAndAmountsFitAcrossWidthsAndLocales() {
        val widths = listOf(320, 360, 375, 393, 411, 432, 480, 600)
        val scales = listOf(.85f, 1f, 1.15f, 1.3f, 1.5f, 2f)
        var scenario by mutableStateOf(Scenario(320, 1f, "en"))
        ui.setContent {
            val current = scenario
            val context = LocalContext.current
            val configuration = LocalConfiguration.current
            val localized = remember(context, configuration, current.language) {
                context.createConfigurationContext(Configuration(configuration).apply {
                    setLocale(Locale.forLanguageTag(current.language))
                })
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = minOf(LocalDensity.current.density, constraints.maxWidth / current.width.toFloat())
                CompositionLocalProvider(
                    LocalContext provides localized,
                    LocalConfiguration provides localized.resources.configuration,
                    LocalDensity provides Density(density, current.scale)
                ) {
                    LedgerTheme(if (current.scale >= 1.3f) ThemeMode.DARK else ThemeMode.LIGHT, false) {
                        Surface(Modifier.width(current.width.dp).testTag("sample"), color = MaterialTheme.colorScheme.background) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OverviewHeader(budget, listOf(budget)) {}
                                    ResponsivePair(154.dp, 154.dp, first = {
                                        Box(it.height(48.dp).testTag("left-filter"))
                                    }) { Box(it.height(48.dp).testTag("right-filter")) }
                                    amounts.forEach { AmountText(it, style = MaterialTheme.typography.headlineLarge) }
                                }
                                TransactionActions {}
                                LedgerNavigation("home") {}
                            }
                        }
                    }
                }
            }
        }
        for (language in listOf("en", "ru", "sr-Latn")) {
            val app = instrumentation.targetContext
            val resources = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            }).resources
            val required = amounts + listOf(R.string.ui_overview, R.string.ui_expense, R.string.ui_income).map { resources.getString(it) }
            for (width in widths) for (scale in scales) {
                val current = Scenario(width, scale, language)
                ui.runOnIdle { scenario = current }
                val nodes = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                    useUnmergedTree = true).fetchSemanticsNodes()
                val seen = mutableSetOf<String>()
                ui.runOnIdle {
                    for (node in nodes) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                        for (layout in layouts) {
                            val label = layout.layoutInput.text.text
                            if (label == budget.name) continue
                            seen.add(label)
                            val detail = "$current · $label · ${layout.size} · ${layout.layoutInput.constraints}"
                            // The semantics paragraph may occupy the entire constraint even when the text wraps content.
                            val lineWidth = layout.getLineRight(0) - layout.getLineLeft(0)
                            assertTrue("$detail · line width $lineWidth", lineWidth <= layout.size.width + 1)
                            assertFalse(detail, layout.didOverflowHeight)
                            assertFalse(detail, layout.isLineEllipsized(0))
                            assertEquals(detail, 1, layout.lineCount)
                        }
                    }
                }
                assertTrue("$current · missing ${required - seen}", seen.containsAll(required))
                val left = ui.onNodeWithTag("left-filter").getUnclippedBoundsInRoot()
                val right = ui.onNodeWithTag("right-filter").getUnclippedBoundsInRoot()
                if (width == 320) {
                    assertTrue(current.toString(), right.top >= left.bottom && right.left == left.left)
                } else {
                    assertTrue(current.toString(), right.left >= left.right && right.top == left.top)
                }
                val expense = ui.onNodeWithTag("add-expense").fetchSemanticsNode().size
                val income = ui.onNodeWithTag("add-income").fetchSemanticsNode().size
                assertEquals(current.toString(), expense.height, income.height)
                assertTrue(current.toString(), kotlin.math.abs(expense.width - income.width) <= 1)
                val items = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNodes()
                assertEquals(5, items.size)
                assertTrue(items.all { it.config.contains(SemanticsProperties.ContentDescription) })
                assertTrue(items.maxOf { it.size.width } - items.minOf { it.size.width } <= 1)
            }
        }
    }
}
