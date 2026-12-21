package dev.sharedledger.push

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.sharedledger.MainActivity
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.sync.Background
import dev.sharedledger.sync.RecurringWorker
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val PAYMENT_CHANNEL = "ledger-payment-reminders"
private const val LOCAL_NOTICE = 642
private const val PAYMENT_REF = "ledger.payment.ref"
private const val PAYMENT_OFFSET = "ledger.payment.offset"
private const val PAYMENT_AT = "ledger.payment.at"
private const val PAYMENT_USER = "ledger.payment.user"
private val reminderGrace = Duration.ofHours(2)

data class PaymentAddress(val budget: String, val payment: String, val due: LocalDate) {
    override fun toString() = "$budget/$payment/$due"

    companion object {
        fun parse(value: String?): PaymentAddress? {
            val parts = value?.split('/') ?: return null
            if (parts.size != 3 || !isPushEvent(parts[0]) || !isPushEvent(parts[1])) return null
            val due = runCatching { LocalDate.parse(parts[2]) }.getOrNull() ?: return null
            return PaymentAddress(parts[0], parts[1], due)
        }
    }
}

internal data class PaymentNotice(
    val address: PaymentAddress, val name: String, val budgetName: String, val amount: BigDecimal?,
    val currency: String, val type: EntryType, val zone: ZoneId, val offset: Int, val canComplete: Boolean,
    val showOnLockScreen: Boolean = false
)

@Singleton
class PaymentNotifications @Inject constructor(
    @ApplicationContext private val context: Context, private val repo: LedgerRepository
) {
    private val prefs = context.getSharedPreferences("ledger.payment.reminders", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val gate = Mutex()

    fun enabled(budget: String): Boolean {
        val key = "enabled:$budget"
        if (prefs.contains(key)) return prefs.getBoolean(key, false)
        val prior = context.getSharedPreferences("ledger.planning.notices", Context.MODE_PRIVATE).getBoolean(key, false)
        prefs.edit { putBoolean(key, prior) }
        return prior
    }

    fun setEnabled(budget: String, enabled: Boolean) {
        prefs.edit { putBoolean("enabled:$budget", enabled) }
    }

    fun localTarget(token: String): PaymentAddress? = PaymentAddress.parse(prefs.getString("tap:$token", null))

    @SuppressLint("MissingPermission")
    internal fun post(tag: String, id: Int, notice: PaymentNotice, local: Boolean, user: String? = null,
                      scheduled: Instant? = null, now: Instant = Instant.now()) {
        val res = ContextCompat.getContextForLanguage(context)
        manager.createNotificationChannel(NotificationChannel(PAYMENT_CHANNEL,
            res.getString(R.string.payment_reminders_channel), NotificationManager.IMPORTANCE_DEFAULT))
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
            manager.getNotificationChannel(PAYMENT_CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) return
        fun intent(complete: Boolean): PendingIntent {
            val host = if (local) "local-payment" else "activity"
            val path = if (complete) "$tag/complete" else tag
            val launch = Intent(context, MainActivity::class.java).setAction(PushNotifications.ACTION_PUSH)
                .setData("sharedledger://$host/$path".toUri()).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val day = now.atZone(notice.zone).toLocalDate()
        val date = notice.address.due.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(res.resources.configuration.locales[0]))
        val due = when (notice.address.due) {
            day -> res.getString(R.string.payment_notice_today)
            day.plusDays(1) -> res.getString(R.string.payment_notice_tomorrow)
            else -> date
        }
        val amount = notice.amount?.let { money(it, notice.currency, res.resources.configuration.locales[0]) }
        val description = if (amount == null) res.getString(R.string.payment_notice_without_amount, due)
            else res.getString(R.string.payment_notice_amount, amount, due)
        val body = "$description\n${notice.budgetName}"
        val view = intent(false)
        val extras = Bundle().apply {
            putString(PAYMENT_REF, notice.address.toString())
            putInt(PAYMENT_OFFSET, notice.offset)
            scheduled?.let { putLong(PAYMENT_AT, it.toEpochMilli()) }
            putString(PAYMENT_USER, user)
        }
        val redacted = NotificationCompat.Builder(context, PAYMENT_CHANNEL).setSmallIcon(R.drawable.ic_push)
            .setContentTitle(res.getString(R.string.plan_notice_payment)).build()
        val builder = NotificationCompat.Builder(context, PAYMENT_CHANNEL).setSmallIcon(R.drawable.ic_push)
            .setContentTitle(res.getString(if (notice.address.due == day) R.string.payment_notice_due else R.string.payment_notice_upcoming,
                notice.name))
            .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(view).setAutoCancel(true).setOnlyAlertOnce(true).setExtras(extras)
            .setVisibility(if (notice.showOnLockScreen) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(redacted)
        if (notice.canComplete) builder.addAction(0,
            res.getString(if (notice.type == EntryType.INCOME) R.string.payment_notice_receive else R.string.payment_notice_pay), intent(true))
        builder.addAction(0, res.getString(R.string.payment_notice_view), view)
        manager.notify(tag, id, builder.build())
    }

    private suspend fun dismissClosed() {
        for (displayed in manager.activeNotifications) {
            val info = displayed.notification.extras
            val address = PaymentAddress.parse(info.getString(PAYMENT_REF)) ?: continue
            val budget = repo.dao.budget(address.budget)
            val plan = repo.dao.plan(address.payment)
            val user = info.getString(PAYMENT_USER)
            val payment = plan?.takeIf { it.kind == PlanKind.PAYMENT }?.read<PlannedPayment>()
            val config = payment?.reminders()
            val offset = info.getInt(PAYMENT_OFFSET)
            val closed = repo.dao.plan(occurrenceId(address.payment, address.due))?.let { it.deletedAt == null } == true
            val blocked = budget?.deletedAt != null || budget != null && budget.principal != user ||
                user != null && user != repo.principal.value || closed ||
                payment != null && (plan.deletedAt != null || payment.occurrenceDates(address.due, address.due).isEmpty() ||
                    config?.enabled != true || offset !in config.offsets ||
                    user == null && !enabled(address.budget) ||
                    info.containsKey(PAYMENT_AT) && config.scheduledAt(address.due, offset).toEpochMilli() != info.getLong(PAYMENT_AT) ||
                    user != null && user !in payment.reminderRecipientIds(config, plan.creator, setOf(user)))
            if (blocked) manager.cancel(displayed.tag, displayed.id)
        }
    }

    internal suspend fun refresh(now: Instant = Instant.now()) = gate.withLock {
        dismissClosed()
        val permitted = NotificationManagerCompat.from(context).areNotificationsEnabled()
        var next: Instant? = null
        val retained = prefs.getStringSet("posted", emptySet()).orEmpty().toMutableSet()
        if (permitted) for (budget in repo.dao.localBudgets().filter { it.deletedAt == null && enabled(it.id) }) {
            val plans = repo.dao.planning(budget.id).filter { it.deletedAt == null && it.visibleIn(budget) }
            val closed = plans.filter { it.kind == PlanKind.OCCURRENCE }.mapTo(hashSetOf()) { it.id }
            for (record in plans.filter { it.kind == PlanKind.PAYMENT }) {
                val payment = record.read<PlannedPayment>()
                val config = payment.reminders()
                if (!config.enabled || config.reviewRequired) continue
                val zone = ZoneId.of(config.zone)
                val earliest = maxOf(now.minus(reminderGrace), Instant.ofEpochMilli(record.updatedAt))
                for (offset in config.offsets) {
                    val firstDay = earliest.atZone(zone).toLocalDate().plusDays(offset.toLong())
                    for (due in payment.occurrenceSequence(firstDay)) {
                        if (occurrenceId(record.id, due) in closed) continue
                        val scheduled = config.scheduledAt(due, offset)
                        if (scheduled < earliest) continue
                        if (scheduled > now) {
                            next = next?.let { minOf(it, scheduled) } ?: scheduled
                            break
                        }
                        val address = PaymentAddress(budget.id, record.id, due)
                        val key = "$address/$offset"
                        if (retained.add(key)) {
                            val token = id()
                            prefs.edit(commit = true) {
                                putString("tap:$token", address.toString())
                                putStringSet("posted", retained.takeLastEntries())
                            }
                            val language = CategoryLanguage.resolve(ContextCompat.getContextForLanguage(context)
                                .resources.configuration.locales[0].toLanguageTag())
                            val name = payment.name.ifBlank {
                                repo.dao.category(payment.categoryId)?.takeIf { it.budgetId == budget.id }
                                    ?.displayName(language).orEmpty()
                            }
                            post(token, LOCAL_NOTICE, PaymentNotice(address, name, budget.name,
                                payment.amount.decimal(), payment.currency, payment.type, zone, offset, budget.role != Role.VIEWER),
                                local = true, scheduled = scheduled, now = now)
                        }
                    }
                }
            }
        }
        scheduleNext(next, now)
    }

    private fun scheduleNext(next: Instant?, now: Instant) {
        val previous = prefs.getLong("next", 0L)
        val epoch = next?.toEpochMilli() ?: 0L
        if (previous == epoch && next == null) return
        val work = WorkManager.getInstance(context)
        if (previous != epoch && previous > now.toEpochMilli()) work.cancelUniqueWork("ledger-payment-clock-$previous")
        if (next != null) {
            work.enqueueUniqueWork("ledger-payment-clock-$epoch", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<RecurringWorker>().setInitialDelay(
                    Duration.between(now, next).toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
        }
        prefs.edit { putLong("next", epoch) }
    }

    private fun Set<String>.takeLastEntries() = toList().takeLast(2048).toSet()
}

class PaymentClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            Background.enqueueRecurring(context)
        }
    }
}
