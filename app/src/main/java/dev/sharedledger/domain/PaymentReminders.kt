package dev.sharedledger.domain

import dev.sharedledger.data.PaymentReminder
import dev.sharedledger.data.PlannedPayment
import dev.sharedledger.data.ReminderRecipients
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal val reminderPresets = listOf(0, 1, 3, 7)
internal const val MAX_REMINDER_OFFSETS = 16

internal fun validReminderOffsets(value: List<Int>) = value.size <= MAX_REMINDER_OFFSETS &&
    value.distinct().size == value.size && value.all { it in 0..365 }

internal fun validCustomReminder(text: String, existing: List<Int>): Int? =
    text.takeIf { it.length in 1..3 && it.all { c -> c in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it in 1..365 && it !in existing && existing.size < MAX_REMINDER_OFFSETS }

internal fun PlannedPayment.reminders(newZone: ZoneId = ZoneId.systemDefault()): PaymentReminder {
    reminder?.let { return it }
    val old = reminderDays ?: return PaymentReminder(zone = newZone.id)
    return if (old in 0..365) PaymentReminder(enabled = true, offsets = listOf(old))
    else PaymentReminder(reviewRequired = true, offsets = emptyList(), zone = newZone.id)
}

internal fun PaymentReminder.scheduledAt(due: LocalDate, offset: Int): Instant =
    due.minusDays(offset.toLong()).atTime(LocalTime.parse(localTime)).atZone(ZoneId.of(zone))
        .withLaterOffsetAtOverlap().toInstant()

internal fun PlannedPayment.reminderRecipientIds(config: PaymentReminder, creator: String?, activeMembers: Set<String>): Set<String> =
    when (config.mode) {
        ReminderRecipients.ASSIGNED -> assignee?.let(::setOf) ?: activeMembers
        ReminderRecipients.CREATOR -> setOfNotNull(config.onlyUser ?: creator)
        ReminderRecipients.SELECTED -> config.members
        ReminderRecipients.ALL -> activeMembers
    }.intersect(activeMembers)

internal fun suggestedTemplateName(note: String, category: String?, fallback: String) =
    note.trim().ifBlank { category?.trim().orEmpty() }.ifBlank { fallback }.take(80).trimEnd()
