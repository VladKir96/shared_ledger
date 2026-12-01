package dev.sharedledger

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import dev.sharedledger.presentation.LedgerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@RunWith(AndroidJUnit4::class)
class PaymentReminderUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun editsReminderOffsetsAndDeletesAOneTimePayment() {
        val (vm, budget, account, categories) = fixture()
        val key = id()
        val today = LocalDate.now()
        runBlocking {
            vm.planning.savePayment(budget.id, key, PlannedPayment("Office rent", EntryType.EXPENSE, categories.first().id,
                "RSD", "16000", today.toString(), account.id,
                reminder = PaymentReminder(true, listOf(0, 7), "09:00", "Europe/Belgrade")), false)
        }
        ui.onNodeWithTag("tab-planning").performClick()
        ui.onNodeWithText("Payment calendar").performClick()
        val payment = ui.onNodeWithText("Payment details")
        ui.onNodeWithTag("payment-agenda").performScrollToNode(hasText("Payment details"))
        payment.performClick()
        ui.onNodeWithText("Edit", substring = false).performClick()
        val enabled = ui.onNodeWithText("Enable reminders")
        enabled.performScrollTo().assertIsOn()
        ui.onNodeWithText("3 days before").performScrollTo().performClick().assertIsOn()
        ui.onNodeWithText("7 days before").performScrollTo().performClick().assertIsOff()
        ui.onNodeWithText("Add custom reminder").performScrollTo().performClick()
        ui.onNode(hasSetTextAction() and hasText("Days before payment")).performTextInput("14")
        ui.onNodeWithText("Add", substring = false).performClick()
        ui.onNodeWithText("14 days before").performScrollTo().assertIsDisplayed()
        capture("reminder-offsets.png")
        ui.onNodeWithText("Notify", substring = true).performScrollTo().assertExists()
        capture("reminder-time.png")
        ui.onNodeWithText("Notification time", substring = true).performScrollTo().performClick()
        capture("reminder-time-picker.png")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        runBlocking { vm.repository.preferences { it.copy(theme = ThemeMode.DARK) } }
        ui.waitUntil(8_000) { vm.state.value.preferences.theme == ThemeMode.DARK }
        ui.onNodeWithText("3 days before").performScrollTo().assertIsOn()
        capture("reminder-dark.png")
        runBlocking { vm.repository.preferences { it.copy(theme = ThemeMode.LIGHT) } }

        ui.onNodeWithText("Save", substring = false).performClick()
        ui.waitUntil(8_000) {
            runBlocking { vm.repository.dao.plan(key)?.read<PlannedPayment>()?.reminders()?.offsets == listOf(0, 3, 14) }
        }
        ui.onNodeWithTag("payment-agenda").performScrollToNode(hasText("Payment details"))
        payment.performClick()
        ui.onNodeWithText("Edit", substring = false).performClick()
        ui.onNodeWithText("Remove all reminders").performScrollTo().performClick()
        ui.onNodeWithText("Enable reminders").assertIsOff()
        ui.onNodeWithText("Save", substring = false).performClick()
        ui.waitUntil(8_000) {
            runBlocking { vm.repository.dao.plan(key)?.read<PlannedPayment>()?.reminders()?.offsets?.isEmpty() == true }
        }
        ui.onNodeWithTag("payment-agenda").performScrollToNode(hasText("Payment details"))
        payment.performClick()
        ui.onNodeWithText("Delete payment", substring = false).performClick()
        ui.onNodeWithText("Delete payment?", substring = false).assertIsDisplayed()
        ui.onNodeWithText("Delete", substring = false).performClick()
        ui.waitUntil(8_000) { runBlocking { vm.repository.dao.plan(key)?.read<PlannedPayment>()?.retired == true } }
        assertTrue(runBlocking { vm.repository.dao.entries(budget.id).isEmpty() })
    }

    private fun fixture(): ReminderFixture {
        lateinit var vm: LedgerViewModel
        ui.activityRule.scenario.onActivity { vm = ViewModelProvider(it)[LedgerViewModel::class.java] }
        val fixture = createReminderFixture(vm)
        ui.waitUntil(10_000) { vm.state.value.budget?.id == fixture.budget.id }
        return fixture
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("paymentScreenshots") != "true") return
        ui.waitForIdle()
        instrumentation.uiAutomation.waitForIdle(150, 3000)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        instrumentation.targetContext.cacheDir.resolve(name).outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}

@RunWith(AndroidJUnit4::class)
class PaymentActionUiTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun androidNotificationActionsOpenEditorsWithoutRecordingMoneyAndCloseAfterCompletion() {
        val context = instrumentation.targetContext
        assumeTrue("Grant Android notification permission on the test emulator",
            NotificationManagerCompat.from(context).areNotificationsEnabled())
        val manager = context.getSystemService(NotificationManager::class.java)
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(launch)
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("tab-home").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        lateinit var activity: MainActivity
        lateinit var vm: LedgerViewModel
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single()
            vm = ViewModelProvider(activity)[LedgerViewModel::class.java]
        }
        val (_, budget, account, categories) = createReminderFixture(vm)
        ui.waitUntil(10_000) { vm.state.value.budget?.id == budget.id }
        try {
            val moment = ZonedDateTime.now(ZoneId.of("Europe/Belgrade")).plusMinutes(3).truncatedTo(ChronoUnit.MINUTES)
            for ((type, targetTitle) in listOf(EntryType.EXPENSE to "New expense", EntryType.INCOME to "New income")) {
                val before = runBlocking { vm.repository.dao.entries(budget.id).size }
                val paymentId = id()
                val name = if (type == EntryType.EXPENSE) "Synthetic rent" else "Synthetic income"
                val category = categories.first { it.type == type }
                runBlocking {
                    vm.planning.savePayment(budget.id, paymentId, PlannedPayment(name, type, category.id, "RSD", "6800",
                        moment.toLocalDate().toString(), account.id, note = "Fixture note",
                        reminder = PaymentReminder(true, listOf(0), moment.toLocalTime().toString(), moment.zone.id)), false)
                    vm.paymentNotifications.setEnabled(budget.id, true)
                    vm.paymentNotifications.refresh(moment.toInstant())
                }
                val notification = manager.activeNotifications.first { it.notification.extras.getString(Notification.EXTRA_TITLE)?.contains(name) == true }
                val actions = notification.notification.actions
                assertEquals("View payment", actions[1].title.toString())
                assertEquals(if (type == EntryType.INCOME) "Mark as received" else "Mark as paid", actions[0].title.toString())
                actions[0].actionIntent.send()
                ui.waitUntil(10_000) { ui.onAllNodesWithText(targetTitle).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("Fixture note").assertExists()
                assertEquals(before, runBlocking { vm.repository.dao.entries(budget.id).size })
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                ui.waitUntil(8_000) { ui.onAllNodesWithText(targetTitle).fetchSemanticsNodes().isEmpty() }
                assertNull(runBlocking { vm.repository.dao.plan(occurrenceId(paymentId, moment.toLocalDate())) })
                if (type == EntryType.INCOME) {
                    actions[1].actionIntent.send()
                    ui.waitUntil(10_000) { ui.onAllNodesWithText("Mark as received").fetchSemanticsNodes().isNotEmpty() }
                    assertTrue(ui.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty())
                    assertEquals(before, runBlocking { vm.repository.dao.entries(budget.id).size })
                    ui.onNodeWithText("Close", substring = false).performClick()
                    ui.onNodeWithContentDescription("Back").performClick()
                    ui.onNodeWithTag("tab-home").assertIsDisplayed()
                    runBlocking {
                        vm.planning.deletePayment(budget.id, paymentId, moment.toLocalDate(), PaymentDeletion.SERIES)
                        vm.paymentNotifications.refresh(moment.toInstant())
                    }
                } else {
                    actions[0].actionIntent.send()
                    ui.waitUntil(10_000) { ui.onAllNodesWithText("Save expense").fetchSemanticsNodes().isNotEmpty() }
                    ui.onNodeWithText("Save expense").assertIsDisplayed().performClick()
                    ui.waitUntil(8_000) {
                        runBlocking { vm.repository.dao.plan(occurrenceId(paymentId, moment.toLocalDate())) != null }
                    }
                    runBlocking { vm.paymentNotifications.refresh(moment.toInstant()) }
                    assertEquals(before + 1, runBlocking { vm.repository.dao.entries(budget.id).size })
                }
                assertFalse(manager.activeNotifications.any { it.tag == notification.tag })
                actions[0].actionIntent.send()
                ui.waitUntil(8_000) {
                    ui.onAllNodesWithText("This payment is no longer available or has already been recorded.").fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText(targetTitle).assertDoesNotExist()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finishAndRemoveTask() }
        }
    }
}

private data class ReminderFixture(val vm: LedgerViewModel, val budget: Budget, val account: Account, val categories: List<Category>)

private fun createReminderFixture(vm: LedgerViewModel): ReminderFixture {
    val budget = Budget(id(), "Reminder demo", "RSD")
    val account = Account(id(), budget.id, "Everyday cash", "RSD")
    val categories = listOf(
        Category(id(), budget.id, "Housing", EntryType.EXPENSE, "home", 0xFF397D63),
        Category(id(), budget.id, "Salary", EntryType.INCOME, "work", 0xFF397D63)
    )
    runBlocking {
        vm.repository.dao.put(budget)
        vm.repository.dao.put(account)
        categories.forEach { vm.repository.dao.put(it) }
        vm.repository.preferences { it.copy(activeBudget = budget.id, theme = ThemeMode.LIGHT, dynamicColor = false) }
    }
    return ReminderFixture(vm, budget, account, categories)
}
