package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.Entry
import dev.sharedledger.data.BankSource
import dev.sharedledger.domain.*

@Composable
internal fun TransactionDetails(entry: Entry, state: LedgerState, vm: LedgerViewModel, dismiss: () -> Unit,
                                edit: (Boolean) -> Unit, template: () -> Unit, fee: () -> Unit) {
    var more by remember(entry.id) { mutableStateOf(false) }
    var actions by remember(entry.id) { mutableStateOf(false) }
    var deleting by remember(entry.id) { mutableStateOf(false) }
    val editable = state.budget?.role in setOf(Role.OWNER, Role.EDITOR)
    val currency = state.budget?.currency ?: entry.budgetCurrency
    val expanded = tr(if (more) "Expanded" else "Collapsed")
    if (deleting) {
        Confirm("Delete transaction?", "This removes the transaction from your history.", { deleting = false }, tr("Delete")) {
            vm.execute("Transaction deleted", dismiss) { vm.repository.deleteEntry(entry) }
        }
        return
    }
    AlertDialog(onDismissRequest = dismiss, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("transaction-details"),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val bank = entry.bankConversion
            val status = if (entry.currency != entry.accountCurrency && entry.accountAmount != null &&
                (bank?.source in setOf(BankSource.BANK_STALE, BankSource.REFERENCE_API, BankSource.CACHED_RATE,
                    BankSource.BANK_ESTIMATED, BankSource.ENTERED_AMOUNT) || bank == null && entry.accountRateSource != "Manual"))
                bank?.let { tr(bankSourceLabel(it.source)) } ?: tr("Estimated account conversion") else null
            EntryRow(entry, state.ledger, currency, accountStatus = status)
            val hasDetails = entry.currency != currency || entry.currency != entry.accountCurrency ||
                entry.transferRate != null || entry.destinationAmount != null && entry.destinationCurrency != entry.currency ||
                state.ledger.members.any { it.userId == entry.creator && it.userId != entry.payer }
            if (hasDetails) TextButton({ more = !more }, Modifier.testTag("transaction-more-details").semantics { stateDescription = expanded }) {
                Text(tr("More details"))
            }
            if (more && hasDetails) {
                RecordedExchangeRates(entry, currency)
                entry.destinationCurrency?.let { target ->
                    entry.destinationAmount?.let { FinancialLine("${tr("Received")} · ${money(it.decimal(), target)}") }
                }
                entry.transferRate?.let { rate ->
                    entry.destinationCurrency?.let { target ->
                        Text("${tr("Transfer rate")} · " + exchangeRateText(rate.decimal(), entry.currency, target))
                    }
                }
                state.ledger.members.find { it.userId == entry.creator && it.userId != entry.payer }?.let {
                    Text("${tr("Created by")} · ${it.name}")
                }
                if (editable && entry.currency != entry.accountCurrency &&
                    state.ledger.accounts.any { it.id == entry.accountId && !it.archived }) {
                    TextButton(fee) { Text(tr("Record separate bank fee")) }
                }
            }
        }
    }, confirmButton = {
        if (editable) TextButton({ edit(false) }) { Text(tr("Edit")) }
        else TextButton(dismiss) { Text(tr("Close")) }
    }, dismissButton = {
        if (editable) Row {
            IconButton(dismiss) { Icon(Icons.Outlined.Close, tr("Close")) }
            Box {
                IconButton({ actions = true }) { Icon(Icons.Outlined.MoreVert, tr("Transaction actions")) }
                DropdownMenu(actions, { actions = false }) {
                    DropdownMenuItem({ Text(tr("Duplicate")) }, { actions = false; edit(true) })
                    if (entry.type.isCashFlow) DropdownMenuItem({ Text(tr("Save as template")) }, { actions = false; template() })
                    DropdownMenuItem({ Text(tr("Delete")) }, { actions = false; deleting = true })
                }
            }
        }
    })
}
