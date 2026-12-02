package dev.sharedledger.presentation

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.data.Account
import dev.sharedledger.data.BalanceAdjustment
import dev.sharedledger.data.PendingChange
import dev.sharedledger.domain.*
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Date
import java.util.TimeZone

internal fun adjustmentMoney(value: BigDecimal, currency: String): String =
    (if (value.signum() < 0) "−" else "+") + money(value.abs(), currency)

private fun BalanceAdjustment.effective() = Instant.ofEpochMilli(effectiveAt).atZone(ZoneId.of(zone))

@Composable
private fun adjustmentTimeText(time: ZonedDateTime): String {
    val context = LocalContext.current
    return DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone(time.zone.id) }
        .format(Date.from(time.toInstant()))
}

@Composable
internal fun BalanceAdjustmentDialog(
    state: LedgerState, vm: LedgerViewModel, account: Account, existing: BalanceAdjustment?,
    dismiss: () -> Unit, review: PendingChange? = null
) {
    val context = LocalContext.current
    val initial = remember(existing?.id) { existing?.effective() ?: ZonedDateTime.now() }
    var timestamp by rememberSaveable(existing?.id) { mutableStateOf(initial.toString()) }
    val effective = ZonedDateTime.parse(timestamp)
    val instant = effective.toInstant()
    val live = remember(account, state.ledger.entries, state.ledger.adjustments, timestamp, existing?.id) {
        balanceForAdjustment(account, state.ledger.entries, state.ledger.adjustments, effective.toLocalDate(),
            instant.toEpochMilli(), existing?.id)
    }
    var expectedText by rememberSaveable(timestamp, existing?.id) { mutableStateOf(live.value.storage()) }
    var expectedDay by rememberSaveable(timestamp, existing?.id) { mutableStateOf(live.dayEnd.storage()) }
    val expected = expectedText.decimal()
    val changed = expected.compareTo(live.value) != 0 || expectedDay.decimal().compareTo(live.dayEnd) != 0
    var actualText by rememberSaveable(account.id, existing?.id) {
        val initialAmount = when {
            review != null && existing != null -> existing.balanceBefore.decimal() + existing.amount.decimal()
            existing != null -> live.value + existing.amount.decimal()
            else -> live.value
        }
        mutableStateOf(initialAmount.storage())
    }
    var note by rememberSaveable(existing?.id) { mutableStateOf(existing?.note.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy by vm.busy.collectAsState()
    val entered = parseCurrencyInput(actualText)?.forCurrency(account.currency)
    val delta = entered?.subtract(expected)
    val future = instant > Instant.now()
    val active = state.budget?.id == account.budgetId && state.budget?.role != Role.VIEWER
    val enabled = active && !busy && !future && !changed && live.pending == 0 && delta != null && delta.signum() != 0
    val savedMessage = tr("Balance adjusted")
    fun retime(time: ZonedDateTime) {
        if (entered?.compareTo(expected) == 0) {
            actualText = balanceForAdjustment(account, state.ledger.entries, state.ledger.adjustments, time.toLocalDate(),
                time.toInstant().toEpochMilli(), existing?.id).value.storage()
        }
        timestamp = time.toString()
        error = null
    }

    EditDialog(if (existing == null) "Adjust balance" else "Edit balance adjustment", dismiss, enabled, {
        val actual = requireNotNull(entered)
        vm.execute(savedMessage, dismiss, failed = { error = it }) {
            vm.repository.saveBalanceAdjustment(account.budgetId, account.id, effective, actual, expected, expectedDay.decimal(),
                note, existing?.id, review?.operationId)
        }
    }) {
        Text("${account.name} · ${account.currency}", style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.adjustment_calculated_balance, money(live.value, account.currency)))
        AmountField(tr("Actual balance"), actualText, { actualText = it }, Modifier.fillMaxWidth(), tag = "actual-balance",
            isError = actualText.isNotBlank() && entered == null, calculatorValue = {
                parseCurrencyInput(it.storage())?.forCurrency(account.currency)
            })
        TextButton({
            actualText = if (actualText.startsWith('-')) actualText.drop(1) else "-" + actualText.removePrefix("+")
        }) { Text(tr("Change balance sign")) }
        Text(stringResource(R.string.adjustment_change,
            if (delta == null || changed || live.pending > 0) "—"
            else if (delta.signum() == 0) money(BigDecimal.ZERO, account.currency) else adjustmentMoney(delta, account.currency)))
        DateButton(tr("Date"), effective.toLocalDate(), Modifier.fillMaxWidth()) {
            retime(ZonedDateTime.of(it, effective.toLocalTime(), effective.zone))
        }
        OutlinedButton({
            TimePickerDialog(context, { _, hour, minute ->
                retime(effective.withHour(hour).withMinute(minute).withSecond(0).withNano(0))
            }, effective.hour, effective.minute, DateFormat.is24HourFormat(context)).show()
        }, Modifier.fillMaxWidth()) { Text(tr("Time") + " · " + adjustmentTimeText(effective)) }
        Field(tr("Note (optional)"), note, { if (it.length <= 2000) note = it }, singleLine = false)
        if (live.pending > 0) Text(tr("Finish pending account conversions before adjusting the balance."),
            color = MaterialTheme.colorScheme.error)
        if (future) Text(tr("Choose a date and time no later than now."), color = MaterialTheme.colorScheme.error)
        if (changed) {
            Text(tr("The calculated balance changed. Review the adjustment and try again."), color = MaterialTheme.colorScheme.error)
            TextButton({
                if (entered?.compareTo(expected) == 0) actualText = live.value.storage()
                expectedText = live.value.storage()
                expectedDay = live.dayEnd.storage()
                error = null
            }) { Text(tr("Use updated balance")) }
        }
        error?.let { Text(tr(it), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun BalanceAdjustmentDetails(state: LedgerState, vm: LedgerViewModel, record: BalanceAdjustment, dismiss: () -> Unit) {
    val account = state.ledger.accounts.find { it.id == record.accountId } ?: return
    val at = record.effective()
    val writable = state.budget?.role != Role.VIEWER
    val deletedMessage = tr("Balance adjustment deleted")
    var editing by remember(record.id) { mutableStateOf(false) }
    var deleting by remember(record.id) { mutableStateOf(false) }
    when {
        editing -> BalanceAdjustmentDialog(state, vm, account, record, { editing = false })
        deleting -> Confirm("Delete balance adjustment?", "This recalculates the account balance from the adjustment date.",
            { deleting = false }, tr("Delete")) {
            vm.execute(deletedMessage, dismiss) { vm.repository.deleteBalanceAdjustment(record) }
        }
        else -> AlertDialog(onDismissRequest = dismiss, title = { Text(tr("Balance adjustment")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EntryRow(record.historyEntry(), state.ledger)
                Text("${at.toLocalDate().shortDate()} · ${adjustmentTimeText(at)} · ${at.zone.id}")
                state.ledger.members.find { it.userId == record.creator }?.let {
                    Text(stringResource(R.string.adjustment_recorded_by, it.name))
                }
                if (record.note.isNotBlank()) Text(record.note)
                if (writable) TextButton({ deleting = true }) { Text(tr("Delete")) }
            }
        }, confirmButton = { TextButton(if (writable) ({ editing = true }) else dismiss) { Text(tr(if (writable) "Edit" else "Close")) } },
            dismissButton = { if (writable) TextButton(dismiss) { Text(tr("Close")) } })
    }
}
