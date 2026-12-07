package dev.sharedledger.widget

import dev.sharedledger.data.Template
import dev.sharedledger.domain.EntryType
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetConfigTest {
    @Test fun oldAndInvalidConfigurationsUseTheBudgetCurrency() {
        val old = Json.decodeFromString<WidgetConfig>("""{"budgetId":"family","accountId":"USD-account"}""")
        assertEquals("RSD", old.expenseCurrency("RSD"))
        assertEquals("USD-account", old.accountId)
        assertEquals("RSD", old.copy(defaultCurrency = "unsupported").expenseCurrency("RSD"))
    }

    @Test fun independentWidgetCurrenciesRespectExplicitTemplates() {
        val first = WidgetConfig("family", "USD-account", defaultCurrency = "RSD")
        val second = first.copy(defaultCurrency = "EUR")
        val template = Template(type = EntryType.EXPENSE, categoryId = "food", accountId = "card", currency = "CHF")
        assertEquals("RSD", first.expenseCurrency("USD"))
        assertEquals("EUR", second.expenseCurrency("USD"))
        assertEquals("CHF", second.expenseCurrency("USD", template))
        assertEquals("EUR", second.expenseCurrency("USD", template.copy(currency = "")))
        val stored = Json.encodeToString(WidgetConfig.serializer(), second)
        assertEquals(second, Json.decodeFromString<WidgetConfig>(stored))
    }
}
