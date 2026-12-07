package dev.sharedledger

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class QuickEntryDataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    @get:Rule val migration = MigrationTestHelper(instrumentation, LedgerDatabase::class.java)

    @Test fun migrationPreservesPlanningAndCreatesUsageStorage() {
        val name = "quick-entry-migration-${id()}"
        try {
            migration.createDatabase(name, 10).use {
                it.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,createdAt,updatedAt) VALUES ('b','Budget','RSD','PERSONAL','wallet',1,'OWNER',1,1)")
                it.execSQL("INSERT INTO planning_records (id,budgetId,kind,payload,shared,createdAt,updatedAt) VALUES ('t','b','template','{}',0,1,1)")
            }
            migration.runMigrationsAndValidate(name, 11, true, LedgerDatabase.MIGRATION_10_11).use {
                it.execSQL("INSERT INTO template_usage VALUES ('b','user','t',1)")
                it.query("SELECT templateId FROM template_usage JOIN planning_records ON planning_records.id=template_usage.templateId").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("t", cursor.getString(0))
                }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun ranksCommittedTemplateSavesByUserBudgetAndTypeAfterReopeningRoom() = runBlocking {
        val name = "template-usage-${id()}"
        fun open() = Room.databaseBuilder(context, LedgerDatabase::class.java, name).build()
        val budget = Budget(id(), "Household", "RSD")
        val account = Account(id(), budget.id, "Wallet", "RSD")
        val expense = Category(id(), budget.id, "Food", EntryType.EXPENSE, "basket", 1)
        val income = Category(id(), budget.id, "Salary", EntryType.INCOME, "wallet", 1)
        val first = id()
        val second = id()
        val pay = id()
        val person = id()
        try {
            open().useDatabase { db ->
                val rates = Rates(db, emptyList())
                val repo = LedgerRepository(db, rates)
                val planning = Planning(repo, rates)
                repo.dao.put(budget)
                repo.dao.put(account)
                repo.dao.put(expense)
                repo.dao.put(income)
                planning.saveTemplate(budget.id, first, Template("Market", EntryType.EXPENSE, expense.id, account.id, "RSD", "50"), false)
                planning.saveTemplate(budget.id, second, Template("Bakery", EntryType.EXPENSE, expense.id, account.id, "RSD", favorite = true), false)
                planning.saveTemplate(budget.id, pay, Template("Payday", EntryType.INCOME, income.id, account.id, "RSD"), false)
                val draft = EntryDraft(EntryType.EXPENSE, "50".decimal(), LocalDate.now(), account.id, expense.id, "RSD")
                assertTrue(repo.dao.templateUsage(budget.id, "").first().isEmpty())
                repo.saveEntry(budget.id, draft, templateId = second)
                delay(5)
                repo.saveEntry(budget.id, draft, templateId = first)
                assertTrue(runCatching { repo.saveEntry(budget.id, draft.copy(accountId = id()), templateId = second) }.isFailure)
                val unrelated = Budget(id(), "Separate", "RSD")
                repo.dao.put(unrelated)
                assertTrue(repo.dao.templateUsage(unrelated.id, "").first().isEmpty())
                repo.principal.value = person
                repo.saveEntry(budget.id, draft.copy(type = EntryType.INCOME, categoryId = income.id), templateId = pay)
                assertEquals(listOf(pay), repo.dao.templateUsage(budget.id, person).first().map(TemplateUsage::templateId))
            }
            open().useDatabase { db ->
                val repo = LedgerRepository(db, Rates(db, emptyList()))
                val usages = repo.dao.templateUsage(budget.id, "").first()
                val ledger = repo.observe(budget.id).first()
                val choices = ledger.eligibleTemplates(budget, EntryType.EXPENSE)
                assertEquals(listOf(first, second), quickTemplates(choices, usages).map { it.first.id })
                assertEquals(listOf(pay), ledger.eligibleTemplates(budget, EntryType.INCOME).map { it.first.id })
                repo.dao.plan(first)?.let { repo.dao.put(it.copy(deletedAt = System.currentTimeMillis())) }
                assertEquals(listOf(second), quickTemplates(repo.observe(budget.id).first().eligibleTemplates(budget, EntryType.EXPENSE),
                    usages).map { it.first.id })
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun shoppingOrderPersistsAfterReopeningRoomAndKeepsCheckedSectionsSeparate() = runBlocking {
        val name = "shopping-order-${id()}"
        fun open() = Room.databaseBuilder(context, LedgerDatabase::class.java, name).build()
        val list = id()
        try {
            val budget = open().useDatabase { db ->
                val repo = LedgerRepository(db, Rates(db, emptyList()))
                repo.initialize()
                val budget = requireNotNull(repo.dao.localBudget())
                val shopping = Shopping(repo)
                shopping.saveList(budget.id, list, ShoppingList("Groceries"), false)
                shopping.addProducts(budget.id, list, "Milk\nBread\nApples\nCheese")
                val rows = shoppingItems(repo.dao.planning(budget.id), list).associate { it.second.name to it.first.id }
                val apples = rows.getValue("Apples")
                val milk = rows.getValue("Milk")
                val cheese = rows.getValue("Cheese")
                val bread = rows.getValue("Bread")
                shopping.check(budget.id, bread, true)
                shopping.check(budget.id, cheese, true)
                shopping.reorder(budget.id, list, cheese, bread, after = false, checked = true)
                shopping.reorder(budget.id, list, apples, milk, after = false, checked = false)
                shopping.reorder(budget.id, list, apples, bread, after = true, checked = false)
                shopping.addProducts(budget.id, list, "Tea")
                budget
            }
            open().useDatabase { db ->
                val products = shoppingItems(db.ledger().planning(budget.id), list).map { it.second }
                assertEquals(listOf("Apples", "Milk", "Tea", "Cheese", "Bread"), products.map { it.name })
                assertEquals(listOf(false, false, false, true, true), products.map { it.checked })
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun offlineShoppingPreservesChecklistAndBacksUpWithoutFinancialEntries() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build().useDatabase { db ->
            Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build().useDatabase { restored ->
                val repo = LedgerRepository(db, Rates(db, emptyList()))
                val shop = Shopping(repo)
                repo.initialize()
                val budget = requireNotNull(repo.dao.localBudget())
                val groceries = id()
                val pharmacy = id()
                shop.saveList(budget.id, groceries, ShoppingList("Groceries"), false)
                shop.saveList(budget.id, pharmacy, ShoppingList("Pharmacy", archived = true), false)
                shop.addProducts(budget.id, groceries, "Milk\n\n Bread \nMilk")
                suspend fun items() = shoppingItems(repo.dao.planning(budget.id), groceries)
                assertEquals(listOf("Milk", "Bread", "Milk"), items().map { it.second.name })
                val bread = items()[1].first.id
                shop.move(budget.id, bread, -1)
                shop.editItem(budget.id, bread, "Rye bread", "2", "loaves", "Sliced")
                assertEquals("Rye bread", items().first().second.name)
                shop.check(budget.id, bread, true)
                shop.bulk(budget.id, groceries, ShoppingBulk.UNCHECK)
                assertFalse(items().any { it.second.checked })
                shop.check(budget.id, items()[1].first.id, true)
                shop.bulk(budget.id, groceries, ShoppingBulk.CLEAR_PURCHASED)
                shop.check(budget.id, bread, true)
                val portability = Portability(repo)
                val data = portability.decodeJson(portability.encode(portability.export(listOf(budget.id), DateSpan()), false))
                Portability(LedgerRepository(restored, Rates(restored, emptyList()))).restore(data)
                val archive = restored.ledger().planning(budget.id)
                assertEquals(items().map { it.second }, shoppingItems(archive, groceries).map { it.second })
                assertTrue(archive.first { it.id == pharmacy }.read<ShoppingList>().archived)
                shop.removeList(budget.id, groceries)
                assertTrue(items().isEmpty())
                assertTrue(repo.dao.entries(budget.id).isEmpty())
                assertTrue(restored.ledger().entries(budget.id).isEmpty())
            }
        }
    }
}

private inline fun <T> LedgerDatabase.useDatabase(block: (LedgerDatabase) -> T): T =
    try { block(this) } finally { close() }
