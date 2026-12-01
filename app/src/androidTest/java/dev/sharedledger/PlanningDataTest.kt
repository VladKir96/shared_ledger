package dev.sharedledger

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PlanningDataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:org.junit.Rule val migrations = MigrationTestHelper(instrumentation, LedgerDatabase::class.java)
    private lateinit var db: LedgerDatabase
    private lateinit var repo: LedgerRepository
    private lateinit var planning: Planning
    private lateinit var budget: Budget
    private lateinit var account: Account
    private lateinit var category: Category
    private val today = LocalDate.of(2025, 5, 2)

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LedgerDatabase::class.java).build()
        val rates = Rates(db, emptyList())
        repo = LedgerRepository(db, rates)
        planning = Planning(repo, rates)
        repo.initialize()
        budget = requireNotNull(repo.dao.localBudget())
        account = repo.dao.accounts(budget.id).single()
        category = repo.dao.categories(budget.id).first { it.type == EntryType.EXPENSE }
    }

    @After fun close() = db.close()

    @Test fun migrationPreservesBudgetAndCreatesEmptyPlanningTable() {
        migrations.createDatabase("planning-v7", 7).use {
            it.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,createdAt,updatedAt) VALUES ('b','Saved','RSD','PERSONAL','wallet',1,'OWNER',1,1)")
        }
        migrations.runMigrationsAndValidate("planning-v7", 8, true, LedgerDatabase.MIGRATION_7_8).use {
            it.query("SELECT name FROM budgets WHERE id='b'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Saved", cursor.getString(0))
            }
            it.query("SELECT COUNT(*) FROM planning_records").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test fun templateCrudAndBackupRemainOfflineAndDoNotCreateEntries() = runBlocking {
        val first = id()
        val second = id()
        val currency = budget.currency
        val template = Template("Coffee", EntryType.EXPENSE, category.id, account.id, currency, note = "Morning")
        planning.saveTemplate(budget.id, first, template, shared = false)
        planning.saveTemplate(budget.id, second, template.copy(name = "Lunch", amount = "500"), shared = false)
        planning.reorderTemplates(budget.id, listOf(second, first))
        assertNull(repo.dao.plan(first)?.read<Template>()?.amount)
        assertEquals(1, repo.dao.plan(first)?.read<Template>()?.order)
        assertEquals("500", repo.dao.plan(second)?.read<Template>()?.amount)
        assertEquals(0, repo.dao.entries(budget.id).size)
        assertTrue(repo.dao.pending().isEmpty())
        planning.delete(budget.id, second)

        val files = Portability(repo)
        val json = files.encode(files.export(listOf(budget.id), DateSpan()), false)
        val read = files.decodeJson(json)
        val fresh = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LedgerDatabase::class.java).build()
        try {
            val newRepo = LedgerRepository(fresh, Rates(fresh, emptyList()))
            val restored = Portability(newRepo)
            assertEquals(0 to 0, restored.restore(read))
            assertEquals(0 to 0, restored.restore(read))
            assertEquals("Coffee", newRepo.dao.planning(budget.id).single().read<Template>().name)
            assertTrue(newRepo.dao.entries(budget.id).isEmpty())
        } finally { fresh.close() }
    }

    @Test fun changesToRecurringLimitPreservePriorPeriodsAndRejectOverlap() = runBlocking {
        val key = id()
        val limit = SpendingLimit(category.id, "1000", budget.currency, LimitPeriod.MONTHLY, "2025-03-01")
        planning.saveLimit(budget.id, key, limit, today = today)
        assertTrue(runCatching { planning.saveLimit(budget.id, id(), limit.copy(start = "2025-04-01"), today = today) }.isFailure)
        planning.saveLimit(budget.id, key, limit.copy(amount = "2000"), futureOnly = true, today = today)
        val items = repo.dao.planning(budget.id).map { it.read<SpendingLimit>() }
        assertEquals("1000", items.single { it.window(today) != null }.amount)
        assertEquals("2000", items.single { it.window(today.plusMonths(1)) != null }.amount)
        assertEquals("2025-05-31", repo.dao.plan(key)?.read<SpendingLimit>()?.end)
    }

    @Test fun convertedGoalContributionAndWithdrawalNeverChangeLedgerBalances() = runBlocking {
        val goal = id()
        planning.saveGoal(budget.id, goal, SavingsGoal("Trip", "200", "EUR", accountId = account.id), shared = false)
        planning.saveContribution(budget.id, id(), goal, "1170", "RSD", "0.008547008547", today, "First", account.id, null)
        planning.saveContribution(budget.id, id(), goal, "-2", "EUR", "1", today, "Withdrawal", account.id, null)
        assertTrue(runCatching {
            planning.saveContribution(budget.id, id(), goal, "-9", "EUR", "1", today, "", null, null)
        }.isFailure)
        val contributions = repo.dao.planning(budget.id).filter { it.kind == PlanKind.CONTRIBUTION }.map { it.read<GoalContribution>() }
        assertEquals(setOf("10", "-2"), contributions.map { it.goalAmount }.toSet())
        assertEquals("8", contributions.fold(BigDecimal.ZERO) { sum, item -> sum + item.goalAmount.decimal() }.storage())
        assertTrue(repo.dao.entries(budget.id).isEmpty())
    }

    @Test fun parallelCompletionAndRetriesCreateOnlyOneActualEntry() = runBlocking {
        val key = id()
        val skip = today.plusMonths(1)
        planning.savePayment(budget.id, key, PlannedPayment("Utilities", EntryType.EXPENSE, category.id,
            budget.currency, "1500", today.toString(), account.id, frequency = Frequency.MONTHLY), shared = false)
        val draft = EntryDraft(EntryType.EXPENSE, BigDecimal(1500), today, account.id, category.id, budget.currency)
        coroutineScope {
            List(2) { async { planning.complete(budget.id, key, today, draft, offline = true) } }.forEach { it.await() }
        }
        planning.skip(budget.id, key, skip, PaymentStatus.SKIPPED)
        val completion = requireNotNull(repo.dao.plan(occurrenceId(key, today))).read<PaymentOccurrence>()
        assertEquals(PaymentStatus.COMPLETED, completion.status)
        assertEquals(repo.dao.entries(budget.id).single().id, completion.entryId)
        assertEquals(PaymentStatus.SKIPPED, repo.dao.plan(occurrenceId(key, skip))?.read<PaymentOccurrence>()?.status)
        assertTrue(runCatching { planning.complete(budget.id, key, skip, draft, offline = true) }.isFailure)
    }
    @Test fun deletesPaymentScopesWithoutDeletingCompletedHistory() = runBlocking {
        val planId = id()
        val once = id()
        val payment = PlannedPayment("Utilities", EntryType.EXPENSE, category.id, budget.currency, "1500",
            today.toString(), account.id, frequency = Frequency.MONTHLY,
            reminder = PaymentReminder(enabled = true, offsets = listOf(0, 1, 3)))
        planning.savePayment(budget.id, planId, payment, shared = false)
        planning.savePayment(budget.id, once, payment.copy(frequency = null), shared = false)
        planning.deletePayment(budget.id, once, today, PaymentDeletion.SERIES)
        assertTrue(repo.dao.plan(once)!!.read<PlannedPayment>().retired)
        val draft = EntryDraft(EntryType.EXPENSE, BigDecimal(1500), today, account.id, category.id, budget.currency)
        planning.complete(budget.id, planId, today, draft, offline = true)
        val stored = repo.dao.entries(budget.id).single()
        val june = today.plusMonths(1)
        planning.deletePayment(budget.id, planId, june, PaymentDeletion.OCCURRENCE)
        assertTrue(repo.dao.plan(occurrenceId(planId, june))!!.read<PaymentOccurrence>().hidden)
        assertTrue(runCatching { planning.complete(budget.id, planId, june, draft, offline = true) }.isFailure)
        assertTrue(repo.dao.plan(planId)!!.read<PlannedPayment>().occurrenceDates(june.plusMonths(1), june.plusMonths(1)).isNotEmpty())
        val july = june.plusMonths(1)
        planning.deletePayment(budget.id, planId, july, PaymentDeletion.FUTURE)
        assertTrue(repo.dao.plan(planId)!!.read<PlannedPayment>().occurrenceDates(july, july.plusYears(1)).isEmpty())
        planning.deletePayment(budget.id, planId, today, PaymentDeletion.SERIES)
        assertTrue(repo.dao.plan(planId)!!.read<PlannedPayment>().retired)
        assertEquals(stored.id, repo.dao.plan(occurrenceId(planId, today))!!.read<PaymentOccurrence>().entryId)
        assertEquals(stored, repo.dao.entries(budget.id).single())
    }

    @Test fun nameIsIndependentOfNoteAndOlderBackupsReceiveAName() = runBlocking {
        val key = id()
        val initial = Template("  My coffee  ", EntryType.EXPENSE, category.id, account.id, budget.currency, note = "Coffee shop")
        planning.saveTemplate(budget.id, key, initial, shared = false)
        assertEquals("My coffee", repo.dao.plan(key)?.read<Template>()?.name)
        planning.saveTemplate(budget.id, key, initial.copy(name = "Afternoon coffee"), shared = false)
        assertEquals("Coffee shop", repo.dao.plan(key)?.read<Template>()?.note)
        assertTrue(runCatching { planning.saveTemplate(budget.id, key, initial.copy(name = " "), shared = false) }.isFailure)
        val files = Portability(repo)
        val original = files.export(listOf(budget.id), DateSpan())
        val records = original.budgets.single()
        val record = records.planning.single()
        val unnamed = record.copy(payload = JsonObject(ledgerJson.parseToJsonElement(record.payload).jsonObject - "name").toString())
        val previous = files.encode(original.copy(budgets = listOf(records.copy(planning = listOf(unnamed)))), false)
        val recovered = files.decodeJson(previous).archive.budgets.single().planning.single().read<Template>()
        assertEquals("Coffee shop", recovered.name)
    }

}
