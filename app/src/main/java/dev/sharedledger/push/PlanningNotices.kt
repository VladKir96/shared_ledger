package dev.sharedledger.push

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.sharedledger.MainActivity
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.decimal
import dev.sharedledger.domain.occurrenceId
import dev.sharedledger.domain.occurrenceDates
import dev.sharedledger.domain.percent
import dev.sharedledger.domain.usage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

internal const val PLANNING_CHANNEL = "ledger-planning"

internal fun planningNoticeTitle(kind: String): Int? = when (kind) {
    "limit_threshold" -> R.string.plan_notice_limit
    "goal_contribution" -> R.string.plan_notice_contribution
    "goal_milestone" -> R.string.plan_notice_milestone
    "goal_due" -> R.string.plan_notice_goal_date
    "payment_reminder" -> R.string.plan_notice_payment
    else -> null
}

internal fun planningChannel(context: Context) = NotificationChannel(PLANNING_CHANNEL,
    context.getString(R.string.plan_notifications), NotificationManager.IMPORTANCE_DEFAULT)

internal fun crossedThresholds(limit: BigDecimal, used: BigDecimal, thresholds: Collection<Int>,
                               seen: (Int) -> Boolean): List<Int> =
    thresholds.distinct().filter { used.movePointRight(2) >= limit * BigDecimal(it) && !seen(it) }.sortedDescending()

@Singleton
class PlanningNotices @Inject constructor(@ApplicationContext private val context: Context, private val repo: LedgerRepository) {
    private val prefs = context.getSharedPreferences("ledger.planning.notices", Context.MODE_PRIVATE)
    private val lock = Mutex()

    fun enabled(budget: String) = prefs.getBoolean("enabled:$budget", false)

    fun setEnabled(budget: String, enabled: Boolean) = prefs.edit { putBoolean("enabled:$budget", enabled) }

    @SuppressLint("MissingPermission")
    suspend fun scan(today: LocalDate = LocalDate.now()) = lock.withLock {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return@withLock
        val resources = ContextCompat.getContextForLanguage(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(planningChannel(resources))
        val tap = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        fun emit(key: String, kind: String, budgetName: String) {
            if (prefs.getBoolean(key, false)) return
            manager.notify(key, 1, NotificationCompat.Builder(context, PLANNING_CHANNEL)
                .setSmallIcon(R.drawable.ic_push)
                .setContentTitle(resources.getString(requireNotNull(planningNoticeTitle(kind))))
                .setContentText(budgetName)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(tap).setAutoCancel(true).build())
            prefs.edit { putBoolean(key, true) }
        }
        for (budget in repo.dao.localBudgets().filter { it.deletedAt == null && enabled(it.id) }) {
            val plans = repo.dao.planning(budget.id).filter { it.deletedAt == null && it.visibleIn(budget) }
            val entries = if (plans.any { it.kind == PlanKind.LIMIT }) repo.dao.entries(budget.id) else emptyList()
            val contributions = plans.filter { it.kind == PlanKind.CONTRIBUTION }.map { it.read<GoalContribution>() }.groupBy { it.goalId }
            for (record in plans) when (record.kind) {
                PlanKind.LIMIT -> {
                    val limit = record.read<SpendingLimit>()
                    if (!limit.archived && limit.thresholds.isNotEmpty()) {
                        val usage = limit.usage(entries, today) ?: continue
                        val prefix = "${record.id}:limit:${usage.window.from}:"
                        val crossed = crossedThresholds(usage.cap, usage.total.amount, limit.thresholds) {
                            prefs.getBoolean("$prefix$it", false)
                        }
                        crossed.firstOrNull()?.let { emit("$prefix$it", "limit_threshold", budget.name) }
                        if (crossed.size > 1) prefs.edit { crossed.drop(1).forEach { putBoolean("$prefix$it", true) } }
                    }
                }
                PlanKind.GOAL -> {
                    val goal = record.read<SavingsGoal>()
                    if (!goal.notify || goal.status == GoalStatus.ARCHIVED) continue
                    val sum = contributions[record.id].orEmpty().fold(BigDecimal.ZERO) { total, part -> total + part.goalAmount.decimal() }
                    val prefix = "${record.id}:milestone:"
                    val crossed = crossedThresholds(goal.amount.decimal(), sum, listOf(50, 75, 100)) {
                        prefs.getBoolean("$prefix$it", false)
                    }
                    crossed.firstOrNull()?.let { emit("$prefix$it", "goal_milestone", budget.name) }
                    if (crossed.size > 1) prefs.edit { crossed.drop(1).forEach { putBoolean("$prefix$it", true) } }
                    val date = goal.targetDate?.let(LocalDate::parse)
                    if (date != null && goal.status == GoalStatus.ACTIVE && today in date.minusDays(7)..date &&
                        (percent(sum, goal.amount.decimal()) ?: BigDecimal.ZERO) < BigDecimal(100)) {
                        emit("${record.id}:due:$date", "goal_due", budget.name)
                    }
                }
                PlanKind.PAYMENT -> {
                    val payment = record.read<PlannedPayment>()
                    val day = today.plusDays((payment.reminderDays ?: continue).toLong())
                    if (payment.occurrenceDates(day, day).isNotEmpty() &&
                        repo.dao.plan(occurrenceId(record.id, day))?.takeIf { it.deletedAt == null } == null) {
                        emit("${record.id}:reminder:$day", "payment_reminder", budget.name)
                    }
                }
            }
        }
    }
}
