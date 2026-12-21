package dev.sharedledger.data

import dev.sharedledger.sync.CATEGORY_BASE
import dev.sharedledger.sync.needsCategorySchema
import dev.sharedledger.sync.rebaseCategory
import dev.sharedledger.sync.withLegacyNames
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CategoryHelpTest {
    @Test fun everyDefaultHasThreeOfflineDescriptionsAndExamplesWithValidRelatedKeys() {
        assertEquals(defaultCategoriesByKey.keys, defaultCategoryHelp.keys)
        assertEquals(49, defaultCategoryHelp.size)
        assertEquals(147, defaultCategoryHelp.values.sumOf { it.translations.size })
        for ((key, info) in defaultCategoryHelp) {
            assertEquals(CategoryLanguage.entries.toSet(), info.translations.keys)
            assertEquals(3, info.translations.values.map { it.description }.toSet().size)
            assertTrue(info.translations.values.all { text ->
                text.description.isNotBlank() && text.examples.size >= 2 && text.examples.all(String::isNotBlank)
            })
            assertTrue(info.related.all { it != key && it in defaultCategoryHelp })
        }
    }

    @Test fun resolutionUsesOverrideThenBundleOrOriginalLanguageAndCustomCanRemoveHelp() {
        val grocery = startingCategories("budget").first()
        val edited = grocery.copy(localizedDescriptions = mapOf("ru" to "Покупки для дома"))
        assertEquals("Покупки для дома", edited.description(CategoryLanguage.RU))
        assertEquals(grocery.description(CategoryLanguage.SR), edited.description(CategoryLanguage.SR))
        val custom = grocery.copy(defaultCategoryKey = null, originalLanguage = "ru",
            localizedDescriptions = mapOf("en" to "Food", "ru" to "Домашняя еда"))
        assertEquals("Домашняя еда", custom.description(CategoryLanguage.SR))
        assertEquals("Food", custom.description(CategoryLanguage.EN))
        val removed = custom.copy(localizedDescriptions = emptyMap())
        assertFalse(removed.hasHelp())
        assertNull(removed.description(CategoryLanguage.EN))
        assertEquals(mapOf("sr" to "Prvi red\nDrugi red"),
            normalizedCategoryDescriptions(mapOf("sr" to " Prvi red\nDrugi red ", "ru" to " \n ")))
        assertThrows(IllegalArgumentException::class.java) {
            normalizedCategoryDescriptions(mapOf("en" to "a".repeat(CATEGORY_DESCRIPTION_LIMIT + 1)))
        }
    }

    @Test fun rebaseCombinesIndependentDescriptionAndNameEditsAndPreservesLegacyFields() {
        val original = startingCategories("budget").first().copy(localizedDescriptions = mapOf("en" to "Old"))
        val local = original.copy(localizedDescriptions = mapOf("en" to "New"))
        val server = original.copy(localizedNames = mapOf("sr" to "Hrana"),
            localizedDescriptions = mapOf("en" to "Old", "sr" to "Za kuću"))
        val body = JsonObject(ledgerJson.encodeToJsonElement(local).jsonObject +
            (CATEGORY_BASE to ledgerJson.encodeToJsonElement(original)))
        val change = PendingChange("category", local.id, local.budgetId, "op", body.toString(), 1)
        val merged = change.rebaseCategory(ledgerJson.encodeToJsonElement(server).jsonObject, 2)?.category
        assertEquals(mapOf("en" to "New", "sr" to "Za kuću"), merged?.localizedDescriptions)
        assertEquals(server.localizedNames, merged?.localizedNames)
        assertNull(change.rebaseCategory(ledgerJson.encodeToJsonElement(
            server.copy(localizedDescriptions = mapOf("en" to "Conflicting"))).jsonObject, 2))
        assertEquals(local.localizedDescriptions, original.copy(localizedDescriptions = null).withLegacyNames(local).localizedDescriptions)
        assertEquals(emptyMap<String, String>(), original.copy(localizedDescriptions = emptyMap()).withLegacyNames(local).localizedDescriptions)
        assertTrue(change.needsCategorySchema(JsonObject(ledgerJson.encodeToJsonElement(server).jsonObject - "localizedDescriptions")))
        assertFalse(change.needsCategorySchema(ledgerJson.encodeToJsonElement(server).jsonObject))
    }
}
