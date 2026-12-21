package dev.sharedledger.presentation

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun Enum<*>.label(): String = name.lowercase().replace('_', ' ').replaceFirstChar { it.titlecase() }

fun LocalDate.shortDate(): String = format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LedgerFormats.locale))
fun Period.title(): String = when (mode) {
    PeriodMode.ALL -> "All time"
    PeriodMode.MONTH -> anchor.format(DateTimeFormatter.ofPattern("LLLL yyyy", LedgerFormats.locale)).replaceFirstChar { it.titlecase() }
    PeriodMode.YEAR -> anchor.year.toString()
    PeriodMode.DAY, PeriodMode.SPECIFIC -> anchor.shortDate()
    else -> "${span.from?.shortDate().orEmpty()} – ${span.to?.shortDate().orEmpty()}"
}

@Composable
fun <T> Select(label: String, current: T, options: List<T>, describe: (T) -> String, modifier: Modifier = Modifier,
               searchTerms: ((T) -> Collection<String>)? = null, translateValue: (T) -> Boolean = { true },
               rowAction: (@Composable (T) -> Unit)? = null, onSelect: (T) -> Unit) {
    var show by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun describeValue(value: T) = describe(value).let { if (translateValue(value)) translated(context, it) else it }
    OutlinedButton(onClick = { show = true }, modifier = modifier, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp), enabled = options.isNotEmpty()) {
        Column(Modifier.weight(1f)) {
            ResponsiveTitle(tr(label), style = MaterialTheme.typography.labelSmall)
            val selection = describeValue(current)
            if (current is Enum<*> || searchTerms != null) ResponsiveTitle(selection, style = MaterialTheme.typography.labelLarge)
            else Text(selection, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp))
    }
    if (show) Dialog(onDismissRequest = { show = false }) {
        var query by remember { mutableStateOf("") }
        Panel(Modifier.fillMaxWidth().heightIn(max = 524.dp)) {
            Text(tr(label), style = MaterialTheme.typography.titleLarge)
            if (options.size > 10 || searchTerms != null) Field(tr("Search"), query, { query = it })
            LazyColumn(Modifier.weight(1f, fill = false)) {
                val term = query.categoryNameKey()
                items(options.filter { option ->
                    describeValue(option).categoryNameKey().contains(term) ||
                        searchTerms?.invoke(option)?.any { it.categoryNameKey().contains(term) } == true
                }) { option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ListItem(
                            headlineContent = { Text(describeValue(option)) },
                            trailingContent = if (option == current) { { Icon(Icons.Outlined.Check, "Selected") } } else null,
                            modifier = Modifier.weight(1f).clickable { onSelect(option); show = false }
                        )
                        rowAction?.invoke(option)
                    }
                }
            }
            TextButton({ show = false }, Modifier.align(Alignment.End)) { Text(tr("Cancel")) }
        }
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, singleLine: Boolean = true) {
    OutlinedTextField(value, onChange, label = { Text(label) }, modifier = modifier.fillMaxWidth(), singleLine = singleLine,
        shape = RoundedCornerShape(12.dp))
}

@Composable
fun DateButton(label: String, date: LocalDate, modifier: Modifier = Modifier, onDate: (LocalDate) -> Unit) {
    val context = LocalContext.current
    OutlinedButton({
        DatePickerDialog(context, { _, year, month, day -> onDate(LocalDate.of(year, month + 1, day)) },
            date.year, date.monthValue - 1, date.dayOfMonth).show()
    }, modifier, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(10.dp)) {
        Icon(Icons.Outlined.CalendarToday, null, Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(listOf(tr(label), date.shortDate()).filter { it.isNotBlank() }.joinToString(" "))
    }
}

@Composable
fun PeriodControl(period: Period, onPeriod: (Period) -> Unit, extended: Boolean = false) {
    var show by remember { mutableStateOf(false) }
    var mode by remember(period.mode) { mutableStateOf(period.mode) }
    var from by remember(period) { mutableStateOf(period.span.from ?: period.anchor) }
    var to by remember(period) { mutableStateOf(period.span.to ?: period.anchor) }
    val modes = PeriodMode.entries.filter { extended || it !in listOf(PeriodMode.THREE_MONTHS, PeriodMode.SIX_MONTHS) }
    Surface(
        modifier = Modifier.fillMaxWidth().pointerInput(period) {
            var drag = 0f
            detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                if (kotlin.math.abs(drag) > 45.dp.toPx()) onPeriod(period.shift(if (drag < 0) 1 else -1))
            }) { change, distance -> change.consume(); drag += distance }
        }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ onPeriod(period.shift(-1)) }, enabled = period.mode != PeriodMode.ALL) { Icon(Icons.Outlined.ChevronLeft, "Previous period") }
            TextButton({ show = true }, Modifier.weight(1f)) {
                Icon(Icons.Outlined.CalendarToday, null, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                ResponsiveTitle(tr(period.title()), style = MaterialTheme.typography.labelLarge)
            }
            IconButton({ onPeriod(period.shift(1)) }, enabled = period.mode != PeriodMode.ALL) { Icon(Icons.Outlined.ChevronRight, "Next period") }
        }
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false }, title = { Text(tr("Date range")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Select("Period", mode, modes, { if (it == PeriodMode.SPECIFIC) "Specific date" else it.label() }, Modifier.fillMaxWidth()) { mode = it }
                if (mode != PeriodMode.ALL) DateButton(if (mode == PeriodMode.CUSTOM) "From" else "", from, Modifier.fillMaxWidth()) { from = it }
                if (mode == PeriodMode.CUSTOM) DateButton("Through", to, Modifier.fillMaxWidth()) { to = it }
            }
        },
        confirmButton = {
            TextButton({
                onPeriod(Period(mode, from, if (mode == PeriodMode.CUSTOM) DateSpan(from, to) else DateSpan()))
                show = false
            }, enabled = mode != PeriodMode.CUSTOM || from <= to) { Text(tr("Apply")) }
        }, dismissButton = { TextButton({ show = false }) { Text(tr("Cancel")) } }
    )
}

@Composable
fun EntryRow(entry: Entry, ledger: Ledger, budgetCurrency: String = entry.budgetCurrency, accountStatus: String? = null, onClick: (() -> Unit)? = null) {
    val category = ledger.categories.find { it.id == entry.categoryId }
    val account = ledger.accounts.find { it.id == entry.accountId }
    val dest = ledger.accounts.find { it.id == entry.destinationId }
    val payer = (ledger.members.find { it.userId == entry.payer } ?: ledger.members.find { it.userId == entry.creator })?.name
    val isTransfer = entry.type == EntryType.TRANSFER
    val isAdjustment = entry.type == EntryType.BALANCE_ADJUSTMENT
    val interaction = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick).heightIn(min = 48.dp)
    val amounts = transactionAmounts(entry, budgetCurrency)
    val lines = transactionAmountLabels(amounts, entry.type, budgetCurrency)
    val date = LocalDate.parse(entry.date).shortDate()
    val pending = if (!isTransfer && entry.accountAmount == null && amounts.primary != null)
        tr("Account conversion pending") else null
    val name = category?.localizedName() ?: tr(when {
        isAdjustment -> "Balance adjustment"
        isTransfer -> "Transfer"
        else -> "Uncategorized"
    })
    val mark = category?.icon ?: when {
        isAdjustment -> "adjustment"
        isTransfer -> "transfer"
        else -> "more"
    }
    val accounts = listOfNotNull(account?.name, dest?.name).joinToString(" → ")
    val compact = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val iconSize = 36.dp
    val gap = 8.dp
    val textInset = iconSize + gap
    val noteStyle = MaterialTheme.typography.bodyMedium
    val note = entry.note.takeIf { it.isNotBlank() }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("transaction-row").then(interaction).padding(vertical = 10.dp)) {
        val measure = rememberTextMeasurer()
        val density = LocalDensity.current
        val primaryStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
        val secondaryStyle = MaterialTheme.typography.labelSmall
        val maximumAmountWidth = maxWidth * .57f
        fun textWidth(text: String, style: TextStyle) =
            with(density) { measure.measure(text, style, softWrap = false).size.width.toDp() }
        val secondaryWidth = lines.drop(1).maxOfOrNull { textWidth(it, secondaryStyle) } ?: 0.dp
        val monetaryWidth = maxOf(textWidth(lines.first(), primaryStyle), secondaryWidth)
        val minimumTwoColumnWidth = if (accountStatus == null) 245.dp else 280.dp
        val stack = maxWidth / density.fontScale < minimumTwoColumnWidth || monetaryWidth > maximumAmountWidth
        val detailWidth = listOfNotNull(date, accountStatus, pending).maxOf { textWidth(it, secondaryStyle) }
        val amountWidth = maxOf(monetaryWidth, detailWidth).coerceAtMost(maximumAmountWidth)
        val noteWidth = maxWidth - textInset
        val inlineNoteWidth = noteWidth - gap - amountWidth
        val spanNote = if (!stack && note != null) {
            with(density) {
                val inlineLines = measure.measure(note, noteStyle,
                    constraints = Constraints(maxWidth = inlineNoteWidth.roundToPx().coerceAtLeast(1))).lineCount
                val wideLines = measure.measure(note, noteStyle,
                    constraints = Constraints(maxWidth = noteWidth.roundToPx().coerceAtLeast(1))).lineCount
                inlineLines > wideLines
            }
        } else false
        val description: @Composable (Modifier) -> Unit = { modifier ->
            Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top) {
                CategoryMark(mark, category?.color ?: 0xFF719681, Modifier.size(iconSize))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    if (accounts.isNotBlank()) Text(accounts, color = muted, style = compact)
                    payer?.let { Text(it, color = muted, style = compact) }
                    if (note != null && !spanNote) TransactionNote(note)
                }
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (stack) {
                description(Modifier.fillMaxWidth())
                EntryAmounts(lines, entry.type, date, accountStatus, pending, Modifier.align(Alignment.End))
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.Top) {
                    description(Modifier.weight(1f))
                    EntryAmounts(lines, entry.type, date, accountStatus, pending, Modifier.width(amountWidth))
                }
                if (note != null && spanNote) TransactionNote(note, Modifier.padding(start = textInset))
            }
        }
    }
}

@Composable
private fun TransactionNote(note: String, modifier: Modifier = Modifier) {
    Text(note, modifier.fillMaxWidth().testTag("transaction-note"), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun EntryAmounts(lines: List<String>, type: EntryType, date: String, accountStatus: String?,
                         pending: String?, modifier: Modifier) {
    Column(modifier.testTag("transaction-amount-column"), horizontalAlignment = Alignment.End) {
        TransactionAmountLines(lines, type)
        val style = MaterialTheme.typography.labelSmall
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(date, color = muted, style = style, textAlign = TextAlign.End)
        if (pending != null) Text(pending, color = MaterialTheme.colorScheme.error,
            style = style, textAlign = TextAlign.End)
        accountStatus?.let { Text(it, color = muted, style = style, textAlign = TextAlign.End) }
    }
}

@Composable
fun TransactionAmountBlock(amounts: TransactionAmounts, type: EntryType, budget: String) {
    val labels = transactionAmountLabels(amounts, type, budget)
    TransactionAmountLines(labels, type)
}

@Composable
private fun transactionAmountLabels(amounts: TransactionAmounts, type: EntryType, budget: String): List<String> {
    val sign = when (type) { EntryType.EXPENSE -> "−"; EntryType.INCOME -> "+"; else -> "" }
    fun label(line: MonetaryLine) = (if (line.approximate) "≈ " else "") + sign + money(line.value, line.currency)
    val primary = amounts.primary?.let {
        if (type == EntryType.BALANCE_ADJUSTMENT) adjustmentMoney(it.value, it.currency) else label(it)
    } ?: "$budget · ${tr("Conversion pending")}"
    return listOf(primary) + amounts.secondary.map(::label)
}

@Composable
private fun TransactionAmountLines(lines: List<String>, type: EntryType) {
    val color = when (type) {
        EntryType.EXPENSE -> MaterialTheme.colorScheme.error
        EntryType.INCOME -> MaterialTheme.colorScheme.primary
        EntryType.TRANSFER, EntryType.BALANCE_ADJUSTMENT -> MaterialTheme.colorScheme.onSurface
    }
    AmountText(lines.first(), color = color, style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
    for (line in lines.drop(1)) AmountText(line, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
}

fun valuationMoney(value: BigDecimal, currency: String, approximate: Boolean) =
    (if (approximate) "≈ " else "") + money(value, currency)
