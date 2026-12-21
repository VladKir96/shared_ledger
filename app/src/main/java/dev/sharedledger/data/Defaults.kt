package dev.sharedledger.data

import dev.sharedledger.domain.EntryType
import java.util.UUID

val categoryColors = listOf(0xFF427B62, 0xFFF1AE74, 0xFF9270AC, 0xFF5793AE, 0xFFD87D77, 0xFFD5AC56, 0xFF6986B5, 0xFF78A791)
val categoryIcons = listOf("basket", "dining", "coffee", "delivery", "home", "bill", "wifi", "phone", "train", "car", "fuel", "parking", "health", "pharmacy", "sports", "clothes", "beauty", "sofa", "devices", "film", "book", "travel", "gift", "pets", "child", "shield", "heart", "wallet", "work", "chart", "more")


internal enum class CategoryLanguage(val tag: String) {
    EN("en"), RU("ru"), SR("sr");

    companion object {
        fun resolve(tag: String): CategoryLanguage = entries.firstOrNull {
            it.tag.equals(tag.substringBefore('-').substringBefore('_'), ignoreCase = true)
        } ?: EN
    }
}

internal data class DefaultCategory(
    val key: String, val type: EntryType, val names: Map<String, String>, val icon: String, val order: Int,
    val legacyOrder: Int?, val legacyName: String
) {
    val color get() = categoryColors[(legacyOrder ?: order) % categoryColors.size]

    fun create(budget: String) = Category(
        id = UUID.nameUUIDFromBytes("sharedledger:category:$budget:$key".toByteArray(Charsets.UTF_8)).toString(),
        budgetId = budget, name = names.getValue("en"), type = type, icon = icon, color = color,
        order = order, defaultCategoryKey = key
    )
}

private class Catalog(private val type: EntryType) {
    val defaults = mutableListOf<DefaultCategory>()
    private var legacyOrder = 0

    fun add(key: String, en: String, ru: String, sr: String, icon: String, legacy: String? = en) {
        defaults += DefaultCategory("${type.name.lowercase()}_$key", type,
            mapOf("en" to en, "ru" to ru, "sr" to sr), icon, defaults.size,
            if (legacy != null) legacyOrder++ else null, legacy.orEmpty())
    }
}

internal val defaultCategoryCatalog =
    Catalog(EntryType.EXPENSE).apply {
        add("groceries", "Groceries", "Продукты", "Namirnice", "basket")
        add("restaurants", "Restaurants", "Рестораны", "Restorani", "dining")
        add("fast_food", "Fast Food", "Фастфуд", "Brza hrana", "dining", legacy = null)
        add("coffee", "Coffee & Cafés", "Кофе и кафе", "Kafa i kafići", "coffee", legacy = "Coffee")
        add("food_delivery", "Food Delivery", "Доставка еды", "Dostava hrane", "delivery")
        add("rent", "Rent", "Аренда жилья", "Kirija", "home")
        add("mortgage", "Mortgage", "Ипотека", "Stambeni kredit", "home")
        add("utilities", "Utilities", "Коммунальные услуги", "Komunalije", "bill")
        add("internet", "Internet", "Интернет", "Internet", "wifi")
        add("mobile_phone", "Mobile Phone", "Мобильная связь", "Mobilna telefonija", "phone")
        add("public_transport", "Public Transport", "Общественный транспорт", "Javni prevoz", "train")
        add("taxi", "Taxi", "Такси", "Taksi", "car")
        add("fuel", "Fuel", "Топливо", "Gorivo", "fuel")
        add("car_maintenance", "Car Maintenance", "Обслуживание автомобиля", "Održavanje automobila", "car")
        add("parking", "Parking", "Парковка", "Parking", "parking")
        add("healthcare", "Healthcare", "Медицина", "Zdravstvene usluge", "health")
        add("pharmacy", "Pharmacy", "Аптека", "Apoteka", "pharmacy")
        add("fitness_sports", "Fitness & Sports", "Фитнес и спорт", "Fitnes i sport", "sports")
        add("clothing", "Clothing", "Одежда", "Odeća", "clothes")
        add("beauty_personal_care", "Beauty & Personal Care", "Красота и уход", "Lepota i nega", "beauty")
        add("household", "Household", "Товары для дома", "Potrepštine za domaćinstvo", "home")
        add("furniture", "Furniture", "Мебель", "Nameštaj", "sofa")
        add("electronics", "Electronics", "Электроника", "Elektronika", "devices")
        add("entertainment", "Entertainment", "Развлечения", "Zabava", "film")
        add("subscriptions", "Subscriptions", "Подписки", "Pretplate", "bill")
        add("education", "Education", "Образование", "Obrazovanje", "book")
        add("travel", "Travel", "Путешествия", "Putovanja", "travel")
        add("gifts", "Gifts", "Подарки", "Pokloni", "gift")
        add("pets", "Pets", "Питомцы", "Kućni ljubimci", "pets")
        add("children", "Children", "Дети", "Deca", "child")
        add("insurance", "Insurance", "Страхование", "Osiguranje", "shield")
        add("taxes_fees", "Taxes & Fees", "Налоги и сборы", "Porezi i takse", "bill")
        add("charity", "Charity", "Благотворительность", "Dobrotvorne svrhe", "heart")
        add("toiletries", "Toiletries", "Средства гигиены", "Sredstva za higijenu", "beauty", legacy = null)
        add("other", "Other", "Прочие расходы", "Ostali troškovi", "more")
        add("tips", "Tips", "Чаевые", "Napojnice", "dining", legacy = null)
    }.defaults + Catalog(EntryType.INCOME).apply {
        add("salary", "Salary", "Зарплата", "Plata", "work")
        add("bonus", "Bonus", "Премия", "Bonus", "gift")
        add("freelance", "Freelance", "Фриланс", "Frilens", "devices")
        add("business", "Business Income", "Доход от бизнеса", "Prihod od poslovanja", "work")
        add("investments", "Investments", "Инвестиции", "Investicije", "chart")
        add("rental", "Rental Income", "Доход от аренды", "Prihod od izdavanja", "home", legacy = null)
        add("dividends_interest", "Dividends & Interest", "Дивиденды и проценты", "Dividende i kamate", "chart")
        add("gifts_received", "Gifts Received", "Полученные подарки", "Primljeni pokloni", "gift")
        add("refunds", "Refunds", "Возврат средств", "Povraćaj novca", "wallet")
        add("cashback", "Cashback", "Кешбэк", "Kešbek", "wallet")
        add("reimbursements", "Reimbursements", "Возмещение расходов", "Naknada troškova", "wallet")
        add("selling_items", "Selling Items", "Продажа вещей", "Prodaja stvari", "basket")
        add("other", "Other Income", "Прочие доходы", "Ostali prihodi", "more")
    }.defaults

internal val defaultCategoriesByKey = defaultCategoryCatalog.associateBy(DefaultCategory::key)

fun startingCategories(budget: String) = defaultCategoryCatalog.map { it.create(budget) }

internal fun Category.defaultDefinition() = defaultCategoriesByKey[defaultCategoryKey]?.takeIf { it.type == type }

internal fun resolveCategoryName(
    key: String?, original: String?, overrides: Map<String, String>?, language: CategoryLanguage
): String? = overrides?.get(language.tag)?.takeIf(String::isNotBlank)
    ?: defaultCategoriesByKey[key]?.names?.get(language.tag)
    ?: original?.takeIf(String::isNotBlank)
    ?: overrides?.get("en")?.takeIf(String::isNotBlank)
    ?: CategoryLanguage.entries.firstNotNullOfOrNull { overrides?.get(it.tag)?.takeIf(String::isNotBlank) }

internal fun Category.displayName(language: CategoryLanguage): String =
    resolveCategoryName(defaultDefinition()?.key, name, localizedNames, language) ?: when (language) {
        CategoryLanguage.EN -> "Uncategorized"
        CategoryLanguage.RU -> "Без категории"
        CategoryLanguage.SR -> "Bez kategorije"
    }

internal fun Category.searchNames(): Set<String> = buildSet {
    if (name.isNotBlank()) add(name)
    localizedNames?.values?.filterTo(this, String::isNotBlank)
    defaultDefinition()?.let {
        addAll(it.names.values)
        if (it.legacyName.isNotBlank()) add(it.legacyName)
        if (it.key == "expense_toiletries") add("Toiletry")
    }
}

internal fun String.categoryNameKey() =
    java.text.Normalizer.normalize(trim(), java.text.Normalizer.Form.NFC).lowercase()

internal fun defaultCategoryNamed(name: String, type: EntryType): DefaultCategory? {
    val query = name.categoryNameKey()
    if (query.isEmpty()) return null
    return defaultCategoryCatalog.singleOrNull { definition ->
        definition.type == type && (definition.names.values.any { it.categoryNameKey() == query } ||
            definition.legacyName.categoryNameKey() == query ||
            definition.key == "expense_toiletries" && query == "toiletry")
    }
}

/** Legacy IDs were random. Require the old seed cohort and exact metadata, never a name alone. */
internal fun identifyLegacyDefaults(categories: List<Category>): List<Category> {
    val knownKeys = categories.mapNotNullTo(hashSetOf(), Category::defaultCategoryKey)
    val matches = categories.filter { it.defaultCategoryKey == null }.mapNotNull { row ->
        val seed = defaultCategoryCatalog.firstOrNull {
            it.type == row.type && it.legacyOrder == row.order && it.legacyName == row.name &&
                it.icon == row.icon && it.color == row.color
        }
        seed?.let { row.id to it.key }
    }.groupBy({ it.second }, { it.first })
    if (matches.size + knownKeys.size < 8) return categories
    val byId = matches.mapNotNull { (key, ids) ->
        ids.singleOrNull()?.takeIf { key !in knownKeys }?.let { it to key }
    }.toMap()
    return categories.map { row -> byId[row.id]?.let { row.copy(defaultCategoryKey = it) } ?: row }
}

internal fun missingDefaults(categories: List<Category>): List<DefaultCategory> {
    val present = categories.mapNotNullTo(hashSetOf(), Category::defaultCategoryKey)
    // The old migration imported Toiletry as a custom name without historical seed metadata.
    // Count that alias as present without assigning a built-in identity to a custom record.
    if (categories.any { it.type == EntryType.EXPENSE && it.name.categoryNameKey() in setOf("toiletry", "toiletries") }) {
        present += "expense_toiletries"
    }
    return defaultCategoryCatalog.filter { it.key !in present }
}

internal fun normalizedCategoryNames(names: Map<String, String>?): Map<String, String>? = names?.let {
    require(it.keys.all { key -> CategoryLanguage.entries.any { lang -> lang.tag == key } })
    it.mapValues { (_, name) -> name.trim() }.filterValues(String::isNotEmpty)
        .mapValues { (_, name) -> name.cleanName() }
}
