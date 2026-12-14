package dev.sharedledger.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.sharedledger.domain.EntryType
import dev.sharedledger.domain.Frequency
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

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
    const val ALLOCATION = "allocation"
    const val PAYMENT = "payment"
    const val OCCURRENCE = "occurrence"
    const val SHOPPING_LIST = "shopping_list"
    const val SHOPPING_ITEM = "shopping_item"
    val all = setOf(TEMPLATE, LIMIT, GOAL, CONTRIBUTION, ALLOCATION, PAYMENT, OCCURRENCE, SHOPPING_LIST, SHOPPING_ITEM)
    val children = setOf(CONTRIBUTION, ALLOCATION, OCCURRENCE, SHOPPING_ITEM)
}

@Serializable
data class Template(
    val name: String = "", val type: EntryType, val categoryId: String, val accountId: String = "",
    val currency: String = "", val amount: String? = null, val note: String = "",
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
data class GoalAllocation(
    val goalId: String, val accountId: String, val currency: String, val amount: String,
    val legacy: GoalContribution? = null
)

@Serializable
@Entity(tableName = "private_goal_reservations", foreignKeys = [
    ForeignKey(entity = Budget::class, parentColumns = ["id"], childColumns = ["budgetId"], onDelete = ForeignKey.CASCADE)
])
data class PrivateGoalReservations(@PrimaryKey val budgetId: String, val principal: String, val amounts: String)

internal fun PrivateGoalReservations?.forBudget(budget: Budget): Map<String, String> =
    if (this == null || principal != budget.principal) emptyMap() else ledgerJson.decodeFromString(amounts)

@Serializable
enum class ReminderRecipients { ASSIGNED, CREATOR, SELECTED, ALL }

@Serializable
data class PaymentReminder(
    val enabled: Boolean = false,
    val offsets: List<Int> = listOf(0),
    val localTime: String = "09:00",
    val zone: String = "UTC",
    val mode: ReminderRecipients = ReminderRecipients.ASSIGNED,
    val members: Set<String> = emptySet(),
    val reviewRequired: Boolean = false,
    val onlyUser: String? = null
)

object LegacyReminderOffset : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("LegacyReminderOffset", PrimitiveKind.INT)
    override fun deserialize(decoder: Decoder): Int = when (decoder) {
        is JsonDecoder -> (decoder.decodeJsonElement() as? JsonPrimitive)?.intOrNull ?: -1
        else -> decoder.decodeInt()
    }
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
}

@Serializable
data class PlannedPayment(
    val name: String, val type: EntryType, val categoryId: String, val currency: String, val amount: String,
    val start: String, val accountId: String? = null, val end: String? = null,
    val frequency: Frequency? = null, val interval: Int = 1, val assignee: String? = null,
    val reminderDays: @Serializable(with = LegacyReminderOffset::class) Int? = null,
    val note: String = "",
    val reminder: PaymentReminder? = null,
    val deletedFrom: String? = null,
    val retired: Boolean = false
)

@Serializable
enum class PaymentStatus { UPCOMING, DUE, OVERDUE, COMPLETED, SKIPPED, CANCELLED }

@Serializable
data class PaymentOccurrence(
    val paymentId: String, val date: String, val status: PaymentStatus, val entryId: String? = null,
    val hidden: Boolean = false
)

internal inline fun <reified T> PlanningRecord.read(): T = ledgerJson.decodeFromString<T>(payload)
