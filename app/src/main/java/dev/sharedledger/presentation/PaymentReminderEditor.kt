package dev.sharedledger.presentation

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.data.PaymentReminder
import dev.sharedledger.data.PlannedPayment
import dev.sharedledger.data.ReminderRecipients
import dev.sharedledger.domain.*
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date

@Composable
internal fun ReminderEditor(
    schedule: PlannedPayment?, value: PaymentReminder, shared: Boolean, memberNames: Map<String, String>,
    currentUser: String?, assignee: String?, closedDates: Set<java.time.LocalDate>, onChange: (PaymentReminder) -> Unit
) {
    val context = LocalContext.current
    var custom by remember { mutableStateOf(false) }
    var recipients by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value.enabled, role = Role.Switch, onValueChange = {
        onChange(value.copy(enabled = it, offsets = if (it) value.offsets.ifEmpty { listOf(0) } else value.offsets, reviewRequired = false))
    }), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Enable reminders"), Modifier.weight(1f))
        Switch(value.enabled, null)
    }
    if (value.reviewRequired) Text(tr("Review this payment's previous reminder setting."), color = MaterialTheme.colorScheme.error)
    if (!value.enabled) return

    if (shared) {
        Select("Notify", value.mode, ReminderRecipients.entries, { it.labelForReminder() }, Modifier.fillMaxWidth()) {
            onChange(value.copy(mode = it, onlyUser = if (it == ReminderRecipients.CREATOR) currentUser else null))
            recipients = it == ReminderRecipients.SELECTED
        }
        if (value.mode == ReminderRecipients.SELECTED) {
            TextButton({ recipients = true }) { Text(tr("Choose notification recipients")) }
            if (value.members.any { it !in memberNames }) {
                Text(tr("Some reminder recipients need reassignment."), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    reminderPresets.forEach { offset ->
        val selected = offset in value.offsets
        PlanToggle(reminderOffsetLabel(offset), selected) {
            if (!it || value.offsets.size < MAX_REMINDER_OFFSETS) {
                val offsets = if (it) value.offsets + offset else value.offsets - offset
                onChange(value.copy(offsets = offsets, enabled = offsets.isNotEmpty()))
            }
        }
    }
    value.offsets.filterNot { it in reminderPresets }.sorted().forEach { offset ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(offsetText(offset), Modifier.weight(1f))
            IconButton({
                val offsets = value.offsets - offset
                onChange(value.copy(offsets = offsets, enabled = offsets.isNotEmpty()))
            }) { Icon(Icons.Outlined.DeleteOutline, tr("Remove reminder")) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ custom = true }, enabled = value.offsets.size < MAX_REMINDER_OFFSETS) { Text(tr("Add custom reminder")) }
        TextButton({ onChange(value.copy(enabled = false, offsets = emptyList())) }) { Text(tr("Remove all reminders")) }
    }
    val time = LocalTime.parse(value.localTime)
    val zone = ZoneId.of(value.zone)
    val formatted = DateFormat.getTimeFormat(context).apply { timeZone = java.util.TimeZone.getTimeZone(zone.id) }
    val wallClockFormat = DateFormat.getTimeFormat(context).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    val timeText = wallClockFormat.format(Date(time.toSecondOfDay() * 1000L))
    OutlinedButton({
        TimePickerDialog(context, { _, hour, minute ->
            onChange(value.copy(localTime = LocalTime.of(hour, minute).toString()))
        }, time.hour, time.minute, DateFormat.is24HourFormat(context)).show()
    }, Modifier.fillMaxWidth()) {
        Text("${tr("Notification time")} · $timeText")
    }
    val zones = remember { ZoneId.getAvailableZoneIds().sorted() }
    Select("Time zone", value.zone, zones, { it }, Modifier.fillMaxWidth()) { onChange(value.copy(zone = it)) }

    val who = if (!shared) tr("Only me") else when (value.mode) {
        ReminderRecipients.ASSIGNED -> assignee?.let { memberNames[it] ?: tr("Former member") } ?: tr("All budget members")
        ReminderRecipients.CREATOR -> memberNames[value.onlyUser] ?: tr("Only me")
        ReminderRecipients.SELECTED -> value.members.mapNotNull(memberNames::get).sorted().joinToString(", ")
            .ifBlank { tr("Choose notification recipients") }
        ReminderRecipients.ALL -> tr("All budget members")
    }
    val offsets = value.offsets.sortedDescending().map { offsetText(it) }.joinToString(", ")
    Text(stringResource(R.string.payment_reminder_summary, who, offsets, timeText, value.zone))
    if (schedule != null) {
        val now = Instant.now()
        val next = value.offsets.mapNotNull { offset ->
            val today = now.atZone(zone).toLocalDate()
            val window = today.plusDays(offset.toLong())
            schedule.occurrenceSequence(window).filterNot(closedDates::contains)
                .map { value.scheduledAt(it, offset) }.firstOrNull { it >= now }
        }.minOrNull()
        if (next != null) {
            val date = next.atZone(zone).toLocalDate().shortDate()
            Text(stringResource(R.string.payment_next_reminder, date, formatted.format(Date.from(next))))
        }
    }

    if (custom) {
        var days by remember { mutableStateOf("") }
        val offset = validCustomReminder(days, value.offsets)
        AlertDialog(onDismissRequest = { custom = false }, title = { Text(tr("Add custom reminder")) }, text = {
            OutlinedTextField(days, { days = it }, label = { Text(tr("Days before payment")) }, singleLine = true,
                isError = days.isNotEmpty() && offset == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text(tr("Enter a unique number from 1 to 365.")) })
        }, confirmButton = {
            TextButton({ offset?.let { onChange(value.copy(offsets = value.offsets + it)); custom = false } },
                enabled = offset != null) { Text(tr("Add")) }
        }, dismissButton = { TextButton({ custom = false }) { Text(tr("Cancel")) } })
    }
    if (recipients) {
        var selected by remember { mutableStateOf(value.members) }
        AlertDialog(onDismissRequest = { recipients = false }, title = { Text(tr("Choose notification recipients")) }, text = {
            Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
                (memberNames.keys + value.members).distinct().sortedBy { memberNames[it].orEmpty() }.forEach { id ->
                    PlanToggle(memberNames[id] ?: "Former member", id in selected) {
                        if (!it || id in memberNames) selected = if (it) selected + id else selected - id
                    }
                }
            }
        }, confirmButton = {
            TextButton({ onChange(value.copy(members = selected, mode = ReminderRecipients.SELECTED)); recipients = false },
                enabled = selected.any { it in memberNames }) { Text(tr("Apply")) }
        }, dismissButton = { TextButton({ recipients = false }) { Text(tr("Cancel")) } })
    }
}

private fun ReminderRecipients.labelForReminder() = when (this) {
    ReminderRecipients.ASSIGNED -> "Assigned member"
    ReminderRecipients.CREATOR -> "Only me"
    ReminderRecipients.SELECTED -> "Specific budget members"
    ReminderRecipients.ALL -> "All budget members"
}

private fun reminderOffsetLabel(offset: Int) = when (offset) {
    0 -> "On the payment day"
    1 -> "1 day before"
    3 -> "3 days before"
    else -> "7 days before"
}

@Composable
private fun offsetText(offset: Int) = when (offset) {
    in reminderPresets -> tr(reminderOffsetLabel(offset))
    else -> pluralStringResource(R.plurals.payment_custom_offset, offset, offset)
}
