package dev.sharedledger.data

import dev.sharedledger.domain.*
import kotlinx.serialization.encodeToString
import java.time.LocalDate
import java.util.UUID

internal fun PlanningRecord.matchesArchivedKind(kind: String): Boolean =
    this.kind == kind || this.kind == PlanKind.ALLOCATION && kind == PlanKind.CONTRIBUTION && read<GoalAllocation>().legacy != null

internal fun PlanningRecord.references(): Map<String, String> = when (kind) {
    PlanKind.TEMPLATE -> read<Template>().let {
        listOfNotNull("category" to it.categoryId, it.accountId.takeIf(String::isNotBlank)?.let { id -> "account" to id }).toMap()
    }
    PlanKind.LIMIT -> mapOf("category" to read<SpendingLimit>().categoryId)
    PlanKind.GOAL -> read<SavingsGoal>().accountId?.let { mapOf("account" to it) }.orEmpty()
    PlanKind.CONTRIBUTION -> read<GoalContribution>().let {
        listOfNotNull("goal" to it.goalId, it.accountId?.let { id -> "account" to id }, it.entryId?.let { id -> "entry" to id }).toMap()
    }
    PlanKind.ALLOCATION -> read<GoalAllocation>().let { mapOf("goal" to it.goalId, "account" to it.accountId) }
    PlanKind.PAYMENT -> read<PlannedPayment>().let {
        listOfNotNull("category" to it.categoryId, it.accountId?.let { id -> "account" to id }).toMap()
    }
    PlanKind.OCCURRENCE -> read<PaymentOccurrence>().let {
        listOfNotNull("payment" to it.paymentId, it.entryId?.let { id -> "entry" to id }).toMap()
    }
    PlanKind.SHOPPING_ITEM -> mapOf("list" to read<ShoppingItem>().listId)
    PlanKind.SHOPPING_LIST -> emptyMap()
    else -> error("Unknown planning kind")
}

internal fun PlanningRecord.remapped(
    budget: Budget, newId: String, accounts: Map<String, String>, categories: Map<String, String>,
    plans: Map<String, String>, entries: Map<String, String>
): PlanningRecord? {
    val encoded = when (kind) {
        PlanKind.TEMPLATE -> read<Template>().let {
            ledgerJson.encodeToString(it.copy(accountId = accounts[it.accountId] ?: it.accountId,
                categoryId = categories[it.categoryId] ?: it.categoryId, currency = it.currency.ifBlank { budget.currency }))
        }
        PlanKind.LIMIT -> read<SpendingLimit>().let {
            if (it.currency != budget.currency) return null
            ledgerJson.encodeToString(it.copy(categoryId = categories[it.categoryId] ?: it.categoryId, replaces = null))
        }
        PlanKind.GOAL -> read<SavingsGoal>().let { ledgerJson.encodeToString(it.copy(accountId = accounts[it.accountId])) }
        PlanKind.CONTRIBUTION -> read<GoalContribution>().let {
            val goal = plans[it.goalId] ?: return null
            ledgerJson.encodeToString(it.copy(goalId = goal, accountId = accounts[it.accountId], entryId = entries[it.entryId],
                originalContributor = it.originalContributor ?: creator.takeIf { budget.id == budgetId }))
        }
        PlanKind.ALLOCATION -> read<GoalAllocation>().let {
            val goal = plans[it.goalId] ?: return null
            val account = accounts[it.accountId] ?: return null
            ledgerJson.encodeToString(it.copy(goalId = goal, accountId = account, legacy = it.legacy?.let { legacy ->
                legacy.copy(goalId = goal, accountId = accounts[legacy.accountId], entryId = entries[legacy.entryId],
                    originalContributor = legacy.originalContributor ?: creator.takeIf { budget.id == budgetId })
            }))
        }
        PlanKind.PAYMENT -> read<PlannedPayment>().let {
            val sameCloudBudget = budget.id == budgetId && budget.principal != null
            val reminder = it.reminders()
            ledgerJson.encodeToString(it.copy(accountId = accounts[it.accountId], categoryId = categories[it.categoryId] ?: it.categoryId,
                assignee = it.assignee.takeIf { sameCloudBudget }, reminderDays = null,
                reminder = if (sameCloudBudget) reminder else reminder.copy(mode = ReminderRecipients.CREATOR, members = emptySet(), onlyUser = null)))
        }
        PlanKind.OCCURRENCE -> read<PaymentOccurrence>().let {
            val payment = plans[it.paymentId] ?: return null
            val entry = entries[it.entryId]
            if (it.status == PaymentStatus.COMPLETED && entry == null) return null
            ledgerJson.encodeToString(it.copy(paymentId = payment, entryId = entry))
        }
        PlanKind.SHOPPING_LIST -> payload
        PlanKind.SHOPPING_ITEM -> read<ShoppingItem>().let {
            ledgerJson.encodeToString(it.copy(listId = plans[it.listId] ?: return null))
        }
        else -> return null
    }
    return copy(id = newId, budgetId = budget.id, creator = budget.principal,
        shared = budget.principal != null && (shared || kind == PlanKind.LIMIT), payload = encoded)
}

internal fun BudgetArchive.validatePlanning() {
    val parent = planning.associateBy(PlanningRecord::id)
    val entryIds = entries.mapTo(hashSetOf(), Entry::id)
    require(parent.size == planning.size) { "The archive repeats a planning record." }
    for (record in planning) {
        require(UUID.fromString(record.id).toString() == record.id && record.kind in PlanKind.all &&
            record.budgetId == budget.id && record.payload.length <= 12000 && record.deletedAt == null)
        val refs = record.references()
        require(refs["goal"]?.let { parent[it]?.kind == PlanKind.GOAL } != false &&
            refs["payment"]?.let { parent[it]?.kind == PlanKind.PAYMENT } != false &&
            refs["entry"]?.let { it in entryIds } != false &&
            refs["list"]?.let { parent[it]?.kind == PlanKind.SHOPPING_LIST && parent[it]?.shared == record.shared } != false)
        refs.values.forEach { require(UUID.fromString(it).toString() == it) }
        fun amount(value: String, currency: String, positive: Boolean = true) {
            currency.validCurrency()
            val decimal = requireNotNull(parseMoney(value))
            require(if (positive) decimal.signum() > 0 else decimal.signum() != 0)
        }
        when (record.kind) {
            PlanKind.SHOPPING_LIST -> record.read<ShoppingList>().let { it.name.cleanName(); require(it.icon.length <= 64) }
            PlanKind.SHOPPING_ITEM -> record.read<ShoppingItem>().let {
                it.name.cleanName()
                require(it.quantity.length <= 40 && it.unit.length <= 40 && it.note.length <= 2000 && it.order >= 0)
            }
            PlanKind.TEMPLATE -> record.read<Template>().let {
                if (it.name.isNotBlank()) it.name.cleanName()
                val currency = it.currency.ifBlank { budget.currency }.validCurrency()
                it.amount?.let { value -> amount(value, currency) }
                require(it.type.isCashFlow && it.note.length <= 2000)
            }
            PlanKind.LIMIT -> record.read<SpendingLimit>().let {
                amount(it.amount, it.currency)
                require(it.currency == budget.currency && (it.period != LimitPeriod.CUSTOM || it.end != null) &&
                    (it.end == null || LocalDate.parse(it.end) >= LocalDate.parse(it.start)))
                it.effectiveEnd()
            }
            PlanKind.GOAL -> record.read<SavingsGoal>().let {
                it.name.cleanName(); amount(it.amount, it.currency); it.targetDate?.let(LocalDate::parse)
            }
            PlanKind.CONTRIBUTION -> record.read<GoalContribution>().let {
                amount(it.amount, it.currency, false)
                amount(it.goalAmount, parent.getValue(it.goalId).read<SavingsGoal>().currency, false)
                require(parseValuationRate(it.rate) != null)
                LocalDate.parse(it.date)
            }
            PlanKind.ALLOCATION -> record.read<GoalAllocation>().let {
                amount(it.amount, it.currency)
                require(accounts.any { account -> account.id == it.accountId })
                val goal = parent.getValue(it.goalId)
                require(goal.shared == record.shared)
                it.legacy?.let { legacy ->
                    require(legacy.goalId == it.goalId && legacy.note.length <= 2000)
                    amount(legacy.amount, legacy.currency)
                    amount(legacy.goalAmount, goal.read<SavingsGoal>().currency)
                    require(parseValuationRate(legacy.rate) != null)
                    LocalDate.parse(legacy.date)
                }
            }
            PlanKind.PAYMENT -> record.read<PlannedPayment>().let {
                it.name.cleanName(); amount(it.amount, it.currency)
                it.deletedFrom?.let(LocalDate::parse)
                val config = it.reminders()
                require(validReminderOffsets(config.offsets) && (!config.enabled || config.offsets.isNotEmpty() && !config.reviewRequired))
                require(config.zone in java.time.ZoneId.getAvailableZoneIds() &&
                    java.time.LocalTime.parse(config.localTime).toString() == config.localTime && config.localTime.length == 5)
                (config.members + listOfNotNull(config.onlyUser)).forEach { id ->
                    require(UUID.fromString(id).toString() == id)
                }
                require(it.type.isCashFlow && it.interval in 1..366 &&
                    (it.end == null || LocalDate.parse(it.end) >= LocalDate.parse(it.start)))
                LocalDate.parse(it.start)
            }
            PlanKind.OCCURRENCE -> record.read<PaymentOccurrence>().let {
                val day = LocalDate.parse(it.date)
                require(record.id == occurrenceId(it.paymentId, day) && it.status in listOf(
                    PaymentStatus.COMPLETED, PaymentStatus.CANCELLED, PaymentStatus.SKIPPED) &&
                    (it.status == PaymentStatus.COMPLETED) == (it.entryId != null))
            }
        }
    }
}
