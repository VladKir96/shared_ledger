package dev.sharedledger.presentation

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import dev.sharedledger.data.Category
import dev.sharedledger.data.CategoryLanguage
import dev.sharedledger.data.displayName
import dev.sharedledger.data.searchNames

@Composable
internal fun categoryLanguage(): CategoryLanguage =
    CategoryLanguage.resolve(LocalConfiguration.current.locales[0].toLanguageTag())

@Composable
internal fun Category.localizedName(): String = displayName(categoryLanguage())

@Composable
internal fun categoryLabels(categories: List<Category>): Map<String, String> {
    val language = categoryLanguage()
    return remember(categories, language) { categories.associate { it.id to it.displayName(language) } }
}

@Composable
internal fun CategorySelect(
    label: String, current: String?, categories: List<Category>, modifier: Modifier,
    optional: Boolean = false, fallback: String = "Choose category", select: (String?) -> Unit
) {
    val labels = categoryLabels(categories)
    val terms = remember(categories) { categories.associate { it.id to it.searchNames() } }
    val ids: List<String?> = if (optional) listOf(null) + labels.keys else labels.keys.toList()
    val byId = remember(categories) { categories.associateBy(Category::id) }
    var help by remember { mutableStateOf<Category?>(null) }
    Select(label, current, ids, { labels[it] ?: fallback }, modifier,
        searchTerms = { terms[it].orEmpty() }, translateValue = { it == null || it !in labels },
        rowAction = { id -> byId[id]?.let { row -> CategoryHelpButton(row) { help = row } } }, onSelect = select)
    help?.let { CategoryHelpSheet(it, categories) { help = null } }
}
