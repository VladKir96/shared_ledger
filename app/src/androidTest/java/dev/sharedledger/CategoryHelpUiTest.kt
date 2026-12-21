package dev.sharedledger

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.sharedledger.data.*
import dev.sharedledger.domain.ThemeMode
import dev.sharedledger.presentation.CategoryEditor
import dev.sharedledger.presentation.CategorySelect
import dev.sharedledger.presentation.LedgerTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CategoryHelpUiTest {
    @get:Rule val ui = createComposeRule()

    @Test fun helpAndRelatedLinksLeaveThePickerAndSelectionIntact() {
        val defaults = startingCategories("budget")
        val grocery = defaults.first()
        var selected by mutableStateOf<String?>(null)
        ui.setContent {
            LedgerTheme(ThemeMode.LIGHT, false) {
                CategorySelect("Category", selected, defaults, Modifier.fillMaxWidth()) { selected = it }
            }
        }
        ui.onNodeWithText("Choose category").performClick()
        ui.onNode(hasSetTextAction() and hasText("Search")).performTextInput("Groc")
        ui.onNodeWithTag("category-help-${grocery.id}").performClick()
        ui.onNodeWithTag("category-help-sheet").assertIsDisplayed()
        ui.onNodeWithText("Food and drinks bought to eat or drink at home.").assertIsDisplayed()
        ui.onNode(hasText("Household") and hasClickAction() and hasAnyAncestor(hasTestTag("category-help-sheet")))
            .performScrollTo().performClick()
        ui.onAllNodesWithTag("category-help-sheet").assertCountEquals(1)
        ui.onNodeWithText("Supplies for cleaning, running and maintaining the home.").assertIsDisplayed()
        ui.runOnIdle { assertNull(selected) }

        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithTag("category-help-sheet").assertDoesNotExist()
        ui.onNode(hasSetTextAction() and hasText("Groc")).assertIsDisplayed()
        ui.onNodeWithText("Groceries").performClick()
        ui.runOnIdle { assertEquals(grocery.id, selected) }
    }

    @Test fun customDescriptionFieldsSaveAndRemoveWithoutChangingNames() {
        val custom = startingCategories("budget").first().copy(name = "Badminton", defaultCategoryKey = null,
            localizedNames = mapOf("en" to "Badminton", "ru" to "Бадминтон"), originalLanguage = "en",
            localizedDescriptions = mapOf("en" to "Court rental"))
        var saved: Category? = null
        ui.setContent {
            LedgerTheme(ThemeMode.DARK, false) { CategoryEditor(custom, listOf(custom), {}, { saved = it }) }
        }
        ui.onNodeWithTag("category-description-en").performTextClearance()
        ui.onNodeWithTag("category-additional-languages").performScrollTo().performClick()
        ui.onNodeWithTag("category-description-ru").performScrollTo().performTextInput("  Аренда корта\nТренировки  ")
        ui.onNodeWithTag("category-additional-languages").performScrollTo().performClick()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(custom.localizedNames, saved?.localizedNames)
            assertEquals(mapOf("ru" to "Аренда корта\nТренировки"), saved?.localizedDescriptions)
        }
    }

}
