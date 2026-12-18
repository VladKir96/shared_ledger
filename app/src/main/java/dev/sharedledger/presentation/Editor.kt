package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sharedledger.R
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import java.time.LocalDate
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class BudgetInput { RATE, AMOUNT, REFERENCE }

@Composable
fun EditorScreen(state: LedgerState, vm: LedgerViewModel, type: EntryType, entry: Entry?, duplicate: Boolean,
                 feeAccount: String? = null, prefill: Template? = null, payment: Pair<String, LocalDate>? = null,
                 templateId: String? = null, quick: Boolean = false, defaultAccount: String? = null, defaultCurrency: String? = null,
                 onSaved: (() -> Unit)? = null, heading: String? = null, navigateBack: () -> Unit) {
    val budget = state.budget ?: return
    val editing = entry != null && !duplicate
    val accounts = remember(state.ledger.accounts, entry) {
        state.ledger.accounts.filter { it.budgetId == budget.id && it.deletedAt == null &&
            (!it.archived || it.id == entry?.accountId || it.id == entry?.destinationId) }
    }
    val categories = remember(state.ledger.categories, state.ledger.entries, type, entry) {
        val recent = state.ledger.entries.filter { it.type == type }.take(50)
            .groupingBy { it.categoryId }.eachCount()
        state.ledger.categories.filter { it.type == type && (!it.archived || it.id == entry?.categoryId) }
            .sortedWith(compareByDescending<Category> { recent[it.id] ?: 0 }.thenBy { it.order })
    }
    val user by vm.repository.principal.collectAsStateWithLifecycle()
    val general = remember(user, budget.id, type) { vm.budgetPreferences.get(user, budget.id).transaction(type) }
    val initial = transactionStartingValues(accounts, budget, type, general, state.preferences.lastAccount,
        entry = entry, template = prefill, originAccount = feeAccount ?: defaultAccount, originCurrency = defaultCurrency)
    var accountId by rememberSaveable(budget.id, user) { mutableStateOf(initial.accountId) }
    if (accounts.none { it.id == accountId } && initial.accountId != null) accountId = initial.accountId
    val account = accounts.find { it.id == accountId }
    var categoryId by rememberSaveable { mutableStateOf(entry?.categoryId ?: prefill?.categoryId?.takeIf { id -> categories.any { it.id == id } } ?: feeAccount?.let {
        categories.firstOrNull { category -> category.name == "Taxes & Fees" }?.id
    }) }
    var dateText by rememberSaveable { mutableStateOf(if (duplicate) LocalDate.now().toString() else entry?.date ?: LocalDate.now().toString()) }
    val date = LocalDate.parse(dateText)
    var currencyOverride by rememberSaveable(budget.id, user) { mutableStateOf(initial.currency) }
    val currency = if (type == EntryType.TRANSFER) account?.currency ?: budget.currency else currencyOverride ?: account?.currency ?: budget.currency
    var amountText by rememberSaveable { mutableStateOf((entry?.amount ?: prefill?.amount).orEmpty()) }
    var note by rememberSaveable { mutableStateOf(entry?.note ?: prefill?.note ?: if (feeAccount != null) "Bank fee" else "") }
    var payer by rememberSaveable { mutableStateOf(entry?.payer ?: vm.repository.principal.value.takeIf { budget.principal != null }) }
    var destinationId by rememberSaveable { mutableStateOf(entry?.destinationId) }
    val destinations = accounts.filter { it.id != accountId }
    val destination = destinations.find { it.id == destinationId }
    var received by rememberSaveable { mutableStateOf(entry?.destinationAmount.orEmpty()) }
    var showRates by rememberSaveable { mutableStateOf(false) }
    var manualAccount by rememberSaveable { mutableStateOf("") }
    var budgetInput by rememberSaveable { mutableStateOf<BudgetInput?>(null) }
    var budgetText by rememberSaveable { mutableStateOf("") }
    var showBudgetRate by rememberSaveable { mutableStateOf(false) }
    var initialBudgetInput by rememberSaveable { mutableStateOf<BudgetInput?>(null) }
    var initialBudgetText by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val amountFocus = remember { FocusRequester() }
    var selectedTemplate by rememberSaveable { mutableStateOf(templateId) }
    var focusAmount by rememberSaveable { mutableStateOf((quick || prefill != null) && prefill?.amount == null) }
    LaunchedEffect(focusAmount) {
        if (focusAmount) {
            amountFocus.requestFocus()
            keyboard?.show()
            focusAmount = false
        }
    }
    val notes by produceState(emptyList(), state.ledger.entries, budget.id, categoryId, type) {
        value = categoryId?.let { selected ->
            withContext(Dispatchers.Default) { noteSuggestions(state.ledger.entries, budget.id, selected, type) }
        }.orEmpty()
    }
    val editingActual = editing && entry?.bankConversion?.source == BankSource.BANK_ACTUAL
    val editingEntered = editing && entry?.bankConversion?.source == BankSource.ENTERED_AMOUNT
    var enteredAmount by rememberSaveable { mutableStateOf(entry?.accountAmount.takeIf { editingActual || editingEntered }) }
    var bankConfirmed by rememberSaveable { mutableStateOf(editingActual) }
    var keepAmount by rememberSaveable { mutableStateOf(false) }
    var inverseRate by rememberSaveable { mutableStateOf(true) }
    val pair = account?.takeIf { type != EntryType.TRANSFER && it.currency != currency }?.let {
        BankPair(budget.id, it.id, currency, it.currency, type)
    }
    val estimate = observeBankOffer(pair, date, entry?.id.takeIf { editing }, state.ledger.entries, vm)
    val budgetPair = account?.takeIf { type != EntryType.TRANSFER && currency != budget.currency }?.let {
        BudgetRatePair(budget.id, it.id, currency, budget.currency, type)
    }
    val previous = entry.takeIf { editing }
    val manualBudget = budgetInput == BudgetInput.RATE || budgetInput == BudgetInput.AMOUNT
    val useReference = budgetInput == BudgetInput.REFERENCE
    val budgetSuggestion = observeBudgetRate(budgetPair, date, previous, state.ledger.entries, useReference, manualBudget, vm)
    val budgetValuation = when (budgetInput) {
        BudgetInput.RATE -> normalizeAmountInput(budgetText)?.let(::parseValuationRate)?.let { BudgetValuationEdit.Rate(it) }
        BudgetInput.AMOUNT -> parseCurrencyInput(budgetText)?.let { BudgetValuationEdit.Amount(it) }
        BudgetInput.REFERENCE -> BudgetValuationEdit.Reference
        null -> null
    }

    fun clearBankInput() {
        enteredAmount = null
        bankConfirmed = false
        keepAmount = false
    }

    fun clearBudgetInput() {
        budgetInput = null
        budgetText = ""
    }

    fun originalAmount(value: BigDecimal) = previous?.takeIf {
        it.currency == currency && it.amount.decimal().compareTo(value) == 0
    }?.amount?.decimal() ?: value.forCurrency(currency)

    fun changeOriginal(value: String) {
        if (value == amountText) return
        val oldValue = normalizeAmountInput(amountText)?.toBigDecimalOrNull()
        val newValue = normalizeAmountInput(value)?.toBigDecimalOrNull()
        if (budgetInput == BudgetInput.AMOUNT && oldValue != null && oldValue.compareTo(newValue ?: BigDecimal.ZERO) != 0) {
            budgetValuation?.manualConversion(originalAmount(oldValue), budget.currency, date)?.let {
                budgetInput = BudgetInput.RATE
                budgetText = it.rate
            }
        }
        if (!keepAmount && oldValue?.compareTo(newValue ?: BigDecimal.ZERO) != 0) clearBankInput()
        amountText = value
    }

    var delete by remember { mutableStateOf(false) }
    val result = remember(amountText) { normalizeAmountInput(amountText)?.toBigDecimalOrNull() }
    val allowed = budget.role != Role.VIEWER
    val busy by vm.busy.collectAsState()
    val original = result?.let(::originalAmount)?.takeIf { it.isBudgetMagnitude() }
    val recordedBudgetRate = budgetPair?.recorded(previous, date)?.takeUnless { useReference || manualBudget }
    val budgetPreview = original?.let { value ->
        when {
            manualBudget -> budgetValuation?.manualConversion(value, budget.currency, date)
            recordedBudgetRate != null && previous != null && value.compareTo(previous.amount.decimal()) == 0 ->
                Conversion(requireNotNull(previous.budgetAmount), recordedBudgetRate.value, recordedBudgetRate.date, recordedBudgetRate.source)
            else -> budgetSuggestion.quote?.budgetConversion(value, budget.currency)
        }
    }
    val budgetError = original != null && (
        (manualBudget || budgetSuggestion.quote != null) && budgetPreview == null ||
            recordedBudgetRate != null && previous?.budgetRateConfirmedAt != null && budgetPreview?.amount?.decimal()?.signum() == 0
        )
    val manualQuote = parseCurrencyInput(manualAccount)?.takeIf { it.signum() > 0 }?.let { RateQuote(it.storage(), dateText, "Manual") }
    val exactStored = entry?.takeIf { editing && it.accountId == accountId && it.currency == currency && it.date == dateText &&
        original?.compareTo(it.amount.decimal()) == 0 && manualQuote == null }
    val suggestion = pair?.let {
        exactStored?.accountAmount ?: original?.let { amount ->
            if (manualQuote != null) manualQuote.convert(amount, it.accountCurrency).takeIf { value -> value.decimal().signum() > 0 }
            else estimate?.amount(amount, it.accountCurrency)?.storage()
        }
    }
    val shownAccount = enteredAmount ?: suggestion.orEmpty()
    fun validAccountAmount(value: BigDecimal) = pair?.let { scope ->
        value.takeIf { it.signum() > 0 &&
            runCatching { it.setScale(currencyScale(scope.accountCurrency), RoundingMode.UNNECESSARY) }.isSuccess }
    }
    val validEntered = parseCurrencyInput(shownAccount)?.let(::validAccountAmount)
    val receivedAmount = parseCurrencyInput(received)
    val receivedCurrency = destination?.currency?.takeIf { type == EntryType.TRANSFER && it != currency }
    val correctionNeedsConfirmation = editingActual && exactStored != null && enteredAmount != null &&
        validEntered?.compareTo(exactStored.accountAmount?.decimal() ?: java.math.BigDecimal.ZERO) != 0 && !bankConfirmed
    val canSave = allowed && !busy && original != null && account != null &&
        !budgetError && (!useReference || budgetPreview != null) &&
        (!correctionNeedsConfirmation && (enteredAmount == null || pair == null || validEntered != null)) &&
        (if (type == EntryType.TRANSFER) destination != null else categories.any { it.id == categoryId }) &&
        (receivedCurrency == null || receivedAmount?.forCurrency(receivedCurrency)?.isBudgetMagnitude() == true)

    fun submit() {
        val selectedAccount = account ?: return
        val amount = result ?: return
        val accountRate = parseCurrencyInput(manualAccount)
        if (manualAccount.isNotBlank() && accountRate?.signum() != 1) {
            vm.notice("Enter a positive decimal exchange rate.")
            return
        }
        val draft = EntryDraft(type, amount, date, selectedAccount.id, categoryId, currency, note, payer,
            destinationId, receivedAmount, accountRate, budgetValuation,
            validEntered.takeIf { pair != null && enteredAmount != null }, bankConfirmed && pair != null)
        vm.execute("Transaction saved".takeIf { onSaved == null }, onSaved ?: navigateBack) {
            val offline = !vm.rateNetwork.available() && date <= LocalDate.now()
            if (payment == null) vm.repository.saveEntry(budget.id, draft, entry?.id.takeIf { editing }, offline, selectedTemplate)
            else vm.planning.complete(budget.id, payment.first, payment.second, draft, offline)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(navigateBack) { Icon(Icons.Outlined.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                ResponsiveTitle(tr((if (editing) "Edit " else "New ") + type.label().lowercase()), style = MaterialTheme.typography.headlineSmall)
                heading?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (editing && allowed) IconButton({ delete = true }, enabled = !busy) { Icon(Icons.Outlined.DeleteOutline, "Delete transaction") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (entry == null && payment == null && type.isCashFlow && !quick) {
                RecentTemplates(state, vm, type) { id, template ->
                    selectedTemplate = id
                    val selected = transactionStartingValues(accounts, budget, type, general, state.preferences.lastAccount,
                        template = template, originAccount = feeAccount ?: defaultAccount, originCurrency = defaultCurrency)
                    accountId = selected.accountId
                    categoryId = template.categoryId.takeIf { id -> categories.any { it.id == id } }
                    currencyOverride = selected.currency
                    amountText = template.amount.orEmpty()
                    note = template.note
                    manualAccount = ""
                    clearBudgetInput()
                    clearBankInput()
                    focusAmount = template.amount == null
                }
            }
            AmountField(stringResource(R.string.editor_transaction_amount, currency), amountText, { changeOriginal(it) },
                Modifier.fillMaxWidth().focusRequester(amountFocus), tag = "transaction-amount", enabled = allowed,
                isError = amountText.isNotBlank() && original == null,
                calculatorValue = { originalAmount(it).takeIf(BigDecimal::isBudgetMagnitude) })
            if (budgetPair != null) {
                TextButton({
                    keyboard?.hide()
                    focus.clearFocus()
                    initialBudgetInput = budgetInput
                    initialBudgetText = budgetText
                    showBudgetRate = true
                }, Modifier.testTag("edit-budget-rate")) {
                    Icon(Icons.Outlined.SwapHoriz, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_edit_exchange_rate),
                        color = if (budgetError) MaterialTheme.colorScheme.error else LocalContentColor.current)
                }
            }
            if (pair != null) {
                val source = when {
                    bankConfirmed -> BankSource.BANK_ACTUAL
                    enteredAmount != null -> BankSource.ENTERED_AMOUNT
                    exactStored?.bankConversion != null -> exactStored.bankConversion.source
                    manualQuote != null -> BankSource.MANUAL_RATE
                    exactStored?.accountRateSource?.startsWith(MANUAL_RATE) == true -> BankSource.MANUAL_RATE
                    exactStored?.accountRateDate == dateText -> BankSource.REFERENCE_API
                    exactStored?.accountAmount != null -> BankSource.CACHED_RATE
                    else -> estimate?.conversion?.source ?: BankSource.PENDING
                }
                val sourceDay = exactStored?.accountRateDate ?: estimate?.quote?.date
                Panel(Modifier.fillMaxWidth()) {
                    AmountField(if (type == EntryType.INCOME) "Account credit in ${pair.accountCurrency}" else "Account debit in ${pair.accountCurrency}",
                        shownAccount, { enteredAmount = it; bankConfirmed = false }, Modifier.fillMaxWidth(),
                        tag = "bank-account-amount", enabled = allowed, isError = enteredAmount != null && validEntered == null,
                        calculatorValue = { parseCurrencyInput(it.storage())?.let(::validAccountAmount) })
                    val priorConfirmation = exactStored?.bankConversion?.priorBankConfirmationAt ?: estimate?.conversion?.priorBankConfirmationAt
                    Text(bankSourceLabel(source, sourceDay, priorConfirmation), style = MaterialTheme.typography.bodySmall)
                    if (original != null && validEntered != null) {
                        Text(bankRateText(original, validEntered, currency, pair.accountCurrency, inverseRate),
                            Modifier.testTag("effective-bank-rate"), style = MaterialTheme.typography.titleMedium)
                        TextButton({ inverseRate = !inverseRate }) { Text("Swap rate direction") }
                    }
                    if (correctionNeedsConfirmation) Text("Confirm the corrected bank amount before saving.", color = MaterialTheme.colorScheme.error)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(bankConfirmed, { checked ->
                            if (checked) enteredAmount = validEntered?.storage()
                            bankConfirmed = checked
                        }, enabled = allowed && original != null && validEntered != null && !(editingActual && bankConfirmed && exactStored != null),
                            modifier = Modifier.testTag("confirm-bank-amount"))
                        Text("Confirm actual bank amount")
                    }
                    if (enteredAmount != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(keepAmount, { keepAmount = it })
                            Text("Keep account amount when changing transaction amount")
                        }
                        if (!editingActual || exactStored == null) TextButton(::clearBankInput) { Text("Use estimate") }
                    }
                    Text("Record a separately posted bank fee as a separate expense.", style = MaterialTheme.typography.bodySmall)
                }
            }
            val accountNames = accounts.associate { it.id to "${it.name} · ${it.currency}" }
            val fromLabel = if (type == EntryType.TRANSFER) "From account" else "Account"
            val toWidth = if (type == EntryType.TRANSFER) selectorWidth("To account", accountNames[destinationId].orEmpty())
                else selectorWidth("Currency", currency)
            ResponsivePair(selectorWidth(fromLabel, accountNames[accountId].orEmpty()), toWidth, first = { modifier ->
                Select(fromLabel, accountId, accounts.map { it.id },
                    { accountNames[it] ?: "Choose account" }, modifier) {
                    accountId = it
                    if (entry != null) currencyOverride = null
                    manualAccount = ""
                    clearBudgetInput()
                    clearBankInput()
                    if (destinationId == it) destinationId = null
                }
            }) { modifier ->
                if (type != EntryType.TRANSFER) Select("Currency", currency, currencyCodes, { it }, modifier) {
                    currencyOverride = it; manualAccount = ""; clearBudgetInput(); clearBankInput()
                } else Select("To account", destinationId, destinations.map { it.id }, { accountNames[it] ?: "Choose account" },
                    modifier) { destinationId = it; received = "" }
            }
            if (type != EntryType.TRANSFER) {
                val names = categories.associate { it.id to it.name }
                Select("Category", categoryId, categories.map { it.id }, { names[it] ?: "Choose category" }, Modifier.fillMaxWidth()) { categoryId = it }
            } else if (receivedCurrency != null) {
                AmountField(stringResource(R.string.editor_received_amount, receivedCurrency), received, { received = it },
                    Modifier.fillMaxWidth(), tag = "transfer-received-amount", enabled = allowed,
                    isError = received.isNotBlank() && receivedAmount?.forCurrency(receivedCurrency)?.isBudgetMagnitude() != true,
                    calculatorValue = { it.forCurrency(receivedCurrency).takeIf(BigDecimal::isBudgetMagnitude) })
                val destinationAmount = receivedAmount?.forCurrency(receivedCurrency)?.takeIf(BigDecimal::isBudgetMagnitude)
                if (original != null && destinationAmount != null) {
                    Text(exchangeRateText(effectiveBankRate(original, destinationAmount), currency, receivedCurrency),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            DateButton("", date, Modifier.fillMaxWidth()) { dateText = it.toString(); manualAccount = ""; clearBudgetInput() }
            if (state.ledger.members.isNotEmpty()) {
                val members = state.ledger.members.associate { it.userId to it.name }
                Select("Paid by", payer, state.ledger.members.filter { it.active || it.userId == payer }.map { it.userId },
                    { members[it] ?: "Select payer" }, Modifier.fillMaxWidth()) { payer = it }
            }
            Field(tr("Note (optional)"), note, { if (it.length <= 2000) note = it }, singleLine = false)
            if (notes.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(notes) { previous ->
                    SuggestionChip({ note = previous }, { Text(previous, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        Modifier.widthIn(max = 190.dp))
                }
            }
            if (pair != null) {
                TextButton({ showRates = !showRates }) {
                    Text(tr(if (showRates) "Hide manual rate" else "Manual exchange rate"))
                }
                if (showRates) {
                    OutlinedTextField(manualAccount, { manualAccount = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Manual $currency → ${pair.accountCurrency}") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    manualQuote?.let { Text(exchangeRateText(it.value.decimal(), currency, pair.accountCurrency, inverse = inverseRate),
                        style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        Button(::submit, enabled = canSave, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp).heightIn(min = 50.dp)) {
            Text(tr(if (busy) "Saving…" else if (editing) "Save changes" else "Save ${type.label().lowercase()}"))
        }
    }
    if (showBudgetRate && budgetPair != null) {
        val quote = budgetSuggestion.quote
        val displayedRate = budgetPreview?.rate ?: quote?.value.orEmpty().takeUnless { manualBudget }.orEmpty()
        var rateFocused by remember { mutableStateOf(false) }
        fun cancel() {
            budgetInput = initialBudgetInput
            budgetText = initialBudgetText
            showBudgetRate = false
        }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(stringResource(R.string.editor_budget_exchange_rate)) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        when {
                            budgetInput == BudgetInput.RATE -> budgetText
                            rateFocused -> displayedRate
                            else -> displayedRate.toBigDecimalOrNull()?.let { formatExchangeRate(it) }.orEmpty()
                        },
                        { if (it.length <= 120) { budgetInput = BudgetInput.RATE; budgetText = it } },
                        Modifier.fillMaxWidth().testTag("budget-rate").onFocusChanged { rateFocused = it.isFocused }, enabled = allowed, singleLine = true,
                        label = { Text(stringResource(R.string.editor_budget_rate, budgetPair.budget, budgetPair.original)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = budgetInput == BudgetInput.RATE && (budgetError || budgetValuation == null)
                    )
                    AmountField(stringResource(R.string.editor_budget_amount, budgetPair.budget),
                        if (budgetInput == BudgetInput.AMOUNT) budgetText else budgetPreview?.amount.orEmpty(),
                        { budgetInput = BudgetInput.AMOUNT; budgetText = it }, Modifier.fillMaxWidth(),
                        tag = "budget-amount", enabled = allowed,
                        isError = budgetInput == BudgetInput.AMOUNT && (budgetError || budgetValuation == null),
                        calculatorValue = { amount -> parseCurrencyInput(amount.storage())?.takeIf {
                            it.isBudgetMagnitude() && runCatching {
                                it.setScale(currencyScale(budgetPair.budget), RoundingMode.UNNECESSARY)
                            }.isSuccess
                        } })
                    val status = when {
                        budgetError -> "Enter a positive budget amount within the currency’s precision and supported range."
                        manualBudget -> "User-defined · Save to remember this rate for this account and transaction type."
                        quote != null -> "${budgetRateLabel(quote.source)} · ${LocalDate.parse(quote.date).shortDate()}"
                        budgetSuggestion.checking -> "Checking exchange rates…"
                        useReference -> "No reference rate is available for this date."
                        else -> "Conversion pending"
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = if (budgetError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (allowed && !useReference && (manualBudget || quote?.source.isManualBudgetRate() || recordedBudgetRate != null))
                        TextButton({ budgetInput = BudgetInput.REFERENCE; budgetText = "" }) { Text("Use reference rate") }
                    if (allowed && budgetInput != null) TextButton(::clearBudgetInput) { Text("Use saved or suggested rate") }
                }
            },
            dismissButton = { TextButton(::cancel) { Text(tr("Cancel")) } },
            confirmButton = {
                TextButton({ showBudgetRate = false }, Modifier.testTag("apply-budget-rate"),
                    enabled = (!manualBudget || budgetValuation != null && !budgetError) && (!useReference || budgetPreview != null)) {
                    Text(stringResource(R.string.editor_rate_done))
                }
            })
    }
    if (delete && entry != null) Confirm("Delete transaction?", "It will be removed from your history and totals.",
        { delete = false }, "Delete") {
        vm.execute("Transaction deleted", navigateBack) { vm.repository.deleteEntry(entry) }
        delete = false
    }
}

@Composable
fun Confirm(title: String, description: String, dismiss: () -> Unit, action: String, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { ResponsiveTitle(tr(title)) },
        text = { Text(tr(description), Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = { TextButton(dismiss) { Text(tr("Cancel")) } }, confirmButton = { TextButton(confirm) { Text(action) } })
}
