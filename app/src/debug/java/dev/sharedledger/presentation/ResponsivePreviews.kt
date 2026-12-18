package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.Budget
import dev.sharedledger.domain.ThemeMode

@Preview(name = "Compact", widthDp = 320, fontScale = 1.3f)
@Preview(name = "Standard", widthDp = 411)
@Preview(name = "Large text", widthDp = 360, fontScale = 2f, locale = "ru")
@Preview(name = "Wide", widthDp = 600, locale = "b+sr+Latn")
@Composable
private fun ResponsiveOverviewPreview() {
    val budget = Budget("preview", "Household and travel savings", "RSD")
    LedgerTheme(ThemeMode.LIGHT, false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OverviewHeader(budget, listOf(budget)) {}
                    LabelAndAmount(tr("Expenses"), "12,500,000.00 RUB")
                }
                TransactionActions {}
                LedgerNavigation("home") {}
            }
        }
    }
}
