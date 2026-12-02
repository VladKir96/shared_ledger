package dev.sharedledger

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavingsAllocationDataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val migration = MigrationTestHelper(instrumentation, LedgerDatabase::class.java)

    @Test fun databaseUpgradePreservesHistoricalGoalRows() {
        val name = "goal-allocations-migration"
        migration.createDatabase(name, 9).use {
            it.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,createdAt,updatedAt) VALUES ('b','Budget','RSD','PERSONAL','wallet',1,'OWNER',1,1)")
            it.execSQL("INSERT INTO planning_records (id,budgetId,kind,payload,shared,createdAt,updatedAt) VALUES ('g','b','goal','{}',0,1,1)")
        }
        migration.runMigrationsAndValidate(name, 10, true, LedgerDatabase.MIGRATION_9_10).use {
            it.query("SELECT kind FROM planning_records WHERE id='g'").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals("goal", row.getString(0))
            }
        }
    }

    @Test fun multipleAccountsAndGoalsEnforceCapacityAndReleaseWithoutFinancialEntries() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LedgerDatabase::class.java).build()
        try {
            val rates = Rates(db, emptyList())
            val repo = LedgerRepository(db, rates)
            val planning = Planning(repo, rates)
            repo.initialize()
            val budget = requireNotNull(repo.dao.localBudget())
            val dollars = Account(id(), budget.id, "Dollars", "USD", opening = "1000")
            val euros = Account(id(), budget.id, "Euros", "EUR", opening = "500")
            repo.saveAccount(dollars)
            repo.saveAccount(euros)
            val trip = id()
            val emergency = id()
            val first = SavingsGoal("Trip", "2000", "EUR")
            planning.saveGoal(budget.id, trip, first, false)
            planning.saveGoal(budget.id, emergency, SavingsGoal("Emergency", "500", "USD"), false)
            val usdAllocation = id()
            val euroAllocation = id()
            val other = id()
            planning.saveAllocation(budget.id, usdAllocation, trip, dollars.id, "600")
            planning.saveAllocation(budget.id, euroAllocation, trip, euros.id, "400")
            assertTrue(runCatching { planning.saveAllocation(budget.id, other, emergency, dollars.id, "401") }.isFailure)
            planning.saveAllocation(budget.id, other, emergency, dollars.id, "400")
            assertTrue(repo.dao.entries(budget.id).isEmpty())
            assertEquals("1000", repo.dao.account(dollars.id)?.opening)

            val day = allocationDay()
            fun rate(value: String) = Rate("USD","EUR",day.toString(),day.toString(),value,"Fixture")
            repo.dao.put(rate("0.9"))
            val allocations = repo.dao.planning(budget.id).activeGoalAllocations().map { it.second }.filter { it.goalId == trip }
            assertEquals("940", allocationProgress(allocations,"EUR",rates.observeForecast("EUR",setOf("USD"),day).first()).amount.storage())
            repo.dao.put(rate("0.85"))
            assertEquals("910", allocationProgress(allocations,"EUR",rates.observeForecast("EUR",setOf("USD"),day).first()).amount.storage())

            val category = repo.dao.categories(budget.id).first { it.type == EntryType.EXPENSE }
            repo.saveEntry(budget.id, EntryDraft(EntryType.EXPENSE, "200".decimal(), day, dollars.id, category.id, "USD"), allowOlder = true)
            val ledger = repo.observe(budget.id).first()
            val movements = ledger.accountEntries
            val nativeBalance = accountBalance(dollars, movements, day)
            assertEquals("800", nativeBalance.value.storage())
            assertEquals("200", allocationCapacity(nativeBalance, dollars.id,
                ledger.plans.activeGoalAllocations().map { it.first.id to it.second }, emptyMap(), usdAllocation).shortfall.storage())
            assertTrue(runCatching { planning.saveAllocation(budget.id, usdAllocation, trip, dollars.id, "601") }.isFailure)
            planning.saveAllocation(budget.id, usdAllocation, trip, dollars.id, "599")
            planning.saveGoal(budget.id, trip, first.copy(status = GoalStatus.COMPLETED), false, release = true)
            assertTrue(repo.dao.plan(usdAllocation)?.deletedAt != null)
            assertTrue(repo.dao.plan(euroAllocation)?.deletedAt != null)
            planning.delete(budget.id, emergency)
            assertTrue(repo.dao.plan(other)?.deletedAt != null)
            assertEquals(1, repo.dao.entries(budget.id).size)
            assertEquals("800", accountBalance(dollars, repo.observe(budget.id).first().accountEntries, day).value.storage())
        } finally { db.close() }
    }

    @Test fun migrationAndJsonRestoreKeepExplicitAndUnassignedContributionHistory() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LedgerDatabase::class.java).build()
        val restored = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LedgerDatabase::class.java).build()
        try {
            val rates = Rates(db, emptyList())
            val repo = LedgerRepository(db, rates)
            val planning = Planning(repo, rates)
            repo.initialize()
            val budget = requireNotNull(repo.dao.localBudget())
            val cash = repo.dao.accounts(budget.id).single()
            repo.saveAccount(cash.copy(opening = "1000"))
            val goal = id()
            val assigned = id()
            val unassigned = id()
            planning.saveGoal(budget.id, goal, SavingsGoal("Reserve","800",cash.currency), false)
            planning.saveContribution(budget.id, assigned, goal,"300",cash.currency,"1",allocationDay(),"original note",cash.id,null)
            planning.saveContribution(budget.id, unassigned, goal,"200",cash.currency,"1",allocationDay(),"pick an account",null,null)
            val files = Portability(repo)
            val oldArchive = files.decodeJson(files.encode(files.export(listOf(budget.id), DateSpan()),false))
            planning.migrateLocalAllocations(budget.id)
            planning.migrateLocalAllocations(budget.id)
            val converted = requireNotNull(repo.dao.plan(assigned)).read<GoalAllocation>()
            assertEquals("original note", converted.legacy?.note)
            assertEquals(cash.id, converted.accountId)
            assertEquals(PlanKind.CONTRIBUTION, repo.dao.plan(unassigned)?.kind)
            files.restore(oldArchive)
            planning.saveAllocation(budget.id, unassigned, goal, cash.id, "200")
            assertEquals("pick an account", requireNotNull(repo.dao.plan(unassigned)).read<GoalAllocation>().legacy?.note)
            val stored = files.decodeJson(files.encode(files.export(listOf(budget.id), DateSpan()),false))
            Portability(LedgerRepository(restored, Rates(restored, emptyList()))).restore(stored)
            assertEquals(converted, requireNotNull(restored.ledger().plan(assigned)).read<GoalAllocation>())
            assertTrue(restored.ledger().entries(budget.id).isEmpty())
        } finally {
            restored.close()
            db.close()
        }
    }
}
