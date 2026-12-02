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
import java.time.ZonedDateTime

@RunWith(AndroidJUnit4::class)
class BalanceAdjustmentDataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val migration = MigrationTestHelper(instrumentation, LedgerDatabase::class.java)

    @Test fun preservesV8AccountsAndTransactionsWhenAddingAdjustments() {
        val name = "balance-adjustment-migration"
        migration.createDatabase(name, 8).use {
            it.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,createdAt,updatedAt) VALUES ('b','Budget','RSD','PERSONAL','wallet',1,'OWNER',1,1)")
            it.execSQL("INSERT INTO accounts (id,budgetId,name,currency,type,icon,color,opening,`order`,archived,createdAt,updatedAt) VALUES ('a','b','Wallet','USD','CASH','wallet',1,'1258.50',0,0,1,1)")
            it.execSQL("INSERT INTO entries (id,budgetId,accountId,type,amount,currency,accountCurrency,budgetCurrency,date,accountAmount,note,createdAt,updatedAt) VALUES ('t','b','a','INCOME','1','USD','USD','RSD','2026-01-01','1','',1,1)")
        }
        migration.runMigrationsAndValidate(name, 9, true, LedgerDatabase.MIGRATION_8_9).use {
            it.query("SELECT opening FROM accounts WHERE id='a'").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals("1258.50", row.getString(0))
            }
            it.query("SELECT COUNT(*) FROM entries WHERE id='t'").use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(1, row.getInt(0))
            }
        }
    }

    @Test fun offlineAdjustmentsSupportEditsZeroNegativeLargeAmountsAndArchiveRoundTrip() = runBlocking {
        val context = instrumentation.targetContext
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        val restored = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val destination = restored
            val repo = LedgerRepository(db, Rates(db, emptyList()))
            repo.initialize()
            val budget = requireNotNull(repo.dao.localBudget())
            val account = Account(id(), budget.id, "Bakai", "USD", opening = "1258.50")
            val date = ZonedDateTime.parse("2026-01-10T12:00:00Z[UTC]")
            repo.saveAccount(account)

            suspend fun save(actual: String, expected: String, dayEnd: String = expected, record: String? = null) =
                repo.saveBalanceAdjustment(budget.id, account.id, date, actual.decimal(), expected.decimal(),
                    dayEnd.decimal(), "Reconciliation", record)
            suspend fun value(): String = accountBalance(account, repo.observe(budget.id).first().accountEntries).value.storage()

            assertTrue(runCatching { save("1258.5", "1258.5") }.exceptionOrNull() is IllegalArgumentException)
            save("1240", "1258.5")
            val original = repo.dao.adjustments(budget.id).single()
            assertEquals("-18.5", original.amount)
            assertEquals("1240", value())
            assertTrue(runCatching { save("1200", "1258.5") }.exceptionOrNull() is IllegalArgumentException)
            save("0", "1258.5", record = original.id)
            assertEquals("0", value())
            save("-0.01", "1258.5", record = original.id)
            assertEquals("-0.01", value())
            save("999999999999999.12", "1258.5", record = original.id)
            assertEquals("999999999999999.12", value())

            val files = Portability(repo)
            val archive = files.decodeJson(files.encode(files.export(listOf(budget.id), DateSpan()), false))
            val imported = Portability(LedgerRepository(destination, Rates(destination, emptyList())))
            assertEquals(1 to 0, imported.restore(archive))
            assertEquals(0 to 1, imported.restore(archive))
            assertEquals(repo.dao.adjustment(original.id), destination.ledger().adjustment(original.id))
            assertEquals("1258.5", destination.ledger().account(account.id)?.opening)
            assertTrue(destination.ledger().entries(budget.id).isEmpty())

            repo.deleteBalanceAdjustment(requireNotNull(repo.dao.adjustment(original.id)))
            assertEquals("1258.5", value())
            assertTrue(repo.dao.pending().isEmpty())
        } finally {
            restored.close()
            db.close()
        }
    }

    @Test fun rejectsStaleSameDayBalanceEvenWhenAnotherAdjustmentIsLater() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, LedgerDatabase::class.java).build()
        try {
            val repo = LedgerRepository(db, Rates(db, emptyList()))
            repo.initialize()
            val budget = requireNotNull(repo.dao.localBudget())
            val cash = repo.dao.accounts(budget.id).single()
            val date = ZonedDateTime.parse("2026-01-10T12:00:00Z[UTC]")
            repo.saveBalanceAdjustment(budget.id, cash.id, date.plusHours(1), "1500".decimal(), "0".decimal(), "0".decimal(), "")
            assertTrue(runCatching {
                repo.saveBalanceAdjustment(budget.id, cash.id, date, "2000".decimal(), "0".decimal(), "0".decimal(), "")
            }.exceptionOrNull() is IllegalArgumentException)
            assertEquals("1500", repo.dao.adjustments(budget.id).single().amount)
        } finally { db.close() }
    }
}
