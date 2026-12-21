package dev.sharedledger

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.sharedledger.data.*
import dev.sharedledger.domain.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class MultilingualCategoriesDataTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    @get:Rule val migration = MigrationTestHelper(instrumentation, LedgerDatabase::class.java)

    @Test fun offlineInitializationAndNewBudgetsHaveOneCatalogEach() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build().useDatabase { db ->
            val repo = LedgerRepository(db, Rates(db, emptyList()))
            repo.initialize()
            val initial = requireNotNull(repo.dao.preferences()?.activeBudget)
            val original = repo.dao.categories(initial)
            repo.initialize()
            assertEquals(original, repo.dao.categories(initial))
            repo.createBudget("Personal", "RSD", BudgetType.PERSONAL, "wallet", 1, "Cash")
            val personal = requireNotNull(repo.dao.preferences()?.activeBudget)
            repo.principal.value = id()
            repo.createBudget("Shared", "RSD", BudgetType.SHARED, "wallet", 1, "Cash")
            val shared = requireNotNull(repo.dao.preferences()?.activeBudget)
            for (budget in listOf(initial, personal, shared)) {
                val rows = repo.dao.categories(budget)
                assertEquals(36, rows.count { it.type == EntryType.EXPENSE })
                assertEquals(13, rows.count { it.type == EntryType.INCOME })
                assertEquals(49, rows.mapNotNull(Category::defaultCategoryKey).distinct().size)
                assertTrue(rows.all { row -> CategoryLanguage.entries.all { row.displayName(it).isNotBlank() } })
            }
            assertEquals(49, repo.dao.pending().count { it.budgetId == shared && it.kind == "category" })
        }
    }

    @Test fun migrationKeepsLegacyIdsHistoryAndCustomNamesThenRestoresSelectedDefaults() {
        val dbName = "category-migration-${id()}"
        val budget = id()
        val account = id()
        val legacy = defaultCategoryCatalog.filter { it.legacyOrder != null }.map {
            it.create(budget).copy(id = id(), name = it.legacyName, order = requireNotNull(it.legacyOrder), defaultCategoryKey = null)
        }
        val food = legacy.first().copy(archived = true)
        val renamed = legacy[1].copy(name = "Weekend food")
        val custom = Category(id(), budget, "Toiletry", EntryType.EXPENSE, "beauty", 222, 45)
        val reusedName = Category(id(), budget, "Groceries", EntryType.EXPENSE, "more", 123, 46)
        val entry = id()
        try {
            migration.createDatabase(dbName, 11).use { db ->
                db.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,createdAt,updatedAt) VALUES (?,'Budget','RSD','PERSONAL','wallet',1,'OWNER',1,1)", arrayOf(budget))
                db.execSQL("INSERT INTO accounts (id,budgetId,name,currency,type,opening,icon,color,`order`,archived,createdAt,updatedAt) VALUES (?,?,'Cash','RSD','CASH','0','wallet',1,0,0,1,1)",
                    arrayOf(account, budget))
                for (row in listOf(food, renamed, custom, reusedName) + legacy.drop(2)) {
                    db.execSQL("INSERT INTO categories (id,budgetId,name,type,icon,color,`order`,archived,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,1,1)",
                        arrayOf(row.id, budget, row.name, row.type.name, row.icon, row.color, row.order, if (row.archived) 1 else 0))
                }
                db.execSQL("""INSERT INTO entries (id,budgetId,accountId,categoryId,type,amount,currency,accountCurrency,budgetCurrency,date,
                    budgetAmount,accountAmount,note,createdAt,updatedAt)
                    VALUES (?,?,?,?,'EXPENSE','100','RSD','RSD','RSD','2026-12-21','100','100','Old receipt',1,1)""",
                    arrayOf(entry, budget, account, food.id))
            }
            migration.runMigrationsAndValidate(dbName, 13, true, LedgerDatabase.MIGRATION_11_12,
                LedgerDatabase.MIGRATION_12_13).close()
            Room.databaseBuilder(context, LedgerDatabase::class.java, dbName).build().useDatabase { db ->
                runBlocking {
                    val repo = LedgerRepository(db, Rates(db, emptyList()))
                    val migrated = requireNotNull(repo.dao.category(food.id))
                    assertEquals("expense_groceries", migrated.defaultCategoryKey)
                    assertTrue(migrated.archived)
                    assertEquals(food.id, repo.dao.entry(entry)?.categoryId)
                    assertEquals("Продукты", migrated.displayName(CategoryLanguage.RU))
                    assertEquals("Weekend food", repo.dao.category(renamed.id)?.name)
                    assertNull(repo.dao.category(renamed.id)?.defaultCategoryKey)
                    assertNull(repo.dao.category(reusedName.id)?.defaultCategoryKey)
                    assertEquals("Toiletry", repo.dao.category(custom.id)?.name)
                    val keys = setOf("expense_groceries", "expense_toiletries", "expense_tips")
                    repeat(2) { repo.restoreMissingCategories(budget, keys) }
                    val after = repo.dao.categories(budget)
                    assertEquals(1, after.count { it.defaultCategoryKey == "expense_tips" })
                    assertEquals(migrated, repo.dao.category(food.id))
                    assertEquals(1, after.count { it.name == "Toiletry" })
                    assertTrue(after.none { it.defaultCategoryKey == "expense_toiletries" })
                    assertTrue(repo.dao.pending().isEmpty())
                }
            }
        } finally { context.deleteDatabase(dbName) }
    }

    @Test fun upgradeRetainsNamesAndDescriptionsSurviveJsonRoundTrip() {
        val database = "category-help-${id()}"
        val budget = id()
        val category = id()
        try {
            migration.createDatabase(database, 12).use { db ->
                db.execSQL("INSERT INTO budgets (id,name,currency,type,icon,color,role,createdAt,updatedAt) VALUES (?,'Budget','RSD','PERSONAL','wallet',1,'OWNER',1,1)", arrayOf(budget))
                db.execSQL("""
                    INSERT INTO categories (id,budgetId,name,type,icon,color,`order`,archived,createdAt,updatedAt,originalLanguage,localizedNames)
                    VALUES (?,?,'Badminton','EXPENSE','sports',123,1,1,1,1,'en','{"ru":"Бадминтон"}')
                """.trimIndent(), arrayOf(category, budget))
            }
            migration.runMigrationsAndValidate(database, 13, true, LedgerDatabase.MIGRATION_12_13).close()
            Room.databaseBuilder(context, LedgerDatabase::class.java, database).build().useDatabase { db ->
                runBlocking {
                    val repo = LedgerRepository(db, Rates(db, emptyList()))
                    val legacy = requireNotNull(repo.dao.category(category))
                    assertTrue(legacy.archived)
                    assertEquals("Бадминтон", legacy.displayName(CategoryLanguage.RU))
                    assertNull(legacy.localizedDescriptions)
                    repo.saveCategory(legacy.copy(localizedDescriptions = mapOf("sr" to " Teren i reketi ")))
                    val files = Portability(repo)
                    val backup = files.export(listOf(budget), DateSpan())
                    val decoded = files.decodeJson(files.encode(backup, false))
                    assertEquals(category, decoded.archive.budgets.single().categories.single().id)
                    assertEquals(mapOf("sr" to "Teren i reketi"), decoded.archive.budgets.single().categories.single().localizedDescriptions)
                    repo.saveCategory(requireNotNull(repo.dao.category(category)).copy(localizedDescriptions = emptyMap()))
                    assertFalse(requireNotNull(repo.dao.category(category)).hasHelp())
                }
            }
        } finally { context.deleteDatabase(database) }
    }

    @Test fun backupsRoundTripAndCsvMatchesIdentifiersThenTranslations() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build().useDatabase { db ->
            val repo = LedgerRepository(db, Rates(db, emptyList()))
            val files = Portability(repo)
            repo.initialize()
            val budget = requireNotNull(repo.dao.localBudget())
            val groceries = repo.dao.categories(budget.id).single { it.defaultCategoryKey == "expense_groceries" }
            repo.saveCategory(groceries.copy(localizedNames = mapOf("ru" to "  Продукты питания ")))
            val cash = repo.dao.accounts(budget.id).single()
            repo.saveEntry(budget.id, EntryDraft(EntryType.EXPENSE, "100".decimal(), LocalDate.parse("2026-12-21"),
                cash.id, groceries.id, "RSD", "Milk"))
            val archive = files.export(listOf(budget.id), DateSpan())
            val restored = files.decodeJson(files.encode(archive, false)).archive.budgets.single().categories.single { it.id == groceries.id }
            assertEquals(mapOf("ru" to "Продукты питания"), restored.localizedNames)
            assertEquals(groceries.defaultCategoryKey, restored.defaultCategoryKey)
            val csv = files.encode(archive, true, "sr-Latn-RS")
            assertTrue(csv.contains("Namirnice"))
            assertTrue(csv.contains(groceries.id))
            val mapping = CsvMapping("date", "amount", "type", "currency", "category", "account", "note", "id")
            fun csvFile(labels: String) = files.decodeCsv(files.parseCsv(labels), mapping, "Import test", "RSD")
            val destination = ImportDestination.Existing(budget.id)
            val rows = csvFile("""date,amount,type,currency,category,account,note,id
                2026-12-20,10,EXPENSE,RSD,Groceries,Cash,One,1
                2026-12-20,20,EXPENSE,RSD,Продукты,Cash,Two,2
                2026-12-20,30,EXPENSE,RSD,Namirnice,Cash,Three,3
            """.trimIndent().replace("\n                ", "\n"))
            val review = files.reviewMerge(rows, destination)
            assertEquals(0, review.categoriesCreated)
            files.applyMerge(rows, destination, review)
            assertEquals(setOf(groceries.id), repo.dao.entries(budget.id).map { it.categoryId }.toSet())
            val terms = repo.dao.categories(budget.id).associate { it.id to it.searchNames().joinToString("\n") }
            for (query in listOf(" groceries ", "ПРОДУКТЫ", "namir")) {
                assertEquals(4, filterEntries(repo.dao.entries(budget.id), DateSpan(), Filters(query = query), terms, "RSD").size)
            }
            val one = Category(id(), budget.id, "Training", EntryType.EXPENSE, "sports", 2, localizedNames = mapOf("ru" to "Спорт"))
            val two = one.copy(id = id(), name = "Club")
            repo.saveCategory(one)
            repo.saveCategory(two)
            val ambiguous = "date,amount,type,currency,category,account,note,id\n2026-12-20,30,EXPENSE,RSD,Спорт,Cash,Ambiguous,4"
            assertTrue(runCatching { files.reviewMerge(csvFile(ambiguous), destination) }.isFailure)
            val identified = "date,amount,type,currency,category,account,note,id,category_id\n2026-12-20,30,EXPENSE,RSD,Спорт,Cash,Resolved,4,${two.id}"
            val resolved = csvFile(identified)
            val reviewed = files.reviewMerge(resolved, destination)
            files.applyMerge(resolved, destination, reviewed)
            assertEquals(two.id, repo.dao.entries(budget.id).single { it.note == "Resolved" }.categoryId)
        }
    }
}


private inline fun <T> LedgerDatabase.useDatabase(block: (LedgerDatabase) -> T): T =
    try { block(this) } finally { close() }
