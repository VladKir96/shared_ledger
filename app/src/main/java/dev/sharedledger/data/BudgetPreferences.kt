package dev.sharedledger.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.currencyCodes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class TransactionDefault(val accountId: String? = null, val currency: String? = null)

@Serializable
internal data class BudgetSettings(
    val expense: TransactionDefault = TransactionDefault(),
    val income: TransactionDefault = TransactionDefault(),
    val savingsCurrency: String? = null
) {
    fun transaction(type: EntryType) = when (type) {
        EntryType.EXPENSE -> expense
        EntryType.INCOME -> income
        else -> TransactionDefault()
    }
}

@Singleton
class BudgetPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val preferences = context.getSharedPreferences("ledger.budget.preferences", Context.MODE_PRIVATE)
    private val revision = MutableStateFlow(0L)
    internal val changes = revision.asStateFlow()

    private fun key(user: String?, budget: String) = "${user.orEmpty()}/$budget"

    internal fun get(user: String?, budget: String): BudgetSettings =
        preferences.getString(key(user, budget), null)?.let { raw ->
            runCatching { ledgerJson.decodeFromString<BudgetSettings>(raw) }.getOrNull()
        } ?: BudgetSettings()

    internal fun observe(user: String?, budget: String) =
        revision.map { get(user, budget) }.distinctUntilChanged()

    @Synchronized
    internal fun edit(user: String?, budget: String, update: (BudgetSettings) -> BudgetSettings) {
        val next = update(get(user, budget))
        preferences.edit().putString(key(user, budget), ledgerJson.encodeToString(next)).apply()
        revision.update { it + 1 }
    }
}

internal fun transactionStartingValues(
    accounts: List<Account>, budget: Budget, type: EntryType, general: TransactionDefault, lastAccount: String?,
    entry: Entry? = null, template: Template? = null, originAccount: String? = null, originCurrency: String? = null
): TransactionDefault {
    val available = accounts.filter { it.budgetId == budget.id && it.deletedAt == null }
    fun usable(id: String?) = id?.takeIf { key -> available.any { it.id == key && !it.archived } }
    if (entry != null) {
        return TransactionDefault(entry.accountId.takeIf { key -> available.any { it.id == key } }
            ?: available.firstOrNull { !it.archived }?.id, entry.currency)
    }
    val useGeneral = type == EntryType.EXPENSE || type == EntryType.INCOME
    val account = usable(template?.accountId) ?: usable(originAccount) ?: general.accountId.takeIf { useGeneral }?.let(::usable)
        ?: usable(lastAccount) ?: available.firstOrNull { !it.archived }?.id
    val currency = if (useGeneral) listOf(template?.currency, originCurrency, general.currency)
        .firstOrNull { it != null && it in currencyCodes } ?: budget.currency else null
    return TransactionDefault(account, currency)
}
