package dev.sharedledger.data

import androidx.room.withTransaction
import dev.sharedledger.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

data class Ledger(
    val accounts: List<Account> = emptyList(),
    val categories: List<Category> = emptyList(),
    val entries: List<Entry> = emptyList(),
    val rules: List<Rule> = emptyList(),
    val members: List<Member> = emptyList(),
    val plans: List<PlanningRecord> = emptyList(),
    val adjustments: List<BalanceAdjustment> = emptyList()
) {
    internal val accountEntries get() = if (adjustments.isEmpty()) entries else entries + adjustments.map(BalanceAdjustment::historyEntry)
}

data class EntryDraft(
    val type: EntryType, val amount: BigDecimal, val date: LocalDate, val accountId: String,
    val categoryId: String?, val currency: String, val note: String = "", val payer: String? = null,
    val destinationId: String? = null, val destinationAmount: BigDecimal? = null,
    val accountRate: BigDecimal? = null, val budgetValuation: BudgetValuationEdit? = null,
    val bankAmount: BigDecimal? = null, val bankConfirmed: Boolean = false
)

@Singleton
class LedgerRepository @Inject constructor(val db: LedgerDatabase, private val rates: Rates) {
    val dao = db.ledger()
    val bankRates = BankRates(dao, rates)
    val principal = MutableStateFlow<String?>(null)

    fun observe(budget: String): Flow<Ledger> = combine(
        dao.accountsFlow(budget), dao.categoriesFlow(budget), dao.entriesFlow(budget), dao.rulesFlow(budget), dao.members(budget)
    ) { accounts, categories, entries, rules, members ->
        Ledger(accounts.filter { it.deletedAt == null }, categories.filter { it.deletedAt == null }, entries, rules, members)
    }.combine(dao.planningFlow(budget)) { ledger, records -> ledger.copy(plans = records) }
        .combine(dao.adjustmentsFlow(budget)) { ledger, rows -> ledger.copy(adjustments = rows.filter { it.deletedAt == null }) }
        .flowOn(Dispatchers.IO)

    suspend fun purgePrincipal(user: String) = db.withTransaction {
        dao.protectedBudgets(user).forEach { purgeBudget(it.id) }
        dao.removePrincipalChanges(user)
        dao.removeSyncCheckpoint(user)
    }

    suspend fun clearLocalData() = db.withTransaction {
        dao.localBudgets().forEach { purgeBudget(it.id) }
        dao.clearRates()
        dao.clearRateChecks()
        dao.clearRateSync()
        dao.put((dao.preferences() ?: Preferences()).copy(activeBudget = null, lastAccount = null))
    }

    internal suspend fun purgeBudget(budget: String, retainPending: Boolean = false) {
        if (!retainPending) dao.removeBudgetChanges(budget)
        dao.removeVersions(budget)
        dao.purge(budget)
    }

    suspend fun initialize() = db.withTransaction {
        if (dao.preferences() == null) {
            val budget = Budget(id(), "Personal", "RSD")
            addBudget(budget)
            dao.put(Preferences(activeBudget = budget.id))
        }
    }

    suspend fun preferences(change: (Preferences) -> Preferences) = db.withTransaction {
        dao.put(change(dao.preferences() ?: Preferences()))
    }

    suspend fun createBudget(name: String, currency: String, type: BudgetType, icon: String, color: Long, firstAccount: String) =
        db.withTransaction {
            val user = principal.value
            require(type == BudgetType.PERSONAL || user != null) { "Sign in to create a shared budget." }
            val budget = Budget(id(), name.cleanName(), currency.validCurrency(), type, icon, color,
                principal = user.takeIf { type == BudgetType.SHARED }, owner = user.takeIf { type == BudgetType.SHARED })
            addBudget(budget, firstAccount.takeIf { it.isNotBlank() }?.cleanName())
            dao.put((dao.preferences() ?: Preferences()).copy(activeBudget = budget.id))
        }

    private suspend fun addBudget(budget: Budget, firstAccount: String? = "Cash") {
        store(budget, budget)
        firstAccount?.let { store(budget, Account(id(), budget.id, it, budget.currency)) }
        startingCategories(budget.id).forEach { store(budget, it) }
    }

    suspend fun promote(budgetId: String) = db.withTransaction {
        val budget = writable(budgetId, true)
        val user = requireNotNull(principal.value) { "Sign in to sync this budget." }
        require(budget.principal == null) { "This budget is already connected." }
        val cloud = budget.copy(principal = user, owner = user, updatedAt = System.currentTimeMillis())
        store(cloud, cloud)
        dao.accounts(budgetId).forEach { store(cloud, it) }
        dao.categories(budgetId).forEach { store(cloud, it) }
        dao.rules(budgetId).forEach { store(cloud, it.copy(creator = user, payer = user)) }
        dao.entries(budgetId).forEach { store(cloud, it.copy(creator = user, payer = user)) }
        dao.adjustments(budgetId).filter { it.deletedAt == null }.forEach { store(cloud, it.copy(creator = user), imported = true) }
        dao.planning(budgetId).filter { it.deletedAt == null }.forEach {
            store(cloud, it.copy(creator = user, shared = it.kind == PlanKind.LIMIT))
        }
    }

    suspend fun updateBudget(value: Budget) = db.withTransaction {
        val previous = writable(value.id, true)
        val currency = value.currency.validCurrency()
        val updated = previous.copy(name = value.name.cleanName(), color = value.color, icon = value.icon,
            currency = currency, updatedAt = System.currentTimeMillis(), deletedAt = value.deletedAt)
        store(updated, updated)
        if (previous.currency != currency) {
            dao.entries(value.id).filter { it.deletedAt == null && it.type != EntryType.TRANSFER }.forEach { entry ->
                val conversion = rates.convert(entry.amount.decimal(), entry.currency, currency, LocalDate.parse(entry.date), false)
                store(updated, entry.copy(budgetCurrency = currency, budgetAmount = conversion?.amount,
                    budgetRate = conversion?.rate, budgetRateDate = conversion?.date,
                    budgetRateSource = conversion?.source, budgetRateConfirmedAt = null, updatedAt = updated.updatedAt))
            }
        }
    }

    suspend fun saveAccount(value: Account) = db.withTransaction {
        val budget = writable(value.budgetId, true)
        val old = dao.account(value.id)
        require(old == null || old.budgetId == budget.id)
        val currency = value.currency.validCurrency()
        require(old == null || old.currency == currency ||
            dao.entries(budget.id).none { it.accountId == value.id || it.destinationId == value.id } &&
            dao.adjustments(budget.id).none { it.accountId == value.id }) {
            "Create a new account to use a different currency once this account has transactions."
        }
        val opening = requireNotNull(parseMoney(value.opening)) { "Enter a valid opening balance." }
        store(budget, value.copy(name = value.name.cleanName(), opening = opening.forCurrency(currency).storage(),
            updatedAt = System.currentTimeMillis()))
    }

    suspend fun saveBalanceAdjustment(budgetId: String, accountId: String, effective: ZonedDateTime, actual: BigDecimal,
                                      expected: BigDecimal, expectedDayEnd: BigDecimal, note: String, adjustmentId: String? = null,
                                      reviewOperation: String? = null) = db.withTransaction {
        val budget = writable(budgetId)
        val account = requireNotNull(dao.account(accountId)?.takeIf { it.budgetId == budgetId && it.deletedAt == null })
        require(!account.archived || adjustmentId != null) { "Choose an active account." }
        val stamp = effective.toInstant().toEpochMilli()
        require(stamp in 0..System.currentTimeMillis()) { "Choose a date and time no later than now." }
        require(note.length <= 2000 && parseMoney(actual.storage()) != null) { "Enter a valid actual balance." }
        val key = adjustmentId ?: id()
        val prior = dao.adjustment(key)
        val pending = dao.pending("adjustment", key)
        require(prior == null || prior.accountId == accountId && prior.budgetId == budgetId && prior.deletedAt == null)
        require(adjustmentId == null || prior != null || reviewOperation != null)
        require(pending == null || pending.principal == budget.principal)
        require(pending?.remoteVersion == null && reviewOperation == null ||
            pending?.remoteVersion != null && pending.budgetId == budgetId && pending.operationId == reviewOperation) {
            "Review the conflicting adjustment before saving."
        }
        val baseline = balanceForAdjustment(account, dao.entries(budgetId), dao.adjustments(budgetId),
            effective.toLocalDate(), stamp, key)
        require(baseline.pending == 0) { "Finish pending account conversions before adjusting the balance." }
        require(baseline.value.compareTo(expected) == 0 && baseline.dayEnd.compareTo(expectedDayEnd) == 0) {
            "The calculated balance changed. Review the adjustment and try again."
        }
        val delta = actual.forCurrency(account.currency) - baseline.value
        require(delta.signum() != 0 && delta.precision() - delta.scale() <= 20) { "Enter a different actual balance." }
        val now = System.currentTimeMillis()
        if (reviewOperation != null) dao.removePending("adjustment", key)
        store(budget, BalanceAdjustment(key, budget.id, account.id, account.currency, delta.storage(), baseline.value.storage(),
            effective.toLocalDate().toString(), stamp, effective.zone.id, note.trim(), prior?.creator ?: budget.principal,
            prior?.createdAt ?: now, now), adjustmentDayEnd = baseline.dayEnd)
    }

    suspend fun deleteBalanceAdjustment(value: BalanceAdjustment) = db.withTransaction {
        val budget = writable(value.budgetId)
        val current = dao.adjustment(value.id)?.takeIf { it.budgetId == budget.id && it.deletedAt == null }
            ?: return@withTransaction
        require(dao.pending("adjustment", current.id)?.remoteVersion == null) { "Review the conflicting adjustment before saving." }
        val now = System.currentTimeMillis()
        store(budget, current.copy(deletedAt = now, updatedAt = now))
    }

    suspend fun saveCategory(value: Category, editingBase: Category? = null) = db.withTransaction {
        val budget = writable(value.budgetId, true)
        require(value.type.isCashFlow)
        val previous = dao.category(value.id)
        require(previous == null || previous.budgetId == budget.id && previous.type == value.type)
        require(previous?.defaultCategoryKey == null || previous.defaultCategoryKey == value.defaultCategoryKey ||
            editingBase?.let { it.id == value.id && it.defaultCategoryKey == value.defaultCategoryKey } == true)
        require(value.defaultCategoryKey == null || value.defaultDefinition() != null)
        require(value.originalLanguage == null || CategoryLanguage.entries.any { it.tag == value.originalLanguage })
        val draft = if (previous == null || editingBase == null) value else {
            require(previous.id == editingBase.id)
            val overrides = previous.localizedNames.orEmpty().toMutableMap()
            for (language in CategoryLanguage.entries) {
                val tag = language.tag
                val edited = value.localizedNames?.get(tag)
                if (edited != editingBase.localizedNames?.get(tag)) {
                    if (edited == null) overrides.remove(tag) else overrides[tag] = edited
                }
            }
            previous.copy(
                name = if (value.name != editingBase.name) value.name else previous.name,
                originalLanguage = if (value.originalLanguage != editingBase.originalLanguage) value.originalLanguage else previous.originalLanguage,
                localizedNames = overrides,
                icon = if (value.icon != editingBase.icon) value.icon else previous.icon,
                color = if (value.color != editingBase.color) value.color else previous.color
            )
        }
        store(budget, draft.copy(name = draft.name.cleanName(), localizedNames = normalizedCategoryNames(draft.localizedNames),
            updatedAt = System.currentTimeMillis()), categoryBase = previous)
    }

    internal suspend fun restoreMissingCategories(budgetId: String, keys: Set<String>) = db.withTransaction {
        val budget = writable(budgetId, true)
        val current = dao.categories(budgetId)
        val nextOrder = current.groupBy(Category::type).mapValues { (_, rows) ->
            (rows.maxOf(Category::order).toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong())
        }.toMutableMap()
        for (definition in missingDefaults(current).filter { it.key in keys }) {
            val value = definition.create(budgetId)
            require(dao.category(value.id) == null) { "A category identifier already exists." }
            val order = nextOrder.getOrDefault(value.type, 0L)
            store(budget, value.copy(order = order.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
            nextOrder[value.type] = order + 1
        }
    }

    suspend fun reorder(categories: List<Category>) = db.withTransaction {
        categories.forEachIndexed { index, value ->
            if (value.order != index) saveCategory(value.copy(order = index))
        }
    }

    suspend fun merge(source: Category, destination: Category, archive: Boolean = true) = db.withTransaction {
        val budget = writable(source.budgetId, true)
        require(source.id != destination.id && destination.budgetId == budget.id && source.type == destination.type)
        require(dao.category(destination.id)?.let { !it.archived && it.deletedAt == null } == true)
        val now = System.currentTimeMillis()
        dao.entries(budget.id).filter { it.categoryId == source.id && it.deletedAt == null }
            .forEach { store(budget, it.copy(categoryId = destination.id, updatedAt = now)) }
        dao.rules(budget.id).filter { it.categoryId == source.id && it.deletedAt == null }
            .forEach { store(budget, it.copy(categoryId = destination.id, updatedAt = now)) }
        if (archive) saveCategory(source.copy(archived = true))
    }

    suspend fun saveEntry(budgetId: String, draft: EntryDraft, existingId: String? = null, allowOlder: Boolean = false, templateId: String? = null) =
        db.withTransaction {
            val budget = writable(budgetId)
            val account = requireNotNull(dao.account(draft.accountId)?.takeIf { it.budgetId == budget.id && it.deletedAt == null }) { "Choose an account." }
            val old = existingId?.let { requireNotNull(dao.entry(it)) { "This transaction is no longer available." } }
            require(old == null || old.budgetId == budget.id && old.deletedAt == null)
            store(budget, prepare(budget, account, draft, old, allowOlder))
            if (old == null && templateId != null && dao.plan(templateId)?.let {
                    it.kind == PlanKind.TEMPLATE && it.deletedAt == null && it.visibleIn(budget) && it.read<Template>().type == draft.type
                } == true) {
                dao.put(TemplateUsage(budget.id, templatePrincipal(principal.value), templateId, System.currentTimeMillis()))
            }
            dao.put((dao.preferences() ?: Preferences()).copy(lastAccount = account.id))
        }

    internal suspend fun budgetRate(pair: BudgetRatePair, day: LocalDate, previous: Entry?, useReference: Boolean,
                                    offline: Boolean): RateQuote? {
        if (pair.original == pair.budget) return RateQuote("1", day.toString(), "Same currency")
        if (!useReference) {
            pair.recorded(previous, day)?.let { return it }
            dao.latestBudgetRate(pair.budgetId, pair.accountId, pair.original, pair.budget, pair.direction, day.toString(), previous?.id)
                ?.let { return it.copy(source = LAST_CONFIRMED_BUDGET_RATE) }
        }
        val quote = rates.cached(pair.original, pair.budget, day, allowOlder = offline, includeManual = !useReference)
        return if (offline && quote != null && !quote.source.isManualBudgetRate())
            quote.copy(source = (CACHED_BUDGET_RATE_PREFIX + quote.source).take(120)) else quote
    }

    internal suspend fun prepare(budget: Budget, account: Account, draft: EntryDraft, old: Entry? = null,
                                 allowOlder: Boolean = false): Entry {
        require(draft.type != EntryType.BALANCE_ADJUSTMENT)
        val currency = draft.currency.validCurrency()
        val amount = old?.takeIf { it.currency == currency && it.amount.decimal().compareTo(draft.amount) == 0 }
            ?.amount?.decimal() ?: draft.amount.forCurrency(currency)
        require(amount.signum() > 0 && amount.precision() - amount.scale() <= 16) { "Enter a positive amount." }
        require(draft.note.length <= 2000) { "Keep notes under 2,000 characters." }
        require(!account.archived || account.id == old?.accountId) { "Choose an active account." }
        val payer = draft.payer ?: principal.value.takeIf { budget.principal != null }
        require(payer == null || payer == principal.value || payer == old?.payer || dao.member(budget.id, payer) != null) { "Choose a member of this budget." }
        val day = draft.date.toString()
        val accountConversion: Conversion?
        val budgetConversion: Conversion?
        val destination: Account?
        val destinationAmount: BigDecimal?
        val category: String?
        var bankConversion: BankConversion? = null
        var budgetRateConfirmedAt: Long? = null
        if (draft.type == EntryType.TRANSFER) {
            require(currency == account.currency) { "Use the source account's currency for a transfer." }
            destination = requireNotNull(draft.destinationId?.let { dao.account(it) }?.takeIf {
                it.budgetId == budget.id && it.id != account.id && it.deletedAt == null && (!it.archived || it.id == old?.destinationId)
            }) { "Choose another account in this budget." }
            destinationAmount = if (destination.currency == currency) amount else
                requireNotNull(draft.destinationAmount?.forCurrency(destination.currency)?.takeIf { it.signum() > 0 && it.precision() - it.scale() <= 16 }) {
                    "Enter the amount received by the destination account."
                }
            accountConversion = Conversion(amount.storage(), "1", day, "Same currency")
            budgetConversion = null
            category = null
        } else {
            val selected = draft.categoryId?.let { dao.category(it) }
            require(selected != null && selected.budgetId == budget.id && selected.type == draft.type &&
                selected.deletedAt == null && (!selected.archived || old?.categoryId == selected.id)) { "Choose a category." }
            category = selected.id
            destination = null
            destinationAmount = null
            require(draft.accountRate == null || draft.accountRate.signum() > 0) { "Exchange rates must be positive." }
            require(currency != budget.currency || draft.budgetValuation == null) { "This transaction is already in the budget currency." }
            val sameAccount = old?.takeIf { it.accountId == account.id && it.currency == currency && it.type == draft.type }
            val sameAmount = old?.currency == currency && old.amount.decimal().compareTo(amount) == 0
            val preserved = sameAccount?.takeIf { sameAmount && it.bankConversion?.source == BankSource.BANK_ACTUAL }
            val entered = draft.bankAmount ?: preserved?.accountAmount?.decimal()
            require(preserved == null || draft.bankConfirmed || preserved.accountAmount?.decimal()?.compareTo(entered) == 0) {
                "Confirm the corrected bank amount before saving."
            }
            val actual = draft.bankConfirmed || preserved != null
            val manual = draft.accountRate.takeIf { entered == null }
            val plan = EntryRatePlan(currency, draft.date, account.currency, budget.currency, sameAccount)
            val pair = BankPair(budget.id, account.id, currency, account.currency, draft.type)
            val storedAccount = sameAccount?.takeIf { it.date == day && sameAmount && entered == null && manual == null }
            accountConversion = when {
                currency == account.currency -> Conversion(amount.storage(), "1", day, "Same currency")
                entered != null -> {
                    val exact = try {
                        entered.setScale(currencyScale(account.currency), RoundingMode.UNNECESSARY)
                    } catch (_: ArithmeticException) {
                        throw IllegalArgumentException("Use the account currency’s decimal precision.")
                    }
                    require(exact.signum() > 0 && exact.precision() - exact.scale() <= 16) { "Enter a positive account amount." }
                    val rate = effectiveBankRate(amount, exact)
                    bankConversion = if (actual) {
                        val unchanged = sameAccount?.takeIf { it.date == day && sameAmount &&
                            it.accountAmount?.decimal()?.compareTo(exact) == 0 && it.bankConversion?.source == BankSource.BANK_ACTUAL }
                        unchanged?.bankConversion ?: BankConversion(BankSource.BANK_ACTUAL, confirmedAt = System.currentTimeMillis())
                    } else BankConversion(BankSource.ENTERED_AMOUNT)
                    Conversion(exact.storage(), rate.storage(), day, if (actual) "Bank actual" else "Entered account amount")
                }
                storedAccount?.accountAmount != null -> {
                    bankConversion = storedAccount.bankConversion
                    Conversion(storedAccount.accountAmount, requireNotNull(storedAccount.accountRate),
                        requireNotNull(storedAccount.accountRateDate), requireNotNull(storedAccount.accountRateSource))
                }
                manual != null -> {
                    val quote = requireNotNull(plan.accountQuote(null, manual))
                    val converted = quote.convert(amount, account.currency)
                    if (converted.decimal().signum() > 0) {
                        bankConversion = BankConversion(BankSource.MANUAL_RATE)
                        Conversion(converted, quote.value, quote.date, quote.source)
                    } else {
                        bankConversion = BankConversion(BankSource.PENDING)
                        null
                    }
                }
                else -> {
                    val offer = bankRates.offer(pair, draft.date, old?.id, offline = allowOlder)
                    val estimate = offer?.amount(amount, account.currency)
                    bankConversion = offer?.conversion?.takeIf { estimate != null } ?: BankConversion(BankSource.PENDING)
                    if (offer != null && estimate != null) Conversion(estimate.storage(), offer.quote.value, offer.quote.date, offer.quote.source)
                    else if (sameAccount != null && sameAccount.bankConversion == null) plan.accountQuote(null, null)?.let {
                        val converted = it.convert(amount, account.currency)
                        converted.takeIf { value -> value.decimal().signum() > 0 }?.let { value ->
                            bankConversion = null
                            Conversion(value, it.value, it.date, it.source)
                        }
                    } else null
                }
            }
            val budgetPair = BudgetRatePair(budget.id, account.id, currency, budget.currency, draft.type)
            val recorded = budgetPair.recorded(old, draft.date)
            val valuation = draft.budgetValuation
            budgetConversion = if (valuation != null && valuation != BudgetValuationEdit.Reference) {
                budgetRateConfirmedAt = System.currentTimeMillis()
                requireNotNull(valuation.manualConversion(amount, budget.currency, draft.date)) {
                    "Enter a positive budget amount within the currency’s precision and supported range."
                }
            } else {
                val referenceOnly = valuation == BudgetValuationEdit.Reference
                val quote = budgetRate(budgetPair, draft.date, old, referenceOnly, allowOlder)
                require(!referenceOnly || quote != null) { "No reference rate is available for this date." }
                if (!referenceOnly && recorded != null) budgetRateConfirmedAt = old?.budgetRateConfirmedAt
                if (sameAmount && recorded != null && !referenceOnly) {
                    Conversion(requireNotNull(old?.budgetAmount), recorded.value, recorded.date, recorded.source)
                } else quote?.let {
                    requireNotNull(it.budgetConversion(amount, budget.currency)?.takeIf { conversion ->
                        budgetRateConfirmedAt == null || conversion.amount.decimal().signum() > 0
                    }) { "The budget amount is outside the supported range." }
                }
            }
        }
        return Entry(old?.id ?: id(), budget.id, account.id, category, draft.type, amount.storage(), currency, account.currency,
            budget.currency, day, accountConversion?.amount, budgetConversion?.amount, accountConversion?.rate,
            accountConversion?.date, accountConversion?.source, budgetConversion?.rate, budgetConversion?.date,
            budgetConversion?.source, draft.note.trim(), old?.creator ?: principal.value.takeIf { budget.principal != null }, payer,
            destination?.id, destination?.currency, destinationAmount?.storage(),
            destinationAmount?.divide(amount, MathContext.DECIMAL128)?.storage(), old?.ruleId,
            old?.createdAt ?: System.currentTimeMillis(), System.currentTimeMillis(), bankConversion = bankConversion,
            budgetRateConfirmedAt = budgetRateConfirmedAt)
    }

    internal suspend fun backfillRates(entryId: String) = db.withTransaction {
        val current = dao.entry(entryId) ?: return@withTransaction
        if (current.deletedAt != null || current.type == EntryType.TRANSFER ||
            current.accountAmount != null && current.budgetAmount != null) return@withTransaction
        val budget = dao.budget(current.budgetId) ?: return@withTransaction
        if (budget.deletedAt != null || budget.role == Role.VIEWER ||
            (budget.principal != null && budget.principal != principal.value) ||
            dao.pending("entry", current.id)?.remoteVersion != null) return@withTransaction
        val day = LocalDate.parse(current.date)
        val plan = EntryRatePlan(current.currency, day, current.accountCurrency, current.budgetCurrency, current)
        val offer = if (current.accountAmount == null && current.accountCurrency != current.currency)
            bankRates.offer(BankPair(current.budgetId, current.accountId, current.currency, current.accountCurrency, current.type), day, current.id)
                ?.takeIf { it.amount(current.amount.decimal(), current.accountCurrency) != null } else null
        val preferred = offer?.quote ?: if (current.accountAmount == null && current.bankConversion == null)
            plan.accountQuote(rates.cached(current.currency, current.accountCurrency, day), null) else null
        val budgetQuote = if (current.budgetAmount == null) rates.cached(current.currency, current.budgetCurrency, day) else null
        val filled = current.completeMissingRates(preferred, budgetQuote)
        val updated = if (offer != null) filled.copy(bankConversion = offer.conversion) else filled
        if (updated != current) store(budget, updated.copy(updatedAt = System.currentTimeMillis()), rateOnly = true)
    }

    suspend fun deleteEntry(entry: Entry) = db.withTransaction {
        val budget = writable(entry.budgetId)
        val current = requireNotNull(dao.entry(entry.id))
        require(current.budgetId == budget.id)
        if (current.deletedAt != null) return@withTransaction
        val now = System.currentTimeMillis()
        store(budget, current.copy(deletedAt = now, updatedAt = now))
    }

    internal suspend fun writable(budgetId: String, ownerOnly: Boolean = false): Budget {
        val budget = requireNotNull(dao.budget(budgetId)) { "This budget is unavailable." }
        require(budget.deletedAt == null && (budget.principal == null || budget.principal == principal.value)) { "This budget is unavailable." }
        require(budget.role == Role.OWNER || (!ownerOnly && budget.role == Role.EDITOR)) { "You have read-only access here." }
        return budget
    }

    internal suspend fun store(budget: Budget, value: LedgerRecord, rateOnly: Boolean = false, imported: Boolean = false,
                               payment: PaymentOccurrence? = null, adjustmentDayEnd: BigDecimal? = null,
                               shoppingBase: String? = null, categoryBase: Category? = null) {
        val (kind, encoded) = when (value) {
            is Budget -> { dao.put(value); "budget" to ledgerJson.encodeToString(value) }
            is Account -> { dao.put(value); "account" to ledgerJson.encodeToString(value) }
            is Category -> { dao.put(value); "category" to ledgerJson.encodeToString(value) }
            is Entry -> { dao.put(value); "entry" to ledgerJson.encodeToString(value) }
            is Rule -> { dao.put(value); "rule" to ledgerJson.encodeToString(value) }
            is PlanningRecord -> { dao.put(value); "planning" to ledgerJson.encodeToString(value) }
            is BalanceAdjustment -> { dao.put(value); "adjustment" to ledgerJson.encodeToString(value) }
            else -> error("Unknown record")
        }
        if (budget.principal != null) {
            val pending = dao.pending(kind, value.id)
            require(pending?.principal == null || pending.principal == budget.principal) {
                "This record has pending changes from another signed-in account."
            }
            val completion = payment?.let { ledgerJson.encodeToJsonElement(it) }
                ?: if (value is Entry && value.deletedAt == null && pending != null)
                    ledgerJson.parseToJsonElement(pending.body).jsonObject["paymentOccurrence"] else null
            val shoppingOriginal = shoppingBase?.let {
                if (pending == null) JsonPrimitive(it) else ledgerJson.parseToJsonElement(pending.body).jsonObject[SHOPPING_BASE]
            }
            val categoryOriginal = if (value !is Category) null else if (pending != null) {
                ledgerJson.parseToJsonElement(pending.body).jsonObject[dev.sharedledger.sync.CATEGORY_BASE]
            } else categoryBase?.let { ledgerJson.encodeToJsonElement(it) }
            val body = when {
                categoryOriginal != null -> JsonObject(ledgerJson.parseToJsonElement(encoded).jsonObject +
                    (dev.sharedledger.sync.CATEGORY_BASE to categoryOriginal)).toString()
                shoppingOriginal != null -> JsonObject(ledgerJson.parseToJsonElement(encoded).jsonObject +
                    (SHOPPING_BASE to shoppingOriginal)).toString()
                completion != null -> JsonObject(ledgerJson.parseToJsonElement(encoded).jsonObject +
                    ("paymentOccurrence" to completion)).toString()
                adjustmentDayEnd != null -> JsonObject(ledgerJson.parseToJsonElement(encoded).jsonObject +
                    ("expectedDayEnd" to JsonPrimitive(adjustmentDayEnd.storage()))).toString()
                value is BalanceAdjustment && imported -> JsonObject(ledgerJson.parseToJsonElement(encoded).jsonObject +
                    ("replay" to JsonPrimitive(true))).toString()
                else -> encoded
            }
            val operation = if (imported) importOperation(kind, body) else id()
            dao.put(PendingChange(kind, value.id, budget.id, operation, body,
                pending?.baseVersion ?: dao.version(kind, value.id) ?: 0,
                pending?.remoteVersion, pending?.remoteBody, rateOnly && pending?.rateOnly != false,
                kind !in setOf("planning", "adjustment") && (imported || pending?.imported == true), principal = budget.principal))
        }
    }
}

fun String.cleanName(): String = trim().also { require(it.length in 1..80) { "Use a name between 1 and 80 characters." } }
fun String.validCurrency(): String = also { require(it in currencyCodes) { "Choose a valid currency." } }
