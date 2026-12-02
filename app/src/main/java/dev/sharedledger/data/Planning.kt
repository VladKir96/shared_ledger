package dev.sharedledger.data

import androidx.room.withTransaction
import dev.sharedledger.domain.*
import kotlinx.serialization.encodeToString
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

enum class PaymentDeletion { OCCURRENCE, FUTURE, SERIES }

class Planning @Inject constructor(private val repo: LedgerRepository, private val rates: Rates) {
    private val dao get() = repo.dao

    suspend fun saveTemplate(budgetId: String, id: String, item: Template, shared: Boolean) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        checkCategory(budgetId, item.categoryId, item.type)
        checkAccount(budgetId, item.accountId)
        val currency = item.currency.validCurrency()
        write(budget, id, PlanKind.TEMPLATE, item.copy(name = item.name.cleanName(),
            amount = item.amount?.let { positive(it, currency).storage() }, note = item.note.checkedNote()), shared)
    }

    suspend fun reorderTemplates(budgetId: String, ids: List<String>) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        require(ids.distinct().size == ids.size)
        ids.forEachIndexed { index, id ->
            val old = active(budget, id, PlanKind.TEMPLATE)
            val item = old.read<Template>()
            if (item.order != index) write(budget, id, old.kind, item.copy(order = index), old.shared)
        }
    }

    suspend fun saveLimit(budgetId: String, id: String, item: SpendingLimit, futureOnly: Boolean = false,
                          today: LocalDate = LocalDate.now()) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        checkCategory(budgetId, item.categoryId, EntryType.EXPENSE)
        require(item.currency == budget.currency)
        val start = LocalDate.parse(item.start)
        val end = item.end?.let(LocalDate::parse)
        require((end == null || end >= start) && (item.period != LimitPeriod.CUSTOM || end != null)) {
            "Check the start and end dates."
        }
        require(item.thresholds.all { it in setOf(80, 90, 100) })
        val old = dao.plan(id)?.let { active(budget, id, PlanKind.LIMIT).read<SpendingLimit>() }
        val window = old?.window(today)
        require(old == null || !old.repeats || old.effectiveEnd() >= today ||
            item.copy(archived = old.archived, replaces = old.replaces) == old) {
            "Add a new limit to keep the completed periods unchanged."
        }
        val cut = window?.let { if (futureOnly) requireNotNull(it.to).plusDays(1) else requireNotNull(it.from) }
        val split = old != null && cut != null && cut > LocalDate.parse(old.start)
        val replacement = item.copy(amount = positive(item.amount, budget.currency).storage(),
            start = cut?.let { maxOf(it, start).toString() } ?: item.start, replaces = if (split) id else old?.replaces)
        require(replacement.end == null || replacement.end >= replacement.start) { "Check the start and end dates." }
        require(records(budget, PlanKind.LIMIT).filter { it.id != id }
            .none { limitsOverlap(it.read(), replacement) }) { "This category already has an overlapping spending limit." }
        if (split) {
            val before = requireNotNull(cut).minusDays(1)
            write(budget, id, PlanKind.LIMIT, requireNotNull(old).copy(end = before.toString()), budget.principal != null)
        }
        write(budget, if (split) id() else id, PlanKind.LIMIT, replacement, budget.principal != null)
    }

    suspend fun saveGoal(budgetId: String, id: String, item: SavingsGoal, shared: Boolean, release: Boolean = false) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val currency = item.currency.validCurrency()
        item.targetDate?.let(LocalDate::parse)
        item.accountId?.let { checkAccount(budgetId, it) }
        val old = dao.plan(id)?.let { active(budget, id, PlanKind.GOAL) }
        if (old != null && (records(budget, PlanKind.CONTRIBUTION).any { it.read<GoalContribution>().goalId == id } ||
            records(budget, PlanKind.ALLOCATION).any { it.read<GoalAllocation>().goalId == id })) {
            require(old.shared == shared && old.read<SavingsGoal>().currency == currency) {
                "Visibility and currency are fixed once a goal has contributions."
            }
        }
        write(budget, id, PlanKind.GOAL, item.copy(name = item.name.cleanName(), description = item.description.checkedNote(),
            amount = positive(item.amount, currency).storage()), shared)
        if (release) releaseAllocations(budget, id)
    }

    suspend fun saveAllocation(budgetId: String, id: String, goalId: String, accountId: String, amount: String) =
        repo.db.withTransaction {
            val budget = repo.writable(budgetId)
            val goal = active(budget, goalId, PlanKind.GOAL)
            val previous = dao.plan(id)
            require(previous == null || previous.visibleIn(budget) && previous.deletedAt == null)
            require(dao.pending("planning", id)?.remoteVersion == null) { "Resolve the allocation conflict before editing." }
            val old = previous?.takeIf { it.kind == PlanKind.ALLOCATION }?.read<GoalAllocation>()
            val legacy = previous?.takeIf { it.kind == PlanKind.CONTRIBUTION }?.read<GoalContribution>()
            require(previous == null || old?.goalId == goalId || legacy?.goalId == goalId && legacy.amount.decimal().signum() > 0)
            val account = requireNotNull(dao.account(accountId)?.takeIf { it.budgetId == budgetId && it.deletedAt == null })
            val value = positive(amount, account.currency)
            val sameAllocation = old?.takeIf { it.accountId == accountId && it.currency == account.currency }
            val reducing = sameAllocation != null && value <= sameAllocation.amount.decimal()
            require(reducing || (!account.archived && goal.read<SavingsGoal>().status == GoalStatus.ACTIVE)) {
                "Choose an active account and goal."
            }
            val plans = dao.planning(budgetId).filter { it.deletedAt == null && it.visibleIn(budget) }
            val balances = dao.entries(budgetId) + dao.adjustments(budgetId).map(BalanceAdjustment::historyEntry)
            val capacity = allocationCapacity(accountBalance(account, balances, allocationDay()), account.id,
                plans.activeGoalAllocations().filter { it.second.currency == account.currency }.map { it.first.id to it.second },
                dao.privateReservations(budgetId).forBudget(budget), id)
            require(capacity.allows(value)) { "This allocation exceeds the available account funds." }
            val item = GoalAllocation(goalId, accountId, account.currency, value.storage(), old?.legacy ?: legacy)
            if (legacy != null) {
                repo.store(budget, requireNotNull(previous).copy(kind = PlanKind.ALLOCATION,
                    payload = ledgerJson.encodeToString(item), updatedAt = System.currentTimeMillis()))
            } else {
                write(budget, id, PlanKind.ALLOCATION, item, goal.shared)
            }
        }

    suspend fun releaseGoalAllocations(budgetId: String, goalId: String) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        active(budget, goalId, PlanKind.GOAL)
        releaseAllocations(budget, goalId)
    }

    private suspend fun releaseAllocations(budget: Budget, goalId: String) {
        records(budget, PlanKind.ALLOCATION).filter { it.read<GoalAllocation>().goalId == goalId }
            .forEach { tombstone(budget, it) }
    }

    suspend fun migrateLocalAllocations(budgetId: String) = repo.db.withTransaction {
        val budget = dao.budget(budgetId)?.takeIf { it.principal == null && it.deletedAt == null } ?: return@withTransaction
        val plans = dao.planning(budget.id).filter { it.deletedAt == null }
        val goals = plans.filter { it.kind == PlanKind.GOAL }.mapTo(hashSetOf(), PlanningRecord::id)
        val accounts = dao.accounts(budget.id).filter { it.deletedAt == null }.associateBy(Account::id)
        val legacy = plans.filter { it.kind == PlanKind.CONTRIBUTION }.map { it to it.read<GoalContribution>() }
        val goalsWithWithdrawals = legacy.filter { it.second.amount.decimal().signum() < 0 }.mapTo(hashSetOf()) { it.second.goalId }
        for ((record, item) in legacy) {
            val account = accounts[item.accountId] ?: continue
            if (item.goalId !in goals || item.goalId in goalsWithWithdrawals || item.currency != account.currency || item.amount.decimal().signum() <= 0) continue
            val allocation = GoalAllocation(item.goalId, account.id, account.currency, item.amount, item)
            dao.put(record.copy(kind = PlanKind.ALLOCATION, payload = ledgerJson.encodeToString(allocation)))
        }
    }

    suspend fun saveContribution(budgetId: String, id: String, goalId: String, amount: String, currency: String,
                                 rate: String, date: LocalDate, note: String, accountId: String?, entryId: String?) =
        repo.db.withTransaction {
            val budget = repo.writable(budgetId)
            val parent = active(budget, goalId, PlanKind.GOAL)
            val goal = parent.read<SavingsGoal>()
            require(goal.status != GoalStatus.ARCHIVED) { "Reopen the goal before recording a contribution." }
            currency.validCurrency()
            accountId?.let { checkAccount(budgetId, it) }
            val raw = requireNotNull(parseCurrencyInput(amount)).forCurrency(currency)
            val quote = if (currency == goal.currency) BigDecimal.ONE else requireNotNull(parseValuationRate(rate)) {
                "Confirm an exchange rate for this contribution."
            }
            val converted = raw.multiply(quote, MathContext.DECIMAL128).forCurrency(goal.currency)
            require(converted.abs().isBudgetMagnitude()) { "Enter a valid contribution amount." }
            val previous = dao.plan(id)?.let { active(budget, id, PlanKind.CONTRIBUTION).read<GoalContribution>() }
            require(previous == null || previous.goalId == goalId)
            val contributions = records(budget, PlanKind.CONTRIBUTION).filter { it.id != id }.map { it.read<GoalContribution>() }
            val balance = contributions.filter { it.goalId == goalId }
                .fold(converted) { total, current -> total + current.goalAmount.decimal() }
            require(balance.signum() >= 0) { "The withdrawal exceeds the amount allocated to this goal." }
            if (entryId != null) {
                val entry = requireNotNull(dao.entry(entryId))
                require(converted.signum() > 0 && entry.budgetId == budgetId && entry.deletedAt == null &&
                    entry.type == EntryType.TRANSFER && (goal.accountId == null || entry.destinationId == goal.accountId) &&
                    contributions.none { it.entryId == entryId }) { "Choose an unused transfer into the savings account." }
            }
            write(budget, id, PlanKind.CONTRIBUTION, GoalContribution(goalId, raw.storage(), currency, converted.storage(),
                quote.storage(), date.toString(), note.checkedNote(), accountId, entryId, previous?.originalContributor), parent.shared)
        }

    suspend fun savePayment(budgetId: String, id: String, item: PlannedPayment, shared: Boolean) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        checkCategory(budgetId, item.categoryId, item.type)
        item.accountId?.let { checkAccount(budgetId, it) }
        val start = LocalDate.parse(item.start)
        require(item.end == null || LocalDate.parse(item.end) >= start) { "Check the start and end dates." }
        require(item.interval in 1..366 && (item.reminderDays == null || item.reminderDays in 0..365))
        require(item.assignee == null || shared && dao.member(budgetId, item.assignee)?.active == true) {
            "Choose an active budget member."
        }
        val old = dao.plan(id)?.let { active(budget, id, PlanKind.PAYMENT) }
        val prior = old?.read<PlannedPayment>()
        require(prior?.retired != true) { "This payment is no longer available." }
        if (old != null && records(budget, PlanKind.OCCURRENCE).any { it.read<PaymentOccurrence>().paymentId == id }) {
            require(old.shared == shared && item.start == prior?.start && item.frequency == prior.frequency &&
                item.interval == prior.interval && item.type == prior.type) { "Create a new payment to change an executed schedule." }
        }
        val config = item.reminders()
        require(validReminderOffsets(config.offsets) && (!config.enabled || !config.reviewRequired && config.offsets.isNotEmpty())) {
            "Add at least one valid reminder."
        }
        require(runCatching { LocalTime.parse(config.localTime).toString() == config.localTime &&
            config.localTime.length == 5 && config.zone in ZoneId.getAvailableZoneIds() }.getOrDefault(false)) {
            "Choose a valid notification time and time zone."
        }
        val previous = prior?.reminders()
        val mode = if (shared && budget.type == BudgetType.SHARED) config.mode else ReminderRecipients.CREATOR
        val eligible = if (mode != ReminderRecipients.SELECTED) emptySet() else config.members
        require(eligible.size <= 100 && (!config.enabled || mode != ReminderRecipients.SELECTED || eligible.isNotEmpty()) &&
            eligible.all { member -> dao.member(budgetId, member)?.active == true || member in previous?.members.orEmpty() }) {
            "Choose active members to receive this reminder."
        }
        val onlyUser = if (mode != ReminderRecipients.CREATOR || budget.principal == null) null
            else config.onlyUser?.takeIf { it == previous?.onlyUser } ?: budget.principal
        val currency = item.currency.validCurrency()
        write(budget, id, PlanKind.PAYMENT, item.copy(name = item.name.cleanName(), note = item.note.checkedNote(),
            amount = positive(item.amount, currency).storage(), reminderDays = null,
            reminder = config.copy(offsets = config.offsets.sorted(), mode = mode, members = eligible, onlyUser = onlyUser),
            deletedFrom = prior?.deletedFrom, retired = false), shared)
    }

    suspend fun deletePayment(budgetId: String, id: String, day: LocalDate?, scope: PaymentDeletion) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val record = active(budget, id, PlanKind.PAYMENT)
        val item = record.read<PlannedPayment>()
        if (item.retired) return@withTransaction
        when {
            scope == PaymentDeletion.SERIES || item.frequency == null -> {
                write(budget, id, PlanKind.PAYMENT, item.copy(retired = true), record.shared)
            }
            scope == PaymentDeletion.FUTURE -> {
                val from = minOf(requireNotNull(day), item.deletedFrom?.let(LocalDate::parse) ?: LocalDate.MAX)
                write(budget, id, PlanKind.PAYMENT, item.copy(deletedFrom = from.toString()), record.shared)
            }
            else -> {
                val date = requireNotNull(day)
                val key = occurrenceId(id, date)
                val previous = dao.plan(key)?.read<PaymentOccurrence>()
                if (previous?.status == PaymentStatus.COMPLETED || previous?.hidden == true) return@withTransaction
                payment(budget, id, date)
                write(budget, key, PlanKind.OCCURRENCE, PaymentOccurrence(id, date.toString(), PaymentStatus.CANCELLED,
                    hidden = true), record.shared)
            }
        }
    }

    suspend fun skip(budgetId: String, id: String, day: LocalDate, status: PaymentStatus) = repo.db.withTransaction {
        require(status == PaymentStatus.SKIPPED || status == PaymentStatus.CANCELLED)
        val budget = repo.writable(budgetId)
        val plan = payment(budget, id, day)
        val previous = dao.plan(occurrenceId(id, day))?.read<PaymentOccurrence>()
        require(previous?.status != PaymentStatus.COMPLETED && previous?.hidden != true) {
            "This payment has already been recorded."
        }
        write(budget, occurrenceId(id, day), PlanKind.OCCURRENCE, PaymentOccurrence(id, day.toString(), status), plan.shared)
    }

    suspend fun complete(budgetId: String, id: String, day: LocalDate, draft: EntryDraft, offline: Boolean) =
        repo.db.withTransaction {
            val budget = repo.writable(budgetId)
            val plan = payment(budget, id, day)
            require(draft.type == plan.read<PlannedPayment>().type)
            val key = occurrenceId(id, day)
            val existing = dao.plan(key)?.read<PaymentOccurrence>()
            if (existing?.status == PaymentStatus.COMPLETED) return@withTransaction
            require(existing == null) { "This payment has already been closed." }
            val account = checkAccount(budgetId, draft.accountId)
            val entryId = occurrenceId(key, day)
            val occurrence = PaymentOccurrence(id, day.toString(), PaymentStatus.COMPLETED, entryId)
            val prior = dao.entry(entryId)
            require(prior?.deletedAt == null)
            if (prior == null) {
                val entry = repo.prepare(budget, account, draft, allowOlder = offline).copy(id = entryId)
                repo.store(budget, entry, payment = occurrence)
            }
            write(budget, key, PlanKind.OCCURRENCE, occurrence, plan.shared)
        }

    suspend fun link(budgetId: String, id: String, day: LocalDate, entryId: String) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val plan = payment(budget, id, day)
        val key = occurrenceId(id, day)
        val old = dao.plan(key)?.read<PaymentOccurrence>()
        if (old?.status == PaymentStatus.COMPLETED && old.entryId == entryId) return@withTransaction
        require(old == null) { "This payment has already been closed." }
        val entry = requireNotNull(dao.entry(entryId))
        require(entry.budgetId == budgetId && entry.deletedAt == null && entry.type == plan.read<PlannedPayment>().type &&
            records(budget, PlanKind.OCCURRENCE).none { it.read<PaymentOccurrence>().entryId == entryId }) {
            "Choose an unused transaction of the same type."
        }
        write(budget, key, PlanKind.OCCURRENCE, PaymentOccurrence(id, day.toString(), PaymentStatus.COMPLETED, entryId), plan.shared)
    }

    suspend fun delete(budgetId: String, id: String) = repo.db.withTransaction {
        val budget = repo.writable(budgetId)
        val old = requireNotNull(dao.plan(id))
        require(old.visibleIn(budget) && old.deletedAt == null)
        if (old.kind == PlanKind.CONTRIBUTION) {
            val goal = old.read<GoalContribution>().goalId
            val balance = records(budget, PlanKind.CONTRIBUTION).filter { it.id != id }
                .map { it.read<GoalContribution>() }.filter { it.goalId == goal }
                .fold(BigDecimal.ZERO) { total, current -> total + current.goalAmount.decimal() }
            require(balance.signum() >= 0) { "Record a replacement contribution before deleting this allocation." }
        }
        if (old.kind == PlanKind.GOAL) {
            releaseAllocations(budget, id)
            records(budget, PlanKind.CONTRIBUTION).filter { it.read<GoalContribution>().goalId == id }
                .sortedBy { it.read<GoalContribution>().goalAmount.decimal() }.forEach { tombstone(budget, it) }
        }
        tombstone(budget, old)
    }

    private suspend fun tombstone(budget: Budget, record: PlanningRecord) {
        if (record.kind == PlanKind.ALLOCATION)
            require(dao.pending("planning", record.id)?.remoteVersion == null) { "Resolve the allocation conflict before editing." }
        val now = System.currentTimeMillis()
        repo.store(budget, record.copy(updatedAt = now, deletedAt = now))
    }

    private suspend fun payment(budget: Budget, id: String, day: LocalDate): PlanningRecord =
        active(budget, id, PlanKind.PAYMENT).also {
            require(it.read<PlannedPayment>().occurrenceDates(day, day).isNotEmpty()) { "This occurrence no longer exists." }
        }

    private suspend fun records(budget: Budget, kind: String) =
        dao.planning(budget.id).filter { it.kind == kind && it.deletedAt == null && it.visibleIn(budget) }

    private suspend fun active(budget: Budget, id: String, kind: String) =
        requireNotNull(dao.plan(id)?.takeIf { it.kind == kind && it.deletedAt == null && it.visibleIn(budget) }) {
            "This planning record is unavailable."
        }

    private suspend inline fun <reified T> write(budget: Budget, id: String, kind: String, item: T, shared: Boolean) {
        require(java.util.UUID.fromString(id).toString() == id)
        require(!shared || budget.principal != null) { "Sharing requires a shared budget." }
        val old = dao.plan(id)
        val now = System.currentTimeMillis()
        require(old == null || old.kind == kind && old.visibleIn(budget) && old.deletedAt == null)
        require(old == null || old.shared == shared || old.creator == budget.principal) {
            "Only the creator can change visibility."
        }
        repo.store(budget, PlanningRecord(id, budget.id, kind, ledgerJson.encodeToString(item),
            old?.creator ?: budget.principal, shared, old?.createdAt ?: now, now))
    }

    private suspend fun checkAccount(budget: String, id: String) =
        requireNotNull(dao.account(id)?.takeIf { it.budgetId == budget && !it.archived && it.deletedAt == null }) {
            "Choose an active account."
        }

    private suspend fun checkCategory(budget: String, id: String, type: EntryType) {
        require(type.isCashFlow)
        require(dao.category(id)?.let { it.budgetId == budget && it.type == type && !it.archived && it.deletedAt == null } == true) {
            "Choose an active category."
        }
    }

    private fun positive(text: String, currency: String): BigDecimal =
        requireNotNull(parseCurrencyInput(text)?.forCurrency(currency)?.takeIf { it.isBudgetMagnitude() }) {
            "Enter a positive amount."
        }

    private fun String.checkedNote(): String = trim().also { require(it.length <= 2000) }
}

internal fun PlanningRecord.visibleIn(budget: Budget): Boolean =
    budgetId == budget.id && ((shared && budget.principal != null) || creator == budget.principal)

internal fun List<PlanningRecord>.activeGoalAllocations(): List<Pair<PlanningRecord, GoalAllocation>> {
    val activeGoals = filter { it.kind == PlanKind.GOAL && it.deletedAt == null }.mapTo(hashSetOf(), PlanningRecord::id)
    return asSequence().filter { it.kind == PlanKind.ALLOCATION && it.deletedAt == null }
        .map { it to it.read<GoalAllocation>() }.filter { it.second.goalId in activeGoals }.toList()
}
