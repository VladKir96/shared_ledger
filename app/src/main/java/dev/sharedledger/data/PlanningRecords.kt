package dev.sharedledger.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.Frequency
import kotlinx.serialization.Serializable

@Serializable
@Entity(
    tableName = "planning_records",
    foreignKeys = [ForeignKey(entity = Budget::class, parentColumns = ["id"], childColumns = ["budgetId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("budgetId", "kind")]
)
data class PlanningRecord(
    @PrimaryKey override val id: String,
    val budgetId: String,
    val kind: String,
    val payload: String,
    val creator: String? = null,
    val shared: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    override val updatedAt: Long = createdAt,
    override val deletedAt: Long? = null
) : LedgerRecord

object PlanKind {
    const val TEMPLATE = "template"
    const val LIMIT = "limit"
    const val GOAL = "goal"
    const val CONTRIBUTION = "contribution"
    const val PAYMENT = "payment"
    const val OCCURRENCE = "occurrence"
    val all = setOf(TEMPLATE, LIMIT, GOAL, CONTRIBUTION, PAYMENT, OCCURRENCE)
}

@Serializable
data class Template(
    val name: String, val type: EntryType, val categoryId: String, val accountId: String,
    val currency: String, val amount: String? = null, val note: String = "",
    val favorite: Boolean = true, val order: Int = 0, val icon: String? = null
)

@Serializable
enum class LimitPeriod { WEEKLY, MONTHLY, YEARLY, CUSTOM }

@Serializable
data class SpendingLimit(
    val categoryId: String, val amount: String, val currency: String, val period: LimitPeriod,
    val start: String, val end: String? = null, val repeats: Boolean = true,
    val thresholds: Set<Int> = emptySet(), val archived: Boolean = false, val replaces: String? = null
)

@Serializable
enum class GoalStatus { ACTIVE, COMPLETED, ARCHIVED }

@Serializable
data class SavingsGoal(
    val name: String, val amount: String, val currency: String, val targetDate: String? = null,
    val accountId: String? = null, val description: String = "", val icon: String = "wallet",
    val color: Long = 0xFF397D63, val status: GoalStatus = GoalStatus.ACTIVE, val notify: Boolean = false
)

@Serializable
data class GoalContribution(
    val goalId: String, val amount: String, val currency: String, val goalAmount: String, val rate: String,
    val date: String, val note: String = "", val accountId: String? = null, val entryId: String? = null,
    val originalContributor: String? = null
)

@Serializable
data class PlannedPayment(
    val name: String, val type: EntryType, val categoryId: String, val currency: String, val amount: String,
    val start: String, val accountId: String? = null, val end: String? = null,
    val frequency: Frequency? = null, val interval: Int = 1, val assignee: String? = null,
    val reminderDays: Int? = null, val note: String = ""
)

@Serializable
enum class PaymentStatus { UPCOMING, DUE, OVERDUE, COMPLETED, SKIPPED, CANCELLED }

@Serializable
data class PaymentOccurrence(
    val paymentId: String, val date: String, val status: PaymentStatus, val entryId: String? = null
)

internal inline fun <reified T> PlanningRecord.read(): T = ledgerJson.decodeFromString<T>(payload)
