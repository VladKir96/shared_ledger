package dev.sharedledger.domain

import dev.sharedledger.data.Account
import dev.sharedledger.data.RateQuote
import java.math.BigDecimal
import java.math.MathContext

internal data class TotalSavings(
    val total: BigDecimal,
    val negative: BigDecimal,
    val approximate: Boolean,
    val approximateNegative: Boolean,
    val missing: List<String>,
    val partialBalance: Boolean,
    val equivalents: Map<String, BigDecimal>,
    val distribution: Map<String, BigDecimal>
)

internal fun totalSavings(accounts: List<Account>, balances: Map<String, Balance>, currency: String,
                          rates: Map<String, RateQuote>): TotalSavings {
    var total = BigDecimal.ZERO
    var negative = BigDecimal.ZERO
    var approximate = false
    var approximateNegative = false
    var partialBalance = false
    val missing = sortedSetOf<String>()
    val equivalents = mutableMapOf<String, BigDecimal>()
    val positive = sortedMapOf<String, BigDecimal>()
    for (account in accounts.distinctBy(Account::id).filter { !it.archived && it.deletedAt == null }) {
        val balance = balances[account.id] ?: continue
        partialBalance = partialBalance || balance.pending > 0
        val foreign = account.currency != currency
        val rate = if (!foreign) BigDecimal.ONE else rates[account.currency]?.value?.decimal()
        if (rate == null) {
            if (balance.value.signum() != 0) missing += account.currency
            continue
        }
        val converted = balance.value * rate
        if (foreign) equivalents[account.id] = converted
        if (foreign && converted.signum() != 0) approximate = true
        total += converted
        when (converted.signum()) {
            -1 -> { negative += converted; approximateNegative = approximateNegative || foreign }
            1 -> positive[account.currency] = (positive[account.currency] ?: BigDecimal.ZERO) + converted
        }
    }
    val sum = positive.values.fold(BigDecimal.ZERO, BigDecimal::add)
    val distribution = positive.mapValues { (_, amount) -> amount.divide(sum, MathContext.DECIMAL128) }
    return TotalSavings(total, negative, approximate, approximateNegative, missing.toList(), partialBalance,
        equivalents, distribution)
}
