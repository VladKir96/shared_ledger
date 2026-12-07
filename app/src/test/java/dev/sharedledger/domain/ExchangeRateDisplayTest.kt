package dev.sharedledger.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ExchangeRateDisplayTest {
    @Test fun roundsOrdinaryRatesAndPreservesSmallNonzeroRates() {
        val cases = mapOf(
            "106.80213456789" to "106.8021",
            "117.25000000000" to "117.25",
            "1.00000000000" to "1",
            "1234567.99999" to "1,234,568",
            "0.00936288088642659" to "0.009363",
            "0.000012345678" to "0.00001235",
            "0.000000000000000000000000000000000987654321" to "0.0000000000000000000000000000000009877"
        )
        cases.forEach { (stored, shown) -> assertEquals(shown, formatExchangeRate(stored.decimal(), Locale.US)) }
        assertEquals("117,25", formatExchangeRate("117.25".decimal(), Locale.FRANCE))
    }

    @Test fun displaysTheReciprocalOfTheFullPrecisionRate() {
        val rate = "0.00936288088642659279778393351800554".decimal()
        assertEquals("1 USD ≈ 106.8047 RSD", exchangeRateText(rate, "RSD", "USD",
            inverse = true, approximate = true, locale = Locale.US))
        assertEquals("1 RSD = 0.009363 USD", exchangeRateText(rate, "RSD", "USD", locale = Locale.US))
        assertEquals("0.00936288088642659279778393351800554", rate.toPlainString())
    }
}
