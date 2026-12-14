package dev.sharedledger.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.sharedledger.data.PaymentStatus
import dev.sharedledger.domain.EntryType

internal fun PaymentStatus.labelFor(type: EntryType) = when (this) {
    PaymentStatus.COMPLETED -> if (type == EntryType.INCOME) "Received" else "Paid"
    PaymentStatus.DUE -> "Due today"
    else -> label()
}

@Composable
private fun statusTint(status: PaymentStatus): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < .45f
    return when (status) {
        PaymentStatus.COMPLETED -> if (dark) Color(0xFF9AD9A9) else Color(0xFF21683A)
        PaymentStatus.DUE -> if (dark) Color(0xFFFFD18A) else Color(0xFF824500)
        PaymentStatus.OVERDUE -> scheme.error
        else -> scheme.onSurfaceVariant
    }
}

@Composable
internal fun paymentCardColor(status: PaymentStatus): Color = when (status) {
    PaymentStatus.COMPLETED, PaymentStatus.SKIPPED, PaymentStatus.CANCELLED -> MaterialTheme.colorScheme.surfaceContainerLow
    else -> MaterialTheme.colorScheme.surface
}

@Composable
internal fun PaymentStatusIcon(status: PaymentStatus, modifier: Modifier = Modifier) {
    val icon = when (status) {
        PaymentStatus.COMPLETED -> Icons.Outlined.CheckCircle
        PaymentStatus.SKIPPED -> Icons.Outlined.SkipNext
        PaymentStatus.CANCELLED -> Icons.Outlined.Cancel
        PaymentStatus.OVERDUE -> Icons.Outlined.WarningAmber
        PaymentStatus.DUE -> Icons.Outlined.Today
        PaymentStatus.UPCOMING -> Icons.Outlined.Schedule
    }
    Icon(icon, null, modifier, tint = statusTint(status))
}

@Composable
internal fun PaymentStatusMark(status: PaymentStatus, type: EntryType) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        PaymentStatusIcon(status, Modifier.size(17.dp))
        Text(tr(status.labelFor(type)), color = statusTint(status), style = MaterialTheme.typography.labelMedium)
    }
}
