package dev.sharedledger.data

import androidx.room.Entity
import androidx.room.ForeignKey
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.currencyCodes

@Entity(tableName = "template_usage", primaryKeys = ["budgetId", "principal", "templateId"],
    foreignKeys = [ForeignKey(entity = Budget::class, parentColumns = ["id"], childColumns = ["budgetId"], onDelete = ForeignKey.CASCADE)])
data class TemplateUsage(val budgetId: String, val principal: String, val templateId: String, val usedAt: Long)

internal fun templatePrincipal(user: String?) = user.orEmpty()

internal fun Template.currencyOr(default: String): String = currency.takeIf { it in currencyCodes } ?: default

internal fun Ledger.eligibleTemplates(budget: Budget, type: EntryType): List<Pair<PlanningRecord, Template>> {
    val accounts = accounts.filterNot(Account::archived).mapTo(hashSetOf(), Account::id)
    val categories = categories.filter { !it.archived && it.type == type }.mapTo(hashSetOf(), Category::id)
    return plans.asSequence().filter { it.kind == PlanKind.TEMPLATE && it.deletedAt == null && it.visibleIn(budget) }
        .map { it to it.read<Template>() }
        .filter { (_, template) -> template.type == type && (template.accountId.isBlank() || template.accountId in accounts) && template.categoryId in categories }
        .sortedWith(compareBy({ it.second.order }, { it.first.createdAt })).toList()
}

internal fun quickTemplates(
    choices: List<Pair<PlanningRecord, Template>>, usages: List<TemplateUsage>, favorites: Boolean = false
): List<Pair<PlanningRecord, Template>> {
    val times = usages.associate { it.templateId to it.usedAt }
    return if (favorites) choices.filter { it.second.favorite }.take(3) else
        choices.filter { it.first.id in times || it.second.favorite }
            .sortedByDescending { times[it.first.id] ?: Long.MIN_VALUE }.take(3)
}
