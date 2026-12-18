package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.sharedledger.R
import dev.sharedledger.domain.EntryType

private data class Tab(val route: String, val title: String, val shortTitle: Int, val icon: ImageVector)
private val tabs = listOf(
    Tab("home", "Home", R.string.nav_short_home, Icons.Outlined.Home),
    Tab("history", "Transactions", R.string.nav_short_history, Icons.Outlined.ReceiptLong),
    Tab("analytics", "Analytics", R.string.nav_short_analytics, Icons.Outlined.BarChart),
    Tab("planning", "Planning", R.string.nav_short_planning, Icons.Outlined.EventNote),
    Tab("settings", "Settings", R.string.nav_short_settings, Icons.Outlined.Settings)
)

internal fun isLedgerTab(route: String?) = tabs.any { it.route == route }

@Composable
internal fun LedgerNavigation(route: String?, go: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().windowInsetsPadding(NavigationBarDefaults.windowInsets)) {
        val available = (maxWidth - 8.dp * (tabs.size - 1)) / tabs.size - 3.dp
        val titles = tabs.map { tr(it.title) }
        val shortTitles = tabs.map { stringResource(it.shortTitle) }
        val standard = MaterialTheme.typography.labelMedium
        val style = if (shortTitles.all { textWidth(it, standard) <= available }) standard
            else MaterialTheme.typography.labelSmall
        val labels = titles.mapIndexed { index, full ->
            if (textWidth(full, style) <= available) full else shortTitles[index]
        }
        val showAll = labels.all { textWidth(it, style) <= available }
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0)) {
            tabs.forEachIndexed { index, tab ->
                val selected = route == tab.route
                val label = labels[index]
                NavigationBarItem(modifier = Modifier.testTag("tab-${tab.route}")
                    .semantics { contentDescription = titles[index] }, selected = selected, onClick = { go(tab.route) },
                    icon = { Icon(tab.icon, null) }, label = if (showAll) {
                        { Text(label, style = style, softWrap = false, maxLines = 1) }
                    } else null)
            }
        }
    }
}

@Composable
internal fun TransactionActions(edit: (EntryType) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .padding(vertical = 8.dp)) {
        val expense = tr("Expense")
        val income = tr("Income")
        val standard = MaterialTheme.typography.labelLarge
        val compact = MaterialTheme.typography.labelMedium
        val normalWidth = maxOf(textWidth(expense, standard), textWidth(income, standard))
        val regular = normalWidth + 29.dp + 48.dp <= (maxWidth - 104.dp) / 2
        val margin = if (regular) 20.dp else 8.dp
        val gap = if (regular) 8.dp else 4.dp
        val slot = (maxWidth - margin * 2 - gap * 2 - 48.dp) / 2
        val icon = if (regular) 24.dp else 19.dp
        val space = if (regular) 5.dp else 3.dp
        val style = if (regular || normalWidth + icon + space + 10.dp <= slot) standard else compact
        val widest = maxOf(textWidth(expense, style), textWidth(income, style))
        val above = widest + icon + space + 10.dp > slot
        val stacked = widest + 10.dp > slot
        val shape = RoundedCornerShape(15.dp)
        @Composable
        fun action(type: EntryType, modifier: Modifier) {
            val outgoing = type == EntryType.EXPENSE
            val label = if (outgoing) expense else income
            val symbol = if (outgoing) Icons.Outlined.Remove else Icons.Outlined.Add
            Button({ edit(type) }, modifier.heightIn(min = 48.dp).testTag(if (outgoing) "add-expense" else "add-income"),
                shape = shape, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 5.dp),
                colors = if (outgoing) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()) {
                if (above && !stacked) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(symbol, null, Modifier.size(icon))
                        Text(label, style = style, softWrap = false)
                    }
                } else {
                    Icon(symbol, null, Modifier.size(icon))
                    Spacer(Modifier.width(space))
                    Text(label, style = style, softWrap = false)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically) {
            if (stacked) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                    action(EntryType.EXPENSE, Modifier.fillMaxWidth())
                    action(EntryType.INCOME, Modifier.fillMaxWidth())
                }
            } else {
                action(EntryType.EXPENSE, Modifier.weight(1f))
                action(EntryType.INCOME, Modifier.weight(1f))
            }
            FilledTonalIconButton({ edit(EntryType.TRANSFER) }, Modifier.size(48.dp), shape = shape) {
                Icon(Icons.Outlined.SwapHoriz, tr("Transfer"))
            }
        }
    }
}
