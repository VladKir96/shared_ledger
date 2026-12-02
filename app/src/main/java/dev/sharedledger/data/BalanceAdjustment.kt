package dev.sharedledger.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.sharedledger.domain.EntryType
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "balance_adjustments", foreignKeys = [
    ForeignKey(entity = Budget::class, parentColumns = ["id"], childColumns = ["budgetId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"], deferred = true)
], indices = [Index("budgetId", "date"), Index("accountId")])
data class BalanceAdjustment(
    @PrimaryKey override val id: String, val budgetId: String, val accountId: String,
    val currency: String, val amount: String, val balanceBefore: String,
    val date: String, val effectiveAt: Long, val zone: String, val note: String = "",
    val creator: String? = null, val createdAt: Long = System.currentTimeMillis(),
    override val updatedAt: Long = createdAt, override val deletedAt: Long? = null
) : LedgerRecord {
    // This projection is for history and balance calculations. It is never written as a transaction.
    internal fun historyEntry() = Entry(id, budgetId, accountId, null, EntryType.BALANCE_ADJUSTMENT, amount,
        currency, currency, currency, date, accountAmount = amount, note = note, creator = creator,
        payer = creator, createdAt = effectiveAt, updatedAt = updatedAt, deletedAt = deletedAt)
}
