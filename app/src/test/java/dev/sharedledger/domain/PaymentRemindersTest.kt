package dev.sharedledger.domain

import dev.sharedledger.data.PaymentReminder
import dev.sharedledger.data.PlannedPayment
import dev.sharedledger.data.ReminderRecipients
import dev.sharedledger.data.ledgerJson
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PaymentRemindersTest {
    private val plan = PlannedPayment("Rent", EntryType.EXPENSE, "housing", "EUR", "600", "2026-12-10",
        frequency = Frequency.MONTHLY, assignee = "a")

    @Test fun offsetsAreUniqueBoundedAndNumeric() {
        listOf("", "-7", "365.0", "0", "3", "366", "+9", "xx").forEach {
            assertNull(validCustomReminder(it, listOf(0, 3, 7)))
        }
        assertEquals(365, validCustomReminder("365", listOf(0, 3, 7)))
        assertFalse(validReminderOffsets(listOf(0, 1, 1)))
        assertFalse(validReminderOffsets((0..16).toList()))
        assertTrue(validReminderOffsets(listOf(7, 0, 365)))
    }

    @Test fun timeConversionUsesLocalCalendarDaysAndExplicitDstPolicy() {
        val config = PaymentReminder(localTime = "02:30", zone = "Europe/Belgrade")
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), config.scheduledAt(LocalDate.parse("2026-03-29"), 0))
        assertEquals(Instant.parse("2026-10-25T01:30:00Z"), config.scheduledAt(LocalDate.parse("2026-10-25"), 0))
        val morning = config.copy(localTime = "09:00")
        assertEquals(Instant.parse("2026-03-29T07:00:00Z"), morning.scheduledAt(LocalDate.parse("2026-03-30"), 1))
        assertEquals(Instant.parse("2026-12-31T08:00:00Z"), morning.scheduledAt(LocalDate.parse("2027-01-03"), 3))
    }

    @Test fun recipientsAreIndependentOfAssignmentAndAlwaysActive() {
        val active = setOf("a", "b", "owner")
        val selected = PaymentReminder(mode = ReminderRecipients.SELECTED, members = setOf("b", "gone", "owner"))
        assertEquals(setOf("b", "owner"), plan.reminderRecipientIds(selected, "owner", active))
        val assigned = selected.copy(mode = ReminderRecipients.ASSIGNED)
        assertEquals(setOf("a"), plan.reminderRecipientIds(assigned, "owner", active))
        assertEquals(active, plan.copy(assignee = null).reminderRecipientIds(assigned, "owner", active))
        assertEquals(emptySet<String>(), plan.copy(assignee = "gone").reminderRecipientIds(assigned, "owner", active))
        assertEquals(setOf("b"), plan.reminderRecipientIds(selected.copy(mode = ReminderRecipients.CREATOR, onlyUser = "b"), "owner", active))
        assertEquals(active, plan.reminderRecipientIds(selected.copy(mode = ReminderRecipients.ALL), "owner", active))
    }

    @Test fun legacyValuesMigrateLazilyAndAmbiguousTextNeedsReview() {
        val original = """{"name":"Rent","type":"EXPENSE","categoryId":"housing","currency":"EUR","amount":"600","start":"2026-12-10","reminderDays":%s}"""
        assertEquals(listOf(7), ledgerJson.decodeFromString<PlannedPayment>(original.format("7")).reminders().offsets)
        assertTrue(ledgerJson.decodeFromString<PlannedPayment>(original.format("\"0\"")).reminders().enabled)
        for (value in listOf("\"next week\"", "-1", "366", "2.5")) {
            val config = ledgerJson.decodeFromString<PlannedPayment>(original.format(value)).reminders()
            assertTrue(config.reviewRequired)
            assertFalse(config.enabled)
        }
        assertEquals("Europe/Belgrade", plan.reminders(ZoneId.of("Europe/Belgrade")).zone)
    }

    @Test fun deletesOnlyTrimTheOccurrenceSeriesAndTemplateSuggestionsPreferNote() {
        val start = LocalDate.parse(plan.start)
        val truncated = plan.copy(deletedFrom = "2027-02-10")
        assertEquals(listOf(start, start.plusMonths(1)), truncated.occurrenceDates(start, start.plusMonths(4)))
        assertTrue(plan.copy(retired = true).occurrenceDates(start, start.plusYears(1)).isEmpty())
        assertEquals("Morning coffee", suggestedTemplateName(" Morning coffee  ", "Restaurants", "Template"))
        assertEquals("Restaurants", suggestedTemplateName(" ", " Restaurants ", "Template"))
        assertEquals("Template", suggestedTemplateName(" ", null, "Template"))
    }
}
