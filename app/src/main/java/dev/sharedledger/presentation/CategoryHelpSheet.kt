package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.data.*

@Composable
internal fun CategoryHelpButton(category: Category, open: () -> Unit) {
    if (!category.hasHelp()) return
    val keyboard = LocalSoftwareKeyboardController.current
    IconButton({ keyboard?.hide(); open() }, Modifier.size(48.dp).testTag("category-help-${category.id}")) {
        Icon(Icons.AutoMirrored.Outlined.HelpOutline, stringResource(R.string.category_help_for, category.localizedName()),
            Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Related links replace the content in this sheet. The originating picker or settings list stays open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryHelpSheet(initial: Category, categories: List<Category>, dismiss: () -> Unit) {
    val language = categoryLanguage()
    var relatedKey by rememberSaveable(initial.id) { mutableStateOf<String?>(null) }
    val actualByKey = remember(categories) {
        categories.filter { it.deletedAt == null }.mapNotNull { row -> row.defaultDefinition()?.let { it.key to row } }.toMap()
    }
    val bundled = remember(initial.budgetId) { startingCategories(initial.budgetId).associateBy { it.defaultCategoryKey } }
    fun byKey(key: String) = actualByKey[key] ?: bundled[key]
    val category = relatedKey?.let(::byKey) ?: categories.find { it.id == initial.id } ?: initial
    val info = category.bundledHelp()
    val examples = info?.translations?.get(language)?.examples.orEmpty()

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().testTag("category-help-sheet").padding(horizontal = 20.dp)) {
            key(category.id) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CategoryMark(category.icon, category.color)
                        ResponsiveTitle(category.displayName(language), Modifier.weight(1f))
                    }
                    category.description(language)?.let { Text(it) }
                    if (examples.isNotEmpty()) {
                        Text(stringResource(R.string.category_help_examples), style = MaterialTheme.typography.titleSmall)
                        examples.forEach { example ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("•")
                                Text(example, Modifier.weight(1f))
                            }
                        }
                    }
                    val related = info?.related.orEmpty().mapNotNull(::byKey)
                    if (related.isNotEmpty()) {
                        Text(stringResource(R.string.category_help_related), style = MaterialTheme.typography.titleSmall)
                        ActionRow {
                            related.forEach { row ->
                                TextButton({ relatedKey = row.defaultCategoryKey }, Modifier.heightIn(min = 48.dp)) {
                                    Text(row.displayName(language))
                                }
                            }
                        }
                    }
                }
            }
            TextButton(dismiss, Modifier.align(Alignment.End).heightIn(min = 48.dp).padding(vertical = 4.dp)) {
                Text(stringResource(R.string.category_help_close))
            }
        }
    }
}
