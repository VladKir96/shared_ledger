package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.EntryType

@Composable
private fun CategoryLanguage.label() = stringResource(when (this) {
    CategoryLanguage.EN -> R.string.category_language_en
    CategoryLanguage.RU -> R.string.category_language_ru
    CategoryLanguage.SR -> R.string.category_language_sr
})

@Composable
internal fun CategoryEditor(
    category: Category, existing: List<Category>, dismiss: () -> Unit, save: (Category) -> Unit
) {
    val active = categoryLanguage()
    val defaults = category.defaultDefinition()
    val seed = category.localizedNames.orEmpty()
    var en by rememberSaveable(category.id) { mutableStateOf(seed["en"].orEmpty()) }
    var ru by rememberSaveable(category.id) { mutableStateOf(seed["ru"].orEmpty()) }
    var sr by rememberSaveable(category.id) { mutableStateOf(seed["sr"].orEmpty()) }
    var icon by rememberSaveable(category.id) { mutableStateOf(category.icon) }
    var color by rememberSaveable(category.id) { mutableLongStateOf(category.color) }
    var type by rememberSaveable(category.id) { mutableStateOf(category.type) }
    var expanded by rememberSaveable(category.id) { mutableStateOf(false) }
    val descriptions = category.localizedDescriptions.orEmpty()
    var enDescription by rememberSaveable(category.id) { mutableStateOf(descriptions["en"].orEmpty()) }
    var ruDescription by rememberSaveable(category.id) { mutableStateOf(descriptions["ru"].orEmpty()) }
    var srDescription by rememberSaveable(category.id) { mutableStateOf(descriptions["sr"].orEmpty()) }
    var confirmDescriptionReset by rememberSaveable(category.id) { mutableStateOf(false) }
    var confirmReset by rememberSaveable(category.id) { mutableStateOf(false) }
    var duplicate by rememberSaveable(category.id) { mutableStateOf(false) }
    val new = category.name.isEmpty()
    val fields = mapOf("en" to en, "ru" to ru, "sr" to sr)
    val names = fields.mapValues { it.value.trim() }.filterValues(String::isNotEmpty)
    val overrides = names.filter { (tag, value) -> value != defaults?.names?.get(tag) }
    val original = when {
        defaults != null -> category.name
        category.originalLanguage == null && !new -> category.name
        else -> names[category.originalLanguage] ?: names[active.tag] ?: names.values.firstOrNull().orEmpty()
    }
    val origin = when {
        defaults != null || !new && category.originalLanguage == null -> category.originalLanguage
        category.originalLanguage in names -> category.originalLanguage
        active.tag in names -> active.tag
        else -> names.keys.firstOrNull()
    }
    val descriptionFields = mapOf("en" to enDescription, "ru" to ruDescription, "sr" to srDescription)
    val descriptionOverrides = descriptionFields.mapValues { it.value.trim() }.filterValues(String::isNotEmpty)
    val edited = category.copy(name = original, originalLanguage = origin, localizedNames = overrides,
        localizedDescriptions = descriptionOverrides.takeIf { it.isNotEmpty() || category.localizedDescriptions != null },
        icon = icon, color = color, type = type,
        order = if (new) (existing.filter { it.type == type }.maxOfOrNull(Category::order) ?: -1) + 1 else category.order)
    val enabled = original.isNotBlank() && names.values.all { it.length <= 80 } &&
        descriptionOverrides.values.all { it.length <= CATEGORY_DESCRIPTION_LIMIT }

    @Composable
    fun languageFields(language: CategoryLanguage) {
        val value = fields.getValue(language.tag)
        val fallback = defaults?.names?.get(language.tag) ?: original
        OutlinedTextField(value, {
            when (language) {
                CategoryLanguage.EN -> en = it
                CategoryLanguage.RU -> ru = it
                CategoryLanguage.SR -> sr = it
            }
        }, label = { Text(stringResource(R.string.category_name_language, language.label())) },
            supportingText = if (value.isBlank() && fallback.isNotBlank()) {
                { Text(stringResource(R.string.category_fallback_name, fallback)) }
            } else null,
            singleLine = true, isError = value.trim().length > 80,
            modifier = Modifier.fillMaxWidth().testTag("category-name-${language.tag}"))
        val description = descriptionFields.getValue(language.tag)
        OutlinedTextField(description, {
            when (language) {
                CategoryLanguage.EN -> enDescription = it
                CategoryLanguage.RU -> ruDescription = it
                CategoryLanguage.SR -> srDescription = it
            }
        }, label = { Text(stringResource(R.string.category_description_language, language.label())) },
            supportingText = {
                Text(if (description.isBlank() && defaults != null) stringResource(R.string.category_description_bundled)
                    else stringResource(R.string.category_description_length, description.trim().length, CATEGORY_DESCRIPTION_LIMIT))
            },
            minLines = 2, maxLines = 4, isError = description.trim().length > CATEGORY_DESCRIPTION_LIMIT,
            modifier = Modifier.fillMaxWidth().testTag("category-description-${language.tag}"))
    }

    EditDialog(if (new) tr("Add category") else stringResource(R.string.category_edit), dismiss, enabled, {
        val duplicates = existing.any { other ->
            other.id != edited.id && other.deletedAt == null && other.type == type &&
                CategoryLanguage.entries.any { language ->
                    edited.displayName(language).categoryNameKey() == other.displayName(language).categoryNameKey()
                }
        }
        if (duplicates) duplicate = true else save(edited)
    }) {
        if (new) Select("Type", type, listOf(EntryType.EXPENSE, EntryType.INCOME), { it.label() },
            Modifier.fillMaxWidth()) { type = it }
        languageFields(active)
        val additional = CategoryLanguage.entries.filter { it != active }
        val available = additional.count { it.tag in names || it.tag in descriptionOverrides || defaults?.names?.containsKey(it.tag) == true }
        TextButton({ expanded = !expanded }, Modifier.testTag("category-additional-languages")) {
            Text(if (available == 0) stringResource(R.string.category_additional_languages)
                else stringResource(R.string.category_additional_count, available, additional.size))
        }
        if (expanded) additional.forEach { languageFields(it) }
        if (defaults != null && overrides.isNotEmpty()) {
            TextButton({ confirmReset = true }) { Text(stringResource(R.string.category_restore_names)) }
        }
        if (defaults != null && descriptionOverrides.isNotEmpty()) {
            TextButton({ confirmDescriptionReset = true }) {
                Text(stringResource(R.string.category_description_restore))
            }
        }
        IconColor(icon, { icon = it }, color, { color = it })
    }

    if (duplicate) Confirm(
        stringResource(R.string.category_duplicate_title), stringResource(R.string.category_duplicate_message),
        { duplicate = false }, stringResource(R.string.category_save_anyway)
    ) { duplicate = false; save(edited) }
    if (confirmReset) Confirm(
        stringResource(R.string.category_restore_names), stringResource(R.string.category_restore_names_message),
        { confirmReset = false }, stringResource(R.string.category_restore)
    ) {
        en = ""
        ru = ""
        sr = ""
        confirmReset = false
    }
    if (confirmDescriptionReset) Confirm(
        stringResource(R.string.category_description_restore), stringResource(R.string.category_description_restore_message),
        { confirmDescriptionReset = false }, stringResource(R.string.category_restore)
    ) {
        enDescription = ""
        ruDescription = ""
        srDescription = ""
        confirmDescriptionReset = false
    }
}

@Composable
internal fun RestoreCategoriesDialog(
    budgetId: String, current: List<Category>, dismiss: () -> Unit, restore: (Set<String>) -> Unit
) {
    val language = categoryLanguage()
    val missing = remember(current) { missingDefaults(current) }
    val previews = remember(budgetId, missing) { missing.associate { it.key to it.create(budgetId) } }
    var help by remember { mutableStateOf<Category?>(null) }
    val defaults = current.filter { it.defaultCategoryKey != null ||
        it.type == EntryType.EXPENSE && it.name.categoryNameKey() in setOf("toiletry", "toiletries") }
    val active = defaults.count { !it.archived && it.deletedAt == null }
    val archived = defaults.count { it.archived && it.deletedAt == null }
    var selected by remember(missing) { mutableStateOf(missing.mapTo(linkedSetOf(), DefaultCategory::key).toSet()) }

    AlertDialog(onDismissRequest = dismiss, title = { ResponsiveTitle(stringResource(R.string.category_restore_missing)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 390.dp)) {
                item { Text(stringResource(R.string.category_catalog_status, active, archived, missing.size)) }
                if (missing.isNotEmpty()) item {
                    Text(stringResource(R.string.category_restore_missing_message), Modifier.padding(vertical = 8.dp))
                }
                items(missing, key = DefaultCategory::key) { definition ->
                    val checked = definition.key in selected
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) {
                            selected = if (it) selected + definition.key else selected - definition.key
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(definition.names.getValue(language.tag))
                                Text(tr(definition.type.label()), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        val preview = previews.getValue(definition.key)
                        CategoryHelpButton(preview) { help = preview }
                    }
                }
            }
        }, dismissButton = { TextButton(dismiss) { Text(tr("Cancel")) } },
        confirmButton = { TextButton({ restore(selected) }, enabled = selected.isNotEmpty()) {
            Text(stringResource(R.string.category_restore))
        } })
    help?.let { CategoryHelpSheet(it, current) { help = null } }
}
