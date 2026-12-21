package dev.sharedledger

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import java.util.Locale

class MultilingualCategoriesUiTest {
    @get:Rule val ui = createComposeRule()

    @Test fun changingLanguageRelabelsTheSameSelectionAndSearchFindsTranslations() {
        val groceries = startingCategories("budget").first()
        var language by mutableStateOf("en")
        var selected by mutableStateOf(groceries.id)
        ui.setContent {
            val context = LocalContext.current
            val original = LocalConfiguration.current
            val localized = remember(context, original, language) {
                context.createConfigurationContext(Configuration(original).apply { setLocale(Locale.forLanguageTag(language)) })
            }
            CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides localized.resources.configuration) {
                LedgerTheme(ThemeMode.DARK, false) {
                    CategorySelect("Category", selected, listOf(groceries), Modifier.fillMaxWidth()) { selected = it.orEmpty() }
                }
            }
        }
        for ((tag, name) in listOf("en" to "Groceries", "ru" to "Продукты", "sr-Latn-RS" to "Namirnice", "en" to "Groceries")) {
            ui.runOnIdle { language = tag }
            ui.onNodeWithText(name).assertIsDisplayed()
            ui.runOnIdle { assertEquals(groceries.id, selected) }
        }
        ui.onNodeWithText("Groceries").performClick()
        val search = hasSetTextAction() and hasText("Search")
        ui.onNode(search).performTextInput("  ПРОД  ")
        ui.onAllNodesWithText("Groceries").filter(hasClickAction()).onLast().performClick()
        ui.runOnIdle { assertEquals(groceries.id, selected) }
    }

    @Test fun additionalLanguagesRetainEditsAndOnlyValidNamesCanBeSaved() {
        var saved: Category? = null
        val draft = startingCategories("budget").first().copy(name = "", defaultCategoryKey = null)
        ui.setContent {
            LedgerTheme(ThemeMode.LIGHT, false) { CategoryEditor(draft, emptyList(), {}, { saved = it }) }
        }
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNodeWithTag("category-additional-languages").performScrollTo().performClick()
        ui.onNodeWithTag("category-name-ru").performScrollTo().performTextInput("  Бадминтон  ")
        ui.onNodeWithTag("category-name-sr").performScrollTo().performTextInput("Badminton")
        ui.onNodeWithTag("category-additional-languages").performScrollTo().performClick()
        ui.onNodeWithTag("category-name-ru").assertDoesNotExist()
        ui.onNodeWithText("Save").assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals("ru", saved?.originalLanguage)
            assertEquals("Бадминтон", saved?.name)
            assertEquals(mapOf("ru" to "Бадминтон", "sr" to "Badminton"), saved?.localizedNames)
        }
    }

    @Test fun restoringNamesRequiresConfirmationAndKeepsCategoryMetadata() {
        var saved: Category? = null
        val edited = startingCategories("budget").first().copy(icon = "gift", order = 18, archived = true,
            localizedNames = mapOf("en" to "Produce", "ru" to "Покупки"))
        ui.setContent {
            LedgerTheme(ThemeMode.DARK, false) { CategoryEditor(edited, listOf(edited), {}, { saved = it }) }
        }
        ui.onNodeWithText("Restore default names").performScrollTo().performClick()
        ui.onNodeWithText("Remove your translations and use the bundled names?").assertIsDisplayed()
        ui.onNodeWithText("Restore").performClick()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(edited.copy(localizedNames = emptyMap()), saved)
            assertEquals("Продукты", saved?.displayName(CategoryLanguage.RU))
        }
    }
}
