package dev.sharedledger.domain

import dev.sharedledger.data.PlannedPayment
import java.time.LocalDate

internal data class PaymentCopy(val payment: PlannedPayment, val reviewDate: Boolean, val reviewMembers: Boolean)

internal fun PlannedPayment.duplicateFrom(occurrence: LocalDate, today: LocalDate, members: Set<String>): PaymentCopy {
    val config = reminders()
    val eligible = config.members.intersect(members)
    val assigned = assignee?.takeIf { it in members }
    return PaymentCopy(
        copy(start = maxOf(today, occurrence).toString(), assignee = assigned,
            reminder = config.copy(members = eligible, onlyUser = null), reminderDays = null,
            deletedFrom = null, retired = false),
        reviewDate = occurrence < today,
        reviewMembers = assigned != assignee || eligible != config.members
    )
}
