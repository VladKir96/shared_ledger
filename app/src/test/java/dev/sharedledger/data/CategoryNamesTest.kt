package dev.sharedledger.data

import dev.sharedledger.domain.EntryType
import dev.sharedledger.sync.CATEGORY_BASE
import dev.sharedledger.sync.rebaseCategory
import dev.sharedledger.sync.withLegacyNames
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CategoryNamesTest {
    @Test fun catalogHasCompleteLocalizedNamesAndStableBudgetSpecificIds() {
        val defaults = startingCategories("first")
        assertEquals(36, defaults.count { it.type == EntryType.EXPENSE })
        assertEquals(13, defaults.count { it.type == EntryType.INCOME })
        assertEquals(49, defaults.map { it.id }.toSet().size)
        assertEquals(49, defaults.mapNotNull { it.defaultCategoryKey }.toSet().size)
        assertEquals(defaults.map { it.id }, startingCategories("first").map { it.id })
        assertTrue(defaults.map { it.id }.intersect(startingCategories("second").map { it.id }.toSet()).isEmpty())
        assertEquals(147, defaultCategoryCatalog.sumOf { definition ->
            definition.names.count { it.value.isNotBlank() && it.value.length <= 80 }
        })
        assertEquals(listOf("Groceries", "Продукты", "Namirnice"),
            CategoryLanguage.entries.map(defaults.first()::displayName))
        assertEquals("expense_toiletries", defaultCategoryNamed("  TOILETRY  ", EntryType.EXPENSE)?.key)
        assertEquals("expense_coffee", defaultCategoryNamed("Coffee", EntryType.EXPENSE)?.key)
    }

    @Test fun languageAliasesFallbackAndUnicodeNames() {
        val ru = Category("custom", "budget", "Бадминтон", EntryType.EXPENSE, "sports", 1, originalLanguage = "ru",
            localizedNames = normalizedCategoryNames(mapOf("ru" to "  Бадминтон ", "en" to " ", "sr" to "Badminton")))
        assertEquals("Бадминтон", ru.displayName(CategoryLanguage.resolve("en-GB")))
        assertEquals("Бадминтон", ru.displayName(CategoryLanguage.resolve("ru-RU")))
        assertEquals("Badminton", ru.displayName(CategoryLanguage.resolve("sr-Latn-RS")))
        assertEquals(CategoryLanguage.SR, CategoryLanguage.resolve("sr-RS"))
        assertEquals(setOf("бадминтон", "badminton"), ru.searchNames().mapTo(hashSetOf(), String::categoryNameKey))
        assertEquals("Štednja", normalizedCategoryNames(mapOf("sr" to "\tŠtednja "))?.get("sr"))
        assertThrows(IllegalArgumentException::class.java) { normalizedCategoryNames(mapOf("ru" to "т".repeat(81))) }
    }

    @Test fun bilingualChangesRebaseAndSameLanguageChangesRemainConflicts() {
        val original = startingCategories("budget").first()
        val local = original.copy(localizedNames = mapOf("ru" to "Продукты питания"))
        val remote = original.copy(localizedNames = mapOf("sr" to "Hrana"), updatedAt = 500L)
        val change = PendingChange("category", original.id, original.budgetId, "local", JsonObject(
            ledgerJson.encodeToJsonElement(local).jsonObject + (CATEGORY_BASE to ledgerJson.encodeToJsonElement(original))
        ).toString(), 1)
        val merged = requireNotNull(change.rebaseCategory(ledgerJson.encodeToJsonElement(remote).jsonObject, 2))
        assertEquals("Продукты питания", merged.category.displayName(CategoryLanguage.RU))
        assertEquals("Hrana", merged.category.displayName(CategoryLanguage.SR))
        assertEquals(2L, merged.pending?.baseVersion)
        assertNull(change.rebaseCategory(ledgerJson.encodeToJsonElement(remote.copy(
            localizedNames = mapOf("ru" to "Покупки"))).jsonObject, 2))
        val oldPayload = original.copy(defaultCategoryKey = null)
        assertEquals(local.localizedNames, oldPayload.withLegacyNames(local).localizedNames)
        assertEquals(original.defaultCategoryKey, oldPayload.withLegacyNames(local).defaultCategoryKey)
        assertEquals(emptyMap<String, String>(), oldPayload.copy(localizedNames = emptyMap()).withLegacyNames(local).localizedNames)
    }

    @Test fun identicalRestoresDoNotOverwriteServerEdits() {
        val local = startingCategories("budget").first()
        val remote = local.copy(icon = "home", archived = true, localizedNames = mapOf("sr" to "Hrana"))
        val change = PendingChange("category", local.id, local.budgetId, "local", ledgerJson.encodeToJsonElement(local).toString(), 0)
        val merged = change.rebaseCategory(ledgerJson.encodeToJsonElement(remote).jsonObject, 2)
        assertEquals(remote, merged?.category)
        assertNull(merged?.pending)
    }
}
